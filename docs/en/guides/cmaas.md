# CMaaS Confidential Inference

CMaaS (Confidential Model-as-a-Service) runs chat completions behind a TEE-backed gateway.
The primary entry point is the standalone `com.alibaba.dashscope.applications.cmaas.Client` — it does **not**
go through `DashScopeClient` and does not share its credentials, endpoints or connection pool.
Creating a client prepares session-key negotiation, Intel TDX attestation verification and
payload encryption (request and response bodies are encrypted end to end with a per-session key).
Applications that already own the HTTP transport or speak OpenAI / Anthropic wire protocols can
instead use the `CmaasInterceptor`, `CmaasProtocolProxy` or `CmaasEngine` entry
points described under [Integration modes](#integration-modes).

## Choose the API

| Need | Entry point |
|---|---|
| Drop-in OkHttp interceptor for OpenAI / Anthropic wire formats | `CmaasInterceptor` |
| Raw protocol JSON request/response and protocol-level error mapping | `CmaasProtocolProxy` |
| Bring your own HTTP transport: seal request, caller sends, decrypt response | `CmaasEngine` |
| Typed sync / streaming chat with built-in session recovery | `Client.chat(ChatCompletionRequest)` → `ChatCompletion` (or `stream()`) |

## Run a minimal workflow

Requirements: JDK 8+, an API key for a CMaaS-enabled model, and outbound HTTPS to the gateway,
the PCCS (for TDX quote collateral) and the default transparency logs.

```java
Options options = new Options()
    .setApiKey(System.getenv("DASHSCOPE_API_KEY"))
    .setModel(System.getenv("CMAAS_MODEL"));
String endpoint = System.getenv("CMAAS_ENDPOINT");
if (endpoint != null && !endpoint.isEmpty()) {
  options.setEndpoint(endpoint);
}
try (Client client = Client.create(options)) {
  ChatCompletion completion = client.chat(
      new ChatCompletionRequest()
          .setMessages(Collections.singletonList(
              Message.builder().role("user").content("用一句话解释什么是机密计算。").build()))
          .setMaxTokens(256));
  System.out.println(completion.getContent());
  System.out.println(completion.getAttestation().isFallbackUsed());
}
```

When `endpoint` is not set, `baseUrl` / `workspace` / `region` resolve through the standard SDK
configuration (same environment variables and `~/.dashscope/config.toml` as the main client) and
`/services` is appended automatically. An explicitly set `endpoint` (such as `CMAAS_ENDPOINT`) is
used verbatim and must contain the full path (for example `https://<host>/api/v1/services`);
`/services` is not appended in that case.

Streaming uses the same request object with `setStream(true)`; `stream()` returns a `Flowable`:

```java
client.chat(request.setStream(true)).stream()
    .blockingForEach(chunk -> {
      if (chunk.getContent() != null) {
        System.out.print(chunk.getContent());
      }
    });
```

??? example "Full runnable example: CmaasClientUsage.java (auto-synced)"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasClientUsage.java"
    ```

## Integration modes

The typed client above is the default path. When the application already owns the HTTP stack or
the wire protocol, use one of the lower-level entry points below; all of them use the same
`Options` settings and verification/recovery pipeline.

### OkHttp interceptor: `CmaasInterceptor`

Wrap an `OkHttpClient` and keep sending ordinary OpenAI / Anthropic request bodies; the
interceptor negotiates, seals, sends and decrypts transparently. Choose
`CmaasInterceptor.auto(client)`, `openAiChatCompletion(client)` or `anthropicMessages(client)`;
`auto` selects the format from the request path (for example paths ending in
`/v1/chat/completions` for OpenAI Chat Completions or `/v1/messages` for Anthropic Messages);
other unrecognized paths carrying a JSON object body are rejected. The model travels in each
request body, so one `Client` serves every request, and the example's placeholder URL is rewritten
to the CMaaS endpoint.

```java
try (Client client = Client.create(options)) {
  OkHttpClient http = new OkHttpClient.Builder()
      .addInterceptor(CmaasInterceptor.auto(client))
      .build();
  // POST OpenAI / Anthropic JSON as usual.
}
```

### Raw protocol JSON: `CmaasProtocolProxy`

`CmaasProtocolProxy` accepts the complete wire JSON of each protocol and returns the response
JSON; the `*Stream` variants return `Flowable<String>`, where each element is a decrypted chunk
JSON for OpenAI and a complete SSE frame for Anthropic. Errors are converted to the
selected protocol's shape via `toOpenAiErrorJson(...)` / `toAnthropicErrorJson(...)`, so the proxy
can front an existing OpenAI- or Anthropic-compatible server without changing clients.

```java
try (CmaasProtocolProxy proxy = new CmaasProtocolProxy(client)) {
  String openAi = proxy.openAiChatCompletion(openAiRequestJson);
  proxy.anthropicMessagesStream(anthropicRequestJson).blockingForEach(System.out::println);
}
```

The `CmaasJsonClient` behind the proxy is package-private on purpose; use the proxy for
raw-envelope integration.

### Caller-owned HTTP: `CmaasEngine`

`CmaasEngine` performs negotiation, attestation verification and payload encryption but leaves
transport to you. `encrypt(...)` returns a `SealedRequest` whose `request()` is a plain
`HttpRequest` (`getUrl()`, `getHeaders()`, `getBody()` and per-request timeouts) that any HTTP
client can send.

```java
try (CmaasEngine engine = CmaasEngine.create(options)) {
  CmaasEngine.Protocol protocol = CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION;
  CmaasEngine.SealedRequest sealed = engine.encrypt(protocol, requestJson, null);
  try {
    // Send sealed.request() with your HTTP client, then hand status/headers/body back.
    if (status == 422) {
      sealed = engine.recover(sealed, protocol, status, headers, body);
      // Resend sealed.request() with the renewed session key.
    }
    String plaintext = engine.decrypt(sealed, status, headers, body);
  } finally {
    sealed.session().close();
  }
}
```

`Protocol` accepts `OPENAI_CHAT_COMPLETION` and `ANTHROPIC_MESSAGES`, and the
request JSON must match the selected format. For SSE, open
`engine.decryptStream(sealed, status, headers)`, feed each raw line to `onLine(line)`, call
`finish()` at EOF, and map recoverable failures with `recover(sealed, protocol, decryptor)`. The
complete loop is in [CmaasEngineUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasEngineUsage.java).

## How a request is protected

1. **Key negotiation.** The client generates an ephemeral ECDH key pair and calls the gateway's
   key-negotiation endpoint. Sessions are pooled per model (default: 8192 sessions, sliding 480s
   TTL) so consecutive calls reuse an already-verified session; session keys are derived fresh per
   negotiation.
2. **Attestation verification.** The returned attestation bundle is checked against:
   - an Intel TDX quote verified with collateral fetched from the PCCS (PCK certificates, TCB
     info, QE identity, CRLs) and the TDX event log replay,
   - transparency log entries (Rekor v1 signed checkpoints, inclusion proofs, SET), and
   - the TEE measurement reported in the quote cross-validated against the manifest.
3. **Encryption.** Request and response bodies are encrypted with the derived session key; only
   ciphertext leaves the TEE boundary.

## Attestation fallback

`Options.isAllowAttestationFallback()` defaults to **`false`**: any attestation or transparency
verification failure aborts key negotiation and the call fails.

Early-adopter environments that must stay available while attestation infrastructure is being
stabilized can opt in with `.setAllowAttestationFallback(true)`. In that mode:

- If attestation or transparency verification fails, the client logs a `[SECURITY][WARN]` message
  and **continues with the unverified server** instead of aborting the call.
- The call still succeeds and still derives the session key — the ephemeral key-share signature
  check is *not* bypassed. Only the TEE/transparency verification result is downgraded.
- Fallback status is observable: `AttestationResult.isFallbackUsed()` is `true`,
  `getFallbackReason()` carries the failure text, and `getVerifiedAt()` is `null`. Audit records
  (when written) set `attestation_fallback_used=true` with the reason.
- The SDK does not cache the verification result after fallback. Later requests can still reuse
  the session. At the next key negotiation, the SDK verifies the attestation and transparency logs
  again if there is no valid cache entry for the server public key.

## Verified public-key cache (TTL)

After a successful verification the server's public key is cached in memory (`PubKeyCache`) keyed
by the server public key PEM. `Options.setPubKeyCacheTtl(Duration)` controls how long an entry is
trusted:

| Value | Behavior |
|---|---|
| unset (`null`) | default 12 hours |
| zero (`Duration.ZERO`) | default 12 hours (treated the same as unset) |
| negative (e.g. `Duration.ofSeconds(-1)`) | public-key cache disabled — verification runs at each key negotiation |
| positive | entry trusted for exactly that duration |

A cache hit skips TEE/transparency re-verification **and** skips fetching collateral for the same
server public key, but each negotiation still derives a fresh session key from the ephemeral key
share. The public-key cache TTL does not affect reuse of existing sessions.

## Transparency reports

For offline auditing, the client persists verification material locally. Persistence is **enabled
by default**; `AttestationResult.getBundle()` exposes the same evidence to the application.

- `Options.setDisableTransparencyReport(true)` turns persistence off.
- `Options.setTransparencyReportDir(path)` overrides the directory (defaults to the per-user
  application data directory).
- `Options.isNoPromptInTransparencyReport()` defaults to `true`: only reusable attestation
  material is persisted under `attestation-materials/`, and **no** per-request JSONL records are
  created or appended — so prompts never reach disk. Set it to `false` to also write per-request
  audit records (which include the prompt).
- `Options.setTransparencyLogs(...)` replaces the default transparency log set (Rekor v1 Sigstore
  at `https://rekor.sigstore.dev` and OpenAnolis at `https://rekor.openanolis.cn`).

Default directories (`Report.defaultReportDir()`):

| OS | Directory |
|---|---|
| macOS | `~/Library/Application Support/dashscope-confidential-maas/transparency-reports` |
| Windows | `%APPDATA%\dashscope-confidential-maas\transparency-reports` |
| Linux / other | `$XDG_DATA_HOME/dashscope-confidential-maas/transparency-reports`, falling back to `~/.local/share/...` |

Layout:

| File | Written when | Content |
|---|---|---|
| `attestation-materials/<sha256>.json` | attestation verified (deduplicated per material hash) | TEE evidence and transparency material needed to re-verify offline |
| `reports-YYYY-MM-DD-<pid>.jsonl` | per inference call, when `noPromptInTransparencyReport=false` | one `TransparencyAuditRecord` per line: `request_id`, timestamp, `verified_at`, model, prompt, status, error, `attestation_fallback_used` / `reason`, `attestation_material_id`, server public key, ephemeral key share, signature |

## PCCS and extra headers

TDX quote collateral is fetched from a PCCS during attestation verification. Resolution order:

1. `Options.setPccsUrl(url)`
2. `PCCS_URL` environment variable
3. default `https://sgx-dcap-server.cn-hangzhou.aliyuncs.com/sgx/certification/v4/`

Host-local Intel QCNL configuration files (such as `/etc/sgx_default_qcnl.conf`) are **never**
read. Collateral is cached in memory for 3 days with a 5-minute retry backoff after failures and
a 30-second HTTP timeout.

| Setting | How | Format |
|---|---|---|
| PCCS extra headers | `PCCS_EXTRA_HEADERS` env | `Name=Value,Name2=Value2` (percent-encode values) |
| Gateway extra headers | `Options.setGatewayExtraHeaders(map)` / `addGatewayExtraHeader(name, value)` | keyed by header name; merged over `CMAAS_GATEWAY_EXTRA_HEADERS`, replacing same-name values (an empty list removes the header) |
| Gateway extra headers (env) | `CMAAS_GATEWAY_EXTRA_HEADERS` env | `Name=Value,Name2=Value2` (percent-encode values) |
| HTTP proxy | `DASHSCOPE_PROXY_HOST` + `DASHSCOPE_PROXY_PORT` env | HTTP proxy host / port (port defaults to 443; an unparsable port falls back to 443) |
| Custom HTTP client | `Options.setHttpClient(client)` | Supplies a custom proxy, TLS socket factory or trust store for this client's gateway and PCCS traffic; the SDK still layers its own timeouts and retry policy on top. When unset, the SDK default client (and connection pool) is shared, and clients never affect each other. With `CmaasInterceptor` the negotiation traffic also uses this client, so pass the same proxy/TLS configuration here |

## Session recovery and errors

Session keys can become unavailable after the gateway accepted the HTTP request; the gateway then
signals a recoverable error inside the response:

- Recoverable error codes: `SessionKeyUnavailable` and `UnprocessableEntity`.
- Recovery happens **only before the first content chunk has been delivered to the caller**.
  The client re-negotiates and retries the request; the negotiation and retry budget is shared
  across the open and read phases (initial attempt + 2 retries by default).
- Errors are detected for HTTP >= 400 responses (even when the SSE frame has no `event:` marker),
  for marked `event: error` frames, and at EOF on an HTTP >= 400 response (reported as a gateway
  error instead of a truncated success).
- Once a chunk has been delivered, or for any non-recoverable error, the failure is surfaced and
  never retried, so callers cannot observe duplicate output.

Failures throw unchecked exceptions (typically `ApiStatusException` carrying status, code and
request id); the message distinguishes transport errors, gateway rejections and verification
failures.

## More examples

- Javadoc and configuration reference: [CMaaS API](../reference/cmaas.md).
- OkHttp interceptor: [CmaasInterceptorUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasInterceptorUsage.java).
- Local protocol proxy / gateway: [CmaasProtocolProxyUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasProtocolProxyUsage.java), [CmaasGatewayServer.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasGatewayServer.java).
- Caller-owned HTTP: [CmaasEngineUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasEngineUsage.java).
- Typed client: [CmaasClientUsage.java](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/cmaas/CmaasClientUsage.java) (embedded above).
