import { randomBytes, timingSafeEqual } from 'node:crypto';
import { realpathSync } from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import { createInterface } from 'node:readline';
import { Transform } from 'node:stream';
import { pathToFileURL } from 'node:url';

const privateHeaders = new Set([
  'authorization', 'proxy-authorization', 'cookie', 'referer', 'forwarded',
  'x-access-token', 'e2b-traffic-access-token', 'e2b-sandbox-id', 'e2b-sandbox-port',
]);

export function createPreviewServer({
  upstream, upstreamCookie, sandboxHeaders = {}, gatewayAuthorization, entryPath, sessionCookie, entryLocation = '/', approvePairing,
}) {
  let entry = entryPath;
  const expectedCookie = Buffer.from(sessionCookie);
  const transport = upstream.protocol === 'https:' ? https : http;
  const server = http.createServer(forwardHttp);
  server.on('upgrade', forwardWebSocket);

  function fromPreviewOrigin(request) {
    const address = '127.0.0.1:' + server.address().port;
    return request.headers.host === address
      && (!request.headers.origin || request.headers.origin === 'http://' + address)
      && (!request.headers['sec-fetch-site'] || ['same-origin', 'none'].includes(request.headers['sec-fetch-site']))
      && request.url?.startsWith('/') && !request.url.startsWith('//') && !request.url.includes('\\');
  }

  function hasSession(request) {
    return (request.headers.cookie ?? '').split(';').some(cookie => {
      const candidate = Buffer.from(cookie.trim());
      return candidate.length === expectedCookie.length && timingSafeEqual(candidate, expectedCookie);
    });
  }

  function toUpstream(request, { inspectHandshake = false, readAvatar = false } = {}) {
    const headers = { ...request.headers, host: upstream.host };
    for (const name of Object.keys(headers)) {
      if (privateHeaders.has(name) || name.startsWith('x-forwarded-')) delete headers[name];
    }
    if (headers.origin) headers.origin = upstream.origin;
    // 配对握手需要读取 Gateway 的文本帧。
    if (inspectHandshake) delete headers['sec-websocket-extensions'];
    if (upstreamCookie) headers.cookie = upstreamCookie;
    const authorization = request.headers.authorization;
    // OpenClaw 的头像请求使用设备凭据，由 Gateway 校验其身份及权限。
    if (gatewayAuthorization && (authorization === gatewayAuthorization
        || (readAvatar && /^Bearer +[A-Za-z0-9._~+/-]+=*$/i.test(authorization ?? '')))) {
      headers.authorization = authorization;
    }
    Object.assign(headers, sandboxHeaders);
    const proxy = transport.request({
      hostname: upstream.hostname, port: upstream.port, method: request.method, path: request.url, headers,
    });
    proxy.setTimeout(60_000, () => proxy.destroy());
    return proxy;
  }

  function forwardHttp(request, response) {
    if (!fromPreviewOrigin(request)) {
      response.writeHead(403).end();
      return;
    }
    if (request.method === 'GET' && request.url === entry) {
      entry = null;
      response.writeHead(303, {
        location: entryLocation, 'set-cookie': sessionCookie + '; Path=/; HttpOnly; SameSite=Strict',
        'cache-control': 'no-store', 'referrer-policy': 'no-referrer',
      }).end();
      return;
    }
    if (!hasSession(request)) {
      response.writeHead(403).end();
      return;
    }

    const readAvatar = (request.method === 'GET' || request.method === 'HEAD')
      && /^\/avatar\/[A-Za-z0-9_-]+(?:\?|$)/.test(request.url);
    const proxy = toUpstream(request, { readAvatar });
    proxy.on('response', remote => {
      const headers = { ...remote.headers, 'cache-control': 'no-store', 'referrer-policy': 'no-referrer' };
      delete headers['set-cookie'];
      // FC 给页面附加裸 attachment，保留应用返回的带文件名下载。
      if (headers['content-disposition']?.trim().toLowerCase() === 'attachment') {
        delete headers['content-disposition'];
      }
      if (headers.location) {
        try {
          const redirect = new URL(headers.location, upstream);
          if (redirect.origin !== upstream.origin || redirect.pathname.startsWith('//')) throw new Error();
          headers.location = redirect.pathname + redirect.search + redirect.hash;
        } catch {
          remote.destroy();
          response.writeHead(502).end();
          return;
        }
      }
      remote.on('error', () => response.destroy());
      response.writeHead(remote.statusCode, headers);
      remote.pipe(response);
    });
    proxy.on('error', () => {
      if (response.headersSent) response.destroy();
      else response.writeHead(502).end();
    });
    response.on('close', () => {
      if (!response.writableFinished) proxy.destroy();
    });
    request.pipe(proxy);
  }

  let pairingRequest;
  let pairingApproval;
  function approvePreviewDevice(requestId) {
    if (pairingRequest) return requestId === pairingRequest ? pairingApproval : undefined;
    pairingRequest = requestId;
    pairingApproval = approvePairing(requestId).finally(() => { pairingApproval = undefined; });
    return pairingApproval;
  }

  function forwardWebSocket(request, socket, head) {
    socket.on('error', () => socket.destroy());
    if (!fromPreviewOrigin(request) || !hasSession(request)
        || request.headers.upgrade?.toLowerCase() !== 'websocket') {
      socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
      return;
    }

    const inspectHandshake = approvePairing && (!pairingRequest || pairingApproval)
      && request.headers.origin === 'http://' + request.headers.host;
    const proxy = toUpstream(request, { inspectHandshake });
    socket.once('close', () => proxy.destroy());
    proxy.on('upgrade', (remote, peer, remoteHead) => {
      if (socket.destroyed) {
        peer.destroy();
        return;
      }
      peer.setTimeout(0);
      peer.on('error', () => socket.destroy());
      socket.once('close', () => peer.destroy());
      const handshake = ['HTTP/1.1 101 Switching Protocols'];
      for (let index = 0; index < remote.rawHeaders.length; index += 2) {
        const name = remote.rawHeaders[index];
        if (name.toLowerCase() !== 'set-cookie') {
          handshake.push(name + ': ' + remote.rawHeaders[index + 1]);
        }
      }
      socket.write(handshake.concat('', '').join('\r\n'));
      if (inspectHandshake) {
        const inspection = pairingHandshake(socket, approvePreviewDevice);
        inspection.on('error', () => socket.destroy());
        inspection.pipe(socket);
        if (remoteHead.length) inspection.write(remoteHead);
        peer.once('close', () => inspection.end());
        peer.pipe(inspection);
      } else {
        peer.once('close', () => socket.destroy());
        if (remoteHead.length) socket.write(remoteHead);
        peer.pipe(socket);
      }
      if (head.length) peer.write(head);
      socket.pipe(peer);
    });
    proxy.on('response', remote => {
      remote.resume();
      socket.end('HTTP/1.1 ' + remote.statusCode + ' Upstream Response\r\nConnection: close\r\n\r\n');
    });
    proxy.on('error', () => socket.destroy());
    proxy.end();
  }

  return server;
}

