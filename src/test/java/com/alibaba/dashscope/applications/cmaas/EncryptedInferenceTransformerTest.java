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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentText;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasProtocol;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import okhttp3.Headers;
import okio.Buffer;
import org.junit.jupiter.api.Test;

/**
 * Direct unit tests for {@link EncryptedInferenceTransformer}, the transport-independent core
 * extracted from {@link CmaasInterceptor}: envelope encryption, response/error decryption,
 * wire-format error rebuilds and the streaming line decryptor.
 */
public class EncryptedInferenceTransformerTest {

  private static final SecureRandom RANDOM = new SecureRandom();

  private static byte[] newSessionKey() {
    byte[] key = new byte[32];
    RANDOM.nextBytes(key);
    return key;
  }

  private static String encrypt(String plaintext, byte[] sessionKey) {
    return ContentCrypto.encryptContent(plaintext, sessionKey);
  }

  private static JsonObject parse(String json) {
    return JsonParser.parseString(json).getAsJsonObject();
  }

  private static byte[] utf8(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static String drain(EncryptedInferenceTransformer.StreamLineDecryptor decryptor) {
    Buffer sink = new Buffer();
    long n = decryptor.drain(sink, Long.MAX_VALUE);
    assertEquals(sink.size(), n);
    return sink.readUtf8();
  }

  private static int count(String body, String needle) {
    return body.split(java.util.regex.Pattern.quote(needle), -1).length - 1;
  }

  /** A CMSaaS SSE inference frame carrying one choice with encrypted content. */
  private static JsonObject inferenceFrame(byte[] sessionKey, String content, String finishReason) {
    JsonObject delta = new JsonObject();
    delta.addProperty("role", "assistant");
    delta.addProperty("content", encrypt(content, sessionKey));
    JsonObject choice = new JsonObject();
    choice.addProperty("index", 0);
    choice.add("delta", delta);
    if (finishReason != null) {
      choice.addProperty("finish_reason", finishReason);
    }
    JsonArray choices = new JsonArray();
    choices.add(choice);
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", CmaasProtocol.CURRENT_PROTOCOL_VERSION);
    output.add("choices", choices);
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "req-frame");
    frame.add("output", output);
    return frame;
  }

  // ------------------------------------------------------------------
  // Request upgrade
  // ------------------------------------------------------------------

  @Test
  public void encryptEnvelopeEncryptsAllowlistedFieldsOnly() {
    byte[] key = newSessionKey();
    JsonObject envelope =
        parse(
            "{\"model\":\"test-model\",\"task\":\"task-1\",\"unexpected\":\"drop\","
                + "\"input\":{\"model\":\"inner-model\",\"unknown\":true,"
                + "\"messages\":[{\"role\":\"user\",\"content\":\"hello\"}]},"
                + "\"parameters\":{\"temperature\":0.5,\"unknown_param\":1,\"stop\":[\"END\"]}}");

    JsonObject encrypted = EncryptedInferenceTransformer.encryptEnvelope(envelope, key, "sk-1");

    assertEquals("test-model", encrypted.get("model").getAsString());
    assertEquals("task-1", encrypted.get("task").getAsString());
    assertFalse(encrypted.has("unexpected"), "unknown top-level field must be dropped");

    JsonObject input = encrypted.getAsJsonObject("input");
    assertFalse(input.has("unknown"), "unknown input field must be dropped");
    assertFalse(input.has("model"), "input.model only feeds the allowlisted top-level model");
    assertEquals("sk-1", input.get("session_key_id").getAsString());
    assertEquals("inference", input.get("action").getAsString());
    assertEquals(CmaasProtocol.CURRENT_PROTOCOL_VERSION, input.get("protocol_version").getAsInt());

    JsonObject message = input.getAsJsonArray("messages").get(0).getAsJsonObject();
    String ciphertext = message.get("content").getAsString();
    assertFalse(ciphertext.contains("hello"), "message content must be encrypted");
    assertEquals("hello", ContentCrypto.decryptContent(ciphertext, key));

    JsonObject params = encrypted.getAsJsonObject("parameters");
    assertEquals(0.5, params.get("temperature").getAsDouble());
    assertFalse(params.has("unknown_param"), "unknown parameter must be dropped");
    assertTrue(
        params.get("stop").getAsJsonPrimitive().isString(), "stop is an encrypted parameter");
    assertEquals("[\"END\"]", ContentCrypto.decryptContent(params.get("stop").getAsString(), key));

    JsonObject originalMessage =
        envelope.getAsJsonObject("input").getAsJsonArray("messages").get(0).getAsJsonObject();
    assertEquals("hello", originalMessage.get("content").getAsString(), "input must be untouched");
  }

