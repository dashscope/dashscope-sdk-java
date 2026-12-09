// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The envd bootstrap must reuse one transport across its requests: a fresh transport per send
 * re-runs config resolution and tears down the connection pool every time. Wire-level proof: the
 * second request arrives on the same keep-alive connection (sequence number 1). Close must be
 * sticky: a late pairing-thread send after close is rejected, never served by a resurrected
 * transport that nobody would close.
 */
class PreviewSandboxBootstrapReuseTest {
  private MockWebServer server;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    // The bootstrap endpoint validator only accepts http on the literal 127.0.0.1 loopback.
    server.start(InetAddress.getByName("127.0.0.1"), 0);
  }

  @AfterEach
  void tearDown() throws IOException {
    server.shutdown();
  }

  private static byte[] frame(int flags, String json) {
    byte[] payload = json.getBytes(StandardCharsets.UTF_8);
    return ByteBuffer.allocate(5 + payload.length)
        .put((byte) flags)
        .putInt(payload.length)
        .put(payload)
        .array();
  }

  private static MockResponse processStartResponse(String stdout) {
    String encoded = Base64.getEncoder().encodeToString(stdout.getBytes(StandardCharsets.UTF_8));
    Buffer body = new Buffer();
    body.write(frame(0, "{\"event\":{\"start\":{\"pid\":7}}}"));
    body.write(frame(0, "{\"event\":{\"data\":{\"stdout\":\"" + encoded + "\"}}}"));
    body.write(frame(0, "{\"event\":{\"end\":{\"exited\":true,\"exitCode\":0}}}"));
    body.write(frame(2, "{}"));
    return new MockResponse().setBody(body);
  }

  @Test
  void bootstrapReusesOneConnectionAcrossSends() throws Exception {
    server.enqueue(processStartResponse("DSH_WEB_TOKEN=tok123\n"));
    server.enqueue(new MockResponse());
    SandboxConnection connection =
        new SandboxConnection(
            // server.url() reverse-resolves to "localhost"; the validator wants literal 127.0.0.1.
            "example.com", "http://127.0.0.1:" + server.getPort() + "/", "envd-token", null, "1");
    PreviewSandboxBootstrap.Route route =
        PreviewSandboxBootstrap.prepare(
            "sbx-1", connection, OfficialImage.DEEPSEEK_HARNESS, false, "", "", "", "");
    try {
      assertEquals("tok123", route.loginToken());
      route.bootstrap().putFile("/tmp/probe", new byte[] {1});
      assertEquals(2, server.getRequestCount());
      RecordedRequest first = server.takeRequest();
      RecordedRequest second = server.takeRequest();
      assertEquals(0, first.getSequenceNumber());
      // Same TCP connection => one shared transport, not a fresh client per send.
      assertEquals(1, second.getSequenceNumber());
    } finally {
      route.bootstrap().close();
    }
  }

  @Test
  void sendAfterCloseIsRejectedWithoutResurrectingTransport() throws Exception {
    server.enqueue(processStartResponse("DSH_WEB_TOKEN=tok123\n"));
    // A non-sticky close would let a resurrected transport consume this response.
    server.enqueue(new MockResponse());
    SandboxConnection connection =
        new SandboxConnection(
            "example.com", "http://127.0.0.1:" + server.getPort() + "/", "envd-token", null, "1");
    PreviewSandboxBootstrap.Route route =
        PreviewSandboxBootstrap.prepare(
            "sbx-1", connection, OfficialImage.DEEPSEEK_HARNESS, false, "", "", "", "");
    PreviewSandboxBootstrap bootstrap = route.bootstrap();
    bootstrap.close();
    assertThrows(IOException.class, () -> bootstrap.putFile("/tmp/probe", new byte[] {1}));
    // Only the prepare request reached the wire; the closed bootstrap sent nothing.
    assertEquals(1, server.getRequestCount());
  }
}
