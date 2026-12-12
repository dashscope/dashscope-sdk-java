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

package com.alibaba.dashscope.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link CmaasProtocolProxy} accepts plaintext OpenAI Chat Completions JSON and returns
 * decrypted OpenAI-format JSON (non-streaming and streaming), reusing the real SessionManager +
 * ECDH/AES-GCM stack against a local mock gateway.
 */
public class CmaasProtocolProxyTest {

  private static String openAiRequest(String content) {
    JsonObject msg = new JsonObject();
    msg.addProperty("role", "user");
    msg.addProperty("content", content);
    JsonArray messages = new JsonArray();
    messages.add(msg);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.add("messages", messages);
    body.addProperty("max_tokens", 128);
    body.addProperty("temperature", 0.7);
    return body.toString();
  }

  private static CmaasProtocolProxy client(RecoveryTestServer server) {
    Client typed =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    typed.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    return new CmaasProtocolProxy(typed);
  }

  @Test
  public void errorEnvelopesPreserveMetadataThroughWrappers() {
    ApiStatusException upstream = CmaasErrors.of(429, "Throttling", "rate limited", "req-429");
    for (Throwable error :
        new Throwable[] {
          upstream,
          new RuntimeException("wrapped", upstream),
          CmaasErrors.of("wrapped", upstream)
        }) {
      assertEquals(429, CmaasProtocolProxy.anthropicErrorStatus(error));
      assertEquals(429, CmaasErrors.statusFrom(error, 502));
      JsonObject openAi =
          JsonParser.parseString(CmaasProtocolProxy.toOpenAiErrorJson(error, "fallback"))
              .getAsJsonObject();
      assertEquals("req-429", openAi.get("request_id").getAsString());
      assertEquals("Throttling", openAi.getAsJsonObject("error").get("code").getAsString());
      assertEquals("rate_limit_error", openAi.getAsJsonObject("error").get("type").getAsString());
      JsonObject anthropic =
          JsonParser.parseString(CmaasProtocolProxy.toAnthropicErrorJson(error, "fallback"))
              .getAsJsonObject();
      assertEquals("req-429", anthropic.get("request_id").getAsString());
      assertEquals("Throttling", anthropic.getAsJsonObject("error").get("type").getAsString());
    }
    assertEquals(400, CmaasErrors.statusFrom(new ValidationException("invalid"), 502));
    assertEquals(502, CmaasErrors.statusFrom(new IOException("unknown"), 502));
    assertEquals(502, CmaasErrors.statusFrom(CmaasErrors.of(999, null, "invalid", null), 502));
  }

  @Test
  public void chatReturnsOpenAiCompletion() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      String resp = c.openAiChatCompletion(openAiRequest("secret-input"));
      JsonObject parsed = JsonParser.parseString(resp).getAsJsonObject();

      assertEquals("chat.completion", parsed.get("object").getAsString());
      assertEquals("test-model", parsed.get("model").getAsString());
      assertEquals("infer-1", parsed.get("id").getAsString());
      assertTrue(parsed.get("created").getAsLong() > 0, "created should be epoch seconds");

      String content =
          parsed
              .getAsJsonArray("choices")
              .get(0)
              .getAsJsonObject()
              .getAsJsonObject("message")
              .get("content")
              .getAsString();
      assertEquals("echo:secret-input", content, "content should be decrypted: " + resp);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void conversionDropsUnknownChatTemplateKwargs() {
    JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    JsonObject kwargs = new JsonObject();
    kwargs.addProperty("unknown_private_kwarg", "SECRET-KWARG-VALUE");
    body.add("chat_template_kwargs", kwargs);

    JsonObject envelope = CmaasProtocolProxy.parseRequest(body.toString(), false).envelope;
    JsonObject parameters = envelope.getAsJsonObject("parameters");

    // chat_template_kwargs travels in plaintext, so the conversion itself must drop unknown
    // fields: relying on a later sanitizer would leave the bypass one refactor away.
    assertFalse(
        parameters.has("chat_template_kwargs"),
        "unknown-only kwargs must not survive conversion: " + parameters);
    assertFalse(envelope.toString().contains("SECRET-KWARG-VALUE"), envelope.toString());

    // An allowlisted sibling still gets through, alone.
    JsonObject mixed = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    JsonObject mixedKwargs = new JsonObject();
    mixedKwargs.addProperty("enable_thinking", true);
    mixedKwargs.addProperty("unknown_private_kwarg", "SECRET-KWARG-VALUE");
    mixed.add("chat_template_kwargs", mixedKwargs);

    JsonObject mixedParameters =
        CmaasProtocolProxy.parseRequest(mixed.toString(), false)
            .envelope
            .getAsJsonObject("parameters")
            .getAsJsonObject("chat_template_kwargs");
    assertEquals(1, mixedParameters.size(), mixedParameters.toString());
    assertTrue(mixedParameters.get("enable_thinking").getAsBoolean());
  }

  @Test
  public void topLevelEnableThinkingStillMergesAfterUnknownKwargsDropped() {
    JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    body.addProperty("enable_thinking", true);
    JsonObject kwargs = new JsonObject();
    kwargs.addProperty("unknown_private_kwarg", "SECRET-KWARG-VALUE");
    body.add("chat_template_kwargs", kwargs);

    JsonObject parameters =
        CmaasProtocolProxy.parseRequest(body.toString(), false)
            .envelope
            .getAsJsonObject("parameters");

    // Dropping the unknown-only bag must not stop the top-level flag from being merged back in.
    JsonObject sent = parameters.getAsJsonObject("chat_template_kwargs");
    assertEquals(1, sent.size(), sent.toString());
    assertTrue(sent.get("enable_thinking").getAsBoolean());
  }

  @Test
  public void conflictingEnableThinkingStillRejected() {
    JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    body.addProperty("enable_thinking", false);
    JsonObject kwargs = new JsonObject();
    kwargs.addProperty("enable_thinking", true);
    body.add("chat_template_kwargs", kwargs);

    ValidationException error =
        assertThrows(
            ValidationException.class,
            () -> CmaasProtocolProxy.parseRequest(body.toString(), false));
    assertTrue(
        error.getMessage().contains("conflicts"), error.getMessage());
  }