  @Test
  public void encryptEnvelopeDropsNonFunctionMessageToolCalls() {
    byte[] key = newSessionKey();
    JsonObject envelope =
        parse(
            "{\"model\":\"test-model\",\"input\":{\"messages\":[{\"role\":\"assistant\","
                + "\"tool_calls\":[{\"type\":\"custom\",\"id\":\"do-not-forward\"},"
                + "{\"type\":\"function\",\"id\":\"kept\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]}]}}");
    JsonObject encrypted = EncryptedInferenceTransformer.encryptEnvelope(envelope, key, "sk");
    JsonArray calls =
        encrypted
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("tool_calls");
    assertEquals(1, calls.size());
    JsonObject call = calls.get(0).getAsJsonObject();
    assertEquals("kept", call.get("id").getAsString());
    assertEquals(
        "lookup",
        ContentCrypto.decryptContent(
            call.getAsJsonObject("function").get("name").getAsString(), key));
    assertFalse(encrypted.toString().contains("do-not-forward"));
    assertEquals(
        2,
        envelope
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("tool_calls")
            .size());
  }

  @Test
  public void encryptOutboundMessagesDoesNotSerializeCacheControlSubclassPlaintext() {
    byte[] key = newSessionKey();
    ExtendedCacheControl cache = new ExtendedCacheControl();
    cache.setType("ephemeral");
    cache.setTtl("3600");
    MessageContentText text =
        MessageContentText.builder().text("outbound-body-secret").cacheControl(cache).build();
    Message message =
        Message.builder()
            .role("user")
            .content("parent-message-secret")
            .contents(Collections.singletonList(text))
            .build();
    cache.parent = message;

    String wire =
        Json.toJson(Inference.encryptOutboundMessages(Collections.singletonList(message), key));
    assertFalse(wire.contains("privatePrompt"));
    assertFalse(wire.contains("cache-control-secret"));
    assertFalse(wire.contains("parent"));
    assertFalse(wire.contains("outbound-body-secret"));
    JsonObject part =
        JsonParser.parseString(wire)
            .getAsJsonArray()
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("content")
            .get(0)
            .getAsJsonObject();
    assertEquals(
        parse("{\"type\":\"ephemeral\",\"ttl\":\"3600\"}"), part.getAsJsonObject("cache_control"));
    assertEquals(
        "outbound-body-secret", ContentCrypto.decryptContent(part.get("text").getAsString(), key));
    assertEquals("outbound-body-secret", text.getText());
    assertEquals("parent-message-secret", message.getContent());
  }

  private static class ExtendedCacheControl extends MessageContentText.CacheControl {
    private String privatePrompt = "cache-control-secret";
    private Message parent;
  }

  @Test
  public void encryptEnvelopeFallsBackToInputModelAndValidatesShape() {
    byte[] key = newSessionKey();
    JsonObject envelope =
        parse(
            "{\"input\":{\"model\":\"inner-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}}");
    JsonObject encrypted = EncryptedInferenceTransformer.encryptEnvelope(envelope, key, "sk");
    assertEquals("inner-model", encrypted.get("model").getAsString());

    assertThrows(
        ValidationException.class,
        () -> EncryptedInferenceTransformer.encryptEnvelope(new JsonObject(), key, "sk"));
    assertThrows(
        ValidationException.class,
        () -> EncryptedInferenceTransformer.encryptEnvelope(parse("{\"input\":{}}"), key, "sk"));
    assertThrows(
        ValidationException.class,
        () ->
            EncryptedInferenceTransformer.encryptEnvelope(
                parse("{\"input\":{\"messages\":{}}}"), key, "sk"));
  }

