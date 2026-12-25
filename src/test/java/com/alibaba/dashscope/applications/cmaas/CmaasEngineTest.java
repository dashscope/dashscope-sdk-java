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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.examples.engineering.cmaas.CmaasEngineUsage;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Exercises {@link CmaasEngine#encrypt} end-to-end against the mock gateway: real ECDH negotiation
 * and AES-GCM sealing, with the sealed spec sent over a plain HTTP client the host could own.
 */
public class CmaasEngineTest {

  @Test
  public void requestIdCopyPreservesErrorMetadataAndCauseChain() {
    Throwable cause = new IllegalStateException("original cause");
    Map<String, Object> body = Collections.singletonMap("detail", "original body");
    Map<String, String> headers = Collections.singletonMap("X-Request-Id", "old-id");
    for (Integer statusCode : new Integer[] {null, 422}) {
      ApiStatusException original =
          new ApiStatusException(
              "stale session", "SessionKeyUnavailable", statusCode, "old-id", body, headers, cause);
      ApiStatusException copied =
          (ApiStatusException) CmaasErrors.withRequestId(original, "new-id");
      assertEquals("stale session", CmaasErrors.message(copied));
      assertEquals(original.getCode(), copied.getCode());
      assertEquals(statusCode, copied.getStatusCode());
      assertEquals("new-id", copied.getRequestId());
      assertSame(body, copied.getBody());
      assertEquals(headers, copied.getHeaders());
      assertSame(original, copied.getCause());
      assertSame(cause, copied.getCause().getCause());
      assertEquals("new-id", CmaasErrors.requestIdFrom(new RuntimeException(copied)));
      assertTrue(CmaasErrors.isRecoverableSessionError(copied));
      assertSame(original, CmaasErrors.withRequestId(original, ""));
    }
    ApiStatusException local = CmaasErrors.of("local failure", cause);
    assertNull(local.getStatusCode());
    assertSame(cause, local.getCause());
    assertFalse(CmaasErrors.isRecoverableSessionError(local));
  }

  @Test
  public void gatewayErrorDecryptionPreservesNullableStatusAndMetadata() {
    byte[] key = new byte[32];
    Throwable cause = new IllegalStateException("original cause");
    Map<String, Object> body = Collections.singletonMap("detail", "original body");
    Map<String, String> headers = Collections.singletonMap("X-Request-Id", "request-id");
    ApiStatusException original =
        new ApiStatusException(
            Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX
                + ContentCrypto.encryptContent("gateway failure", key),
            "SessionKeyUnavailable",
            null,
            "request-id",
            body,
            headers,
            cause);
    ApiStatusException decrypted =
        (ApiStatusException) HttpGateway.decryptGatewayError(original, key);
    assertEquals("gateway failure", decrypted.getMessage());
    assertEquals(original.getCode(), decrypted.getCode());
    assertNull(decrypted.getStatusCode());
    assertEquals("request-id", decrypted.getRequestId());
    assertSame(body, decrypted.getBody());
    assertEquals(headers, decrypted.getHeaders());
    assertSame(cause, decrypted.getCause());
  }

  private static CmaasEngine engine(RecoveryTestServer server) {
    CmaasEngine engine =
        CmaasEngine.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    engine.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    return engine;
  }

  private static String dashscopeRequest(String content, boolean stream) {
    JsonObject input = new JsonObject();
    JsonArray messages = new JsonArray();
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", content);
    messages.add(message);
    input.add("messages", messages);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.add("input", input);
    if (stream) {
      JsonObject parameters = new JsonObject();
      parameters.addProperty("stream", true);
      body.add("parameters", parameters);
    }
    return body.toString();
  }

  private static String dashscopeRequest(String content, String model) {
    JsonObject body = JsonParser.parseString(dashscopeRequest(content, false)).getAsJsonObject();
    body.addProperty("model", model);
    return body.toString();
  }

  private static String openAiRequest(String content) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", content);
    JsonArray messages = new JsonArray();
    messages.add(message);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.add("messages", messages);
    return body.toString();
  }

  private static String openAiStreamingRequest(String content, Boolean includeUsage) {
    JsonObject body = JsonParser.parseString(openAiRequest(content)).getAsJsonObject();
    body.addProperty("stream", true);
    if (includeUsage != null) {
      JsonObject options = new JsonObject();
      options.addProperty("include_usage", includeUsage);
      body.add("stream_options", options);
    }
    return body.toString();
  }

  private static String anthropicRequest(String content) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", content);
    JsonArray messages = new JsonArray();
    messages.add(message);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.addProperty("max_tokens", 16);
    body.add("messages", messages);
    return body.toString();
  }

  private static String anthropicStreamingRequest(String content) {
    JsonObject body = JsonParser.parseString(anthropicRequest(content)).getAsJsonObject();
    body.addProperty("stream", true);
    return body.toString();
  }

  /** Records the plaintext the gateway recovered and answers with a minimal success body. */
  private static RecoveryTestServer.InferenceHandler capturePlaintext(
      AtomicReference<String> plaintext) {
    return (exchange, input, sessionKey, sessionKeyId) -> {
      plaintext.set(decryptFirstContent(input, sessionKey));
      RecoveryTestServer.sendJson(exchange, 200, "{\"request_id\":\"infer-1\"}");
      return true;
    };
  }

  private static String decryptFirstContent(JsonElement input, byte[] sessionKey) {
    JsonElement messages = input.getAsJsonObject().get("messages");
    String encrypted =
        messages.getAsJsonArray().get(0).getAsJsonObject().get("content").getAsString();
    return ContentCrypto.decryptContent(encrypted, sessionKey);
  }

  /** Sends a sealed spec the way a host would. */
  private static void post(HttpRequest spec) throws Exception {
    HttpURLConnection connection = (HttpURLConnection) new URL(spec.getUrl()).openConnection();
    connection.setRequestMethod("POST");
    connection.setDoOutput(true);
    connection.setConnectTimeout(spec.getConnectTimeoutMs());
    connection.setReadTimeout(spec.getReadTimeoutMs());
    for (Map.Entry<String, List<String>> header : spec.getHeaders().entrySet()) {
      for (String value : header.getValue()) {
        connection.addRequestProperty(header.getKey(), value);
      }
    }
    try (OutputStream out = connection.getOutputStream()) {
      out.write(spec.getBody());
    }
    int status = connection.getResponseCode();
    InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    if (stream != null) {
      byte[] chunk = new byte[4096];
      int n;
      while ((n = stream.read(chunk)) != -1) {
        body.write(chunk, 0, n);
      }
      stream.close();
    }
    if (status != 200) {
      String error = new String(body.toByteArray(), StandardCharsets.UTF_8);
      throw new AssertionError("gateway answered " + status + ": " + error);
    }
  }

  private static JsonObject bodyOf(CmaasEngine.SealedRequest sealed) {
    return JsonParser.parseString(new String(sealed.request().getBody(), StandardCharsets.UTF_8))
        .getAsJsonObject();
  }

  /** An upstream response as the host receives it, before the engine decrypts it. */
  private static final class Reply {
    final int status;
    final Map<String, List<String>> headers;
    final byte[] body;

    Reply(int status, Map<String, List<String>> headers, byte[] body) {
      this.status = status;
      this.headers = headers;
      this.body = body;
    }

    String text() {
      return new String(body, StandardCharsets.UTF_8);
    }
  }

  /** Sends the sealed spec and returns the raw upstream reply, including error statuses. */
  private static Reply postReply(HttpRequest spec) throws Exception {
    HttpURLConnection connection = (HttpURLConnection) new URL(spec.getUrl()).openConnection();
    connection.setRequestMethod("POST");
    connection.setDoOutput(true);
    connection.setConnectTimeout(spec.getConnectTimeoutMs());
    connection.setReadTimeout(spec.getReadTimeoutMs());
    for (Map.Entry<String, List<String>> header : spec.getHeaders().entrySet()) {
      for (String value : header.getValue()) {
        connection.addRequestProperty(header.getKey(), value);
      }
    }
    try (OutputStream out = connection.getOutputStream()) {
      out.write(spec.getBody());
    }
    int status = connection.getResponseCode();
    InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    if (stream != null) {
      byte[] chunk = new byte[4096];
      int n;
      while ((n = stream.read(chunk)) != -1) {
        body.write(chunk, 0, n);
      }
      stream.close();
    }
    return new Reply(status, connection.getHeaderFields(), body.toByteArray());
  }

  /** Feeds an upstream SSE body line by line and returns the concatenated downstream text. */
  private static String feed(CmaasEngine.SseDecryptor decryptor, String sse) {
    StringBuilder out = new StringBuilder();
    for (String line : sse.split("\n", -1)) {
      out.append(decryptor.onLine(line));
    }
    out.append(decryptor.finish());
    return out.toString();
  }

  @Test
  public void encryptSealsNativeRequestForTheGateway() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicReference<String> plaintext = new AtomicReference<>();
    server.setInferenceHandler(capturePlaintext(plaintext));
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);

      assertFalse(
          new String(sealed.request().getBody(), StandardCharsets.UTF_8).contains("secret-input"),
          "the sealed body must not carry the plaintext");
      assertTrue(
          sealed.request().getUrl().startsWith(server.endpoint()),
          "sealed spec targets the model route under the gateway endpoint");
      assertEquals(
          "Bearer test-api-key", sealed.request().getHeaders().get("Authorization").get(0));
      assertEquals("application/json", sealed.request().getHeaders().get("Content-Type").get(0));
      assertEquals(
          sealed.session().sessionId(),
          sealed.request().getHeaders().get(HttpGateway.SESSION_ID_HEADER).get(0));
      assertFalse(
          sealed.request().getHeaders().containsKey("Accept"),
          "a non-stream request must not advertise SSE");

      post(sealed.request());

      assertEquals("secret-input", plaintext.get(), "the gateway must recover the plaintext");
      assertEquals(1, server.keyNegotiationCount());
      assertEquals(1, engine.sessionCount());
      assertEquals(1, engine.modelCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void encryptReusesPooledSession() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Map<String, String> affinity =
        Collections.singletonMap("X-DashScope-CMaaS-Proxy-Affinity", "test-affinity");
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest first =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), affinity);
      CmaasEngine.SealedRequest second =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("second", false), affinity);

      assertEquals(first.session().sessionId(), second.session().sessionId());
      assertEquals(1, server.keyNegotiationCount(), "a warm pool must not renegotiate");
      assertEquals(1, engine.sessionCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void encryptUnderSealedRequestKeepsTheSession() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest first =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), null);
      CmaasEngine.SealedRequest derived =
          engine.encrypt(first, CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("derived", false));

      assertNotSame(first.session(), derived.session(), "each request gets its own handle");
      assertEquals(first.session().sessionId(), derived.session().sessionId());
      assertEquals(1, server.keyNegotiationCount());
      assertEquals(dashscopeRequest("derived", false), derived.originalRequest());
    } finally {
      server.stop();
    }
  }

  @Test
  public void encryptTranslatesOpenAiRequest() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicReference<String> plaintext = new AtomicReference<>();
    server.setInferenceHandler(capturePlaintext(plaintext));
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, openAiRequest("secret-input"), null);

      JsonObject body = bodyOf(sealed);
      assertEquals("test-model", body.get("model").getAsString());
      assertTrue(body.getAsJsonObject("input").has("messages"));
      assertEquals("inference", body.getAsJsonObject("input").get("action").getAsString());

      post(sealed.request());
      assertEquals("secret-input", plaintext.get());
    } finally {
      server.stop();
    }
  }

  @Test
  public void encryptTranslatesAnthropicRequest() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicReference<String> plaintext = new AtomicReference<>();
    server.setInferenceHandler(capturePlaintext(plaintext));
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.ANTHROPIC_MESSAGES, anthropicRequest("secret-input"), null);

      post(sealed.request());
      assertEquals("secret-input", plaintext.get());
    } finally {
      server.stop();
    }
  }

  @Test
  public void streamRequestAdvertisesSse() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);

      assertEquals("text/event-stream", sealed.request().getHeaders().get("Accept").get(0));
      assertEquals("enable", sealed.request().getHeaders().get("X-DashScope-SSE").get(0));
      assertTrue(bodyOf(sealed).getAsJsonObject("parameters").get("stream").getAsBoolean());
    } finally {
      server.stop();
    }
  }

  @Test
  public void nativeStreamingDefaultsIncludeUsage() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);

      JsonObject parameters = bodyOf(sealed).getAsJsonObject("parameters");
      assertTrue(parameters.get("stream").getAsBoolean());
      assertTrue(
          parameters.getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "native streams must request usage like the interceptor and JSON client");
    } finally {
      server.stop();
    }
  }

  @Test
  public void translatedStreamingKeepsExplicitStreamOptions() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION,
              openAiStreamingRequest("streamed", false),
              null);

      JsonObject parameters = bodyOf(sealed).getAsJsonObject("parameters");
      assertTrue(parameters.get("stream").getAsBoolean());
      assertFalse(
          parameters.getAsJsonObject("stream_options").get("include_usage").getAsBoolean(),
          "an explicit object-valued stream_options must not be overwritten");
      assertEquals("text/event-stream", sealed.request().getHeaders().get("Accept").get(0));
    } finally {
      server.stop();
    }
  }

  @Test
  public void rejectsNonBooleanStreamBeforeNegotiation() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      JsonObject body =
          JsonParser.parseString(openAiStreamingRequest("streamed", null)).getAsJsonObject();
      body.addProperty("stream", "yes");
      ValidationException error =
          assertThrows(
              ValidationException.class,
              () ->
                  engine.encrypt(
                      CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, body.toString(), null));
      assertEquals("stream must be a boolean", CmaasErrors.message(error));
      assertEquals(0, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void gatewayExtraHeadersOverrideDefaultsCaseInsensitively() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Map<String, List<String>> extra = new java.util.LinkedHashMap<>();
    extra.put("content-type", Collections.singletonList("application/vnd.test+json"));
    extra.put("X-Custom", java.util.Arrays.asList("one", "two"));
    try (CmaasEngine engine =
        CmaasEngine.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true)
                .setGatewayExtraHeaders(extra))) {
      engine.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), null);

      Map<String, List<String>> headers = sealed.request().getHeaders();
      assertEquals(
          Collections.singletonList("application/vnd.test+json"), headers.get("Content-Type"));
      assertEquals(java.util.Arrays.asList("one", "two"), headers.get("X-Custom"));
    } finally {
      server.stop();
    }
  }

  @Test
  public void missingProtocolFailsBeforeNegotiation() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      ValidationException error =
          assertThrows(
              ValidationException.class,
              () -> engine.encrypt(null, dashscopeRequest("x", false), null));
      assertEquals("protocol is required", CmaasErrors.message(error));
      assertEquals(0, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void differentModelCannotSealUnderExistingSession() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest first =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), null);
      ValidationException error =
          assertThrows(
              ValidationException.class,
              () ->
                  engine.encrypt(
                      first,
                      CmaasEngine.Protocol.DASHSCOPE,
                      dashscopeRequest("second", "other-model")));
      assertEquals("request model does not match session model", CmaasErrors.message(error));
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void closedHandleCannotBeReused() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), null);
      sealed.session().close();
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  engine.encrypt(
                      sealed, CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("again", false)));
      assertEquals("session handle is closed", CmaasErrors.message(error));
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptUnsealsNativeResponse() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      Reply reply = postReply(sealed.request());
      assertEquals(200, reply.status);

      String plaintext = engine.decrypt(sealed, reply.status, reply.headers, reply.body);
      JsonObject body = JsonParser.parseString(plaintext).getAsJsonObject();
      assertEquals("infer-1", body.get("request_id").getAsString());
      JsonObject choice =
          body.getAsJsonObject("output").getAsJsonArray("choices").get(0).getAsJsonObject();
      assertEquals(
          "echo:secret-input", choice.getAsJsonObject("message").get("content").getAsString());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptTranslatesOpenAiResponse() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, openAiRequest("secret-input"), null);
      Reply reply = postReply(sealed.request());

      String plaintext = engine.decrypt(sealed, reply.status, reply.headers, reply.body);
      JsonObject completion = JsonParser.parseString(plaintext).getAsJsonObject();
      assertEquals("chat.completion", completion.get("object").getAsString());
      JsonObject choice = completion.getAsJsonArray("choices").get(0).getAsJsonObject();
      assertEquals(
          "echo:secret-input", choice.getAsJsonObject("message").get("content").getAsString());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptTranslatesAnthropicResponse() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.ANTHROPIC_MESSAGES, anthropicRequest("secret-input"), null);
      Reply reply = postReply(sealed.request());

      String plaintext = engine.decrypt(sealed, reply.status, reply.headers, reply.body);
      JsonObject message = JsonParser.parseString(plaintext).getAsJsonObject();
      assertEquals("message", message.get("type").getAsString());
      assertEquals("test-model", message.get("model").getAsString());
      assertEquals(
          "echo:secret-input",
          message.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptErrorStatusThrowsApiStatusException() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendJson(
              exchange,
              422,
              "{\"code\":\"SessionKeyUnavailable\",\"message\":\"unknown session key\"}");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      Reply reply = postReply(sealed.request());
      assertEquals(422, reply.status);

      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () -> engine.decrypt(sealed, reply.status, reply.headers, reply.body));
      assertEquals(Integer.valueOf(422), error.getStatusCode());
      assertEquals("SessionKeyUnavailable", error.getCode());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptStreamDeliversNativeFrames() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      Reply reply = postReply(sealed.request());
      assertEquals(200, reply.status);

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);
      String output = feed(decryptor, reply.text());

      assertTrue(output.contains("hello"));
      assertFalse(output.contains("encrypted"));
      assertTrue(decryptor.isTerminated());
      assertTrue(decryptor.isBusinessComplete());
      assertNull(decryptor.terminalError());
      assertEquals("", decryptor.onLine("data: [DONE]"), "no output after termination");

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void droppedDecryptorsArePrunedOnNextCall() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("dropped", true), null);
      Set<WeakReference<?>> decryptors = decryptorsOf(engine);
      dropDecryptors(engine, sealed, 3);
      assertEquals(3, decryptors.size());
      for (int i = 0; i < 50 && decryptors.stream().anyMatch(r -> r.get() != null); i++) {
        System.gc();
        Thread.sleep(10);
      }
      assertTrue(
          decryptors.stream().allMatch(r -> r.get() == null), "dropped decryptors collected");

      CmaasEngine.SseDecryptor live = engine.decryptStream(sealed);

      assertEquals(1, decryptors.size(), "only the live decryptor stays tracked");
      live.close();
      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  private static void dropDecryptors(CmaasEngine engine, CmaasEngine.SealedRequest sealed, int n) {
    for (int i = 0; i < n; i++) {
      engine.decryptStream(sealed);
    }
  }

  @SuppressWarnings("unchecked")
  private static Set<WeakReference<?>> decryptorsOf(CmaasEngine engine) throws Exception {
    Field field = CmaasEngine.class.getDeclaredField("decryptors");
    field.setAccessible(true);
    return (Set<WeakReference<?>>) field.get(engine);
  }

  @Test
  public void decryptStreamTranslatesOpenAiFrames() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION,
              openAiStreamingRequest("streamed", null),
              null);
      Reply reply = postReply(sealed.request());

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed, reply.headers);
      String output = feed(decryptor, reply.text());

      assertTrue(output.contains("\"object\":\"chat.completion.chunk\""));
      assertTrue(output.contains("hello"));
      assertTrue(output.contains("data: [DONE]"));
      assertTrue(decryptor.isBusinessComplete());
      assertNull(decryptor.terminalError());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptStreamTranslatesAnthropicFrames() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.ANTHROPIC_MESSAGES, anthropicStreamingRequest("streamed"), null);
      Reply reply = postReply(sealed.request());

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed, reply.headers);
      String output = feed(decryptor, reply.text());

      assertTrue(output.contains("message_start"));
      assertTrue(output.contains("content_block_delta"));
      assertTrue(output.contains("hello"));
      assertTrue(output.contains("message_stop"));
      assertTrue(decryptor.isBusinessComplete());
      assertNull(decryptor.terminalError());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptStreamTerminatesWhenAnthropicToolConversionFails() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.ANTHROPIC_MESSAGES, anthropicStreamingRequest("streamed"), null);
      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);

      String output =
          decryptor.onLine(
              "data:"
                  + " {\"output\":{\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"call_1\"}]}}]}}");

      assertTrue(output.contains("event: error"), output);
      assertFalse(output.contains("event: message_stop"), output);
      assertTrue(decryptor.isTerminated());
      assertFalse(decryptor.isBusinessComplete());
      assertTrue(CmaasErrors.message(decryptor.terminalError()).contains("tool call index"));
      assertEquals("", decryptor.onLine("data: [DONE]"));
      assertEquals("", decryptor.finish());
      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptStreamClassifiesUnmarkedFramesOnErrorStatus() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, 401, "data: {\"code\":\"InvalidApiKey\",\"message\":\"bad key\"}\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      Reply reply = postReply(sealed.request());
      assertEquals(401, reply.status);

      CmaasEngine.SseDecryptor decryptor =
          engine.decryptStream(sealed, reply.status, reply.headers);
      String output = feed(decryptor, reply.text());

      Throwable error = decryptor.terminalError();
      assertTrue(error instanceof ApiStatusException, "an HTTP >= 400 stream is never a success");
      assertEquals(Integer.valueOf(401), ((ApiStatusException) error).getStatusCode());
      assertEquals("InvalidApiKey", ((ApiStatusException) error).getCode());
      assertTrue(output.contains("bad key"), "native consumers still read the raw error body");
      assertFalse(decryptor.isBusinessComplete());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void decryptStreamTruncationIsNotBusinessComplete() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "partial", null));
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      Reply reply = postReply(sealed.request());

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);
      String output = feed(decryptor, reply.text());

      assertTrue(output.contains("partial"));
      assertFalse(decryptor.isBusinessComplete(), "EOF before a terminal frame is a truncation");
      Throwable error = decryptor.terminalError();
      assertTrue(error instanceof ApiStatusException);
      assertTrue(CmaasErrors.message(error).contains("ended before completion"));

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  /** Builds a plaintext completion with one encrypted choice, as the gateway returns it. */
  private static JsonObject encryptedCompletion(byte[] sessionKey, String content) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    message.addProperty("content", ContentCrypto.encryptContent(content, sessionKey));
    JsonObject choice = new JsonObject();
    choice.addProperty("index", 0);
    choice.addProperty("finish_reason", "stop");
    choice.add("message", message);
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    JsonArray choices = new JsonArray();
    choices.add(choice);
    output.add("choices", choices);
    JsonObject body = new JsonObject();
    body.addProperty("request_id", "recovered-1");
    body.add("output", output);
    body.add("usage", new JsonObject());
    return body;
  }

  private static final String SESSION_KEY_UNAVAILABLE =
      "{\"code\":\"SessionKeyUnavailable\",\"message\":\"unknown session key\"}";

  @Test
  public void engineExampleRecognizesNullableV3Status() {
    assertFalse(CmaasEngineUsage.isStatus(null, 422));
    assertFalse(CmaasEngineUsage.isStatus(new IllegalStateException("local"), 422));
    for (Integer status : new Integer[] {null, 400, 422}) {
      ApiStatusException error =
          new ApiStatusException("failure", "SessionKeyUnavailable", status, null, null, null);
      assertEquals(Integer.valueOf(422).equals(status), CmaasEngineUsage.isStatus(error, 422));
    }
  }

  @Test
  public void engineUsesV3BaseUrlForNegotiationAndInference() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    String baseUrl =
        server.endpoint().substring(0, server.endpoint().length() - "/services".length());
    try (CmaasEngine engine =
        CmaasEngine.create(
            new Options()
                .setBaseUrl(baseUrl)
                .setApiKey("test-api-key")
                .setDisableTransparencyReport(true))) {
      engine.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      String output =
          CmaasEngineUsage.call(
              engine, CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, openAiRequest("hello"));
      assertTrue(output.contains("echo:"));
      assertEquals("/api/v1/services/aigc/text-generation/generation", server.lastRequestPath());
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineCopiesWorkspaceAndRegionOptions() throws Exception {
    Options options =
        new Options()
            .setWorkspace("copied-workspace")
            .setRegion("cn-hongkong")
            .setApiKey("test-api-key")
            .setDisableTransparencyReport(true);
    try (CmaasEngine engine = CmaasEngine.create(options)) {
      options.setWorkspace("changed-workspace").setRegion("cn-beijing");
      Field managerField = CmaasEngine.class.getDeclaredField("manager");
      managerField.setAccessible(true);
      Field endpointField = SessionManager.class.getDeclaredField("baseEndpoint");
      endpointField.setAccessible(true);
      assertEquals(
          "https://copied-workspace.cn-hongkong.maas.aliyuncs.com/api/v1/services",
          endpointField.get(managerField.get(engine)));
    }
  }

  @Test
  public void engineExampleRecoversAndResendsHttp422() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (calls.incrementAndGet() == 1) {
            RecoveryTestServer.sendJson(exchange, 422, SESSION_KEY_UNAVAILABLE);
          } else {
            RecoveryTestServer.sendJson(
                exchange, 200, Json.toJsonBytes(encryptedCompletion(sessionKey, "echo:again")));
          }
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      String output =
          CmaasEngineUsage.call(
              engine, CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, openAiRequest("secret"));
      assertTrue(output.contains("echo:again"));
      assertFalse(output.contains("SessionKeyUnavailable"));
      assertEquals(2, calls.get());
      assertEquals(2, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExampleRecoversEmbeddedSse422BeforeForwarding() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (calls.incrementAndGet() == 1) {
            RecoveryTestServer.sendSse(
                exchange,
                200,
                ":HTTP_STATUS/422\nevent: error\ndata: " + SESSION_KEY_UNAVAILABLE + "\n\n");
          } else {
            RecoveryTestServer.sendSse(
                exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          }
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      StringBuilder output = new StringBuilder();
      JsonObject request = JsonParser.parseString(openAiRequest("secret")).getAsJsonObject();
      request.addProperty("stream", true);
      CmaasEngineUsage.stream(
          engine, CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION, request.toString(), output::append);
      assertTrue(output.toString().contains("hello"));
      assertTrue(output.toString().contains("[DONE]"));
      assertFalse(output.toString().contains("SessionKeyUnavailable"));
      assertEquals(2, calls.get());
      assertEquals(2, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExampleRecoversHttp422ForStreamingRequest() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (calls.incrementAndGet() == 1) {
            RecoveryTestServer.sendJson(exchange, 422, SESSION_KEY_UNAVAILABLE);
          } else {
            RecoveryTestServer.sendSse(
                exchange, server.sseChunk(sessionKey, "hello", "stop") + "data: [DONE]\n\n");
          }
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      StringBuilder output = new StringBuilder();
      CmaasEngineUsage.stream(
          engine, CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret", true), output::append);
      assertTrue(output.toString().contains("hello"));
      assertFalse(output.toString().contains("SessionKeyUnavailable"));
      assertEquals(2, calls.get());
      assertEquals(2, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExampleStopsWhenRecoveryBudgetIsExhausted() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          calls.incrementAndGet();
          RecoveryTestServer.sendJson(exchange, 422, SESSION_KEY_UNAVAILABLE);
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  CmaasEngineUsage.call(
                      engine,
                      CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION,
                      openAiRequest("secret")));
      assertEquals(Integer.valueOf(422), error.getStatusCode());
      assertTrue(calls.get() > 1);
      assertTrue(calls.get() <= 10, "Engine recovery budget must bound resends");
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExampleReportsTruncatedStreamWithoutReplay() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          calls.incrementAndGet();
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "hello", null));
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      StringBuilder output = new StringBuilder();
      java.io.IOException error =
          assertThrows(
              java.io.IOException.class,
              () ->
                  CmaasEngineUsage.stream(
                      engine,
                      CmaasEngine.Protocol.DASHSCOPE,
                      dashscopeRequest("secret", true),
                      output::append));
      assertTrue(error.getCause().getMessage().contains("ended before completion"));
      assertTrue(output.toString().contains("hello"));
      assertEquals(1, calls.get());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExampleDoesNotReplayAfterForwardingBusinessContent() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          calls.incrementAndGet();
          RecoveryTestServer.sendSse(
              exchange,
              server.sseChunk(sessionKey, "hello", null)
                  + ":HTTP_STATUS/422\nevent: error\ndata: "
                  + SESSION_KEY_UNAVAILABLE
                  + "\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      StringBuilder output = new StringBuilder();
      CmaasEngineUsage.stream(
          engine, CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret", true), output::append);
      assertTrue(output.toString().contains("hello"));
      assertTrue(output.toString().contains("SessionKeyUnavailable"));
      assertEquals(1, calls.get());
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void engineExamplePropagatesHttpFailureWithoutRetry() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          calls.incrementAndGet();
          RecoveryTestServer.sendJson(exchange, 500, SESSION_KEY_UNAVAILABLE);
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  CmaasEngineUsage.call(
                      engine,
                      CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION,
                      openAiRequest("secret")));
      assertEquals(Integer.valueOf(500), error.getStatusCode());
      assertEquals(1, calls.get());
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverRekeysAndResealsOnSessionKeyUnavailable() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (calls.incrementAndGet() == 1) {
            RecoveryTestServer.sendJson(exchange, 422, SESSION_KEY_UNAVAILABLE);
            return true;
          }
          RecoveryTestServer.sendJson(
              exchange, 200, Json.toJsonBytes(encryptedCompletion(sessionKey, "echo:again")));
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      String failedKeyId = sealed.session().keyId();
      String failedBody = new String(sealed.request().getBody(), StandardCharsets.UTF_8);

      Reply reply = postReply(sealed.request());
      assertEquals(422, reply.status);
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () -> engine.decrypt(sealed, reply.status, reply.headers, reply.body));
      assertEquals("SessionKeyUnavailable", error.getCode());

      CmaasEngine.SealedRequest recovered =
          engine.recover(
              sealed, CmaasEngine.Protocol.DASHSCOPE, reply.status, reply.headers, reply.body);

      assertSame(sealed.session(), recovered.session(), "a rekey keeps the session handle");
      assertNotEquals(failedKeyId, recovered.session().keyId(), "recovery must rekey the session");
      assertNotEquals(
          failedBody, new String(recovered.request().getBody(), StandardCharsets.UTF_8));
      assertEquals(2, server.keyNegotiationCount(), "one negotiation each for encrypt and rekey");

      Reply resent = postReply(recovered.request());
      assertEquals(200, resent.status);
      String plaintext = engine.decrypt(recovered, resent.status, resent.headers, resent.body);
      assertTrue(plaintext.contains("echo:again"));

      recovered.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverRejectsNon422FailuresWithoutRekeying() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      int negotiations = server.keyNegotiationCount();

      // The error code is recoverable but the status is not 422: status gates recovery.
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  engine.recover(
                      sealed,
                      CmaasEngine.Protocol.DASHSCOPE,
                      500,
                      null,
                      SESSION_KEY_UNAVAILABLE.getBytes(StandardCharsets.UTF_8)));
      assertEquals(Integer.valueOf(500), error.getStatusCode());
      assertEquals(negotiations, server.keyNegotiationCount(), "no rekey for a non-422 failure");

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverRejectsMismatchedProtocolBeforeNegotiation() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      int negotiations = server.keyNegotiationCount();

      assertThrows(
          ValidationException.class,
          () ->
              engine.recover(
                  sealed,
                  CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION,
                  422,
                  null,
                  SESSION_KEY_UNAVAILABLE.getBytes(StandardCharsets.UTF_8)));
      assertEquals(negotiations, server.keyNegotiationCount());

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverStreamRekeysWhenNothingWasDelivered() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              200,
              ":HTTP_STATUS/422\nevent: error\n" + "data: " + SESSION_KEY_UNAVAILABLE + "\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      String failedKeyId = sealed.session().keyId();
      Reply reply = postReply(sealed.request());
      assertEquals(200, reply.status);

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);
      String output = feed(decryptor, reply.text());
      assertTrue(decryptor.isTerminated());
      assertFalse(decryptor.isBusinessComplete());
      ApiStatusException error = (ApiStatusException) decryptor.terminalError();
      assertEquals(Integer.valueOf(422), error.getStatusCode());
      assertTrue(
          output.contains("SessionKeyUnavailable"), "error frame is surfaced before recovery");

      CmaasEngine.SealedRequest recovered =
          engine.recover(sealed, CmaasEngine.Protocol.DASHSCOPE, decryptor);
      assertSame(sealed.session(), recovered.session());
      assertNotEquals(failedKeyId, recovered.session().keyId());

      decryptor.close();
      recovered.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverStreamRejectsReplayAfterContentWasDelivered() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange,
              200,
              server.sseChunk(sessionKey, "hello", null)
                  + ":HTTP_STATUS/422\nevent: error\n"
                  + "data: "
                  + SESSION_KEY_UNAVAILABLE
                  + "\n\n");
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      Reply reply = postReply(sealed.request());
      int negotiations = server.keyNegotiationCount();

      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);
      assertTrue(feed(decryptor, reply.text()).contains("hello"));
      ApiStatusException error = (ApiStatusException) decryptor.terminalError();
      assertEquals(Integer.valueOf(422), error.getStatusCode());

      ApiStatusException rejected =
          assertThrows(
              ApiStatusException.class,
              () -> engine.recover(sealed, CmaasEngine.Protocol.DASHSCOPE, decryptor));
      assertEquals(Integer.valueOf(422), rejected.getStatusCode());
      assertEquals(
          negotiations, server.keyNegotiationCount(), "a delivered stream is not replayed");

      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverExhaustsRekeysThenRenegotiatesAndFinallyFails() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendJson(exchange, 422, SESSION_KEY_UNAVAILABLE);
          return true;
        });
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest current =
          engine.encrypt(
              CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("secret-input", false), null);
      String initialSessionId = current.session().sessionId();
      int renegotiations = 0;
      ApiStatusException terminal = null;
      for (int attempt = 0; attempt < 12 && terminal == null; attempt++) {
        Reply reply = postReply(current.request());
        assertEquals(422, reply.status);
        try {
          CmaasEngine.SealedRequest next =
              engine.recover(
                  current, CmaasEngine.Protocol.DASHSCOPE, reply.status, reply.headers, reply.body);
          if (next.session() != current.session()) {
            renegotiations++;
          }
          current = next;
        } catch (ApiStatusException error) {
          terminal = error;
        }
      }

      assertEquals(CmaasEngine.MAX_RENEGOTIATIONS, renegotiations);
      assertNotEquals(initialSessionId, current.session().sessionId());
      assertEquals(Integer.valueOf(422), terminal.getStatusCode(), "the loop always terminates");
    } finally {
      server.stop();
    }
  }

  @Test
  public void recoverRequiresAFailedStream() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    try (CmaasEngine engine = engine(server)) {
      CmaasEngine.SealedRequest sealed =
          engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("streamed", true), null);
      CmaasEngine.SseDecryptor decryptor = engine.decryptStream(sealed);

      assertThrows(
          ValidationException.class,
          () -> engine.recover(sealed, CmaasEngine.Protocol.DASHSCOPE, decryptor));

      decryptor.close();
      sealed.session().close();
    } finally {
      server.stop();
    }
  }

  @Test
  public void closeRejectsLaterRequests() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasEngine engine = engine(server);
    try {
      engine.encrypt(CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("first", false), null);
      engine.close();

      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () ->
                  engine.encrypt(
                      CmaasEngine.Protocol.DASHSCOPE, dashscopeRequest("second", false), null));
      assertEquals("engine is closed", CmaasErrors.message(error));
      assertEquals(0, engine.sessionCount());
      assertEquals(0, engine.modelCount());
    } finally {
      server.stop();
    }
  }
}