// 仅检查来自 Gateway 的握手帧。握手成功或原生拒绝后，按字节转发后续数据。
function pairingHandshake(socket, approvePairing) {
  let buffered = Buffer.alloc(0);
  let inspecting = true;
  let sawChallenge = false;

  return new Transform({
    transform(chunk, encoding, done) {
      if (!inspecting) return done(null, chunk);
      buffered = Buffer.concat([buffered, chunk]);
      while (buffered.length >= 2) {
        const flags = buffered[0];
        const size = buffered[1];
        // 非普通文本帧、压缩帧和大包交由原生 WebSocket 处理。
        if (flags !== 0x81 || size >= 127) break;
        const headerSize = size === 126 ? 4 : 2;
        if (buffered.length < headerSize) return done();
        const frameSize = headerSize + (size === 126 ? buffered.readUInt16BE(2) : size);
        if (buffered.length < frameSize) return done();
        const raw = buffered.subarray(0, frameSize);
        const frame = parseFrame(raw.subarray(headerSize));

        if (frame?.type === 'res') {
          const details = frame.error?.details;
          if (sawChallenge && !socket.destroyed && frame.ok === false && frame.error?.code === 'NOT_PAIRED'
              && details?.code === 'PAIRING_REQUIRED' && details.reason === 'not-paired'
              && details.requestedRole === 'operator'
              && typeof details.requestId === 'string'
              && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(details.requestId)) {
            const approval = approvePairing(details.requestId);
            if (approval) {
              inspecting = false;
              buffered = Buffer.alloc(0);
              approval.then(approved => {
                if (!socket.destroyed) {
                  if (!approved) this.push(raw);
                  this.unpipe(socket);
                  // 让原生前端重新连接并签名新 challenge。
                  const code = approved ? 1012 : 1008;
                  socket.end(Buffer.from([0x88, 2, code >> 8, code & 255]));
                }
                done();
              });
              return;
            }
          }
          break;
        }

        if (frame?.type !== 'event' || frame.event !== 'connect.challenge') break;
        sawChallenge = true;
        this.push(raw);
        buffered = buffered.subarray(frameSize);
      }

      if (buffered.length >= 2) {
        inspecting = false;
        const remaining = buffered;
        buffered = Buffer.alloc(0);
        return done(null, remaining);
      }
      done();
    },
    flush(done) {
      done(null, buffered);
    },
  });
}