  // ------------------------------------------------------------------
  // Response decryption
  // ------------------------------------------------------------------

  @Test
  public void decryptOutputDecryptsMessageDeltaAndReasoning() {
    byte[] key = newSessionKey();
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    message.addProperty("content", encrypt("hello", key));
    message.addProperty("reasoning_content", encrypt("think", key));
    message.addProperty("reasoning", encrypt("inner", key));
    JsonObject delta = new JsonObject();
    delta.addProperty("content", encrypt("delta-text", key));
    JsonObject choice = new JsonObject();
    choice.addProperty("index", 0);
    choice.add("message", message);
    choice.add("delta", delta);
    JsonArray choices = new JsonArray();
    choices.add(choice);
    JsonObject output = new JsonObject();
    output.add("choices", choices);

    JsonObject decrypted =
        EncryptedInferenceTransformer.decryptOutput(output, key).getAsJsonObject();
    JsonObject decryptedChoice = decrypted.getAsJsonArray("choices").get(0).getAsJsonObject();
    JsonObject decryptedMessage = decryptedChoice.getAsJsonObject("message");
    assertEquals("hello", decryptedMessage.get("content").getAsString());
    assertEquals("think", decryptedMessage.get("reasoning_content").getAsString());
    assertEquals("inner", decryptedMessage.get("reasoning").getAsString());
    assertEquals(
        "delta-text", decryptedChoice.getAsJsonObject("delta").get("content").getAsString());
  }

  @Test
  public void decryptInferenceBodyRebuildsNativeAndOpenAiViews() throws IOException {
    byte[] key = newSessionKey();
    String body =
        "{\"request_id\":\"req-1\",\"output\":{\"choices\":[{\"index\":0,"
            + "\"message\":{\"role\":\"assistant\",\"content\":\""
            + encrypt("hello", key)
            + "\"}}]}}";

    JsonObject nativeView =
        parse(
            new String(
                EncryptedInferenceTransformer.decryptInferenceBody(
                    utf8(body), key, null, null, null),
                StandardCharsets.UTF_8));
    assertEquals(
        "hello",
        nativeView
            .getAsJsonObject("output")
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("message")
            .get("content")
            .getAsString());

    CmaasProtocolProxy.ParsedRequest openAi =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", false);
    JsonObject openAiView =
        parse(
            new String(
                EncryptedInferenceTransformer.decryptInferenceBody(
                    utf8(body), key, openAi, null, null),
                StandardCharsets.UTF_8));
    assertEquals("chat.completion", openAiView.get("object").getAsString());
    assertEquals(
        "hello",
        openAiView
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("message")
            .get("content")
            .getAsString());
  }

  @Test
  public void decryptInferenceBodyFailsClosedOnBrokenCiphertext() {
    byte[] key = newSessionKey();
    String body =
        "{\"output\":{\"choices\":[{\"index\":0,\"message\":{\"content\":\"bm90LWNpcGhlcnRleHQ=\"}}]}}";
    IOException error =
        assertThrows(
            IOException.class,
            () ->
                EncryptedInferenceTransformer.decryptInferenceBody(
                    utf8(body), key, null, null, null));
    assertNotNull(error.getCause());
  }

  // ------------------------------------------------------------------
  // Encrypted error bodies and wire-format rebuilds
  // ------------------------------------------------------------------

  @Test
  public void decryptHttpErrorBodyDecryptsPrefixedFields() throws IOException {
    byte[] key = newSessionKey();
    String prefix = Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX;
    JsonObject header = new JsonObject();
    header.addProperty("error_message", prefix + encrypt("header says no", key));
    JsonObject body = new JsonObject();
    body.addProperty("code", "InvalidParameter");
    body.addProperty("message", prefix + encrypt("backend says no", key));
    body.add("header", header);

    JsonObject decrypted =
        parse(
            new String(
                EncryptedInferenceTransformer.decryptHttpErrorBody(utf8(body.toString()), key),
                StandardCharsets.UTF_8));
    assertEquals("backend says no", decrypted.get("message").getAsString());
    assertEquals(
        "header says no", decrypted.getAsJsonObject("header").get("error_message").getAsString());
  }

