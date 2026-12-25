/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSink;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link CmaasInterceptor} transparently encrypts the outbound body and decrypts the
 * inbound response (non-streaming JSON and streaming SSE) against a local mock CMaaS gateway,
 * reusing the real SessionManager + ECDH/AES-GCM stack.
 */
public class CmaasInterceptorTest {

  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

  private OkHttpClient clientWithInterceptor(RecoveryTestServer server) {
    return clientWithInterceptor(server, CmaasInterceptor.WireFormat.DASHSCOPE);
  }

  private OkHttpClient clientWithInterceptor(
      RecoveryTestServer server, CmaasInterceptor.WireFormat wireFormat) {
    Client typed =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    typed.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    CmaasInterceptor interceptor;
    switch (wireFormat) {
      case OPENAI_CHAT_COMPLETION:
        interceptor = CmaasInterceptor.openAiChatCompletion(typed);
        break;
      case ANTHROPIC_MESSAGES:
        interceptor = CmaasInterceptor.anthropicMessages(typed);
        break;
      case AUTO:
        interceptor = CmaasInterceptor.auto(typed);
        break;
      default:
        interceptor = CmaasInterceptor.dashScope(typed);
    }
    return new OkHttpClient.Builder().addInterceptor(interceptor).build();
  }

  /**
   * Scheme + authority of the mock gateway, so AUTO-mode tests can pick protocol-specific paths.
   */
  private static String baseUrl(RecoveryTestServer server) {
    String endpoint = server.endpoint();
    return endpoint.substring(0, endpoint.indexOf('/', "http://".length()));
  }

  private static Request openAiRequest(String endpoint, String body) {
    return new Request.Builder()
        .url(endpoint)
        .post(RequestBody.create(body.getBytes(java.nio.charset.StandardCharsets.UTF_8), JSON))
        .build();
  }

