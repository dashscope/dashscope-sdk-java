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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * Wire-format assertions for the raw JSON path: only the designated fields are encrypted on the way
 * out, unknown request fields are dropped, and unknown response fields are dropped on the way back
 * in.
 */
public class WireFormatTest {

  private static final String SECRET = "secret-content-xyz";

  private static CmaasJsonClient newClient(RecoveryTestServer server) {
    Client typed =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    typed.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    return new CmaasJsonClient(typed);
  }

  @Test
  public void requestEncryptsOnlyDesignatedFieldsAndDropsUnknown() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasJsonClient client = newClient(server);
    try {
      JsonObject message = new JsonObject();
      message.addProperty("role", "user");
      message.addProperty("content", SECRET);
      message.addProperty("my_custom_field", "must-be-dropped");
      JsonArray messages = new JsonArray();
      messages.add(message);
      JsonObject input = new JsonObject();
      input.add("messages", messages);

      JsonObject params = new JsonObject();
      params.addProperty("temperature", 0.7);
      params.addProperty("max_tokens", 64);
      params.addProperty("unknown_parameter", "must-be-dropped");
      JsonObject chatTemplateKwargs = new JsonObject();
      chatTemplateKwargs.addProperty("enable_thinking", true);
      chatTemplateKwargs.addProperty("unknown_kwarg", "must-be-dropped");
      params.add("chat_template_kwargs", chatTemplateKwargs);
      JsonArray tools = new JsonArray();
      JsonObject tool = new JsonObject();
      tool.addProperty("type", "function");
      JsonObject fn = new JsonObject();
      fn.addProperty("name", "get_weather");
      fn.addProperty("description", "SECRET_TOOL_DESC");
      fn.addProperty("unknown_function_field", "must-be-dropped");
      tool.add("function", fn);
      tools.add(tool);
      params.add("tools", tools);
      JsonArray stop = new JsonArray();
      stop.add("SECRET_STOP");
      params.add("stop", stop);

      JsonObject envelope = new JsonObject();
      envelope.addProperty("model", "test-model");
      envelope.add("input", input);
      envelope.add("parameters", params);
      envelope.addProperty("extra_top_field", "must-be-dropped");

      client.chat(envelope.toString());

      JsonObject wire =
          JsonParser.parseString(
                  new String(server.lastRequestBody(), java.nio.charset.StandardCharsets.UTF_8))
              .getAsJsonObject();

      // Top level: only model/input/parameters(+task) survive.
      assertNull(wire.get("extra_top_field"), "unknown top-level field must be dropped");
      assertEquals("test-model", wire.get("model").getAsString());

      JsonObject wireInput = wire.getAsJsonObject("input");
      assertEquals("inference", wireInput.get("action").getAsString());
      assertTrue(wireInput.has("session_key_id"), "session key id present");
      assertTrue(wireInput.has("protocol_version"), "protocol version present");

      JsonObject wireMsg = wireInput.getAsJsonArray("messages").get(0).getAsJsonObject();
      // role stays plaintext; content is encrypted; unknown message fields are dropped.
      assertEquals("user", wireMsg.get("role").getAsString());
      String wireContent = wireMsg.get("content").getAsString();
      assertNotEquals(SECRET, wireContent, "content must not be plaintext");
      assertFalse(wireContent.contains(SECRET), "content must not contain plaintext");
      assertNull(wireMsg.get("my_custom_field"), "unknown message field must be dropped");

      // parameters: control fields stay plaintext; designated sensitive fields are encrypted.
      JsonObject wireParams = wire.getAsJsonObject("parameters");
      assertEquals(0.7, wireParams.get("temperature").getAsDouble());
      // Integer parameters keep their literal form: the Go gateway decodes them into typed
      // integer fields and rejects 64.0. Asserted on the received text, not a re-parsed number.
      assertEquals("64", wireParams.get("max_tokens").getAsString());
      assertEquals("1", wireInput.get("protocol_version").getAsString());
      assertNull(wireParams.get("unknown_parameter"), "unknown parameter must be dropped");
      JsonObject wireKwargs = wireParams.getAsJsonObject("chat_template_kwargs");
      assertTrue(wireKwargs.get("enable_thinking").getAsBoolean());
      assertNull(wireKwargs.get("unknown_kwarg"), "unknown plaintext kwarg must be dropped");
      assertTrue(wireParams.get("tools").isJsonPrimitive(), "tools encrypted to a string");
      assertFalse(wireParams.get("tools").getAsString().contains("SECRET_TOOL_DESC"));
      assertTrue(wireParams.get("stop").isJsonPrimitive(), "stop encrypted to a string");
      assertFalse(wireParams.get("stop").getAsString().contains("SECRET_STOP"));

      // And the ciphertext really decrypts back with the session key held by the server.
      byte[] sessionKey = lastSessionKey(server);
      assertEquals(SECRET, ContentCrypto.decryptContent(wireContent, sessionKey));
      String decryptedTools =
          ContentCrypto.decryptContent(wireParams.get("tools").getAsString(), sessionKey);
      assertTrue(decryptedTools.contains("SECRET_TOOL_DESC"));
      assertFalse(decryptedTools.contains("unknown_function_field"));
      assertFalse(decryptedTools.contains("must-be-dropped"));
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void responseDecryptsAndDropsUnknownOutputFields() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String respContent = ContentCrypto.encryptContent("hello-plain", sessionKey);
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty("content", respContent);
          message.addProperty(
              "reasoning_content",
              ContentCrypto.encryptContent("reasoning-content-plain", sessionKey));
          message.addProperty(
              "reasoning", ContentCrypto.encryptContent("reasoning-plain", sessionKey));
          JsonObject function = new JsonObject();
          function.addProperty("name", ContentCrypto.encryptContent("tool-name-plain", sessionKey));
          function.addProperty("arguments", ContentCrypto.encryptContent("{\"id\":1}", sessionKey));
          JsonObject toolCall = new JsonObject();
          toolCall.addProperty("id", "call-public-id");
          toolCall.addProperty("type", "function");
          toolCall.add("function", function);
          JsonArray toolCalls = new JsonArray();
          toolCalls.add(toolCall);
          message.add("tool_calls", toolCalls);
          message.addProperty("unknown_msg_field", "must-be-dropped");
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.addProperty(
              "matched_stop", ContentCrypto.encryptContent("matched-stop-plain", sessionKey));
          choice.addProperty(
              "logprobs",
              ContentCrypto.encryptContent("{\"tokens\":[\"logprob-plain\"]}", sessionKey));
          choice.add("message", message);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          output.add("choices", choices);
          output.addProperty("extra_output_field", "must-be-dropped");
          JsonObject usage = new JsonObject();
          usage.addProperty("input_tokens", 7);
          JsonObject resp = new JsonObject();
          resp.addProperty("request_id", "req-x");
          resp.add("output", output);
          resp.add("usage", usage);
          byte[] body = Json.toJsonBytes(resp);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
          return true;
        });
    CmaasJsonClient client = newClient(server);
    try {
      JsonObject input = new JsonObject();
      JsonArray messages = new JsonArray();
      JsonObject msg = new JsonObject();
      msg.addProperty("role", "user");
      msg.addProperty("content", "hi");
      messages.add(msg);
      input.add("messages", messages);
      JsonObject envelope = new JsonObject();
      envelope.addProperty("model", "test-model");
      envelope.add("input", input);

      JsonObject out = JsonParser.parseString(client.chat(envelope.toString())).getAsJsonObject();
      JsonObject output = out.getAsJsonObject("output");
      JsonObject message =
          output.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");

      assertEquals("hello-plain", message.get("content").getAsString(), "content decrypted");
      assertEquals("reasoning-content-plain", message.get("reasoning_content").getAsString());
      assertEquals("reasoning-plain", message.get("reasoning").getAsString());
      JsonObject decryptedFunction =
          message.getAsJsonArray("tool_calls").get(0).getAsJsonObject().getAsJsonObject("function");
      assertEquals("tool-name-plain", decryptedFunction.get("name").getAsString());
      assertEquals("{\"id\":1}", decryptedFunction.get("arguments").getAsString());
      JsonObject decryptedChoice = output.getAsJsonArray("choices").get(0).getAsJsonObject();
      assertEquals("matched-stop-plain", decryptedChoice.get("matched_stop").getAsString());
      assertEquals(
          "logprob-plain",
          decryptedChoice
              .getAsJsonObject("logprobs")
              .getAsJsonArray("tokens")
              .get(0)
              .getAsString());
      assertEquals("assistant", message.get("role").getAsString(), "role preserved plaintext");
      assertNull(output.get("extra_output_field"), "unknown output field must be dropped");
      assertNull(message.get("unknown_msg_field"), "unknown message field must be dropped");
      assertEquals(7, out.getAsJsonObject("usage").get("input_tokens").getAsInt(), "usage kept");
      assertEquals("req-x", out.get("request_id").getAsString(), "request id kept");
    } finally {
      client.close();
      server.stop();
    }
  }

  private static byte[] lastSessionKey(RecoveryTestServer server) throws Exception {
    java.lang.reflect.Field f = RecoveryTestServer.class.getDeclaredField("sessionKeys");
    f.setAccessible(true);
    @SuppressWarnings("unchecked")
    java.util.Map<String, byte[]> keys = (java.util.Map<String, byte[]>) f.get(server);
    return keys.values().iterator().next();
  }
}