  @Test
  public void decryptHttpErrorBodyPassesUnencryptedBodiesThrough() throws IOException {
    byte[] key = newSessionKey();
    byte[] plain = utf8("{\"code\":\"X\",\"message\":\"plain\"}");
    assertArrayEquals(plain, EncryptedInferenceTransformer.decryptHttpErrorBody(plain, key));

    byte[] notJson = utf8("upstream said no");
    assertArrayEquals(notJson, EncryptedInferenceTransformer.decryptHttpErrorBody(notJson, key));
  }

  @Test
  public void decryptHttpErrorBodyFailsClosedOnCorruptedCiphertext() {
    byte[] key = newSessionKey();
    String corrupted =
        Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX
            + Base64.getEncoder().encodeToString(utf8("short"));
    JsonObject body = new JsonObject();
    body.addProperty("message", corrupted);
    assertThrows(
        IOException.class,
        () -> EncryptedInferenceTransformer.decryptHttpErrorBody(utf8(body.toString()), key));
  }

  @Test
  public void openAiErrorJsonMapsStatusAndPrefersExplicitCode() {
    JsonObject auth = parse(EncryptedInferenceTransformer.openAiErrorJson(401, null, "bad key"));
    assertEquals("authentication_error", auth.getAsJsonObject("error").get("type").getAsString());
    assertEquals("invalid_api_key", auth.getAsJsonObject("error").get("code").getAsString());
    assertEquals("bad key", auth.getAsJsonObject("error").get("message").getAsString());
    assertTrue(auth.getAsJsonObject("error").get("param").isJsonNull());
    String id = auth.get("request_id").getAsString();
    assertEquals("chatcmpl-" + id, auth.get("id").getAsString());

    JsonObject validation =
        parse(EncryptedInferenceTransformer.openAiErrorJson(400, "InvalidParameter", ""));
    assertEquals(
        "invalid_request_error", validation.getAsJsonObject("error").get("type").getAsString());
    assertEquals("InvalidParameter", validation.getAsJsonObject("error").get("code").getAsString());
    assertEquals(
        "request failed", validation.getAsJsonObject("error").get("message").getAsString());

    JsonObject server =
        parse(EncryptedInferenceTransformer.openAiErrorJson(500, null, "oops", "req-1"));
    assertEquals("api_error", server.getAsJsonObject("error").get("type").getAsString());
    assertEquals("internal_error", server.getAsJsonObject("error").get("code").getAsString());
    assertEquals("req-1", server.get("request_id").getAsString());
    assertEquals("chatcmpl-req-1", server.get("id").getAsString());
  }

  @Test
  public void errorBodyRebuildsUseGatewayCodeAndRequestId() {
    byte[] gateway =
        utf8(
            "{\"code\":\"InvalidParameter\",\"message\":\"bad request\",\"request_id\":\"req-9\"}");

    JsonObject openAi =
        parse(
            new String(
                EncryptedInferenceTransformer.toOpenAiErrorBody(502, gateway, "header-id"),
                StandardCharsets.UTF_8));
    assertEquals("InvalidParameter", openAi.getAsJsonObject("error").get("code").getAsString());
    assertEquals("bad request", openAi.getAsJsonObject("error").get("message").getAsString());
    assertEquals("api_error", openAi.getAsJsonObject("error").get("type").getAsString());
    assertEquals("req-9", openAi.get("request_id").getAsString());
    assertEquals("chatcmpl-req-9", openAi.get("id").getAsString());

    JsonObject anthropic =
        parse(
            new String(
                EncryptedInferenceTransformer.toAnthropicErrorBody(400, gateway),
                StandardCharsets.UTF_8));
    assertEquals("error", anthropic.get("type").getAsString());
    assertEquals("InvalidParameter", anthropic.getAsJsonObject("error").get("type").getAsString());
    assertEquals("bad request", anthropic.getAsJsonObject("error").get("message").getAsString());
    assertEquals("req-9", anthropic.get("request_id").getAsString());
    assertEquals("msg_req-9", anthropic.get("id").getAsString());
  }

  // ------------------------------------------------------------------
  // Streaming line decryptor
  // ------------------------------------------------------------------