  @Test
  public void thinkingKwargIsAllowlistedOnTheOpenAiPath() throws Exception {
    // Go's openai-proxy copies the caller's kwargs bag key-for-key, and Go's Anthropic proxy relies
    // on the "thinking" alias reaching the backend. Both aliases stay allowlisted here while
    // everything else is still dropped.
    JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    JsonObject kwargs = new JsonObject();
    kwargs.addProperty("thinking", false);
    kwargs.addProperty("unknown_private_kwarg", "SECRET-KWARG-VALUE");
    body.add("chat_template_kwargs", kwargs);

    JsonObject sent =
        CmaasProtocolProxy.parseRequest(body.toString(), false)
            .envelope
            .getAsJsonObject("parameters")
            .getAsJsonObject("chat_template_kwargs");
    assertEquals(1, sent.size(), sent.toString());
    assertFalse(sent.get("thinking").getAsBoolean());

    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      c.openAiChatCompletion(body.toString());
      String wire = server.lastRequestBodyString();
      assertTrue(wire.contains("\"thinking\":false"), wire);
      assertFalse(wire.contains("SECRET-KWARG-VALUE"), wire);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void unknownChatTemplateKwargsNeverReachTheWire() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
      JsonObject kwargs = new JsonObject();
      kwargs.addProperty("unknown_private_kwarg", "SECRET-KWARG-VALUE");
      body.add("chat_template_kwargs", kwargs);

      c.openAiChatCompletion(body.toString());

      String wire = server.lastRequestBodyString();
      assertFalse(wire.contains("unknown_private_kwarg"), wire);
      assertFalse(wire.contains("SECRET-KWARG-VALUE"), wire);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamEmitsOpenAiChunks() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String c1 = server.sseChunk(sessionKey, "hello ", null);
          String c2 = server.sseChunk(sessionKey, "world", "stop");
          RecoveryTestServer.sendSse(exchange, c1 + c2 + "data: [DONE]\n\n");
          return true;
        });
    CmaasProtocolProxy c = client(server);
    try {
      StringBuilder assembled = new StringBuilder();
      String[] finishReason = {null};
      c.openAiChatCompletionStream(openAiRequest("hi"))
          .blockingForEach(
              chunk -> {
                JsonObject parsed = JsonParser.parseString(chunk).getAsJsonObject();
                assertEquals("chat.completion.chunk", parsed.get("object").getAsString());
                assertEquals("test-model", parsed.get("model").getAsString());
                if (parsed.getAsJsonArray("choices").size() == 0) {
                  assertEquals(0, parsed.getAsJsonObject("usage").get("total_tokens").getAsInt());
                  return;
                }
                JsonObject choice = parsed.getAsJsonArray("choices").get(0).getAsJsonObject();
                JsonObject delta = choice.getAsJsonObject("delta");
                if (delta.has("content") && !delta.get("content").isJsonNull()) {
                  assembled.append(delta.get("content").getAsString());
                }
                if (choice.has("finish_reason") && !choice.get("finish_reason").isJsonNull()) {
                  finishReason[0] = choice.get("finish_reason").getAsString();
                }
              });
      // The stream completed normally (blockingForEach returns without throwing).
      assertEquals("hello world", assembled.toString(), "chunks should decrypt and assemble");
      assertEquals("stop", finishReason[0], "last chunk should carry finish_reason");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void chatRejectsMissingMessages() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject body = new JsonObject();
      body.addProperty("model", "test-model");
      try {
        c.openAiChatCompletion(body.toString());
        assertTrue(false, "should reject a request without messages");
      } catch (ApiStatusException expected) {
        assertTrue(expected instanceof ValidationException);
        assertEquals(Integer.valueOf(400), expected.getStatusCode());
        assertEquals("InvalidParameter", expected.getCode());
        assertTrue(
            expected.getMessage().contains("messages"),
            "error should mention messages: " + expected.getMessage());
      }
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamRejectsMissingMessagesSynchronouslyWithBadRequestStatus() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject body = new JsonObject();
      body.addProperty("model", "test-model");
      body.addProperty("message", "misspelled messages field");
      body.addProperty("stream", true);
      try {
        c.openAiChatCompletionStream(body.toString());
        assertTrue(false, "should reject a streaming request without messages before opening SSE");
      } catch (ValidationException expected) {
        assertEquals(Integer.valueOf(400), expected.getStatusCode());
        assertEquals("InvalidParameter", expected.getCode());
        assertTrue(
            expected.getMessage().contains("messages"),
            "error should mention messages: " + expected.getMessage());
      }
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void dashScopePassthroughReturnsDecryptedJson() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject msg = new JsonObject();
      msg.addProperty("role", "user");
      msg.addProperty("content", "secret-input");
      JsonArray messages = new JsonArray();
      messages.add(msg);
      JsonObject input = new JsonObject();
      input.add("messages", messages);
      JsonObject body = new JsonObject();
      body.addProperty("model", "test-model");
      body.add("input", input);
      String resp = c.dashScope(body.toString());
      assertTrue(
          resp.contains("echo:secret-input"),
          "envelope passthrough should decrypt via the shared engine: " + resp);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void affinityHeadersPinSessions() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      java.util.Map<String, String> lane1 =
          java.util.Collections.singletonMap("X-Claude-Code-Session-Id", "s1");
      c.openAiChatCompletion(openAiRequest("one"), lane1);
      c.openAiChatCompletion(openAiRequest("two"), lane1);
      assertEquals(1, server.keyNegotiationCount(), "same affinity header must reuse one session");

      java.util.Map<String, String> lane2 =
          java.util.Collections.singletonMap("X-Claude-Code-Session-Id", "s2");
      c.openAiChatCompletion(openAiRequest("three"), lane2);
      assertEquals(
          2, server.keyNegotiationCount(), "a different affinity must negotiate a new session");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void legacyFunctionsAreConvertedEncryptedAndUnknownFieldsAreDropped() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject function = new JsonObject();
      function.addProperty("name", "private_lookup");
      function.addProperty("description", "SENSITIVE_FUNCTION_DESCRIPTION");
      function.add("parameters", new JsonObject());
      function.addProperty("unknown_function_field", "MUST_BE_DROPPED");
      JsonArray functions = new JsonArray();
      functions.add(function);

      JsonObject functionCall = new JsonObject();
      functionCall.addProperty("name", "private_lookup");
      JsonObject request = JsonParser.parseString(openAiRequest("hello")).getAsJsonObject();
      request.add("functions", functions);
      request.add("function_call", functionCall);
      request.addProperty("unknown_secret_extension", "MUST_NOT_LEAVE_PROCESS");

      c.openAiChatCompletion(request.toString());

      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      JsonObject parameters = wire.getAsJsonObject("parameters");
      assertFalse(parameters.has("functions"));
      assertFalse(parameters.has("function_call"));
      assertFalse(parameters.has("unknown_secret_extension"));
      assertTrue(parameters.get("tools").isJsonPrimitive(), "tools must be encrypted");
      assertTrue(parameters.get("tool_choice").isJsonPrimitive(), "tool_choice must be encrypted");

      byte[] key = lastSessionKey(server);
      String toolsPlaintext =
          ContentCrypto.decryptContent(parameters.get("tools").getAsString(), key);
      String choicePlaintext =
          ContentCrypto.decryptContent(parameters.get("tool_choice").getAsString(), key);
      assertTrue(toolsPlaintext.contains("SENSITIVE_FUNCTION_DESCRIPTION"));
      assertTrue(toolsPlaintext.contains("private_lookup"));
      assertFalse(toolsPlaintext.contains("unknown_function_field"));
      assertFalse(toolsPlaintext.contains("MUST_BE_DROPPED"));
      assertTrue(choicePlaintext.contains("private_lookup"));
      String rawWire = wire.toString();
      assertFalse(rawWire.contains("SENSITIVE_FUNCTION_DESCRIPTION"));
      assertFalse(rawWire.contains("MUST_NOT_LEAVE_PROCESS"));
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void legacyFunctionResponseIsMappedBackToFunctionCall() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject function = new JsonObject();
          function.addProperty("name", ContentCrypto.encryptContent("lookup", sessionKey));
          function.addProperty("arguments", ContentCrypto.encryptContent("{\"id\":1}", sessionKey));
          JsonObject toolCall = new JsonObject();
          toolCall.addProperty("id", "call-1");
          toolCall.addProperty("type", "function");
          toolCall.add("function", function);
          JsonArray toolCalls = new JsonArray();
          toolCalls.add(toolCall);
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", "");
          message.add("tool_calls", toolCalls);
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "tool_calls");
          choice.add("message", message);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject response = new JsonObject();
          response.addProperty("request_id", "legacy-response");
          response.add("output", output);
          response.add("usage", new JsonObject());
          byte[] body = response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject request = JsonParser.parseString(openAiRequest("hello")).getAsJsonObject();
      JsonObject function = new JsonObject();
      function.addProperty("name", "lookup");
      function.add("parameters", new JsonObject());
      JsonArray functions = new JsonArray();
      functions.add(function);
      request.add("functions", functions);
      request.addProperty("function_call", "auto");

      JsonObject response =
          JsonParser.parseString(c.openAiChatCompletion(request.toString())).getAsJsonObject();
      JsonObject choice = response.getAsJsonArray("choices").get(0).getAsJsonObject();
      JsonObject responseMessage = choice.getAsJsonObject("message");
      assertFalse(responseMessage.has("tool_calls"));
      assertEquals(
          "lookup", responseMessage.getAsJsonObject("function_call").get("name").getAsString());
      assertEquals(
          "{\"id\":1}",
          responseMessage.getAsJsonObject("function_call").get("arguments").getAsString());
      assertEquals("function_call", choice.get("finish_reason").getAsString());
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void everySensitiveOpenAiFieldIsEncryptedOnTheWire() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonArray messages = new JsonArray();
      JsonObject system = new JsonObject();
      system.addProperty("role", "system");
      system.addProperty("content", "private-system-text");
      messages.add(system);

      JsonObject assistant = new JsonObject();
      assistant.addProperty("role", "assistant");
      assistant.addProperty("content", "private-assistant-text");
      assistant.addProperty("reasoning_content", "private-reasoning-text");
      JsonObject historyFunction = new JsonObject();
      historyFunction.addProperty("name", "private-history-name");
      historyFunction.addProperty("arguments", "private-history-arguments");
      historyFunction.addProperty("unknown", "drop-history-unknown");
      JsonObject historyCall = new JsonObject();
      historyCall.addProperty("id", "call-public-id");
      historyCall.addProperty("type", "function");
      historyCall.add("function", historyFunction);
      JsonArray historyCalls = new JsonArray();
      historyCalls.add(historyCall);
      assistant.add("tool_calls", historyCalls);
      messages.add(assistant);

      JsonObject textPart = new JsonObject();
      textPart.addProperty("type", "text");
      textPart.addProperty("text", "private-multimodal-text");
      textPart.addProperty("unknown", "drop-part-unknown");
      JsonObject image = new JsonObject();
      image.addProperty("url", "data:image/png;base64,cHJpdmF0ZS1pbWFnZQ==");
      image.addProperty("detail", "auto");
      image.addProperty("unknown", "drop-image-unknown");
      JsonObject imagePart = new JsonObject();
      imagePart.addProperty("type", "image_url");
      imagePart.add("image_url", image);
      JsonArray contentParts = new JsonArray();
      contentParts.add(textPart);
      contentParts.add(imagePart);
      JsonObject user = new JsonObject();
      user.addProperty("role", "user");
      user.add("content", contentParts);
      messages.add(user);

      JsonObject toolFunction = new JsonObject();
      toolFunction.addProperty("name", "private-tool-name");
      toolFunction.addProperty("description", "private-tool-description");
      JsonObject schema = new JsonObject();
      schema.addProperty("private_schema_marker", "private-schema-value");
      toolFunction.add("parameters", schema);
      toolFunction.addProperty("unknown_tool_field", "drop-tool-unknown");
      JsonObject tool = new JsonObject();
      tool.addProperty("type", "function");
      tool.add("function", toolFunction);
      JsonArray tools = new JsonArray();
      tools.add(tool);

      JsonObject toolChoiceFunction = new JsonObject();
      toolChoiceFunction.addProperty("name", "private-tool-name");
      JsonObject toolChoice = new JsonObject();
      toolChoice.addProperty("type", "function");
      toolChoice.add("function", toolChoiceFunction);
      JsonObject responseFormat = new JsonObject();
      responseFormat.addProperty("type", "text");
      responseFormat.addProperty("private_schema_marker", "private-response-format");
      JsonArray stop = new JsonArray();
      stop.add("private-stop-sequence");

      JsonObject request = new JsonObject();
      request.addProperty("model", "test-model");
      request.add("messages", messages);
      request.add("tools", tools);
      request.add("tool_choice", toolChoice);
      request.add("response_format", responseFormat);
      request.add("stop", stop);
      request.addProperty("unknown_top_level", "drop-top-level-unknown");
      JsonObject kwargs = new JsonObject();
      kwargs.addProperty("unknown_private_kwarg", "drop-kwarg-unknown");
      request.add("chat_template_kwargs", kwargs);

      c.openAiChatCompletion(request.toString());

      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      String wireJson = wire.toString();
      String[] forbiddenPlaintext = {
        "private-system-text",
        "private-assistant-text",
        "private-reasoning-text",
        "private-history-name",
        "private-history-arguments",
        "private-multimodal-text",
        "cHJpdmF0ZS1pbWFnZQ==",
        "private-tool-name",
        "private-tool-description",
        "private-schema-value",
        "private-response-format",
        "private-stop-sequence",
        "drop-top-level-unknown",
        "drop-kwarg-unknown",
        "drop-history-unknown",
        "drop-part-unknown",
        "drop-image-unknown",
        "drop-tool-unknown"
      };
      for (String plaintext : forbiddenPlaintext) {
        assertFalse(wireJson.contains(plaintext), "plaintext leaked on wire: " + plaintext);
      }

      byte[] key = lastSessionKey(server);
      JsonArray wireMessages = wire.getAsJsonObject("input").getAsJsonArray("messages");
      assertEquals(
          "private-system-text",
          ContentCrypto.decryptContent(
              wireMessages.get(0).getAsJsonObject().get("content").getAsString(), key));
      JsonObject wireAssistant = wireMessages.get(1).getAsJsonObject();
      assertEquals(
          "private-reasoning-text",
          ContentCrypto.decryptContent(wireAssistant.get("reasoning_content").getAsString(), key));
      JsonObject wireHistoryFunction =
          wireAssistant
              .getAsJsonArray("tool_calls")
              .get(0)
              .getAsJsonObject()
              .getAsJsonObject("function");
      assertEquals(
          "private-history-name",
          ContentCrypto.decryptContent(wireHistoryFunction.get("name").getAsString(), key));
      assertEquals(
          "private-history-arguments",
          ContentCrypto.decryptContent(wireHistoryFunction.get("arguments").getAsString(), key));

      JsonArray wireParts = wireMessages.get(2).getAsJsonObject().getAsJsonArray("content");
      assertEquals(
          "private-multimodal-text",
          ContentCrypto.decryptContent(
              wireParts.get(0).getAsJsonObject().get("text").getAsString(), key));
      assertEquals(
          "data:image/png;base64,cHJpdmF0ZS1pbWFnZQ==",
          ImageOffloadTest.decryptImage(
              wireParts
                  .get(1)
                  .getAsJsonObject()
                  .getAsJsonObject("image_url")
                  .get("url")
                  .getAsString(),
              key));

      JsonObject wireParameters = wire.getAsJsonObject("parameters");
      assertFalse(wireParameters.has("unknown_top_level"));
      // Unknown chat_template_kwargs are dropped; with no allowlisted kwarg left the whole
      // (plaintext) object is omitted from the wire.
      assertFalse(
          wireParameters.has("chat_template_kwargs")
              && wireParameters
                  .getAsJsonObject("chat_template_kwargs")
                  .has("unknown_private_kwarg"));
      assertTrue(
          ContentCrypto.decryptContent(wireParameters.get("tools").getAsString(), key)
              .contains("private-tool-description"));
      assertTrue(
          ContentCrypto.decryptContent(wireParameters.get("tool_choice").getAsString(), key)
              .contains("private-tool-name"));
      assertTrue(
          ContentCrypto.decryptContent(wireParameters.get("response_format").getAsString(), key)
              .contains("private-response-format"));
      assertTrue(
          ContentCrypto.decryptContent(wireParameters.get("stop").getAsString(), key)
              .contains("private-stop-sequence"));
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void responseDropsGatewayPrivateFields() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", ContentCrypto.encryptContent("hi", sessionKey));
          message.addProperty("internal_note", "gateway-private");
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.addProperty("matched_stop", 1);
          choice.addProperty("unknown_choice_field", "gateway-private");
          choice.add("message", message);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject details = new JsonObject();
          details.addProperty("reasoning_tokens", 3);
          JsonObject promptDetails = new JsonObject();
          promptDetails.addProperty("cached_tokens", 7);
          JsonObject usage = new JsonObject();
          usage.addProperty("input_tokens", 5);
          usage.addProperty("output_tokens", 11);
          usage.addProperty("total_tokens", 16);
          usage.add("output_tokens_details", details);
          usage.add("prompt_tokens_details", promptDetails);
          usage.addProperty("secret_usage_field", "gateway-private");
          JsonObject response = new JsonObject();
          response.addProperty("request_id", "private-fields");
          response.add("output", output);
          response.add("usage", usage);
          byte[] body = response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject response =
          JsonParser.parseString(c.openAiChatCompletion(openAiRequest("hello"))).getAsJsonObject();
      JsonObject choice = response.getAsJsonArray("choices").get(0).getAsJsonObject();
      assertFalse(choice.has("matched_stop"), "matched_stop must be dropped: " + choice);
      assertFalse(choice.has("unknown_choice_field"));
      assertEquals("stop", choice.get("finish_reason").getAsString());
      JsonObject message = choice.getAsJsonObject("message");
      assertEquals("hi", message.get("content").getAsString());
      assertFalse(message.has("internal_note"), "message private field must be dropped");

      JsonObject usage = response.getAsJsonObject("usage");
      assertEquals(5, usage.get("prompt_tokens").getAsInt());
      assertEquals(11, usage.get("completion_tokens").getAsInt());
      assertEquals(16, usage.get("total_tokens").getAsInt());
      assertFalse(
          usage.has("output_tokens_details"), "DashScope usage name must be renamed: " + usage);
      assertEquals(
          3, usage.getAsJsonObject("completion_tokens_details").get("reasoning_tokens").getAsInt());
      assertEquals(
          7, usage.getAsJsonObject("prompt_tokens_details").get("cached_tokens").getAsInt());
      assertFalse(usage.has("secret_usage_field"), "unknown usage fields must be dropped");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamDropsGatewayPrivateFields() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject delta = new JsonObject();
          delta.addProperty("role", "assistant");
          delta.addProperty("content", ContentCrypto.encryptContent("hi", sessionKey));
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.addProperty("matched_stop", 1);
          choice.add("delta", delta);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject details = new JsonObject();
          details.addProperty("reasoning_tokens", 1);
          JsonObject usage = new JsonObject();
          usage.addProperty("input_tokens", 2);
          usage.addProperty("output_tokens", 3);
          usage.addProperty("total_tokens", 5);
          usage.add("output_tokens_details", details);
          JsonObject frame = new JsonObject();
          frame.addProperty("request_id", "sse-private");
          frame.add("output", output);
          frame.add("usage", usage);
          RecoveryTestServer.sendSse(exchange, "data: " + frame + "\n\ndata: [DONE]\n\n");
          return true;
        });
    CmaasProtocolProxy c = client(server);
    try {
      java.util.List<String> seen =
          c.openAiChatCompletionStream(openAiRequest("hi")).toList().blockingGet();
      assertEquals(2, seen.size());
      JsonObject chunk = JsonParser.parseString(seen.get(0)).getAsJsonObject();
      JsonObject choice = chunk.getAsJsonArray("choices").get(0).getAsJsonObject();
      assertFalse(choice.has("matched_stop"), "stream chunk must drop matched_stop: " + chunk);
      assertFalse(chunk.has("usage"));
      JsonObject tail = JsonParser.parseString(seen.get(1)).getAsJsonObject();
      assertEquals(0, tail.getAsJsonArray("choices").size());
      JsonObject usage = tail.getAsJsonObject("usage");
      assertFalse(usage.has("output_tokens_details"));
      assertEquals(
          1, usage.getAsJsonObject("completion_tokens_details").get("reasoning_tokens").getAsInt());
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void cancellingAnthropicStreamClosesUpstreamBeforeServerEnds() throws Exception {
    // The gateway sends one content frame, then holds the connection open (never [DONE], never
    // close). The Anthropic view emits its first event (message_start) for that frame; a downstream
    // take(1) then cancels. Cancellation must reach the upstream HTTP reader promptly — closing the
    // socket and dropping the open-stream registry entry — without waiting for the server to end or
    // the client to close. This is the toEventStream cancel wiring: the cancel relationship must be
    // bound before the blocking subscribe, not after it returns.
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch chunkSent = new CountDownLatch(1);
    CountDownLatch releaseHandler = new CountDownLatch(1);
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          byte[] first =
              server.sseChunk(sessionKey, "first", null).getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          java.io.OutputStream out = exchange.getResponseBody();
          out.write(first);
          out.flush();
          chunkSent.countDown();
          try {
            releaseHandler.await(60, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return true;
        });
    CmaasProtocolProxy c = client(server);
    AtomicReference<String> firstFrame = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread consumer =
        new Thread(
            () -> {
              try {
                firstFrame.set(
                    c.anthropicMessagesStream(anthropicStreamRequest("hi"))
                        .take(1)
                        .blockingFirst());
              } catch (Throwable t) {
                failure.set(t);
              }
            },
            "anthropic-stream-consumer");
    try {
      consumer.start();
      assertTrue(chunkSent.await(5, TimeUnit.SECONDS), "first chunk should be sent");
      consumer.join(5_000);
      assertFalse(
          consumer.isAlive(),
          "take(1) cancellation must promptly close the blocked upstream SSE reader");
      assertTrue(
          failure.get() == null, "cancellation should not surface an error: " + failure.get());
      assertTrue(firstFrame.get().contains("message_start"), firstFrame.get());
      assertEquals(
          0,
          c.sessionManager().openStreamCount(),
          "cancellation must deregister the open stream without closing the client");
    } finally {
      releaseHandler.countDown();
      c.close();
      server.stop();
    }
  }

  private static String anthropicStreamRequest(String content) {
    JsonObject msg = new JsonObject();
    msg.addProperty("role", "user");
    msg.addProperty("content", content);
    JsonArray messages = new JsonArray();
    messages.add(msg);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.add("messages", messages);
    body.addProperty("max_tokens", 128);
    body.addProperty("stream", true);
    return body.toString();
  }

  @Test
  public void invalidParametersFailWithFieldLevelErrors() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":-10}",
          "max_tokens must be a positive integer");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"temperature\":3}",
          "temperature must be between 0 and 2");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"top_p\":0}",
          "'top_p' must be in (0.0, 1.0]");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"n\":0}",
          "n must be a positive integer");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"seed\":-1}",
          "Range of seed should be [0, 2147483647]");
      // Integer literals beyond long range must be a 400, never a 500 from NumberFormatException.
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":99999999999999999999999}",
          "max_tokens must be an integer");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"top_k\":-1}",
          "top_k must be a non-negative integer");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"top_logprobs\":6}",
          "Range of top_logprobs should be [0, 5]");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream_options\":{\"include_usage\":true}}",
          "stream_options can only be set when stream is true");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[\"hello\"]}",
          "messages[0] must be an object");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"nobody\",\"content\":\"hi\"}]}",
          "messages[0].role must be one of");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":123}]}",
          "messages.0.content input should be a valid string or list");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\",\"reasoning_content\":\"x\"}]}",
          "messages[0].reasoning_content is only supported for assistant messages");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"f\"}}]}]}",
          "function.arguments must be defined");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"response_format\":\"json_object\"}",
          "response_format should be a dict");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"response_format\":{\"type\":\"json_object\"}}",
          "must contain the word 'json'");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"enable_thinking\":true,\"n\":2}",
          "The n parameter must be 1 when enable_thinking is true");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"enable_thinking\":true,\"thinking_budget\":100,\"max_tokens\":50}",
          "max_tokens must be greater than thinking_budget when enable_thinking is true");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"enable_thinking\":true,\"tool_choice\":\"required\"}",
          "tool_choice parameter does not support being set to required or object in thinking mode");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void stringContentPartsAreNormalizedToTextParts() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          // Content arrives as an array of parts here, which the default handler cannot echo;
          // respond with a minimal encrypted completion instead.
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", ContentCrypto.encryptContent("ok", sessionKey));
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
          response.addProperty("request_id", "parts");
          response.add("output", output);
          response.add("usage", new JsonObject());
          byte[] body = response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    CmaasProtocolProxy c = client(server);
    try {
      c.openAiChatCompletion(
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":[\"hi\",{\"type\":\"text\",\"text\":\"there\"}]}]}");
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      byte[] key = lastSessionKey(server);
      JsonArray parts =
          wire.getAsJsonObject("input")
              .getAsJsonArray("messages")
              .get(0)
              .getAsJsonObject()
              .getAsJsonArray("content");
      assertEquals("text", parts.get(0).getAsJsonObject().get("type").getAsString());
      assertEquals(
          "hi",
          ContentCrypto.decryptContent(
              parts.get(0).getAsJsonObject().get("text").getAsString(), key));
      assertEquals(
          "there",
          ContentCrypto.decryptContent(
              parts.get(1).getAsJsonObject().get("text").getAsString(), key));
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void systemMessagesAreMergedIntoSingleLeadingMessage() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      c.openAiChatCompletion(
          "{\"model\":\"test-model\",\"messages\":["
              + "{\"role\":\"system\",\"content\":\"first-rule\"},"
              + "{\"role\":\"user\",\"content\":\"hi\"},"
              + "{\"role\":\"system\",\"content\":[{\"type\":\"text\",\"text\":\"second-rule\"}]}"
              + "]}");
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      byte[] key = lastSessionKey(server);
      JsonArray wireMessages = wire.getAsJsonObject("input").getAsJsonArray("messages");
      assertEquals(2, wireMessages.size(), "system messages must merge into one leading message");
      JsonObject leading = wireMessages.get(0).getAsJsonObject();
      assertEquals("system", leading.get("role").getAsString());
      assertEquals(
          "first-rule\n\nsecond-rule",
          ContentCrypto.decryptContent(leading.get("content").getAsString(), key));
      assertEquals("user", wireMessages.get(1).getAsJsonObject().get("role").getAsString());
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void systemMessageWithToolCallsIsRejected() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"system\",\"content\":\"x\",\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"f\",\"arguments\":\"{}\"}}]}]}",
          "system message cannot contain tool calls");
      assertValidation(
          c,
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"system\",\"content\":[{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,AAA\"}}]}]}",
          "system content part must be text");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void topLogprobsIsDroppedWithoutLogprobs() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      c.openAiChatCompletion(
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"top_logprobs\":3}");
      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      assertFalse(
          wire.getAsJsonObject("parameters").has("top_logprobs"),
          "top_logprobs without logprobs must be dropped (Go parity)");

      c.openAiChatCompletion(
          "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"logprobs\":true,\"top_logprobs\":3}");
      JsonObject wire2 =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();
      assertTrue(
          wire2.getAsJsonObject("parameters").has("top_logprobs"),
          "top_logprobs must be forwarded when logprobs=true");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void usageConversionMergesInputTokensDetailsIntoPromptTokensDetails() {
    // Go parity matrix for the usage conversion shared by the OpenAI sync (toCompletion) and
    // stream (toChunk) entries: legacy-only details pass through, a lone input_tokens_details is
    // preserved under prompt_tokens_details, coexisting maps merge, and a conflicting key is
    // overridden by input_tokens_details. The merge re-classifies prompt tokens only — the token
    // counts must never change and the gateway-only field name must not leak.
    assertUsageMerge(
        "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
            + "\"prompt_tokens_details\":{\"cached_tokens\":32}}",
        "{\"cached_tokens\":32}");
    assertUsageMerge(
        "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
            + "\"input_tokens_details\":{\"text_tokens\":100,\"image_tokens\":500}}",
        "{\"text_tokens\":100,\"image_tokens\":500}");
    assertUsageMerge(
        "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
            + "\"prompt_tokens_details\":{\"cached_tokens\":32},"
            + "\"input_tokens_details\":{\"text_tokens\":100,\"image_tokens\":500}}",
        "{\"cached_tokens\":32,\"text_tokens\":100,\"image_tokens\":500}");
    assertUsageMerge(
        "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
            + "\"prompt_tokens_details\":{\"cached_tokens\":32,\"text_tokens\":1},"
            + "\"input_tokens_details\":{\"text_tokens\":100,\"image_tokens\":500}}",
        "{\"cached_tokens\":32,\"text_tokens\":100,\"image_tokens\":500}");
  }

  @Test
  public void toolChoiceFunctionNameMustExistInTools() {
    // Go parity (validateToolChoice): once tools and tool_choice are normalized, an object-form
    // tool_choice whose function.name is absent from the final tools list must be rejected locally
    // instead of converting successfully — including when no tools are declared at all. The string
    // form keeps its existing rules, and the legacy function_call conversion stays unvalidated,
    // exactly like the Go proxy.
    JsonObject tool = new JsonObject();
    tool.addProperty("type", "function");
    JsonObject toolFunction = new JsonObject();
    toolFunction.addProperty("name", "available");
    toolFunction.add("parameters", new JsonObject());
    tool.add("function", toolFunction);
    JsonArray tools = new JsonArray();
    tools.add(tool);

    JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    body.add("tools", tools);
    JsonObject choiceFunction = new JsonObject();
    choiceFunction.addProperty("name", "missing");
    JsonObject choice = new JsonObject();
    choice.addProperty("type", "function");
    choice.add("function", choiceFunction);
    body.add("tool_choice", choice);

    ValidationException error =
        assertThrows(
            ValidationException.class,
            () -> CmaasProtocolProxy.parseRequest(body.toString(), false));
    assertTrue(
        error
            .getMessage()
            .contains("tool_choice references function \"missing\" not present in tools"),
        error.getMessage());

    // The declared name converts as before.
    choiceFunction.addProperty("name", "available");
    JsonObject parameters =
        CmaasProtocolProxy.parseRequest(body.toString(), false)
            .envelope
            .getAsJsonObject("parameters");
    assertEquals(
        "available",
        parameters
            .getAsJsonObject("tool_choice")
            .getAsJsonObject("function")
            .get("name")
            .getAsString());

    // Without any tools the object form has nothing to reference and is rejected as well.
    JsonObject noTools = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    noTools.add("tool_choice", choice);
    assertThrows(
        ValidationException.class,
        () -> CmaasProtocolProxy.parseRequest(noTools.toString(), false));

    // The string form is not subject to the tools check.
    JsonObject stringChoice = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    stringChoice.addProperty("tool_choice", "required");
    assertEquals(
        "required",
        CmaasProtocolProxy.parseRequest(stringChoice.toString(), false)
            .envelope
            .getAsJsonObject("parameters")
            .get("tool_choice")
            .getAsString());

    // Legacy function_call keeps Go's behavior: converted without an existence check.
    JsonObject legacy = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
    JsonObject legacyFunction = new JsonObject();
    legacyFunction.addProperty("name", "lookup");
    legacyFunction.add("parameters", new JsonObject());
    JsonArray functions = new JsonArray();
    functions.add(legacyFunction);
    legacy.add("functions", functions);
    JsonObject functionCall = new JsonObject();
    functionCall.addProperty("name", "ghost");
    legacy.add("function_call", functionCall);
    JsonObject legacyParameters =
        CmaasProtocolProxy.parseRequest(legacy.toString(), false)
            .envelope
            .getAsJsonObject("parameters");
    assertEquals(
        "ghost",
        legacyParameters
            .getAsJsonObject("tool_choice")
            .getAsJsonObject("function")
            .get("name")
            .getAsString());
  }

  @Test
  public void toolChoiceReferencingMissingToolFailsWithFieldLevelError() throws Exception {
    // The public OpenAI entry surfaces the local rejection as a 400 without any network egress.
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasProtocolProxy c = client(server);
    try {
      JsonObject tool = new JsonObject();
      tool.addProperty("type", "function");
      JsonObject toolFunction = new JsonObject();
      toolFunction.addProperty("name", "available");
      toolFunction.add("parameters", new JsonObject());
      tool.add("function", toolFunction);
      JsonArray tools = new JsonArray();
      tools.add(tool);
      JsonObject body = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
      body.add("tools", tools);
      JsonObject choiceFunction = new JsonObject();
      choiceFunction.addProperty("name", "missing");
      JsonObject choice = new JsonObject();
      choice.addProperty("type", "function");
      choice.add("function", choiceFunction);
      body.add("tool_choice", choice);
      assertValidation(
          c, body.toString(), "tool_choice references function \"missing\" not present in tools");
    } finally {
      c.close();
      server.stop();
    }
  }

  private static void assertUsageMerge(String usageJson, String expectedDetailsJson) {
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "usage-merge");
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    output.add("choices", new JsonArray());
    frame.add("output", output);
    frame.add("usage", JsonParser.parseString(usageJson));
    JsonObject expectedDetails = JsonParser.parseString(expectedDetailsJson).getAsJsonObject();

    JsonObject completionUsage =
        CmaasProtocolProxy.toCompletion(frame.toString(), "test-model", false)
            .getAsJsonObject("usage");
    assertUsageFields(completionUsage, expectedDetails);

    JsonObject chunkUsage =
        CmaasProtocolProxy.toChunk(frame.toString(), "test-model", false).getAsJsonObject("usage");
    assertUsageFields(chunkUsage, expectedDetails);
  }

  private static void assertUsageFields(JsonObject usage, JsonObject expectedDetails) {
    assertEquals(600, usage.get("prompt_tokens").getAsInt(), "totals must not change: " + usage);
    assertEquals(7, usage.get("completion_tokens").getAsInt());
    assertEquals(607, usage.get("total_tokens").getAsInt());
    assertFalse(usage.has("input_tokens_details"), "gateway field name must not leak: " + usage);
    assertEquals(expectedDetails, usage.getAsJsonObject("prompt_tokens_details"));
  }

  private static void assertValidation(
      CmaasProtocolProxy c, String requestJson, String expectedMessage) {
    ValidationException error =
        assertThrows(
            ValidationException.class,
            () -> c.openAiChatCompletion(requestJson),
            "expected ValidationException for: " + requestJson);
    assertEquals(Integer.valueOf(400), error.getStatusCode());
    assertTrue(
        error.getMessage().contains(expectedMessage),
        "message should contain ["
            + expectedMessage
            + "] but was: "
            + error.getMessage());
  }

  private static byte[] lastSessionKey(RecoveryTestServer server) throws Exception {
    java.lang.reflect.Field field = RecoveryTestServer.class.getDeclaredField("sessionKeys");
    field.setAccessible(true);
    @SuppressWarnings("unchecked")
    java.util.Map<String, byte[]> keys = (java.util.Map<String, byte[]>) field.get(server);
    return keys.values().iterator().next();
  }

  @Test
  public void streamUsageSelectionHasOneFinalCumulativeChunk() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, key, id) -> {
          JsonObject first =
              JsonParser.parseString(server.sseChunk(key, "hi", null).substring(6).trim())
                  .getAsJsonObject();
          first.add(
              "usage",
              JsonParser.parseString(
                  "{\"input_tokens\":2,\"output_tokens\":1,\"total_tokens\":3}"));
          JsonObject last =
              JsonParser.parseString(server.sseChunk(key, "!", "stop").substring(6).trim())
                  .getAsJsonObject();
          last.add(
              "usage",
              JsonParser.parseString(
                  "{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5}"));
          RecoveryTestServer.sendSse(exchange, "data: " + first + "\n\ndata: " + last + "\n\n");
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
    CmaasProtocolProxy proxy = new CmaasProtocolProxy(owner);
    try {
      for (String setting :
          new String[] {
            "",
            ",\"stream_options\":{\"include_usage\":true}",
            ",\"stream_options\":{\"include_usage\":false}"
          }) {
        String request =
            "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]"
                + setting
                + "}";
        java.util.List<String> chunks =
            proxy.openAiChatCompletionStream(request).toList().blockingGet();
        boolean include = !setting.contains("false");
        assertEquals(include ? 3 : 2, chunks.size());
        for (int i = 0; i < 2; i++)
          assertFalse(JsonParser.parseString(chunks.get(i)).getAsJsonObject().has("usage"));
        if (include) {
          JsonObject tail = JsonParser.parseString(chunks.get(2)).getAsJsonObject();
          assertEquals(0, tail.getAsJsonArray("choices").size());
          assertEquals(5, tail.getAsJsonObject("usage").get("total_tokens").getAsInt());
        }
      }
    } finally {
      owner.close();
      server.stop();
    }
  }

  @Test
  public void responseToolConstraintsAndMissingFieldsMatchGo() {
    String request =
        "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"parallel_tool_calls\":false}";
    String response =
        "{\"request_id\":\"rid\",\"output\":{\"choices\":[{\"index\":0,\"finish_reason\":\"tool_calls\",\"message\":{\"tool_calls\":["
            + "{\"function\":{\"name\":\"f\",\"arguments\":\"{}\"}},"
            + "{\"function\":{\"name\":\"g\",\"arguments\":\"{}\"}}]}}]}}";
    JsonObject result =
        CmaasProtocolProxy.toCompletion(response, CmaasProtocolProxy.parseRequest(request, false));
    JsonArray calls =
        result
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("message")
            .getAsJsonArray("tool_calls");
    assertEquals(1, calls.size());
    assertTrue(calls.get(0).getAsJsonObject().get("id").getAsString().startsWith("call_"));
    assertEquals("function", calls.get(0).getAsJsonObject().get("type").getAsString());
    CmaasProtocolProxy.ParsedRequest none = CmaasProtocolProxy.parseRequest(request, false);
    none.envelope.getAsJsonObject("parameters").addProperty("tool_choice", "none");
    result = CmaasProtocolProxy.toCompletion(response, none);
    JsonObject choice = result.getAsJsonArray("choices").get(0).getAsJsonObject();
    assertFalse(choice.getAsJsonObject("message").has("tool_calls"));
    assertEquals("stop", choice.get("finish_reason").getAsString());
  }

  @Test
  public void streamingToolsKeepIdsAndCreatedAcrossFragments() throws Exception {
    CmaasProtocolProxy.ParsedRequest request =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"parallel_tool_calls\":false}",
            true);
    CmaasProtocolProxy.OpenAiStreamState state = new CmaasProtocolProxy.OpenAiStreamState(request);
    String prefix =
        "{\"request_id\":\"rid\",\"output\":{\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":";
    String suffix = "}}]}}";
    JsonObject first =
        state.chunk(prefix + "[{\"index\":0,\"function\":{\"name\":\"f\"}}]" + suffix);
    Thread.sleep(1100); // crosses a wall-clock second: created must still be per stream
    JsonObject second =
        state.chunk(
            prefix
                + "[{\"index\":0,\"function\":{\"arguments\":\"{}\"}},"
                + "{\"index\":1,\"function\":{\"arguments\":\"ignored\"}}]"
                + suffix);
    assertEquals(first.get("created"), second.get("created"));
    JsonObject a =
        first
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("delta")
            .getAsJsonArray("tool_calls")
            .get(0)
            .getAsJsonObject();
    JsonArray bs =
        second
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("delta")
            .getAsJsonArray("tool_calls");
    assertEquals(1, bs.size());
    JsonObject b = bs.get(0).getAsJsonObject();
    assertEquals(a.get("id"), b.get("id"));
    assertEquals("", a.getAsJsonObject("function").get("arguments").getAsString());
    assertEquals("function", b.get("type").getAsString());
  }

  @Test
  public void topLogprobsSortAndTruncateWithoutDroppingSampledToken() {
    CmaasProtocolProxy.ParsedRequest request =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"logprobs\":true,\"top_logprobs\":2}",
            false);
    String response =
        "{\"output\":{\"choices\":[{\"index\":0,\"message\":{\"content\":\"c\"},\"logprobs\":{\"content\":["
            + "{\"token\":\"c\",\"bytes\":[99],\"logprob\":-3,\"top_logprobs\":["
            + "{\"token\":\"b\",\"logprob\":-2},{\"token\":\"c\",\"bytes\":[99],\"logprob\":-3},{\"token\":\"a\",\"logprob\":-1}]}]}}]}}";
    JsonObject result = CmaasProtocolProxy.toCompletion(response, request);
    JsonArray top =
        result
            .getAsJsonArray("choices")
            .get(0)
            .getAsJsonObject()
            .getAsJsonObject("logprobs")
            .getAsJsonArray("content")
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("top_logprobs");
    assertEquals(2, top.size());
    assertEquals("a", top.get(0).getAsJsonObject().get("token").getAsString());
    assertEquals("c", top.get(1).getAsJsonObject().get("token").getAsString());
  }

  @Test
  public void usageDefaultsToZeroAndPreservesPartialCumulativeUpdates() {
    CmaasProtocolProxy.ParsedRequest request =
        CmaasProtocolProxy.parseRequest(
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}", true);
    CmaasProtocolProxy.OpenAiStreamState empty = new CmaasProtocolProxy.OpenAiStreamState(request);
    assertEquals(0, empty.finishUsage().getAsJsonObject("usage").get("total_tokens").getAsInt());
    org.junit.jupiter.api.Assertions.assertNull(empty.finishUsage());
    CmaasProtocolProxy.OpenAiStreamState state = new CmaasProtocolProxy.OpenAiStreamState(request);
    state.chunk("{\"usage\":{\"input_tokens\":2,\"output_tokens\":1,\"total_tokens\":3}}");
    state.chunk("{\"usage\":{\"output_tokens\":4,\"total_tokens\":6}}");
    JsonObject usage = state.finishUsage().getAsJsonObject("usage");
    assertEquals(2, usage.get("prompt_tokens").getAsInt());
    assertEquals(4, usage.get("completion_tokens").getAsInt());
    assertEquals(6, usage.get("total_tokens").getAsInt());
  }

  @Test
  public void imagesAndToolResultImagesUseEncryptedHttpAcrossAdapters() throws Exception {
    // A synthetic 1x1 PNG tests transport, not model vision quality.
    String data =
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aXioAAAAASUVORK5CYII=";
    String url = "data:image/png ;base64," + data;
    for (boolean interceptor : new boolean[] {false, true}) {
      for (boolean anthropic : new boolean[] {false, true}) {
        for (boolean stream : new boolean[] {false, true}) {
          RecoveryTestServer server = new RecoveryTestServer();
          java.util.concurrent.atomic.AtomicInteger sent =
              new java.util.concurrent.atomic.AtomicInteger();
          server.setInferenceHandler(
              (exchange, input, key, id) -> {
                JsonArray messages = input.getAsJsonObject().getAsJsonArray("messages");
                assertEquals(3, messages.size());
                for (int index : new int[] {0, 2}) {
                  JsonObject message = messages.get(index).getAsJsonObject();
                  JsonArray parts = message.getAsJsonArray("content");
                  assertEquals(3, parts.size());
                  assertEquals(
                      "before",
                      ContentCrypto.decryptContent(
                          parts.get(0).getAsJsonObject().get("text").getAsString(), key));
                  assertEquals(
                      "data:image/png;base64," + data,
                      ImageOffloadTest.decryptImage(
                          parts
                              .get(1)
                              .getAsJsonObject()
                              .getAsJsonObject("image_url")
                              .get("url")
                              .getAsString(),
                          key));
                  assertEquals(
                      "after",
                      ContentCrypto.decryptContent(
                          parts.get(2).getAsJsonObject().get("text").getAsString(), key));
                }
                assertEquals("tool", messages.get(2).getAsJsonObject().get("role").getAsString());
                assertEquals(
                    "t1", messages.get(2).getAsJsonObject().get("tool_call_id").getAsString());
                assertFalse(
                    input.toString().contains(data), "image must not be plaintext on the wire");
                sent.incrementAndGet();
                JsonObject frame =
                    JsonParser.parseString(
                            server.sseChunk(key, "image received", "stop").substring(6).trim())
                        .getAsJsonObject();
                if (stream) RecoveryTestServer.sendSse(exchange, "data: " + frame + "\n\n");
                else {
                  JsonObject choice =
                      frame
                          .getAsJsonObject("output")
                          .getAsJsonArray("choices")
                          .get(0)
                          .getAsJsonObject();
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
                      .setDisableTransparencyReport(true));
          owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
          okhttp3.OkHttpClient http =
              new okhttp3.OkHttpClient.Builder()
                  .addInterceptor(CmaasInterceptor.auto(owner))
                  .build();
          String image =
              anthropic
                  ? "{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/png \",\"data\":\""
                      + data
                      + "\"}}"
                  : "{\"type\":\"image_url\",\"image_url\":{\"url\":\"" + url + "\"}}";
          String parts =
              "[{\"type\":\"text\",\"text\":\"before\"},"
                  + image
                  + ",{\"type\":\"text\",\"text\":\"after\"}]";
          String history =
              anthropic
                  ? "{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"lookup\",\"input\":{}}]},{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"t1\",\"content\":"
                      + parts
                      + "}]}"
                  : "{\"role\":\"assistant\",\"tool_calls\":[{\"id\":\"t1\",\"type\":\"function\",\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]},{\"role\":\"tool\",\"tool_call_id\":\"t1\",\"content\":"
                      + parts
                      + "}";
          String request =
              "{\"model\":\"test-model\",\"max_tokens\":10,\"stream\":"
                  + stream
                  + ",\"messages\":[{\"role\":\"user\",\"content\":"
                  + parts
                  + "},"
                  + history
                  + "]}";
          try {
            java.util.List<String> results =
                invokeAdapter(owner, http, server, interceptor, anthropic, stream, request);
            assertTrue(results.toString().contains("image received"));
            assertEquals(1, sent.get());
            assertEquals(0, owner.manager().openStreamCount());
          } finally {
            owner.close();
            http.connectionPool().evictAll();
            server.stop();
          }
        }
      }
    }
  }

  @Test
  public void toolFragmentsAndLogprobsRoundTripThroughHttpAdapters() throws Exception {
    for (boolean interceptor : new boolean[] {false, true}) {
      for (boolean stream : new boolean[] {false, true}) {
        for (String mode : new String[] {"parallel", "single", "none", "legacy"}) {
          RecoveryTestServer server = new RecoveryTestServer();
          java.util.concurrent.atomic.AtomicInteger sent =
              new java.util.concurrent.atomic.AtomicInteger();
          server.setInferenceHandler(
              (exchange, input, key, id) -> {
                assertEquals(
                    "hi",
                    ContentCrypto.decryptContent(
                        input
                            .getAsJsonObject()
                            .getAsJsonArray("messages")
                            .get(0)
                            .getAsJsonObject()
                            .get("content")
                            .getAsString(),
                        key));
                sent.incrementAndGet();
                if (stream) {
                  RecoveryTestServer.sendSse(
                      exchange,
                      "data: "
                          + encryptedToolFrame(key, true, "name", null)
                          + "\n\n"
                          + "data: "
                          + encryptedToolFrame(key, true, "arguments", null)
                          + "\n\n"
                          + "data: "
                          + encryptedToolFrame(key, true, "finish", "tool_calls")
                          + "\n\n");
                } else
                  RecoveryTestServer.sendJson(
                      exchange,
                      200,
                      encryptedToolFrame(key, false, "complete", "tool_calls").toString());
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
          okhttp3.OkHttpClient http =
              new okhttp3.OkHttpClient.Builder()
                  .addInterceptor(CmaasInterceptor.auto(owner))
                  .build();
          JsonObject request = JsonParser.parseString(openAiRequest("hi")).getAsJsonObject();
          request.addProperty("stream", stream);
          request.addProperty("logprobs", true);
          request.addProperty("top_logprobs", 2);
          JsonArray definitions = new JsonArray();
          for (String name : new String[] {"lookup", "other"}) {
            JsonObject fn =
                JsonParser.parseString(
                        "{\"name\":\"" + name + "\",\"parameters\":{\"type\":\"object\"}}")
                    .getAsJsonObject();
            if (mode.equals("legacy")) definitions.add(fn);
            else {
              JsonObject tool = new JsonObject();
              tool.addProperty("type", "function");
              tool.add("function", fn);
              definitions.add(tool);
            }
          }
          request.add(mode.equals("legacy") ? "functions" : "tools", definitions);
          if (mode.equals("single")) request.addProperty("parallel_tool_calls", false);
          if (mode.equals("none")) request.addProperty("tool_choice", "none");
          try {
            java.util.List<String> results =
                invokeAdapter(owner, http, server, interceptor, false, stream, request.toString());
            java.util.Map<Integer, String> ids = new java.util.HashMap<>();
            java.util.Map<Integer, StringBuilder> arguments = new java.util.HashMap<>();
            java.util.Map<Integer, String> names = new java.util.HashMap<>();
            Long created = null;
            int usage = 0, finished = 0, logprobs = 0;
            for (String result : results) {
              JsonObject frame = JsonParser.parseString(result).getAsJsonObject();
              assertFalse(frame.has("error"), result);
              if (created == null) created = frame.get("created").getAsLong();
              if (stream) assertEquals(created.longValue(), frame.get("created").getAsLong());
              if (frame.has("usage")) {
                usage++;
                if (stream) assertEquals(0, frame.getAsJsonArray("choices").size());
              }
              for (com.google.gson.JsonElement element : frame.getAsJsonArray("choices")) {
                JsonObject choice = element.getAsJsonObject();
                if (choice.has("finish_reason") && !choice.get("finish_reason").isJsonNull()) {
                  finished++;
                  assertEquals(
                      mode.equals("none")
                          ? "stop"
                          : mode.equals("legacy") ? "function_call" : "tool_calls",
                      choice.get("finish_reason").getAsString());
                }
                if (choice.has("logprobs") && choice.get("logprobs").isJsonObject()) {
                  JsonArray top =
                      choice
                          .getAsJsonObject("logprobs")
                          .getAsJsonArray("content")
                          .get(0)
                          .getAsJsonObject()
                          .getAsJsonArray("top_logprobs");
                  assertEquals(2, top.size());
                  assertEquals("a", top.get(0).getAsJsonObject().get("token").getAsString());
                  assertEquals("c", top.get(1).getAsJsonObject().get("token").getAsString());
                  logprobs++;
                }
                JsonObject message = choice.getAsJsonObject(stream ? "delta" : "message");
                if (message == null) continue;
                if (mode.equals("none")) {
                  assertFalse(message.has("tool_calls"));
                  assertFalse(message.has("function_call"));
                  continue;
                }
                if (mode.equals("legacy")) {
                  assertFalse(message.has("tool_calls"));
                  if (message.has("function_call"))
                    accumulateFunction(
                        message.getAsJsonObject("function_call"), 0, names, arguments);
                } else if (message.has("tool_calls")) {
                  for (com.google.gson.JsonElement t : message.getAsJsonArray("tool_calls")) {
                    JsonObject tool = t.getAsJsonObject();
                    int index = tool.get("index").getAsInt();
                    if (mode.equals("single")) assertEquals(0, index);
                    assertEquals("function", tool.get("type").getAsString());
                    String toolId = tool.get("id").getAsString();
                    assertTrue(toolId.startsWith("call_"));
                    String previous = ids.put(index, toolId);
                    if (previous != null) assertEquals(previous, toolId);
                    accumulateFunction(tool.getAsJsonObject("function"), index, names, arguments);
                  }
                }
              }
            }
            assertEquals(1, finished);
            assertEquals(1, logprobs);
            assertEquals(1, usage);
            int count = mode.equals("none") ? 0 : mode.equals("parallel") ? 2 : 1;
            assertEquals(count, arguments.size());
            if (count > 0) {
              assertEquals("lookup", names.get(0));
              assertEquals("{\"city\":\"杭州\"}", arguments.get(0).toString());
              if (count == 2) {
                assertEquals("other", names.get(1));
                assertEquals("{}", arguments.get(1).toString());
              }
            }
            assertEquals(1, sent.get());
            assertEquals(0, owner.manager().openStreamCount());
          } finally {
            owner.close();
            http.connectionPool().evictAll();
            server.stop();
          }
        }
      }
    }
  }

  private static void accumulateFunction(
      JsonObject fn,
      int index,
      java.util.Map<Integer, String> names,
      java.util.Map<Integer, StringBuilder> arguments) {
    if (fn.has("name")) names.put(index, fn.get("name").getAsString());
    if (fn.has("arguments"))
      arguments
          .computeIfAbsent(index, unused -> new StringBuilder())
          .append(fn.get("arguments").getAsString());
  }

  private static JsonObject encryptedToolFrame(
      byte[] key, boolean stream, String part, String finish) {
    JsonArray calls = new JsonArray();
    if (!part.equals("finish")) {
      for (int i = 0; i < 2; i++) {
        JsonObject fn = new JsonObject();
        if (!part.equals("arguments"))
          fn.addProperty("name", ContentCrypto.encryptContent(i == 0 ? "lookup" : "other", key));
        String args =
            i == 0
                ? (part.equals("name")
                    ? "{\"city\":"
                    : part.equals("arguments") ? "\"杭州\"}" : "{\"city\":\"杭州\"}")
                : (part.equals("name") ? "{" : part.equals("arguments") ? "}" : "{}");
        fn.addProperty("arguments", ContentCrypto.encryptContent(args, key));
        JsonObject call = new JsonObject();
        call.addProperty("index", i);
        call.add("function", fn);
        calls.add(call);
      }
    }
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    if (calls.size() > 0) message.add("tool_calls", calls);
    JsonObject choice = new JsonObject();
    choice.addProperty("index", 0);
    choice.add(stream ? "delta" : "message", message);
    if (finish != null) {
      choice.addProperty("finish_reason", finish);
      String logprobs =
          "{\"content\":[{\"token\":\"c\",\"bytes\":[99],\"logprob\":-3,\"top_logprobs\":[{\"token\":\"b\",\"logprob\":-2},{\"token\":\"c\",\"bytes\":[99],\"logprob\":-3},{\"token\":\"a\",\"logprob\":-1}]}]}";
      choice.addProperty("logprobs", ContentCrypto.encryptContent(logprobs, key));
    }
    JsonArray choices = new JsonArray();
    choices.add(choice);
    JsonObject output = new JsonObject();
    output.add("choices", choices);
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "tool-request");
    frame.add("output", output);
    if (finish != null)
      frame.add(
          "usage",
          JsonParser.parseString("{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5}"));
    return frame;
  }

  private static java.util.List<String> invokeAdapter(
      Client owner,
      okhttp3.OkHttpClient http,
      RecoveryTestServer server,
      boolean interceptor,
      boolean anthropic,
      boolean stream,
      String request)
      throws Exception {
    if (!interceptor) {
      CmaasProtocolProxy proxy = new CmaasProtocolProxy(owner);
      if (stream)
        return (anthropic
                ? proxy.anthropicMessagesStream(request)
                : proxy.openAiChatCompletionStream(request))
            .toList()
            .blockingGet();
      return java.util.Collections.singletonList(
          anthropic ? proxy.anthropicMessages(request) : proxy.openAiChatCompletion(request));
    }
    String endpoint = server.endpoint();
    String base = endpoint.substring(0, endpoint.indexOf("/api/"));
    okhttp3.Request req =
        new okhttp3.Request.Builder()
            .url(base + (anthropic ? "/v1/messages" : "/v1/chat/completions"))
            .post(okhttp3.RequestBody.create(request, okhttp3.MediaType.get("application/json")))
            .build();
    try (okhttp3.Response response = http.newCall(req).execute()) {
      assertEquals(200, response.code());
      if (!stream) return java.util.Collections.singletonList(response.body().string());
      // Consume real SSE event boundaries, not the internal transformation helper's JSON values.
      java.util.List<String> results = new java.util.ArrayList<>();
      StringBuilder data = new StringBuilder();
      String line;
      int done = 0;
      while ((line = response.body().source().readUtf8Line()) != null) {
        if (line.isEmpty()) {
          if (data.length() == 0) continue;
          if (data.toString().equals("[DONE]")) done++;
          else results.add(data.toString());
          data.setLength(0);
        } else if (line.startsWith("data:")) {
          if (data.length() > 0) data.append('\n');
          data.append(line.substring(5).trim());
        }
      }
      assertEquals(0, data.length(), "SSE event must be terminated");
      if (!anthropic) assertEquals(1, done);
      return results;
    }
  }
}