  private static Request gatewayRequest(
      String endpoint, String model, JsonObject input, JsonObject parameters) {
    JsonObject body = new JsonObject();
    body.addProperty("model", model);
    body.add("input", input);
    if (parameters != null) {
      body.add("parameters", parameters);
    }
    return new Request.Builder()
        .url(endpoint)
        .post(
            RequestBody.create(
                body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), JSON))
        .build();
  }

  /** Returns a copy of {@code req} with the given name/value pairs set as request headers. */
  private static Request withHeaders(Request req, String... nameValues) {
    Request.Builder builder = req.newBuilder();
    for (int i = 0; i + 1 < nameValues.length; i += 2) {
      builder.header(nameValues[i], nameValues[i + 1]);
    }
    return builder.build();
  }

  /**
   * Asserts the gateway received exactly one {@code X-DashScope-CMaaS-User-Agent} header equal to
   * {@code expected} — proving the interceptor set it (and replaced any stale caller value rather
   * than appending a duplicate).
   */
  private static void assertSingleCmaasUserAgent(
      com.sun.net.httpserver.Headers headers, String expected) {
    List<String> values = headers.get(HttpGateway.SDK_USER_AGENT_HEADER);
    assertEquals(
        1,
        values == null ? 0 : values.size(),
        "exactly one " + HttpGateway.SDK_USER_AGENT_HEADER + " header expected: " + values);
    assertEquals(expected, values.get(0));
  }

  private static Interceptor interceptorFor(Client client, CmaasInterceptor.WireFormat format) {
    switch (format) {
      case AUTO:
        return CmaasInterceptor.auto(client);
      case OPENAI_CHAT_COMPLETION:
        return CmaasInterceptor.openAiChatCompletion(client);
      case ANTHROPIC_MESSAGES:
        return CmaasInterceptor.anthropicMessages(client);
      default:
        return CmaasInterceptor.dashScope(client);
    }
  }

  private static RequestBody singleUseBody(
      String payload, MediaType mediaType, boolean duplex, AtomicInteger writes) {
    return new RequestBody() {
      @Override
      public MediaType contentType() {
        return mediaType;
      }

      @Override
      public boolean isOneShot() {
        return true;
      }

      @Override
      public boolean isDuplex() {
        return duplex;
      }

      @Override
      public void writeTo(BufferedSink sink) throws IOException {
        if (writes.incrementAndGet() != 1) {
          throw new IOException("request body consumed more than once");
        }
        sink.writeUtf8(payload);
      }
    };
  }

  private static void assertSingleUsePassThrough(
      CmaasInterceptor.WireFormat format,
      String payload,
      MediaType mediaType,
      boolean duplex,
      boolean uninspected)
      throws Exception {
    try (Client typed =
        Client.create(
            new Options()
                .setEndpoint("http://localhost")
                .setApiKey("test-key")
                .setDisableTransparencyReport(true))) {
      AtomicInteger writes = new AtomicInteger();
      RequestBody body = singleUseBody(payload, mediaType, duplex, writes);
      OkHttpClient client =
          new OkHttpClient.Builder()
              .addInterceptor(interceptorFor(typed, format))
              .addInterceptor(
                  chain -> {
                    if (uninspected) {
                      assertEquals(0, writes.get(), "pass-through bodies must not be inspected");
                      assertSame(body, chain.request().body());
                    }
                    Buffer sent = new Buffer();
                    chain.request().body().writeTo(sent);
                    assertEquals(payload, sent.readUtf8());
                    assertEquals(1, writes.get());
                    assertEquals(mediaType, chain.request().body().contentType());
                    assertEquals("retained", chain.request().header("X-Pass-Through"));
                    return new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ResponseBody.create("ok", JSON))
                        .build();
                  })
              .build();
      Request request =
          new Request.Builder()
              .url("http://localhost/upload")
              .header("X-Pass-Through", "retained")
              .post(body)
              .build();
      try (Response response = client.newCall(request).execute()) {
        assertEquals(200, response.code());
      }
    }
  }

  @Test
  public void nonJsonBodiesPassThroughWithoutInspection() throws Exception {
    for (CmaasInterceptor.WireFormat format : CmaasInterceptor.WireFormat.values()) {
      for (String type :
          new String[] {
            "text/plain", "application/octet-stream", "multipart/form-data; boundary=test"
          }) {
        for (boolean duplex : new boolean[] {false, true}) {
          assertSingleUsePassThrough(format, "upload data", MediaType.get(type), duplex, true);
        }
      }
    }
  }

  @Test
  public void oneShotJsonPassThroughReplaysBufferedBytes() throws Exception {
    for (CmaasInterceptor.WireFormat format :
        new CmaasInterceptor.WireFormat[] {
          CmaasInterceptor.WireFormat.DASHSCOPE,
          CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION,
          CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES
        }) {
      for (String payload :
          new String[] {
            "{\"model\":\"test\",\"input\":{\"text\":\"hello\"}}",
            "not json",
            "{\"input\":{\"messages\":[]}}"
          }) {
        assertSingleUsePassThrough(format, payload, JSON, false, false);
      }
    }
    assertSingleUsePassThrough(CmaasInterceptor.WireFormat.AUTO, "not json", JSON, false, false);
  }

  @Test
  public void autoNonJsonInferenceRouteFailsClosedWithoutConsumingBody() throws Exception {
    try (Client typed =
        Client.create(
            new Options()
                .setEndpoint("http://localhost")
                .setApiKey("test-key")
                .setDisableTransparencyReport(true))) {
      AtomicInteger writes = new AtomicInteger();
      OkHttpClient client =
          new OkHttpClient.Builder()
              .addInterceptor(CmaasInterceptor.auto(typed))
              .addInterceptor(
                  chain -> {
                    throw new AssertionError("plaintext must not be forwarded");
                  })
              .build();
      Request request =
          new Request.Builder()
              .url("http://localhost/v1/chat/completions")
              .post(
                  singleUseBody(
                      "plaintext", MediaType.get("application/octet-stream"), true, writes))
              .build();
      try (Response response = client.newCall(request).execute()) {
        assertEquals(400, response.code());
      }
      assertEquals(0, writes.get());
    }
  }

  @Test
  public void duplexJsonFailsClosedWithoutConsumingBody() throws Exception {
    try (Client typed =
        Client.create(
            new Options()
                .setEndpoint("http://localhost")
                .setApiKey("test-key")
                .setDisableTransparencyReport(true))) {
      AtomicInteger writes = new AtomicInteger();
      OkHttpClient client =
          new OkHttpClient.Builder()
              .addInterceptor(CmaasInterceptor.auto(typed))
              .addInterceptor(
                  chain -> {
                    throw new AssertionError("plaintext must not be forwarded");
                  })
              .build();
      Request request =
          new Request.Builder()
              .url("http://localhost/v1/chat/completions")
              .post(singleUseBody("{}", JSON, true, writes))
              .build();
      assertThrows(ValidationException.class, () -> client.newCall(request).execute());
      assertEquals(0, writes.get());
    }
  }

  @Test
  public void mismatchedRequestUrlIsRewrittenToTheSessionEndpoint() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add(
          "messages",
          JsonParser.parseString("[{\"role\":\"user\",\"content\":\"secret-prompt\"}]"));
      // The caller's URL points at an unreachable host — the interceptor must rewrite it to the
      // session's CMaaS gateway URL instead of trusting the caller (fail-closed).
      Request req =
          gatewayRequest(
              "http://127.0.0.1:1/compatible-mode/v1/chat/completions", "test-model", input, null);

      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        assertTrue(resp.body().string().contains("echo:secret-prompt"));
      }
      // The gateway route (endpoint + model route) and the Options API key must be authoritative.
      assertEquals("/api/v1/services/aigc/text-generation/generation", server.lastRequestPath());
      assertEquals("Bearer test-api-key", server.lastAuthorization());
    } finally {
      server.stop();
    }
  }

  @Test
  public void nonStreamingRoundTripDecryptsResponse() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    // Default inference handler returns an encrypted non-streaming completion.
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add(
          "messages",
          JsonParser.parseString("[{\"role\":\"user\",\"content\":\"secret-prompt\"}]"));
      Request req = gatewayRequest(server.endpoint(), "test-model", input, null);

      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        // The interceptor must have decrypted the response content (no ciphertext).
        assertTrue(
            body.contains("echo:secret-prompt"),
            "response should contain decrypted content: " + body);
        // And must NOT leak ciphertext/base64 for the content field.
        JsonObject parsed = JsonParser.parseString(body).getAsJsonObject();
        String content =
            parsed
                .getAsJsonObject("output")
                .getAsJsonArray("choices")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("message")
                .get("content")
                .getAsString();
        assertEquals("echo:secret-prompt", content);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void streamingRoundTripDecryptsSseFrames() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk1 = server.sseChunk(sessionKey, "hello ", null);
          String chunk2 = server.sseChunk(sessionKey, "world", "stop");
          String body = chunk1 + chunk2 + "data: [DONE]\n\n";
          RecoveryTestServer.sendSse(exchange, body);
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      JsonObject params = new JsonObject();
      params.addProperty("stream", true);
      Request req = gatewayRequest(server.endpoint(), "test-model", input, params);

      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        // Both SSE frames must be decrypted on the fly by the interceptor.
        assertTrue(body.contains("hello "), "first chunk decrypted: " + body);
        assertTrue(body.contains("world"), "second chunk decrypted: " + body);
        assertTrue(body.contains("[DONE]"), "[DONE] preserved: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void gatewayErrorResponseBodyRemainsReadable() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          byte[] body =
              "{\"code\":\"InvalidApiKey\",\"message\":\"bad key\"}"
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(401, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request req = gatewayRequest(server.endpoint(), "test-model", input, null);
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(401, resp.code());
        // The interceptor must not consume the error body: the caller still has to read it.
        String body = resp.body().string();
        assertTrue(body.contains("bad key"), "gateway error body must remain readable: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void nonInferenceRequestPassesThrough() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server);
    try {
      // A request without input.messages should pass through unencrypted.
      JsonObject body = new JsonObject();
      body.addProperty("model", "test-model");
      JsonObject input = new JsonObject();
      input.addProperty("action", "ping");
      body.add("input", input);
      Request req =
          new Request.Builder()
              .url(server.endpoint())
              .post(
                  RequestBody.create(
                      body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), JSON))
              .build();
      try (Response resp = client.newCall(req).execute()) {
        // The server's handle() returns 400 for unknown action, but importantly
        // the interceptor did not throw and forwarded the original body unchanged.
        assertTrue(
            resp.code() == 400 || resp.code() == 200,
            "non-inference request forwarded: " + resp.code());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void nonStreamingAuthenticationFailureFailsClosed() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", "not-valid-base64");
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.add("message", message);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject response = new JsonObject();
          response.add("output", output);
          byte[] body = response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request request = gatewayRequest(server.endpoint(), "test-model", input, null);
      IOException error = assertThrows(IOException.class, () -> client.newCall(request).execute());
      assertTrue(error.getMessage().contains("failed to decrypt CMaaS response"));
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void streamingAuthenticationFailureFailsClosed() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject deltaMessage = new JsonObject();
          deltaMessage.addProperty("role", "assistant");
          deltaMessage.addProperty("content", "not-valid-base64");
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.add("delta", deltaMessage);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject frame = new JsonObject();
          frame.add("output", output);
          RecoveryTestServer.sendSse(exchange, "data: " + frame + "\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      JsonObject parameters = new JsonObject();
      parameters.addProperty("stream", true);
      Request request = gatewayRequest(server.endpoint(), "test-model", input, parameters);
      try (Response response = client.newCall(request).execute()) {
        IOException error = assertThrows(IOException.class, () -> response.body().string());
        assertTrue(error.getMessage().contains("failed to decrypt CMaaS SSE frame"));
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void encryptedHttpErrorMessageIsDecryptedBeforeReturning() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String encrypted = ContentCrypto.encryptContent("private-backend-error", sessionKey);
          JsonObject error = new JsonObject();
          error.addProperty("code", "InvalidParameter");
          error.addProperty("message", Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX + encrypted);
          byte[] body = error.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(400, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request request = gatewayRequest(server.endpoint(), "test-model", input, null);
      try (Response response = client.newCall(request).execute()) {
        assertEquals(400, response.code());
        String body = response.body().string();
        assertTrue(body.contains("private-backend-error"));
        assertFalse(body.contains(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX));
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void encryptedSseErrorMessageIsDecryptedBeforeReturning() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String encrypted = ContentCrypto.encryptContent("private-stream-error", sessionKey);
          JsonObject error = new JsonObject();
          error.addProperty("code", "InvalidParameter");
          error.addProperty("message", Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX + encrypted);
          RecoveryTestServer.sendSse(
              exchange, "event: error\n:HTTP_STATUS/400\ndata: " + error.toString() + "\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      JsonObject parameters = new JsonObject();
      parameters.addProperty("stream", true);
      Request request = gatewayRequest(server.endpoint(), "test-model", input, parameters);
      try (Response response = client.newCall(request).execute()) {
        String body = nativeErrorBody(response);
        assertTrue(body.contains("private-stream-error"));
        assertFalse(body.contains(Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX));
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiNonStreamingRoundTrip() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        // Response must be an OpenAI chat.completion, not the gateway envelope.
        assertEquals("chat.completion", parsed.get("object").getAsString());
        assertFalse(parsed.has("output"));
        assertEquals(
            "echo:secret-prompt",
            parsed
                .getAsJsonArray("choices")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("message")
                .get("content")
                .getAsString());
      }
      // The wire request must have been converted to the encrypted gateway envelope.
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      assertTrue(wire.has("input"));
      assertTrue(wire.getAsJsonObject("input").has("session_key_id"));
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiStreamingRoundTripEmitsOpenAiChunks() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String c1 = server.sseChunk(sessionKey, "hello ", null);
          String c2 = server.sseChunk(sessionKey, "world", "stop");
          // The native gateway frames carry id:/event: marker lines; the OpenAI view must not.
          RecoveryTestServer.sendSse(
              exchange,
              "id: 160\nevent: result\n"
                  + c1
                  + "id: 161\nevent: result\n"
                  + c2
                  + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        StringBuilder assembled = new StringBuilder();
        boolean sawDone = false;
        for (String line : body.split("\n")) {
          String trimmed = line.trim();
          if (!trimmed.startsWith("data:")) {
            continue;
          }
          String data = trimmed.substring("data:".length()).trim();
          if ("[DONE]".equals(data)) {
            sawDone = true;
            continue;
          }
          JsonObject chunk = JsonParser.parseString(data).getAsJsonObject();
          assertEquals("chat.completion.chunk", chunk.get("object").getAsString());
          if (chunk.getAsJsonArray("choices").size() == 0) {
            assertEquals(0, chunk.getAsJsonObject("usage").get("total_tokens").getAsInt());
            continue;
          }
          JsonObject delta =
              chunk.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("delta");
          if (delta != null && delta.has("content")) {
            assembled.append(delta.get("content").getAsString());
          }
        }
        assertEquals("hello world", assembled.toString());
        assertTrue(sawDone, "[DONE] must pass through: " + body);
        assertFalse(body.contains("event:"), "native event lines must not leak: " + body);
        assertFalse(body.contains("id: 16"), "native id lines must not leak: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiValidationErrorShortCircuitsBeforeNetwork() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":-10}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(400, resp.code());
        JsonObject error =
            JsonParser.parseString(resp.body().string()).getAsJsonObject().getAsJsonObject("error");
        assertEquals("invalid_request_error", error.get("type").getAsString());
        assertTrue(error.get("message").getAsString().contains("max_tokens"));
      }
      // The invalid request must never have left the process: not even a key negotiation.
      assertTrue(server.lastRequestBody() == null, "invalid request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiModePassesThroughNonOpenAiRequests() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      // DashScope-shaped envelope is not an OpenAI request: pass through untouched (the mock
      // server will fail to decrypt it, which still proves no interception happened).
      JsonObject input = new JsonObject();
      input.add(
          "messages",
          JsonParser.parseString("[{\"role\":\"user\",\"content\":\"not-encrypted\"}]"));
      Request req = gatewayRequest(server.endpoint(), "test-model", input, null);
      try (Response resp = client.newCall(req).execute()) {
        // Whatever the server does with plaintext is fine; the point is the body reached it
        // verbatim (the interceptor did not rewrite it).
        JsonObject wire =
            JsonParser.parseString(
                    new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals(
            "not-encrypted",
            wire.getAsJsonObject("input")
                .getAsJsonArray("messages")
                .get(0)
                .getAsJsonObject()
                .get("content")
                .getAsString());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicNonStreamingRoundTrip() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        // Response must be an Anthropic message, not the gateway envelope.
        assertEquals("message", parsed.get("type").getAsString());
        assertEquals("assistant", parsed.get("role").getAsString());
        assertTrue(parsed.get("id").getAsString().startsWith("msg_"));
        assertFalse(parsed.has("output"));
        JsonObject block = parsed.getAsJsonArray("content").get(0).getAsJsonObject();
        assertEquals("text", block.get("type").getAsString());
        assertEquals("echo:secret-prompt", block.get("text").getAsString());
        assertEquals("end_turn", parsed.get("stop_reason").getAsString());
        JsonObject usage = parsed.getAsJsonObject("usage");
        assertTrue(usage.has("input_tokens") && usage.has("output_tokens"));
      }
      // The wire request must have been converted to the encrypted gateway envelope.
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      assertTrue(wire.has("input"));
      assertTrue(wire.getAsJsonObject("input").has("session_key_id"));
      String wireStr = wire.toString();
      assertFalse(wireStr.contains("secret-prompt"), "plaintext must not reach the wire");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicThinkingKwargsReachTheWire() throws Exception {
    // Go's anthropic proxy synthesises both aliases of the thinking switch and forwards the
    // chat_template_kwargs bag verbatim (anthropic-proxy/main.go applyMessageParameters +
    // sdk/inference.go buildParameters). The outbound sanitizer must not eat the SDK-generated
    // "thinking" alias, or Anthropic thinking requests diverge from the Go delivery.
    assertAnthropicThinkingKwargs("{\"type\":\"enabled\",\"budget_tokens\":2048}", true, 2048);
    assertAnthropicThinkingKwargs("{\"type\":\"adaptive\"}", true, null);
    assertAnthropicThinkingKwargs("{\"type\":\"disabled\"}", false, null);
  }

  private void assertAnthropicThinkingKwargs(String thinking, boolean wantOn, Integer wantBudget)
      throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":4096,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"thinking\":"
                  + thinking
                  + "}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code(), thinking);
      }
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      JsonObject parameters = wire.getAsJsonObject("parameters");
      JsonObject kwargs = parameters.getAsJsonObject("chat_template_kwargs");
      assertTrue(kwargs.has("thinking"), "thinking alias must reach the wire: " + parameters);
      assertTrue(
          kwargs.has("enable_thinking"), "enable_thinking must reach the wire: " + parameters);
      assertEquals(wantOn, kwargs.get("thinking").getAsBoolean(), thinking);
      assertEquals(wantOn, kwargs.get("enable_thinking").getAsBoolean(), thinking);
      assertEquals(2, kwargs.size(), thinking);
      if (wantBudget == null) {
        assertFalse(parameters.has("thinking_token_budget"), thinking);
      } else {
        assertEquals(
            wantBudget.intValue(), parameters.get("thinking_token_budget").getAsInt(), thinking);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicStreamingRoundTripEmitsAnthropicEvents() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String c1 = server.sseChunk(sessionKey, "hello ", null);
          String c2 = server.sseChunk(sessionKey, "world", "stop");
          RecoveryTestServer.sendSse(exchange, c1 + c2 + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        List<String> events = new ArrayList<>();
        StringBuilder assembled = new StringBuilder();
        for (String frame : body.split("\n\n")) {
          String data = null;
          String name = "";
          for (String line : frame.split("\n")) {
            if (line.startsWith("event:")) {
              name = line.substring("event:".length()).trim();
            } else if (line.startsWith("data:")) {
              data = line.substring("data:".length()).trim();
            }
          }
          if (data == null) {
            continue;
          }
          events.add(name);
          JsonObject payload = JsonParser.parseString(data).getAsJsonObject();
          assertEquals(name, payload.get("type").getAsString());
          if ("content_block_delta".equals(name)) {
            JsonObject delta = payload.getAsJsonObject("delta");
            if ("text_delta".equals(delta.get("type").getAsString())) {
              assembled.append(delta.get("text").getAsString());
            }
          }
          if ("message_delta".equals(name)) {
            assertEquals(
                "end_turn", payload.getAsJsonObject("delta").get("stop_reason").getAsString());
          }
        }
        assertEquals("hello world", assembled.toString());
        // Canonical Anthropic event sequence, and no OpenAI-style [DONE] sentinel.
        assertEquals(
            java.util.Arrays.asList(
                "message_start",
                "content_block_start",
                "content_block_delta",
                "content_block_delta",
                "content_block_stop",
                "message_delta",
                "message_stop"),
            events);
        assertFalse(body.contains("[DONE]"), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  // ------------------------------------------------------------------
  // P1: incomplete SSE stream on EOF. A stream that ends (EOF) without a terminal frame (every
  // choice carries a non-empty finish_reason) or an explicit [DONE] is truncated and must fail —
  // mirroring the Go SDK's io.ErrUnexpectedEOF ("HTTP stream ended before completion") — instead of
  // synthesizing a clean completion. A complete stream (terminal frame OR [DONE]) must still
  // succeed, and [DONE] must not be required when a terminal frame already arrived.
  // ------------------------------------------------------------------

  @Test
  public void anthropicIncompleteStreamEofAfterContentFails() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          // Partial content, no finish_reason, no [DONE]: the gateway stream is truncated.
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hello ", null));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        // Content was already emitted, so the failure rides the stream as a terminal error event
        // and
        // must not synthesize a clean message_stop / end_turn.
        assertTrue(body.contains("hello "), "content before EOF must survive: " + body);
        assertFalse(body.contains("message_stop"), "no clean completion after truncation: " + body);
        assertFalse(
            body.contains("\"stop_reason\":\"end_turn\""), "no end_turn after truncation: " + body);
        JsonObject errorEvent = anthropicErrorEvent(body);
        assertTrue(errorEvent != null, "terminal error event expected: " + body);
        assertEquals("api_error", errorEvent.getAsJsonObject("error").get("type").getAsString());
        assertTrue(
            errorEvent
                .getAsJsonObject("error")
                .get("message")
                .getAsString()
                .contains("ended before completion"),
            body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicEmptyStreamEofFails() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          // No frames at all, then EOF: nothing was emitted, so the read must fail outright.
          RecoveryTestServer.sendSse(exchange, "");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        IOException e = assertThrows(IOException.class, () -> resp.body().string());
        String message = String.valueOf(e.getMessage());
        assertTrue(message.contains("ended before completion"), message);
        assertFalse(message.contains("message_stop"), message);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicTerminalFrameThenEofSucceedsWithoutDone() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          // A terminal frame (finish_reason set) but NO [DONE]: still a complete stream.
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hello", "stop"));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("message_stop"), "complete stream must end cleanly: " + body);
        assertTrue(body.contains("\"stop_reason\":\"end_turn\""), body);
        assertTrue(
            anthropicErrorEvent(body) == null, "no error event on a complete stream: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicDoneThenEofSucceeds() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("message_stop"), body);
        assertTrue(anthropicErrorEvent(body) == null, body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiIncompleteStreamEofAfterContentEmitsErrorEvent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hello ", null));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("hello "), "content before EOF must survive: " + body);
        JsonObject error = openAiErrorFromBody(body);
        assertTrue(error != null, "stream-interrupted error event expected: " + body);
        assertEquals("api_error", error.get("type").getAsString());
        assertEquals("internal_error", error.get("code").getAsString());
        assertTrue(error.get("message").getAsString().contains("ended before completion"), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void sseFirstFrameReadFailureClosesResponseInsteadOfLeaking() throws Exception {
    // The gateway answers 200 text/event-stream but the connection dies before the first frame
    // completes (the declared content length is never delivered). The interceptor owns the
    // response while peeking the first frame, so the read failure must close it — otherwise the
    // broken OkHttp connection stays parked in the pool as a leak.
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 64);
          exchange.getResponseBody().write("da".getBytes(java.nio.charset.StandardCharsets.UTF_8));
          exchange.getResponseBody().flush();
          exchange.close();
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      assertThrows(IOException.class, () -> client.newCall(req).execute());
      assertEquals(
          0,
          client.connectionPool().connectionCount(),
          "the failed response must be closed, not leaked into the pool");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiTruncatedFrameThenEofEmitsSeparateErrorEventAndDone() throws Exception {
    // The gateway stream is cut mid-frame: the data line arrives but its blank-line terminator
    // never does. The synthesized error event must start on a fresh event boundary — not merge
    // with the half-delivered frame into a single two-data-line event a strict SSE parser cannot
    // split — and, per the Go openai-proxy, an in-band error event is always followed by [DONE].
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello ", null);
          RecoveryTestServer.sendSse(exchange, chunk.substring(0, chunk.indexOf('\n') + 1));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        String[] events = body.split("\n\n");
        assertTrue(events.length >= 3, "content + error + [DONE] events expected: " + body);
        // The half-delivered content frame is closed off as its own single-data-line event.
        assertEquals(1, events[0].split("\n").length, "content frame must not merge: " + body);
        assertTrue(events[0].contains("hello "), body);
        JsonObject error = openAiErrorFromBody(body);
        assertTrue(error != null, "stream-interrupted error event expected: " + body);
        assertTrue(
            body.endsWith("data: [DONE]\n\n"),
            "Go parity: an error event is followed by [DONE]: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiMidStreamErrorFrameIsFollowedByDone() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              server.sseChunk(sessionKey, "hello ", null)
                  + sseErrorFrame(400, "InvalidParameter", "mid-stream boom"));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("hello "), "content before the error must survive: " + body);
        JsonObject error = openAiErrorFromBody(body);
        assertTrue(error != null, "error event expected: " + body);
        int errorAt = body.indexOf("mid-stream boom");
        int doneAt = body.indexOf("data: [DONE]");
        assertTrue(
            errorAt >= 0 && doneAt > errorAt,
            "Go parity: the error event is followed by [DONE]: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  // ------------------------------------------------------------------
  // Business termination must stop reading upstream (Go readStreamResponse parity: it returns
  // the moment [DONE], an error, or a terminal frame is confirmed, and closes the body). A
  // gateway that holds the connection open after the terminal frame must not stall the call,
  // and no post-termination bytes may be delivered.
  // ------------------------------------------------------------------

  /** Keeps the exchange open (chunked) after {@code frames}, outliving the client read timeout. */
  private static void sendSseThenHoldOpen(
      com.sun.net.httpserver.HttpExchange exchange, String frames) throws IOException {
    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
    exchange.sendResponseHeaders(200, 0);
    try {
      java.io.OutputStream out = exchange.getResponseBody();
      out.write(frames.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      out.flush();
      Thread.sleep(3000);
      out.close();
    } catch (IOException | InterruptedException ignored) {
      // The client stops reading at the terminal frame and closes; broken pipe is expected.
    }
  }

  private static int countDone(String body) {
    return body.split("data: \\[DONE\\]", -1).length - 1;
  }

  private static String terminalFrameWithUsage(byte[] sessionKey, JsonObject usage) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    message.addProperty("content", ContentCrypto.encryptContent("hello", sessionKey));
    JsonObject delta = new JsonObject();
    delta.add("delta", message);
    delta.addProperty("index", 0);
    delta.addProperty("finish_reason", "stop");
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    JsonArray choices = new JsonArray();
    choices.add(delta);
    output.add("choices", choices);
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "sse-usage-1");
    frame.add("output", output);
    frame.add("usage", usage);
    return "data: " + com.alibaba.dashscope.applications.cmaas.utils.Json.toJson(frame) + "\n\n";
  }

  private static OkHttpClient withReadTimeout(OkHttpClient client) {
    return client.newBuilder().readTimeout(750, java.util.concurrent.TimeUnit.MILLISECONDS).build();
  }

  @Test
  public void openAiTerminalFrameThenSilentOpenConnectionCompletesWithSingleDone()
      throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          sendSseThenHoldOpen(exchange, server.sseChunk(sessionKey, "hello", "stop"));
          return true;
        });
    OkHttpClient client =
        withReadTimeout(
            clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION));
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        // Must complete on the terminal frame even though the connection stays open and silent:
        // a read timeout here means the SDK kept reading upstream after business completion.
        String body = resp.body().string();
        assertTrue(body.contains("hello"), body);
        assertEquals(1, countDone(body), "exactly one [DONE] expected: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiDoneThenSilentOpenConnectionStopsReading() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          sendSseThenHoldOpen(
              exchange, server.sseChunk(sessionKey, "hello ", null) + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        withReadTimeout(
            clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION));
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("hello "), body);
        assertEquals(1, countDone(body), "exactly one [DONE] expected: " + body);
        assertTrue(
            body.trim().endsWith("data: [DONE]"),
            "[DONE] must be a complete, final SSE event: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiTerminalFrameThenUpstreamDoneEmitsDoneOnce() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("hello"), body);
        assertEquals(
            1,
            countDone(body),
            "the synthesized [DONE] must not duplicate the upstream one: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiErrorThenExtraFramesAreNotDeliveredAndReadingStops() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          sendSseThenHoldOpen(
              exchange,
              sseErrorFrame(400, "InvalidParameter", "boom")
                  + server.sseChunk(sessionKey, "after-error", null));
          return true;
        });
    OkHttpClient client =
        withReadTimeout(
            clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION));
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("boom"), "error event expected: " + body);
        assertEquals(1, countDone(body), "exactly one [DONE] expected: " + body);
        assertFalse(
            body.contains("after-error"),
            "content after the error termination must not be delivered: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicTerminalFrameThenSilentOpenConnectionEmitsMessageStop() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          sendSseThenHoldOpen(exchange, server.sseChunk(sessionKey, "hello", "stop"));
          return true;
        });
    OkHttpClient client =
        withReadTimeout(
            clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES));
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        // Must complete on the terminal frame with the normal closing sequence even though the
        // connection stays open: previously the SDK kept reading, hit the read timeout, and
        // message_stop was never emitted.
        String body = resp.body().string();
        assertTrue(body.contains("hello"), body);
        assertTrue(body.contains("message_stop"), "message_stop expected: " + body);
        assertTrue(anthropicErrorEvent(body) == null, "no error event expected: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicInvalidToolDeltaStopsReadingBeforeGatewayEof() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject function = new JsonObject();
          function.addProperty("name", ContentCrypto.encryptContent("get_time", sessionKey));
          sendSseThenHoldOpen(
              exchange,
              "data: {\"output\":{\"choices\":[{\"delta\":{\"tool_calls\":[{\"function\":"
                  + function
                  + "}]}}]}}\n\n");
          return true;
        });
    OkHttpClient client =
        withReadTimeout(
            clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES));
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("tool call index must be a non-negative integer"), body);
        assertTrue(anthropicErrorEvent(body) != null, body);
        assertFalse(body.contains("content_block_start"), body);
        assertFalse(body.contains("message_stop"), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  // ------------------------------------------------------------------
  // Streaming requests must default stream_options.include_usage (Go performInferenceStream and
  // CmaasJsonClient.forceStreamingParameters parity); explicit settings keep their semantics.
  // ------------------------------------------------------------------

  @Test
  public void interceptorStreamingRequestsDefaultIncludeUsage() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    JsonObject[] wireParams = new JsonObject[1];
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject wire =
              JsonParser.parseString(
                      new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
                  .getAsJsonObject();
          wireParams[0] = wire.getAsJsonObject("parameters");
          if (wireParams[0] != null
              && wireParams[0].has("stream")
              && wireParams[0].get("stream").getAsBoolean()) {
            RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hi", "stop"));
            return true;
          }
          // Non-streaming: answer with a minimal encrypted completion (a custom inference
          // handler fully owns the exchange; returning false would leave it unanswered).
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", ContentCrypto.encryptContent("echo:hi", sessionKey));
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.add("message", message);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          output.add("choices", choices);
          JsonObject completion = new JsonObject();
          completion.addProperty("request_id", "ns-1");
          completion.add("output", output);
          completion.add("usage", new JsonObject());
          byte[] respBytes =
              com.alibaba.dashscope.applications.cmaas.utils.Json.toJsonBytes(completion);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, respBytes.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(respBytes);
          }
          return true;
        });
    OkHttpClient openAiClient =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    OkHttpClient anthropicClient =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    OkHttpClient autoClient = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      String openAiStreamBody =
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}";
      String anthropicStreamBody =
          "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
              + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";

      // OpenAI explicit mode, streaming, no explicit stream_options -> default injected.
      try (Response resp =
          openAiClient.newCall(openAiRequest(server.endpoint(), openAiStreamBody)).execute()) {
        resp.body().string();
      }
      assertTrue(
          wireParams[0].getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "OpenAI streaming must default include_usage: " + wireParams[0]);

      // Anthropic explicit mode, streaming -> default injected.
      try (Response resp =
          anthropicClient
              .newCall(openAiRequest(server.endpoint(), anthropicStreamBody))
              .execute()) {
        resp.body().string();
      }
      assertTrue(
          wireParams[0].getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "Anthropic streaming must default include_usage: " + wireParams[0]);

      // AUTO mode resolved to the Anthropic route -> default injected.
      try (Response resp =
          autoClient
              .newCall(openAiRequest(baseUrl(server) + "/v1/messages", anthropicStreamBody))
              .execute()) {
        resp.body().string();
      }
      assertTrue(
          wireParams[0].getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "AUTO Anthropic streaming must default include_usage: " + wireParams[0]);

      // Explicit include_usage:false is preserved verbatim (Go: only a nil StreamOptions is
      // defaulted; the explicit switch keeps its semantics).
      try (Response resp =
          openAiClient
              .newCall(
                  openAiRequest(
                      server.endpoint(),
                      openAiStreamBody.substring(0, openAiStreamBody.length() - 1)
                          + ",\"stream_options\":{\"include_usage\":false}}"))
              .execute()) {
        resp.body().string();
      }
      assertFalse(
          wireParams[0].getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "explicit include_usage:false must be preserved: " + wireParams[0]);

      // Non-streaming requests never gain stream_options.
      try (Response resp =
          openAiClient
              .newCall(
                  openAiRequest(
                      server.endpoint(),
                      "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"))
              .execute()) {
        resp.body().string();
      }
      assertFalse(
          wireParams[0].has("stream_options"),
          "non-streaming requests must not gain stream_options: " + wireParams[0]);
    } finally {
      openAiClient.connectionPool().evictAll();
      anthropicClient.connectionPool().evictAll();
      autoClient.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicUsageGatedBackendReportsTokensThroughInterceptor() throws Exception {
    // A backend that only returns usage statistics when include_usage was requested (the repro
    // behind the missing-default bug): with the interceptor's default the Anthropic stream must
    // end with the real token counts in message_delta usage.
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject wire =
              JsonParser.parseString(
                      new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
                  .getAsJsonObject();
          JsonObject params = wire.getAsJsonObject("parameters");
          JsonObject streamOptions =
              params == null ? null : params.getAsJsonObject("stream_options");
          JsonObject usage = new JsonObject();
          if (streamOptions != null
              && streamOptions.has("include_usage")
              && streamOptions.get("include_usage").getAsBoolean()) {
            usage.addProperty("input_tokens", 600);
            usage.addProperty("output_tokens", 10);
          }
          RecoveryTestServer.sendSse(exchange, terminalFrameWithUsage(sessionKey, usage));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        JsonObject deltaUsage = null;
        for (String frame : body.split("\n\n")) {
          if (!frame.contains("message_delta")) {
            continue;
          }
          for (String line : frame.split("\n")) {
            if (line.startsWith("data:")) {
              deltaUsage =
                  JsonParser.parseString(line.substring("data:".length()).trim())
                      .getAsJsonObject()
                      .getAsJsonObject("usage");
            }
          }
        }
        assertTrue(deltaUsage != null, "message_delta with usage expected: " + body);
        assertEquals(600, deltaUsage.get("input_tokens").getAsInt(), body);
        assertEquals(10, deltaUsage.get("output_tokens").getAsInt(), body);
        assertTrue(body.contains("message_stop"), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiEmptyStreamEofEmitsErrorEvent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, "");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        JsonObject error = openAiErrorFromBody(body);
        assertTrue(error != null, "empty stream must surface an error event: " + body);
        assertEquals("api_error", error.get("type").getAsString());
        assertTrue(error.get("message").getAsString().contains("ended before completion"), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiTerminalFrameThenEofSucceedsWithoutDone() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hello", "stop"));
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(openAiErrorFromBody(body) == null, "no error on a complete stream: " + body);
        assertTrue(body.contains("\"finish_reason\":\"stop\""), "terminal chunk expected: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiDoneThenEofSucceeds() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(openAiErrorFromBody(body) == null, body);
        assertTrue(body.contains("[DONE]"), body);
        assertTrue(body.contains("\"finish_reason\":\"stop\""), body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /** The first Anthropic {@code event:error} frame's data object, or null when none is present. */
  private static JsonObject anthropicErrorEvent(String body) {
    for (String frame : body.split("\n\n")) {
      String name = "";
      String data = null;
      for (String line : frame.split("\n")) {
        if (line.startsWith("event:")) {
          name = line.substring("event:".length()).trim();
        } else if (line.startsWith("data:")) {
          data = line.substring("data:".length()).trim();
        }
      }
      if ("error".equals(name) && data != null) {
        return JsonParser.parseString(data).getAsJsonObject();
      }
    }
    return null;
  }

  /** The first OpenAI {@code data:} frame carrying an {@code error} member, or null when none. */
  private static JsonObject openAiErrorFromBody(String body) {
    for (String line : body.split("\n")) {
      String trimmed = line.trim();
      if (!trimmed.startsWith("data:")) {
        continue;
      }
      String data = trimmed.substring("data:".length()).trim();
      if (data.isEmpty() || "[DONE]".equals(data)) {
        continue;
      }
      JsonObject parsed = JsonParser.parseString(data).getAsJsonObject();
      if (parsed.has("error")) {
        return parsed.getAsJsonObject("error");
      }
    }
    return null;
  }

  @Test
  public void anthropicValidationErrorShortCircuitsBeforeNetwork() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      // Anthropic-shaped but invalid: max_tokens is required by the Messages API.
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(400, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("error", parsed.get("type").getAsString());
        JsonObject error = parsed.getAsJsonObject("error");
        assertEquals("InvalidParameter", error.get("type").getAsString());
        assertTrue(error.get("message").getAsString().contains("max_tokens"));
      }
      // The invalid request must never have left the process: not even a key negotiation.
      assertTrue(server.lastRequestBody() == null, "invalid request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicToolReferenceRoundTripInBothModes() throws Exception {
    for (boolean stream : new boolean[] {false, true}) {
      RecoveryTestServer server = new RecoveryTestServer();
      if (stream) {
        server.setInferenceHandler(
            (exchange, input, sessionKey, sessionKeyId) -> {
              JsonObject tool =
                  input.getAsJsonObject().getAsJsonArray("messages").get(2).getAsJsonObject();
              String content =
                  ContentCrypto.decryptContent(tool.get("content").getAsString(), sessionKey);
              assertEquals(
                  JsonParser.parseString(
                      "{\"name\":\"lookup\",\"description\":\"private"
                          + " definition\",\"parameters\":{\"type\":\"object\",\"properties\":{}}}"),
                  JsonParser.parseString(content));
              assertEquals("find-1", tool.get("tool_call_id").getAsString());
              RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "done", "stop"));
              return true;
            });
      }
      OkHttpClient client =
          clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
      try {
        String body =
            "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":"
                + stream
                + ",\"tools\":[{\"name\":\"lookup\",\"description\":\"private"
                + " definition\"}],\"diagnostics\":{},\"messages\":["
                + "{\"role\":\"user\",\"content\":\"secret-prompt\"},"
                + "{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"find-1\",\"name\":\"find_tools\",\"input\":{}}]},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"find-1\",\"content\":[{\"type\":\"tool_reference\",\"tool_name\":\"lookup\"}]}]}]}";
        try (Response response = client.newCall(openAiRequest(server.endpoint(), body)).execute()) {
          assertEquals(200, response.code());
          String responseBody = response.body().string();
          if (stream) {
            assertTrue(responseBody.contains("done"));
            assertTrue(responseBody.contains("event: message_stop"));
            assertFalse(responseBody.contains("event: error"));
          } else {
            JsonObject message = JsonParser.parseString(responseBody).getAsJsonObject();
            assertEquals("message", message.get("type").getAsString());
            assertEquals(
                "echo:secret-prompt",
                message
                    .getAsJsonArray("content")
                    .get(0)
                    .getAsJsonObject()
                    .get("text")
                    .getAsString());
          }
        }
        String wire = server.lastRequestBodyString();
        assertFalse(wire.contains("secret-prompt"));
        assertFalse(wire.contains("private definition"));
        assertFalse(wire.contains("diagnostics"));
      } finally {
        client.connectionPool().evictAll();
        server.stop();
      }
    }
  }

  @Test
  public void anthropicToolReferenceValidationFailsBeforeNetworkInBothModes() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      for (boolean stream : new boolean[] {false, true}) {
        String body =
            "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":"
                + stream
                + ",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"find-1\",\"content\":[{\"type\":\"tool_reference\",\"tool_name\":\"unknown\"}]}]}]}";
        try (Response response = client.newCall(openAiRequest(server.endpoint(), body)).execute()) {
          assertEquals(400, response.code());
          assertTrue(response.body().contentType().toString().startsWith("application/json"));
          String responseBody = response.body().string();
          JsonObject error =
              JsonParser.parseString(responseBody).getAsJsonObject().getAsJsonObject("error");
          assertEquals("InvalidParameter", error.get("type").getAsString());
          assertEquals(
              "messages[0].content[0].content[0].tool_name \"unknown\" has no matching definition"
                  + " in tools",
              error.get("message").getAsString());
          assertFalse(responseBody.contains("event:"));
        }
      }
      assertTrue(server.lastRequestBody() == null, "invalid reference must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicGatewayErrorMappedToAnthropicEnvelope() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          byte[] body =
              "{\"code\":\"Throttling\",\"message\":\"too many requests\",\"request_id\":\"req-7\"}"
                  .getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(429, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(429, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("error", parsed.get("type").getAsString());
        JsonObject error = parsed.getAsJsonObject("error");
        assertEquals("Throttling", error.get("type").getAsString());
        assertEquals("too many requests", error.get("message").getAsString());
        assertEquals("req-7", parsed.get("request_id").getAsString());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicSseErrorBeforeContentFailsInsteadOfEmptySuccess() throws Exception {
    // The HTTP-mode gateway signals stream errors with event:error / :HTTP_STATUS markers and a
    // top-level code/message envelope. Before any content, the Anthropic view must fail the read
    // instead of synthesizing an empty success (message_start/message_delta/message_stop, zero
    // usage, stop_reason end_turn).
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              "event:error\n:HTTP_STATUS/400\n"
                  + "data: {\"request_id\":\"req-err-1\",\"code\":\"InvalidParameter\","
                  + "\"message\":\"reasoning_effort and thinking_budget cannot be set"
                  + " simultaneously\"}\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        IOException e = assertThrows(IOException.class, () -> resp.body().string());
        String message = String.valueOf(e.getMessage());
        assertTrue(
            message.contains("reasoning_effort and thinking_budget"),
            "gateway message must surface: " + message);
        assertFalse(message.contains("message_stop"), message);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicSseErrorMidStreamEmitsTerminalErrorEvent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String content = server.sseChunk(sessionKey, "hello ", null);
          RecoveryTestServer.sendSse(
              exchange,
              content
                  + "event:error\n:HTTP_STATUS/400\n"
                  + "data: {\"request_id\":\"req-err-2\",\"code\":\"InvalidParameter\","
                  + "\"message\":\"stream broke\"}\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("hello "), "content before the error must survive: " + body);
        assertFalse(body.contains("message_stop"), "no clean completion after error: " + body);
        assertFalse(
            body.contains("\"stop_reason\":\"end_turn\""), "no end_turn after error: " + body);
        JsonObject errorEvent = null;
        for (String frame : body.split("\n\n")) {
          String name = "";
          String data = null;
          for (String line : frame.split("\n")) {
            if (line.startsWith("event:")) {
              name = line.substring("event:".length()).trim();
            } else if (line.startsWith("data:")) {
              data = line.substring("data:".length()).trim();
            }
          }
          if ("error".equals(name) && data != null) {
            errorEvent = JsonParser.parseString(data).getAsJsonObject();
          }
        }
        assertTrue(errorEvent != null, "terminal error event expected: " + body);
        assertEquals("error", errorEvent.get("type").getAsString());
        assertEquals("req-err-2", errorEvent.get("request_id").getAsString());
        JsonObject detail = errorEvent.getAsJsonObject("error");
        assertEquals("InvalidParameter", detail.get("type").getAsString());
        assertEquals("stream broke", detail.get("message").getAsString());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicTopLevelErrorFrameWithoutMarkersFails() throws Exception {
    // Even without event:/HTTP_STATUS markers, a top-level code/message frame is a gateway error
    // and must not be dropped as an "empty choices" frame.
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              "data: {\"request_id\":\"req-err-3\",\"code\":\"Throttling\","
                  + "\"message\":\"too many requests\"}\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        IOException e = assertThrows(IOException.class, () -> resp.body().string());
        assertTrue(
            String.valueOf(e.getMessage()).contains("too many requests"),
            String.valueOf(e.getMessage()));
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiSseErrorBecomesOpenAiErrorEvent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              "event:error\n:HTTP_STATUS/400\n"
                  + "data: {\"request_id\":\"req-err-4\",\"code\":\"InvalidParameter\","
                  + "\"message\":\"bad combo\"}\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],"
                  + "\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertFalse(
            body.contains("chat.completion.chunk"),
            "error must not become an empty chunk: " + body);
        assertFalse(body.contains("event:"), "native marker lines must not leak: " + body);
        assertFalse(body.contains(":HTTP_STATUS"), "native marker lines must not leak: " + body);
        JsonObject error = null;
        for (String line : body.split("\n")) {
          String trimmed = line.trim();
          if (!trimmed.startsWith("data:")) {
            continue;
          }
          String data = trimmed.substring("data:".length()).trim();
          if (data.isEmpty() || "[DONE]".equals(data)) {
            continue;
          }
          JsonObject parsed = JsonParser.parseString(data).getAsJsonObject();
          if (parsed.has("error")) {
            error = parsed.getAsJsonObject("error");
          }
        }
        assertTrue(error != null, "OpenAI error envelope expected: " + body);
        assertEquals("bad combo", error.get("message").getAsString());
        assertEquals("invalid_request_error", error.get("type").getAsString());
        assertEquals("InvalidParameter", error.get("code").getAsString());
        assertTrue(
            body.contains("data: [DONE]"),
            "Go parity: the error event is followed by [DONE]: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiTopLevelErrorFrameWithoutMarkersBecomesErrorEvent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              "data: {\"request_id\":\"req-err-5\",\"code\":\"Throttling\","
                  + "\"message\":\"too many requests\"}\n\n");
          return true;
        });
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],"
                  + "\"stream\":true}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertFalse(
            body.contains("chat.completion.chunk"),
            "error must not become an empty chunk: " + body);
        String firstEvent = body.trim().split("\n\n")[0];
        JsonObject parsed =
            JsonParser.parseString(firstEvent.substring("data:".length()).trim()).getAsJsonObject();
        JsonObject error = parsed.getAsJsonObject("error");
        assertEquals("too many requests", error.get("message").getAsString());
        assertEquals("Throttling", error.get("code").getAsString());
        assertEquals("api_error", error.get("type").getAsString());
        assertTrue(
            body.contains("data: [DONE]"),
            "Go parity: the error event is followed by [DONE]: " + body);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void detectWireFormatResolvesProtocolFromPathSuffix() {
    assertEquals(
        CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES,
        CmaasInterceptor.detectWireFormat("/v1/messages"));
    assertEquals(
        CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES,
        CmaasInterceptor.detectWireFormat("/v1/messages/"));
    assertEquals(
        CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES,
        CmaasInterceptor.detectWireFormat("/api/v2/apps/claude-code-proxy/v1/messages"));
    assertEquals(
        CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION,
        CmaasInterceptor.detectWireFormat("/v1/chat/completions"));
    assertEquals(
        CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION,
        CmaasInterceptor.detectWireFormat("/compatible-mode/v1/chat/completions"));
    // The suffix must be a whole path segment, so a lookalike segment is not Anthropic.
    assertThrows(
        ValidationException.class, () -> CmaasInterceptor.detectWireFormat("/v1/foo_messages"));
    // The version segment is required: an unversioned /messages also matches the DashScope
    // Assistants routes, and a future /v2/messages need not speak this wire format. Both fail
    // closed instead of being translated as Anthropic v1.
    assertThrows(ValidationException.class, () -> CmaasInterceptor.detectWireFormat("/messages"));
    assertThrows(
        ValidationException.class,
        () -> CmaasInterceptor.detectWireFormat("/api/v1/threads/thread-123/messages"));
    assertThrows(
        ValidationException.class, () -> CmaasInterceptor.detectWireFormat("/v2/messages"));
    // Native DashScope inference routes end in /generation (text and multimodal).
    assertEquals(
        CmaasInterceptor.WireFormat.DASHSCOPE,
        CmaasInterceptor.detectWireFormat("/api/v1/services/aigc/text-generation/generation"));
    assertEquals(
        CmaasInterceptor.WireFormat.DASHSCOPE,
        CmaasInterceptor.detectWireFormat(
            "/api/v1/services/aigc/multimodal-generation/generation"));
    assertEquals(
        CmaasInterceptor.WireFormat.DASHSCOPE, CmaasInterceptor.detectWireFormat("/generation/"));
    // Unrecognized paths (including the not-yet-supported Responses API) fail closed instead of
    // being forwarded over an unknown protocol.
    assertThrows(
        ValidationException.class, () -> CmaasInterceptor.detectWireFormat("/v1/responses"));
    assertThrows(
        ValidationException.class, () -> CmaasInterceptor.detectWireFormat("/api/v1/services"));
    assertThrows(ValidationException.class, () -> CmaasInterceptor.detectWireFormat(""));
    assertThrows(ValidationException.class, () -> CmaasInterceptor.detectWireFormat(null));
  }

  @Test
  public void autoInterceptorRoutesAnthropicAndOpenAiByPath() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    // One interceptor and one OkHttpClient serving both protocols, selected per request by path.
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/messages",
                      "{\"model\":\"test-model\",\"max_tokens\":16,"
                          + "\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}"))
              .execute()) {
        assertEquals(200, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("message", parsed.get("type").getAsString());
        assertFalse(parsed.has("output"));
        assertEquals(
            "echo:secret-prompt",
            parsed.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString());
      }
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/chat/completions",
                      "{\"model\":\"test-model\","
                          + "\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}"))
              .execute()) {
        assertEquals(200, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("chat.completion", parsed.get("object").getAsString());
        assertFalse(parsed.has("output"));
        assertEquals(
            "echo:secret-prompt",
            parsed
                .getAsJsonArray("choices")
                .get(0)
                .getAsJsonObject()
                .getAsJsonObject("message")
                .get("content")
                .getAsString());
      }
      // The protocol path is used for detection only: the wire request still goes to the CMaaS
      // gateway route, encrypted.
      assertEquals("/api/v1/services/aigc/text-generation/generation", server.lastRequestPath());
      assertFalse(
          new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8)
              .contains("secret-prompt"),
          "plaintext must not reach the wire");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorStreamsAnthropicEventsForMessagesPath() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String c1 = server.sseChunk(sessionKey, "hello ", null);
          String c2 = server.sseChunk(sessionKey, "world", "stop");
          RecoveryTestServer.sendSse(exchange, c1 + c2 + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      Request req =
          openAiRequest(
              baseUrl(server) + "/v1/messages",
              "{\"model\":\"test-model\",\"max_tokens\":16,\"stream\":true,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        StringBuilder assembled = new StringBuilder();
        List<String> events = new ArrayList<>();
        for (String frame : body.split("\n\n")) {
          String data = null;
          String name = "";
          for (String line : frame.split("\n")) {
            if (line.startsWith("event:")) {
              name = line.substring("event:".length()).trim();
            } else if (line.startsWith("data:")) {
              data = line.substring("data:".length()).trim();
            }
          }
          if (data == null) {
            continue;
          }
          events.add(name);
          JsonObject payload = JsonParser.parseString(data).getAsJsonObject();
          if ("content_block_delta".equals(name)) {
            JsonObject delta = payload.getAsJsonObject("delta");
            if ("text_delta".equals(delta.get("type").getAsString())) {
              assembled.append(delta.get("text").getAsString());
            }
          }
        }
        assertEquals("hello world", assembled.toString());
        assertEquals(
            java.util.Arrays.asList(
                "message_start",
                "content_block_start",
                "content_block_delta",
                "content_block_delta",
                "content_block_stop",
                "message_delta",
                "message_stop"),
            events);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorStillEncryptsNativeDashScopeEnvelope() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      JsonObject input = new JsonObject();
      input.add(
          "messages",
          JsonParser.parseString("[{\"role\":\"user\",\"content\":\"secret-prompt\"}]"));
      // A path ending in /generation selects the native DashScope envelope branch.
      Request req =
          gatewayRequest(
              server.endpoint() + "/aigc/text-generation/generation", "test-model", input, null);
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        assertTrue(resp.body().string().contains("echo:secret-prompt"));
      }
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      assertTrue(wire.getAsJsonObject("input").has("session_key_id"));
      assertFalse(wire.toString().contains("secret-prompt"), "plaintext must not reach the wire");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorRejectsUnknownProtocolPath() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // A JSON-body request whose path carries no supported suffix must fail closed, not leak.
      Request req =
          openAiRequest(
              baseUrl(server) + "/v1/embeddings",
              "{\"model\":\"test-model\",\"input\":\"secret-prompt\"}");
      ValidationException e =
          assertThrows(ValidationException.class, () -> client.newCall(req).execute());
      assertTrue(e.getMessage().contains("/v1/embeddings"), "path in error: " + e.getMessage());
      assertTrue(server.lastRequestBody() == null, "rejected request must not reach the network");
      // Requests without a JSON object body are not inference traffic and still pass through.
      Request health = new Request.Builder().url(baseUrl(server) + "/health").get().build();
      try (Response resp = client.newCall(health).execute()) {
        assertFalse(resp.isSuccessful(), "mock gateway has no /health route");
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorShortCircuitsInvalidRequestsBeforeNetwork() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // Anthropic path, max_tokens missing: synthetic Anthropic 400.
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/messages",
                      "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"))
              .execute()) {
        assertEquals(400, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("error", parsed.get("type").getAsString());
        assertTrue(
            parsed.getAsJsonObject("error").get("message").getAsString().contains("max_tokens"));
      }
      // OpenAI path, negative max_tokens: synthetic OpenAI 400.
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/chat/completions",
                      "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],"
                          + "\"max_tokens\":-10}"))
              .execute()) {
        assertEquals(400, resp.code());
        JsonObject error =
            JsonParser.parseString(resp.body().string()).getAsJsonObject().getAsJsonObject("error");
        assertEquals("invalid_request_error", error.get("type").getAsString());
        assertTrue(error.get("message").getAsString().contains("max_tokens"));
      }
      // Neither invalid request may have left the process, not even for a key negotiation.
      assertTrue(server.lastRequestBody() == null, "invalid request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorStripsUnknownOpenAiFieldInsteadOfPassingThrough() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // AUTO resolved the path to the OpenAI route, so an unknown top-level field ("input") must be
      // dropped by the conversion allowlist and the request still encrypted — never passed through
      // in plaintext. This is the exact P1 AUTO-bypass regression: the Go openai-proxy strips
      // non-whitelisted fields and processes normally.
      Request req =
          openAiRequest(
              baseUrl(server) + "/v1/chat/completions",
              "{\"model\":\"test-model\",\"input\":{\"leak\":\"me\"},"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        assertTrue(resp.body().string().contains("echo:secret-prompt"));
      }
      String wire = new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8);
      JsonObject wireObj = JsonParser.parseString(wire).getAsJsonObject();
      assertTrue(
          wireObj.getAsJsonObject("input").has("session_key_id"),
          "converted request must carry the encrypted gateway envelope");
      assertFalse(wire.contains("secret-prompt"), "plaintext must not reach the wire");
      assertFalse(wire.contains("leak"), "unknown top-level field must be stripped, not forwarded");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorRejectsUnknownAnthropicFieldInsteadOfPassingThrough()
      throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // The Go anthropic-proxy rejects unknown top-level fields; AUTO must mirror that with a
      // synthetic 400 rather than forwarding the caller's plaintext body.
      Request req =
          openAiRequest(
              baseUrl(server) + "/v1/messages",
              "{\"model\":\"test-model\",\"max_tokens\":16,\"input\":{\"leak\":\"me\"},"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"secret-prompt\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(400, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("error", parsed.get("type").getAsString());
        String msg = parsed.getAsJsonObject("error").get("message").getAsString();
        assertTrue(msg.contains("unknown messages field"), "error: " + msg);
        assertTrue(msg.contains("input"), "error: " + msg);
      }
      assertTrue(server.lastRequestBody() == null, "rejected request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorRejectsMalformedOpenAiMessagesInsteadOfPassingThrough()
      throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // "messages" is an object, not an array: AUTO committed this path to conversion, so it must
      // fail closed with a synthetic OpenAI 400 instead of leaking plaintext.
      Request req =
          openAiRequest(
              baseUrl(server) + "/v1/chat/completions",
              "{\"model\":\"test-model\",\"messages\":{\"role\":\"user\",\"content\":\"secret\"}}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(400, resp.code());
        JsonObject error =
            JsonParser.parseString(resp.body().string()).getAsJsonObject().getAsJsonObject("error");
        assertEquals("invalid_request_error", error.get("type").getAsString());
        assertTrue(error.get("message").getAsString().contains("messages"));
      }
      assertTrue(server.lastRequestBody() == null, "invalid request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorRejectsInvalidJsonOnInferenceRouteInsteadOfPassingThrough()
      throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // A non-JSON body on a route AUTO already resolved to inference must fail closed with a
      // protocol-shaped 400 — the Go proxies answer 400 for any non-JSON body on their routes.
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/chat/completions",
                      "{\"model\":\"test-model\",\"messages\":}"))
              .execute()) {
        assertEquals(400, resp.code());
        JsonObject error =
            JsonParser.parseString(resp.body().string()).getAsJsonObject().getAsJsonObject("error");
        assertEquals("invalid_request_error", error.get("type").getAsString());
      }
      try (Response resp =
          client
              .newCall(
                  openAiRequest(
                      baseUrl(server) + "/v1/messages", "{\"model\":\"test-model\",\"messages\":}"))
              .execute()) {
        assertEquals(400, resp.code());
        JsonObject parsed = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("error", parsed.get("type").getAsString());
      }
      assertTrue(server.lastRequestBody() == null, "invalid request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void autoInterceptorFailsClosedOnNonEnvelopeGenerationBody() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      // AUTO resolved the /generation path to the native DashScope route; a JSON body that is not a
      // native inference envelope (no input.messages) is a malformed inference request, not
      // non-inference traffic, so it must fail closed rather than forward plaintext.
      Request req =
          openAiRequest(
              baseUrl(server) + "/api/v1/services/aigc/text-generation/generation",
              "{\"model\":\"test-model\",\"foo\":\"secret-prompt\"}");
      ValidationException e =
          assertThrows(ValidationException.class, () -> client.newCall(req).execute());
      assertTrue(e.getMessage().contains("input.messages"), "error: " + e.getMessage());
      assertTrue(server.lastRequestBody() == null, "rejected request must not reach the network");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void dashScopeInferenceRequestCarriesSdkUserAgentHeadersByDefault() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      // The caller sets no User-Agent, so OkHttp would default it to "okhttp/<ver>" on the wire —
      // a value the gateway cannot map to an SDK version. The interceptor must stamp the identity.
      Request req = gatewayRequest(server.endpoint(), "test-model", input, null);
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      List<com.sun.net.httpserver.Headers> inference = server.inferenceRequestHeaders();
      assertEquals(1, inference.size(), "expected exactly one inference request");
      com.sun.net.httpserver.Headers h = inference.get(0);
      assertEquals(SdkUserAgent.USER_AGENT, h.getFirst("User-Agent"));
      assertFalse(
          String.valueOf(h.getFirst("User-Agent")).startsWith("okhttp/"),
          "User-Agent must not fall back to the OkHttp default");
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void inferenceRequestPreservesCallerUserAgentButAlwaysSetsCmaasHeader() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request req =
          withHeaders(
              gatewayRequest(server.endpoint(), "test-model", input, null),
              "User-Agent",
              "customer-app/1.0");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      com.sun.net.httpserver.Headers h = server.inferenceRequestHeaders().get(0);
      // The caller's own User-Agent identity is preserved, not overwritten by the SDK's...
      assertEquals("customer-app/1.0", h.getFirst("User-Agent"));
      // ...while the CMaaS-specific header still carries the SDK version for gateway attribution.
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void inferenceRequestOverridesStaleCmaasUserAgentHeader() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request req =
          withHeaders(
              gatewayRequest(server.endpoint(), "test-model", input, null),
              HttpGateway.SDK_USER_AGENT_HEADER,
              "stale-sdk/0.0.0");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      com.sun.net.httpserver.Headers h = server.inferenceRequestHeaders().get(0);
      // A caller-supplied (stale) CMaaS header is replaced via .header(), never appended.
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void openAiInferenceRequestCarriesSdkUserAgentHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.OPENAI_CHAT_COMPLETION);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      com.sun.net.httpserver.Headers h = server.inferenceRequestHeaders().get(0);
      assertEquals(SdkUserAgent.USER_AGENT, h.getFirst("User-Agent"));
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void anthropicInferenceRequestCarriesSdkUserAgentHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient client =
        clientWithInterceptor(server, CmaasInterceptor.WireFormat.ANTHROPIC_MESSAGES);
    try {
      Request req =
          openAiRequest(
              server.endpoint(),
              "{\"model\":\"test-model\",\"max_tokens\":16,"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      com.sun.net.httpserver.Headers h = server.inferenceRequestHeaders().get(0);
      assertEquals(SdkUserAgent.USER_AGENT, h.getFirst("User-Agent"));
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void streamingInferenceRequestCarriesSdkUserAgentHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", "stop");
          RecoveryTestServer.sendSse(exchange, chunk + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      JsonObject params = new JsonObject();
      params.addProperty("stream", true);
      Request req = gatewayRequest(server.endpoint(), "test-model", input, params);
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        resp.body().string();
      }
      com.sun.net.httpserver.Headers h = server.inferenceRequestHeaders().get(0);
      assertEquals(SdkUserAgent.USER_AGENT, h.getFirst("User-Agent"));
      assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void recoveryRetryInferenceRequestsCarrySdkUserAgentHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    java.util.concurrent.atomic.AtomicInteger inferenceCalls =
        new java.util.concurrent.atomic.AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (inferenceCalls.getAndIncrement() == 0) {
            // First attempt: a recoverable session error, so the interceptor refreshes and retries.
            byte[] body =
                "{\"code\":\"SessionKeyUnavailable\",\"message\":\"stale session\"}"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(422, body.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            }
            return true;
          }
          // Retry: a valid encrypted completion under the refreshed session key.
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty(
              "content", ContentCrypto.encryptContent("echo:recovered", sessionKey));
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.add("message", message);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject resp = new JsonObject();
          resp.addProperty("request_id", "infer-retry");
          resp.add("output", output);
          resp.add("usage", new JsonObject());
          byte[] body = resp.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      JsonObject input = new JsonObject();
      input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
      Request req = gatewayRequest(server.endpoint(), "test-model", input, null);
      try (Response resp = client.newCall(req).execute()) {
        assertEquals(200, resp.code());
        assertTrue(resp.body().string().contains("echo:recovered"));
      }
      // Both the initial (422) attempt and the retry sit inside proceedWithRecovery's loop, so
      // every inference request the gateway saw must carry the SDK identity headers.
      List<com.sun.net.httpserver.Headers> inference = server.inferenceRequestHeaders();
      assertTrue(
          inference.size() >= 2, "expected a retried inference request: " + inference.size());
      for (com.sun.net.httpserver.Headers h : inference) {
        assertEquals(SdkUserAgent.USER_AGENT, h.getFirst("User-Agent"));
        assertSingleCmaasUserAgent(h, SdkUserAgent.USER_AGENT);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * Reads a native SSE body that ends on a gateway error. The line pump surfaces the terminal error
   * as an IOException carrying the ApiStatusException, after the decrypted error frame has been
   * delivered with its event separator.
   */
  private static String nativeErrorBody(Response response) throws IOException {
    StringBuilder body = new StringBuilder();
    IOException failure =
        assertThrows(
            IOException.class,
            () -> {
              String line;
              while ((line = response.body().source().readUtf8Line()) != null) {
                body.append(line).append('\n');
              }
            });
    assertTrue(
        failure.getCause() instanceof ApiStatusException,
        "native terminal error retains its status");
    assertTrue(body.toString().endsWith("\n\n"), "error frame must have a dispatchable separator");
    return body.toString();
  }

  /**
   * A gateway SSE error frame: the {@code event: error} / {@code :HTTP_STATUS/} markers the
   * HTTP-mode gateway uses to signal an in-stream error, followed by a JSON error payload. Mirrors
   * the frames {@link CmaasJsonClient#readSse} and the interceptor's SSE-phase recovery both key
   * off.
   */
  private static String sseErrorFrame(int status, String code, String message) {
    JsonObject error = new JsonObject();
    error.addProperty("code", code);
    error.addProperty("message", message);
    return "event: error\n:HTTP_STATUS/" + status + "\ndata: " + error + "\n\n";
  }

  private static Request streamingGatewayRequest(RecoveryTestServer server) {
    JsonObject input = new JsonObject();
    input.add("messages", JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]"));
    JsonObject params = new JsonObject();
    params.addProperty("stream", true);
    return gatewayRequest(server.endpoint(), "test-model", input, params);
  }

  /**
   * A 200 text/event-stream response whose first frame is a recoverable session error
   * (SessionKeyUnavailable) must be recovered exactly like the typed/JSON entry recovers it: the
   * interceptor pre-reads the frame, refreshes the session, re-encrypts and resends, so the caller
   * sees the retried stream and never the transient error.
   */
  @Test
  public void streamingRecoversWhenFirstSseFrameIsRecoverableSessionError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (inferenceCalls.getAndIncrement() == 0) {
            RecoveryTestServer.sendSse(
                exchange, sseErrorFrame(422, "SessionKeyUnavailable", "stale session"));
            return true;
          }
          RecoveryTestServer.sendSse(
              exchange,
              server.sseChunk(sessionKey, "recovered-content", "stop") + "data: [DONE]\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(200, resp.code());
        String body = resp.body().string();
        assertTrue(body.contains("recovered-content"), "retried stream delivered: " + body);
        assertFalse(
            body.contains("SessionKeyUnavailable"), "transient error must not surface: " + body);
      }
      assertEquals(2, inferenceCalls.get(), "exactly one resend after SSE-phase recovery");
      assertTrue(server.keyNegotiationCount() >= 2, "recovery re-negotiated a fresh session key");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * When every attempt answers with a recoverable SSE session error, the SSE-read phase must draw
   * from the same bounded budget as the HTTP-open phase (maxRetries() == 2): one initial attempt
   * plus two retries, then a terminal error — never an unbounded resend loop.
   */
  @Test
  public void streamingRecoveryStopsWhenRetryBudgetExhausted() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          inferenceCalls.incrementAndGet();
          RecoveryTestServer.sendSse(
              exchange, sseErrorFrame(422, "SessionKeyUnavailable", "stale session"));
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      Request req = streamingGatewayRequest(server);
      com.alibaba.dashscope.errors.ApiStatusException e =
          assertThrows(
              com.alibaba.dashscope.errors.ApiStatusException.class,
              () -> client.newCall(req).execute());
      assertEquals(Integer.valueOf(422), e.getStatusCode());
      assertEquals("SessionKeyUnavailable", e.getCode());
      assertEquals("stale session", e.getMessage());
      assertEquals(3, inferenceCalls.get(), "SSE recovery shares the bounded retry budget");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void recoveryExhaustionPreservesFinalErrorAndInvalidatesSession() throws Exception {
    for (String format :
        new String[] {
          "json", "json-stream", "http-sse", "http-sse-data-only", "200-sse", "mixed"
        }) {
      boolean stream = !"json".equals(format);
      for (boolean auto : new boolean[] {false, true}) {
        RecoveryTestServer server = new RecoveryTestServer();
        AtomicInteger calls = new AtomicInteger();
        List<String> keyIds = new ArrayList<>();
        List<String> ciphertexts = new ArrayList<>();
        server.setInferenceHandler(
            (exchange, input, key, keyId) -> {
              int attempt = calls.incrementAndGet();
              keyIds.add(keyId);
              String ciphertext =
                  input
                      .getAsJsonObject()
                      .getAsJsonArray("messages")
                      .get(0)
                      .getAsJsonObject()
                      .get("content")
                      .getAsString();
              ciphertexts.add(ciphertext);
              assertEquals("hi", ContentCrypto.decryptContent(ciphertext, key));
              if (attempt <= 3) {
                JsonObject error = new JsonObject();
                error.addProperty(
                    "code", attempt == 3 ? "UnprocessableEntity" : "SessionKeyUnavailable");
                error.addProperty(
                    "message",
                    Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX
                        + ContentCrypto.encryptContent(
                            "unknown session key attempt " + attempt, key));
                // Exercise body precedence and header-only IDs through the same public entrypoints.
                if (!auto) error.addProperty("request_id", "failed-" + attempt);
                exchange
                    .getResponseHeaders()
                    .set("x-request-id", auto ? "failed-" + attempt : "header-id");
                if (format.startsWith("json") || ("mixed".equals(format) && attempt == 1)) {
                  RecoveryTestServer.sendJson(exchange, 422, error.toString());
                } else {
                  String prefix =
                      "http-sse-data-only".equals(format)
                          ? ""
                          : "id:1\nevent:error\n:HTTP_STATUS/422\n";
                  RecoveryTestServer.sendSse(
                      exchange,
                      "200-sse".equals(format) || ("mixed".equals(format) && attempt == 3)
                          ? 200
                          : 422,
                      prefix + "data:" + error + "\n\n");
                }
              } else if (stream) {
                RecoveryTestServer.sendSse(exchange, server.sseChunk(key, "recovered", "stop"));
              } else {
                RecoveryTestServer.sendJson(
                    exchange,
                    200,
                    "{\"output\":{\"choices\":[{\"index\":0,\"finish_reason\":\"stop\","
                        + "\"message\":{\"role\":\"assistant\",\"content\":\""
                        + ContentCrypto.encryptContent("recovered", key)
                        + "\"}}]}}");
              }
              return true;
            });
        Client owner =
            Client.create(
                new Options()
                    .setEndpoint(server.endpoint())
                    .setApiKey("test")
                    .setModel("test-model")
                    .setDisableTransparencyReport(true));
        owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
        OkHttpClient http =
            new OkHttpClient.Builder()
                .addInterceptor(
                    auto
                        ? CmaasInterceptor.auto(owner)
                        : CmaasInterceptor.openAiChatCompletion(owner))
                .build();
        try {
          Request request =
              openAiRequest(
                      baseUrl(server) + "/v1/chat/completions",
                      "{\"model\":\"test-model\",\"stream\":"
                          + stream
                          + ",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}")
                  .newBuilder()
                  .header("X-DashScope-CMaaS-Proxy-Affinity", "exhaustion-test")
                  .build();
          ApiStatusException error =
              assertThrows(ApiStatusException.class, () -> http.newCall(request).execute());
          assertEquals(Integer.valueOf(422), error.getStatusCode(), format + " auto=" + auto);
          assertEquals("UnprocessableEntity", error.getCode());
          assertEquals("unknown session key attempt 3", error.getMessage());
          assertEquals("failed-3", error.getRequestId());
          assertEquals(3, calls.get(), "initial request plus two retries");
          assertEquals(3, server.keyNegotiationCount());
          assertEquals(0, owner.manager().openStreamCount());
          try (Response response = http.newCall(request).execute()) {
            assertEquals(200, response.code());
            assertTrue(response.body().string().contains("recovered"));
          }
          assertEquals(4, calls.get());
          assertEquals(
              4, server.keyNegotiationCount(), "same affinity must not reuse the failed session");
          assertEquals(4, new java.util.HashSet<>(keyIds).size());
          assertEquals(4, new java.util.HashSet<>(ciphertexts).size());
          assertEquals(0, owner.manager().openStreamCount());
        } finally {
          owner.close();
          http.connectionPool().evictAll();
          http.dispatcher().executorService().shutdown();
          server.stop();
        }
      }
    }
  }

  /**
   * A non-session SSE error (400 InvalidParameter) in the first frame must be surfaced to the
   * caller verbatim, not widened into an automatic retry: only recoverable session errors
   * re-negotiate.
   */
  @Test
  public void streamingDoesNotRetryUnrecoverableSseError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          inferenceCalls.incrementAndGet();
          RecoveryTestServer.sendSse(
              exchange, sseErrorFrame(400, "InvalidParameter", "bad-request"));
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(200, resp.code());
        String body = nativeErrorBody(resp);
        assertTrue(body.contains("InvalidParameter"), "unrecoverable error surfaced: " + body);
      }
      assertEquals(1, inferenceCalls.get(), "unrecoverable error must not trigger a resend");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * An HTTP 4xx SSE response whose error payload arrives without the {@code event: error} / {@code
   * :HTTP_STATUS/} markers must still be classified by the response status: the transport already
   * knows the status, so the caller sees the gateway error rather than an unmarked frame being
   * mistaken for content.
   */
  @Test
  public void anthropicHttpSseErrorIsReadableBeforeRelayCommitsHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    String message = "reasoning_effort and thinking_budget cannot be set simultaneously";
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          inferenceCalls.incrementAndGet();
          String encrypted = ContentCrypto.encryptContent(message, sessionKey);
          JsonObject error = new JsonObject();
          error.addProperty("code", "InvalidParameter");
          error.addProperty("message", Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX + encrypted);
          error.addProperty("request_id", "gateway-conflict-id");
          RecoveryTestServer.sendSse(exchange, 400, "data: " + error + "\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server, CmaasInterceptor.WireFormat.AUTO);
    try {
      Request request =
          openAiRequest(
              baseUrl(server) + "/v1/messages",
              "{\"model\":\"test-model\",\"max_tokens\":8192,\"stream\":true,"
                  + "\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":4096},"
                  + "\"output_config\":{\"effort\":\"low\"},"
                  + "\"messages\":[{\"role\":\"user\",\"content\":\"9.9和9.11哪个大\"}]}");
      try (Response response = client.newCall(request).execute()) {
        assertEquals(400, response.code());
        assertEquals(JSON.toString(), response.header("Content-Type"));
        assertEquals(null, response.header("Content-Length"));
        JsonObject body = JsonParser.parseString(response.body().string()).getAsJsonObject();
        assertEquals("error", body.get("type").getAsString());
        assertEquals("InvalidParameter", body.getAsJsonObject("error").get("type").getAsString());
        assertEquals(message, body.getAsJsonObject("error").get("message").getAsString());
        assertEquals("gateway-conflict-id", body.get("request_id").getAsString());
      }
      assertEquals(1, inferenceCalls.get());
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void unmarkedFourXxSseErrorKeepsTheHttpStatus() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, 400, "data: {\"code\":\"InvalidApiKey\",\"message\":\"bad key\"}\n\n");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(400, resp.code());
        assertEquals(JSON.toString(), resp.header("Content-Type"));
        JsonObject error = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("InvalidApiKey", error.get("code").getAsString());
        assertEquals("bad key", error.get("message").getAsString());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * A 3xx text/event-stream response is a gateway error as well: the error frame must be read
   * before relaying, and the explicit event status wins over the redirect status.
   */
  @Test
  public void threeXxSseErrorFrameIsReadBeforeRelay() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, 307, sseErrorFrame(400, "InvalidParameter", "bad-request"));
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(400, resp.code());
        assertEquals(JSON.toString(), resp.header("Content-Type"));
        JsonObject error = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertEquals("InvalidParameter", error.get("code").getAsString());
        assertEquals("bad-request", error.get("message").getAsString());
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * A 3xx text/event-stream response without an error frame still surfaces as a JSON gateway error
   * carrying the redirect status, rather than being decoded as stream content.
   */
  @Test
  public void threeXxSseWithoutErrorPayloadKeepsTheHttpStatus() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, 307, "");
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(307, resp.code());
        assertEquals(JSON.toString(), resp.header("Content-Type"));
        JsonObject error = JsonParser.parseString(resp.body().string()).getAsJsonObject();
        assertTrue(
            error.get("message").getAsString().contains("stream ended without an error payload"),
            "placeholder error: " + error);
      }
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  /**
   * Once real content has been delivered, a later recoverable-looking session error must ride the
   * stream to the caller rather than trigger a transparent replay: the pre-read stops at the first
   * data-bearing frame, so a content frame is never consumed past the point of delivery.
   */
  @Test
  public void streamingDoesNotReplayAfterContentDelivered() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          inferenceCalls.incrementAndGet();
          String body =
              server.sseChunk(sessionKey, "partial-output", null)
                  + sseErrorFrame(422, "SessionKeyUnavailable", "stale session");
          RecoveryTestServer.sendSse(exchange, body);
          return true;
        });
    OkHttpClient client = clientWithInterceptor(server);
    try {
      try (Response resp = client.newCall(streamingGatewayRequest(server)).execute()) {
        assertEquals(200, resp.code());
        String body = nativeErrorBody(resp);
        assertTrue(body.contains("partial-output"), "delivered content preserved: " + body);
      }
      assertEquals(1, inferenceCalls.get(), "no replay after content was delivered");
    } finally {
      client.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void actualGateway422SseAnd200SseRecoverInFixedAndAutoModes() throws Exception {
    for (int status : new int[] {200, 422}) {
      for (boolean auto : new boolean[] {false, true}) {
        RecoveryTestServer server = new RecoveryTestServer();
        java.util.List<String> keys = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.List<String> ciphertexts = new java.util.concurrent.CopyOnWriteArrayList<>();
        server.setInferenceHandler(
            (exchange, input, key, id) -> {
              keys.add(id);
              String encrypted =
                  input
                      .getAsJsonObject()
                      .getAsJsonArray("messages")
                      .get(0)
                      .getAsJsonObject()
                      .get("content")
                      .getAsString();
              ciphertexts.add(encrypted);
              assertEquals("hi", ContentCrypto.decryptContent(encrypted, key));
              assertEquals("text/event-stream", exchange.getRequestHeaders().getFirst("Accept"));
              assertEquals("enable", exchange.getRequestHeaders().getFirst("X-DashScope-SSE"));
              assertEquals(
                  java.util.Arrays.asList("one", "two"),
                  exchange.getRequestHeaders().get("X-Test-Route"));
              if (keys.size() == 1) {
                RecoveryTestServer.sendSse(
                    exchange,
                    status,
                    "id:1\n"
                        + "event:error\n"
                        + ":HTTP_STATUS/422\n"
                        + "data:{\"code\":\"SessionKeyUnavailable\",\"message\":\"unknown session"
                        + " key\",\"request_id\":\"failed-attempt\"}\n\n");
              } else {
                RecoveryTestServer.sendSse(exchange, server.sseChunk(key, "recovered", "stop"));
              }
              return true;
            });
        Client owner =
            Client.create(
                new Options()
                    .setEndpoint(server.endpoint())
                    .setApiKey("test")
                    .setModel("test-model")
                    .setDisableTransparencyReport(true)
                    .addGatewayExtraHeader("X-Test-Route", "one")
                    .addGatewayExtraHeader("X-Test-Route", "two"));
        owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
        OkHttpClient http =
            new OkHttpClient.Builder()
                .addInterceptor(
                    auto
                        ? CmaasInterceptor.auto(owner)
                        : CmaasInterceptor.openAiChatCompletion(owner))
                .build();
        try {
          Request request =
              new Request.Builder()
                  .url(baseUrl(server) + "/v1/chat/completions")
                  .header("X-Test-Route", "caller-value")
                  .post(
                      RequestBody.create(
                          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}",
                          JSON))
                  .build();
          try (Response response = http.newCall(request).execute()) {
            assertEquals(200, response.code());
            String body = response.body().string();
            assertTrue(body.contains("recovered"));
            assertTrue(body.contains("[DONE]"));
            assertFalse(body.contains("SessionKeyUnavailable"));
          }
          assertEquals(2, keys.size());
          assertEquals(2, server.keyNegotiationCount());
          assertFalse(keys.get(0).equals(keys.get(1)), "new key negotiated");
          assertFalse(ciphertexts.get(0).equals(ciphertexts.get(1)), "body re-encrypted");
          assertEquals(0, owner.manager().openStreamCount());
        } finally {
          owner.close();
          http.connectionPool().evictAll();
          server.stop();
        }
      }
    }
  }

  @Test
  public void closingClientCancelsUnreadAndCrossThreadInterceptorBodies() throws Exception {
    for (boolean reading : new boolean[] {false, true}) {
      RecoveryTestServer server = new RecoveryTestServer();
      java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
      java.util.concurrent.CountDownLatch read = new java.util.concurrent.CountDownLatch(1);
      server.setInferenceHandler(
          (exchange, input, key, id) -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange
                .getResponseBody()
                .write(server.sseChunk(key, "first", null).getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try {
              release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return true;
          });
      Client owner =
          Client.create(
              new Options()
                  .setEndpoint(server.endpoint())
                  .setApiKey("test")
                  .setModel("test-model")
                  .setDisableTransparencyReport(true));
      owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      OkHttpClient http =
          new OkHttpClient.Builder()
              .addInterceptor(CmaasInterceptor.openAiChatCompletion(owner))
              .build();
      okhttp3.Call call =
          http.newCall(
              new Request.Builder()
                  .url(baseUrl(server) + "/v1/chat/completions")
                  .post(
                      RequestBody.create(
                          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":true}",
                          JSON))
                  .build());
      Response response = call.execute();
      java.util.concurrent.atomic.AtomicReference<Throwable> failure =
          new java.util.concurrent.atomic.AtomicReference<>();
      Thread consumer =
          new Thread(
              () -> {
                try {
                  response.body().source().readUtf8Line();
                  read.countDown();
                  response.body().string();
                } catch (Throwable e) {
                  failure.set(e);
                }
              });
      consumer.setDaemon(true);
      try {
        assertEquals(1, owner.manager().openStreamCount());
        if (reading) {
          consumer.start();
          assertTrue(read.await(2, java.util.concurrent.TimeUnit.SECONDS));
        }
        Thread closer = new Thread(owner::close);
        closer.setDaemon(true);
        closer.start();
        closer.join(3000);
        assertFalse(closer.isAlive(), "client close must cancel a blocked read");
        consumer.join(1000);
        assertFalse(consumer.isAlive());
        assertTrue(call.isCanceled());
        assertEquals(0, owner.manager().openStreamCount());
        if (failure.get() != null) assertFalse(failure.get().toString().contains("decrypt"));
      } finally {
        release.countDown();
        response.close();
        owner.close();
        http.connectionPool().evictAll();
        server.stop();
      }
    }
  }

  @Test
  public void convertedErrorsPreserveGatewayRequestIdForJsonAndSse() throws Exception {
    byte[] key = new byte[32];
    CmaasProtocolProxy.ParsedRequest request =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", true);
    for (boolean stream : new boolean[] {false, true}) {
      String error =
          "{\"code\":\"InvalidParameter\",\"message\":\"bad"
              + " input\",\"request_id\":\"gateway-rid\"}";
      String body = stream ? "event:error\n:HTTP_STATUS/422\ndata:" + error + "\n\n" : error;
      String contentType = stream ? "text/event-stream" : "application/json";
      Response upstream =
          new Response.Builder()
              .request(new Request.Builder().url("http://localhost/").build())
              .protocol(okhttp3.Protocol.HTTP_1_1)
              .code(422)
              .message("error")
              .header("Content-Type", contentType)
              .body(okhttp3.ResponseBody.create(body, MediaType.get(contentType)))
              .build();
      try (Response response = CmaasInterceptor.decryptResponse(upstream, key, request)) {
        String converted = response.body().string();
        assertTrue(converted.contains("gateway-rid"), converted);
        assertTrue(converted.contains("InvalidParameter"), converted);
      }
    }
  }

  @Test
  public void interceptorEmitsUsageOnlyOnceAtEndAndHonorsFalse() throws Exception {
    for (String option :
        new String[] {
          "",
          ",\"stream_options\":{\"include_usage\":true}",
          ",\"stream_options\":{\"include_usage\":false}"
        }) {
      CmaasProtocolProxy.ParsedRequest request =
          CmaasProtocolProxy.parseRequest(
              "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]"
                  + option
                  + "}",
              true);
      String body =
          "data:{\"request_id\":\"r\",\"output\":{\"choices\":[{\"index\":0,\"delta\":{\"content\":\""
              + ContentCrypto.encryptContent("answer", new byte[32])
              + "\"},\"finish_reason\":\"stop\"}]},\"usage\":{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5}}\n\n";
      Response upstream =
          new Response.Builder()
              .request(new Request.Builder().url("http://localhost/").build())
              .protocol(okhttp3.Protocol.HTTP_1_1)
              .code(200)
              .message("ok")
              .header("Content-Type", "text/event-stream")
              .body(okhttp3.ResponseBody.create(body, MediaType.get("text/event-stream")))
              .build();
      try (Response response = CmaasInterceptor.decryptResponse(upstream, new byte[32], request)) {
        String text = response.body().string();
        int usageCount = 0;
        for (String line : text.split("\n")) {
          if (!line.startsWith("data: ") || line.contains("[DONE]")) continue;
          JsonObject chunk = JsonParser.parseString(line.substring(6)).getAsJsonObject();
          if (chunk.has("usage")) {
            usageCount++;
            assertEquals(0, chunk.getAsJsonArray("choices").size());
            assertEquals(5, chunk.getAsJsonObject("usage").get("total_tokens").getAsInt());
          }
        }
        assertEquals(option.contains("false") ? 0 : 1, usageCount);
        assertTrue(text.endsWith("data: [DONE]\n\n"), text);
      }
    }
  }

  @Test
  public void conflictingContentPartsNormalizeToDeclaredTypeBeforeEncryption() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    List<JsonObject> sent = new ArrayList<>();
    server.setInferenceHandler(
        (exchange, input, key, id) -> {
          sent.add(input.getAsJsonObject().deepCopy());
          JsonObject frame =
              JsonParser.parseString(server.sseChunk(key, "ok", "stop").substring(6).trim())
                  .getAsJsonObject();
          JsonObject choice =
              frame.getAsJsonObject("output").getAsJsonArray("choices").get(0).getAsJsonObject();
          choice.add("message", choice.remove("delta"));
          RecoveryTestServer.sendJson(exchange, 200, frame.toString());
          return true;
        });
    Client owner =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    OkHttpClient http =
        new OkHttpClient.Builder()
            .addInterceptor(CmaasInterceptor.openAiChatCompletion(owner))
            .build();
    try {
      for (String type : new String[] {"text", "image_url"}) {
        String messages =
            "[{\"role\":\"user\",\"content\":[{\"type\":\""
                + type
                + "\",\"text\":\"secret\",\"image_url\":{\"url\":\"data:image/png;base64,eA==\"}}]}]";
        String request = "{\"model\":\"test-model\",\"messages\":" + messages + "}";
        new CmaasProtocolProxy(owner).openAiChatCompletion(request);
        try (Response response =
            http.newCall(
                    new Request.Builder()
                        .url(server.endpoint())
                        .post(RequestBody.create(request, JSON))
                        .build())
                .execute()) {
          response.body().string();
        }
        com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest typed =
            com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
                .fromJson(
                    request,
                    com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest.class);
        typed.setMessages(
            com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
                .fromJson(
                    messages,
                    new com.google.gson.reflect.TypeToken<
                        List<
                            com.alibaba.dashscope.applications.cmaas.model
                                .Message>>() {}.getType()));
        owner.chat(typed);
      }
      assertEquals(6, sent.size());
      for (int i = 0; i < sent.size(); i++) {
        String type = i < 3 ? "text" : "image_url";
        JsonObject part =
            sent.get(i)
                .getAsJsonArray("messages")
                .get(0)
                .getAsJsonObject()
                .getAsJsonArray("content")
                .get(0)
                .getAsJsonObject();
        assertEquals(type, part.get("type").getAsString());
        assertFalse(sent.get(i).toString().contains("secret"), "content must be encrypted");
        if (type.equals("text")) {
          assertTrue(part.has("text"), part.toString());
          assertFalse(part.has("image_url"), part.toString());
        } else {
          assertTrue(part.has("image_url"), part.toString());
          assertFalse(part.has("text"), part.toString());
        }
      }
    } finally {
      owner.close();
      http.connectionPool().evictAll();
      server.stop();
    }
  }

  @Test
  public void closeDrainsJsonWhileCancellingSseOnTheSameClient() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    java.util.concurrent.CountDownLatch jsonEntered = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<Throwable> failure =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.concurrent.atomic.AtomicReference<String> answer =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.nio.file.Path reports = java.nio.file.Files.createTempDirectory("mixed-close-report");
    server.setInferenceHandler(
        (exchange, input, key, id) -> {
          String prompt =
              ContentCrypto.decryptContent(
                  input
                      .getAsJsonObject()
                      .getAsJsonArray("messages")
                      .get(0)
                      .getAsJsonObject()
                      .get("content")
                      .getAsString(),
                  key);
          boolean streaming = prompt.equals("stream");
          if (streaming) {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            exchange
                .getResponseBody()
                .write(server.sseChunk(key, "first", null).getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
          } else jsonEntered.countDown();
          try {
            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          if (!streaming) {
            JsonObject frame =
                JsonParser.parseString(server.sseChunk(key, "answer", "stop").substring(6).trim())
                    .getAsJsonObject();
            JsonObject choice =
                frame.getAsJsonObject("output").getAsJsonArray("choices").get(0).getAsJsonObject();
            choice.add("message", choice.remove("delta"));
            RecoveryTestServer.sendJson(exchange, 200, frame.toString());
          }
          return true;
        });
    Client owner =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setNoPromptInTransparencyReport(false)
                .setTransparencyReportDir(reports.toString()));
    owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    OkHttpClient http =
        new OkHttpClient.Builder().addInterceptor(CmaasInterceptor.auto(owner)).build();
    String prefix = "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"";
    okhttp3.Call jsonCall =
        http.newCall(
            new Request.Builder()
                .url(baseUrl(server) + "/v1/chat/completions")
                .post(RequestBody.create(prefix + "json\"}]}", JSON))
                .build());
    okhttp3.Call sseCall =
        http.newCall(
            new Request.Builder()
                .url(baseUrl(server) + "/v1/chat/completions")
                .post(RequestBody.create(prefix + "stream\"}],\"stream\":true}", JSON))
                .build());
    Thread requester =
        new Thread(
            () -> {
              try (Response response = jsonCall.execute()) {
                answer.set(response.body().string());
              } catch (Throwable e) {
                failure.set(e);
              }
            });
    Thread closer =
        new Thread(
            () -> {
              try {
                owner.close();
              } catch (Throwable e) {
                failure.set(e);
              }
            });
    requester.setDaemon(true);
    closer.setDaemon(true);
    Response stream = null;
    try {
      requester.start();
      assertTrue(jsonEntered.await(3, java.util.concurrent.TimeUnit.SECONDS));
      stream = sseCall.execute();
      closer.start();
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
      while (!sseCall.isCanceled() && System.nanoTime() < deadline) Thread.sleep(10);
      assertTrue(sseCall.isCanceled(), "close must cancel SSE without waiting for JSON");
      assertFalse(jsonCall.isCanceled(), "non-streaming calls must drain, not be cancelled");
      assertTrue(closer.isAlive(), "close must wait for the JSON response to decrypt");
      release.countDown();
      requester.join(3000);
      closer.join(3000);
      assertFalse(requester.isAlive());
      assertFalse(closer.isAlive());
      org.junit.jupiter.api.Assertions.assertNull(failure.get());
      assertTrue(answer.get().contains("answer"));
      assertEquals(0, owner.manager().openStreamCount());
      List<String> records = new ArrayList<>();
      try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.list(reports)) {
        for (java.nio.file.Path path :
            (Iterable<java.nio.file.Path>)
                paths.filter(p -> p.toString().endsWith(".jsonl"))::iterator)
          records.addAll(java.nio.file.Files.readAllLines(path, StandardCharsets.UTF_8));
      }
      assertEquals(2, records.size());
      assertEquals(
          1,
          records.stream()
              .filter(
                  r ->
                      JsonParser.parseString(r)
                          .getAsJsonObject()
                          .get("status")
                          .getAsString()
                          .equals("success"))
              .count());
      assertEquals(
          1,
          records.stream()
              .filter(
                  r ->
                      JsonParser.parseString(r)
                          .getAsJsonObject()
                          .get("status")
                          .getAsString()
                          .equals("failed"))
              .count());
    } finally {
      release.countDown();
      if (stream != null) stream.close();
      requester.join(3000);
      closer.join(3000);
      owner.close();
      http.connectionPool().evictAll();
      server.stop();
    }
  }
}