  @Test
  public void streamDecryptorPassesNativeFramesThroughVerbatim() throws IOException {
    byte[] key = newSessionKey();
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(key, null, null, Headers.of(), null);

    decryptor.onLine("event: result");
    decryptor.onLine("data: " + inferenceFrame(key, "hello", null));
    String out = drain(decryptor);

    assertTrue(out.contains("event: result\n"));
    assertTrue(out.contains("\"content\":\"hello\""), "native view decrypts in place");
    assertFalse(out.contains("data: [DONE]"), "native view leaves completion to the gateway");

    decryptor.onEof();
    assertEquals("", drain(decryptor));
    assertTrue(decryptor.isTerminated());
    assertFalse(decryptor.isBusinessComplete(), "EOF before a terminal frame is a truncation");
    assertTrue(
        CmaasErrors.message(decryptor.terminalError()).contains("ended before completion"),
        "an interrupted native stream must surface the truncation");
  }

  @Test
  public void openAiStreamTerminalFrameEmitsSingleDoneAndStops() throws IOException {
    byte[] key = newSessionKey();
    CmaasProtocolProxy.ParsedRequest openAi =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", true);
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(
            key, openAi, null, Headers.of(), null);

    decryptor.onLine("data: " + inferenceFrame(key, "hello", "stop"));
    String out = drain(decryptor);

    assertTrue(out.contains("\"content\":\"hello\""), "OpenAI view decrypts the chunk");
    assertEquals(1, count(out, "data: [DONE]"));
    assertTrue(decryptor.isTerminated());

    decryptor.onEof();
    assertEquals("", drain(decryptor), "a terminal frame must not get an EOF error tail");
  }

  @Test
  public void openAiStreamIncompleteEofEmitsInterruptedError() throws IOException {
    byte[] key = newSessionKey();
    CmaasProtocolProxy.ParsedRequest openAi =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", true);
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(
            key, openAi, null, Headers.of(), null);

    decryptor.onLine("data: " + inferenceFrame(key, "hello", null));
    assertTrue(drain(decryptor).contains("hello"));

    decryptor.onEof();
    String tail = drain(decryptor);
    assertTrue(tail.contains("HTTP stream ended before completion"));
    assertEquals(1, count(tail, "data: [DONE]"));
    assertTrue(decryptor.isTerminated());
  }

  @Test
  public void anthropicStreamTranslatesChunksAndCompletesAtDone() throws IOException {
    byte[] key = newSessionKey();
    AnthropicMessages.Parsed anthropic = new AnthropicMessages.Parsed(new JsonObject(), "m", false);
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(
            key, null, anthropic, Headers.of(), null);

    decryptor.onLine("data: " + inferenceFrame(key, "hello", null));
    String content = drain(decryptor);
    assertTrue(content.contains("event: message_start"));
    assertTrue(content.contains("event: content_block_delta"));
    assertTrue(content.contains("hello"));

    decryptor.onLine("data: [DONE]");
    String tail = drain(decryptor);
    assertTrue(tail.contains("event: message_delta"));
    assertTrue(tail.contains("event: message_stop"));
    assertTrue(decryptor.isTerminated());
    assertNull(decryptor.terminalError());
  }

  @Test
  public void anthropicStreamErrorFrameSurfacesTerminalError() throws IOException {
    byte[] key = newSessionKey();
    AnthropicMessages.Parsed anthropic = new AnthropicMessages.Parsed(new JsonObject(), "m", false);
    EncryptedInferenceTransformer.StreamLineDecryptor decryptor =
        new EncryptedInferenceTransformer.StreamLineDecryptor(
            key, null, anthropic, Headers.of(), null);

    JsonObject error = new JsonObject();
    error.addProperty("code", "InvalidParameter");
    error.addProperty(
        "message", Inference.ENCRYPTED_BACKEND_ERROR_STATUS_PREFIX + encrypt("boom", key));
    error.addProperty("request_id", "req-err");

    decryptor.onLine(":HTTP_STATUS/400");
    decryptor.onLine("data: " + error);

    assertTrue(decryptor.isTerminated());
    Throwable terminal = decryptor.terminalError();
    assertNotNull(terminal);
    assertTrue(terminal.getMessage().contains("boom"), "the encrypted error is decrypted");
  }
}