function parseFrame(bytes) {
  try {
    return JSON.parse(bytes.toString('utf8'));
  } catch {
    return null;
  }
}

async function start() {
  const input = createInterface({ input: process.stdin });
  const lines = input[Symbol.asyncIterator]();
  const { upstream: address, loginToken, sandboxHeaders, openClaw, autoPairOpenClaw } =
    JSON.parse((await lines.next()).value);
  const approvePairing = openClaw && autoPairOpenClaw ? requestId => {
    console.log(requestId);
    const deadline = setTimeout(() => input.close(), 60_000);
    return lines.next().then(result => result.value === 'approved', () => false).finally(() => {
      clearTimeout(deadline);
      input.close();
    });
  } : undefined;
  if (!approvePairing) input.close();
  const upstream = new URL(address);
  const loginUrl = new URL('/', upstream);
  if (!openClaw) loginUrl.searchParams.set('token', loginToken);
  const login = await fetch(loginUrl, {
    headers: sandboxHeaders,
    redirect: 'manual',
    signal: AbortSignal.timeout(15_000),
  });
  const upstreamCookie = openClaw ? ''
    : login.headers.getSetCookie().map(cookie => cookie.split(';', 1)[0]).join('; ');
  await login.body?.cancel();
  const ready = openClaw
    ? login.ok && login.headers.get('content-type')?.startsWith('text/html')
    : login.status === 303 && upstreamCookie;
  if (!ready) {
    input.close();
    console.error('原生 Web UI 启动检查失败。HTTP ' + login.status);
    process.exitCode = 1;
    return;
  }

  const entryPath = '/__preview/' + randomBytes(24).toString('base64url');
  const sessionCookie = 'sandbox_preview_' + randomBytes(8).toString('hex') + '=' + randomBytes(24).toString('base64url');
  // OpenClaw 在浏览器读取 fragment，并在原生 WebSocket 握手中提交 Gateway Token。
  const entryLocation = openClaw ? '/#token=' + encodeURIComponent(loginToken) : '/';
  const gatewayAuthorization = openClaw ? 'Bearer ' + loginToken : undefined;
  const server = createPreviewServer({
    upstream, upstreamCookie, sandboxHeaders, gatewayAuthorization, entryPath, sessionCookie, entryLocation,
    approvePairing,
  });
  server.on('error', () => {
    input.close();
    console.error('无法启动本地 Web UI 代理。');
    process.exitCode = 1;
  });
  server.listen(0, '127.0.0.1', () => {
    console.log('http://127.0.0.1:' + server.address().port + entryPath);
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  start().catch(() => {
    console.error('无法连接原生 Web UI。请检查沙箱端口、网络和证书。');
    process.exitCode = 1;
  });
}
