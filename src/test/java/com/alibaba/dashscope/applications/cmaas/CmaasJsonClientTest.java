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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link CmaasJsonClient} accepts a plaintext JSON gateway envelope and returns decrypted
 * JSON (non-streaming) / decrypted JSON chunk frames (streaming), reusing the real SessionManager +
 * ECDH/AES-GCM stack against a local mock gateway.
 */
public class CmaasJsonClientTest {

  private static String userRequest(String content, boolean stream) {
    JsonObject input = new JsonObject();
    JsonArray messages = new JsonArray();
    JsonObject msg = new JsonObject();
    msg.addProperty("role", "user");
    msg.addProperty("content", content);
    messages.add(msg);
    input.add("messages", messages);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    body.add("input", input);
    if (stream) {
      JsonObject params = new JsonObject();
      params.addProperty("stream", true);
      body.add("parameters", params);
    }
    return body.toString();
  }

  private static CmaasJsonClient client(RecoveryTestServer server) {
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
  public void chatReturnsDecryptedJson() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasJsonClient c = client(server);
    try {
      String resp = c.chat(userRequest("secret-input", false));
      JsonObject parsed = JsonParser.parseString(resp).getAsJsonObject();
      String content =
          parsed
              .getAsJsonObject("output")
              .getAsJsonArray("choices")
              .get(0)
              .getAsJsonObject()
              .getAsJsonObject("message")
              .get("content")
              .getAsString();
      assertEquals(
          "echo:secret-input", content, "non-stream response content should be decrypted: " + resp);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamEmitsDecryptedJsonFrames() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String c1 = server.sseChunk(sessionKey, "hello ", null);
          String c2 = server.sseChunk(sessionKey, "world", "stop");
          RecoveryTestServer.sendSse(exchange, c1 + c2 + "data: [DONE]\n\n");
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      StringBuilder assembled = new StringBuilder();
      c.stream(userRequest("hi", true))
          .blockingForEach(
              frame -> {
                JsonObject f = JsonParser.parseString(frame).getAsJsonObject();
                JsonObject delta =
                    f.getAsJsonObject("output")
                        .getAsJsonArray("choices")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("delta");
                if (delta.has("content") && !delta.get("content").isJsonNull()) {
                  assembled.append(delta.get("content").getAsString());
                }
              });
      assertEquals(
          "hello world",
          assembled.toString(),
          "stream frames should be decrypted and assembled: " + assembled);
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamCompletesOnFinishFrameWithoutDone() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    // The real gateway ends streams with a finish_reason frame and NO [DONE] sentinel.
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", "stop");
          RecoveryTestServer.sendSse(exchange, chunk);
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      StringBuilder assembled = new StringBuilder();
      // Must complete normally (no onError) even though no [DONE] arrives.
      c.stream(userRequest("hi", true))
          .blockingForEach(
              frame -> {
                JsonObject f = JsonParser.parseString(frame).getAsJsonObject();
                JsonObject delta =
                    f.getAsJsonObject("output")
                        .getAsJsonArray("choices")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("delta");
                if (delta.has("content") && !delta.get("content").isJsonNull()) {
                  assembled.append(delta.get("content").getAsString());
                }
              });
      assertEquals("hello", assembled.toString());
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void chatRejectsMissingMessages() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CmaasJsonClient c = client(server);
    try {
      JsonObject body = new JsonObject();
      body.addProperty("model", "test-model");
      JsonObject input = new JsonObject();
      input.addProperty("action", "nope");
      body.add("input", input);
      try {
        c.chat(body.toString());
        assertTrue(false, "should reject a request without input.messages");
      } catch (ApiStatusException expected) {
        assertTrue(
            expected.getMessage().contains("input.messages"),
            "error should mention input.messages: " + expected.getMessage());
      }
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void streamInjectsStreamParameterEvenForRawEnvelope() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(
              exchange, server.sseChunk(sessionKey, "hi", "stop") + "data: [DONE]\n\n");
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      // The raw envelope deliberately omits parameters.stream: the gateway selects SSE from that
      // parameter, so the streaming path must inject it.
      c.stream(userRequest("hi", false)).blockingForEach(frame -> {});
      JsonObject sent = Json.readTree(server.lastRequestBody()).getAsJsonObject();
      assertTrue(
          sent.getAsJsonObject("parameters").get("stream").getAsBoolean(),
          "streaming must set parameters.stream=true: " + server.lastRequestBody());
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void recoveryReencryptsPlaintextNotPreviousCiphertext() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger inferenceCalls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (inferenceCalls.getAndIncrement() == 0) {
            // Fail the first inference with a recoverable session error.
            byte[] body =
                "{\"code\":\"SessionKeyUnavailable\",\"message\":\"unknown session key\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(422, body.length);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            }
            return true;
          }
          // Second attempt: decrypt under the recovered key. If the retry had re-encrypted the
          // previous ciphertext, the plaintext would be that ciphertext, not "secret-input".
          String encrypted =
              input
                  .getAsJsonObject()
                  .getAsJsonArray("messages")
                  .get(0)
                  .getAsJsonObject()
                  .get("content")
                  .getAsString();
          String plaintext = ContentCrypto.decryptContent(encrypted, sessionKey);
          JsonObject message = new JsonObject();
          message.addProperty("role", "assistant");
          message.addProperty(
              "content", ContentCrypto.encryptContent("echo:" + plaintext, sessionKey));
          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.add("message", message);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          output.add("choices", choices);
          JsonObject resp = new JsonObject();
          resp.addProperty("request_id", "infer-recovered");
          resp.add("output", output);
          resp.add("usage", new JsonObject());
          byte[] data = Json.toJsonBytes(resp);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, data.length);
          try (java.io.OutputStream out = exchange.getResponseBody()) {
            out.write(data);
          }
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      String resp = c.chat(userRequest("secret-input", false));
      assertTrue(
          resp.contains("echo:secret-input"),
          "recovery must re-encrypt the plaintext envelope, not the previous ciphertext: " + resp);
      assertEquals(2, inferenceCalls.get(), "one failed attempt + one recovered attempt");
    } finally {
      c.close();
      server.stop();
    }
  }

  @Test
  public void sharedViewDoesNotOwnTheEngine() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Client typed =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    typed.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    try {
      // The JSON view shares the typed client's session engine.
      CmaasJsonClient json = new CmaasJsonClient(typed);
      String resp = json.chat(userRequest("shared", false));
      assertTrue(resp.contains("echo:shared"), "json view should decrypt via shared engine");

      // Closing the view must not close the shared engine.
      json.close();
      ChatCompletion completion =
          typed.chat(
              new com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest()
                  .setMessages(java.util.Collections.singletonList(user("typed"))));
      assertEquals("echo:typed", completion.getContent());

      // Closing the owner closes the engine for both.
      typed.close();
      try {
        json.chat(userRequest("late", false));
        assertTrue(false, "shared view must fail after the owner closed");
      } catch (ApiStatusException expected) {
        assertTrue(expected.getMessage().contains("closed"), expected.getMessage());
      }
    } finally {
      typed.close();
      server.stop();
    }
  }

  @Test
  public void streamRecoversFromSessionErrorBeforeFirstChunk() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger attempts = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (attempts.incrementAndGet() == 1) {
            RecoveryTestServer.sendSse(
                exchange,
                "event: error\n"
                    + ":HTTP_STATUS/422\n"
                    + "data: {\"code\":\"SessionKeyUnavailable\",\"message\":\"stale"
                    + " session\"}\n\n");
            return true;
          }
          RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "recovered", "stop"));
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      java.util.List<String> frames = c.stream(userRequest("hi", true)).toList().blockingGet();
      assertEquals(1, frames.size());
      assertTrue(frames.get(0).contains("recovered"));
      assertEquals(2, attempts.get(), "read-phase session error must reopen the stream once");
      assertEquals(2, server.keyNegotiationCount(), "recovery must negotiate a fresh session key");
    } finally {
      c.sessionManager().close();
      server.stop();
    }
  }

  @Test
  public void streamRecoversFromUnmarkedHttpSessionError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger attempts = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          if (attempts.incrementAndGet() == 1) {
            RecoveryTestServer.sendSse(
                exchange,
                422,
                "data: {\"code\":\"SessionKeyUnavailable\",\"message\":\"stale session\"}\n\n");
          } else {
            RecoveryTestServer.sendSse(exchange, server.sseChunk(sessionKey, "recovered", "stop"));
          }
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      java.util.List<String> frames =
          c.stream(userRequest("hi", true)).timeout(10, TimeUnit.SECONDS).toList().blockingGet();
      assertEquals(1, frames.size());
      assertTrue(frames.get(0).contains("recovered"));
      assertEquals(2, server.keyNegotiationCount());
    } finally {
      c.sessionManager().close();
      server.stop();
    }
  }

  @Test
  public void cancellingRawStreamClosesBlockedReader() throws Exception {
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
    CmaasJsonClient c = client(server);
    AtomicReference<String> firstFrame = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread consumer =
        new Thread(
            () -> {
              try {
                firstFrame.set(c.stream(userRequest("hi", true)).take(1).blockingFirst());
              } catch (Throwable t) {
                failure.set(t);
              }
            },
            "raw-stream-consumer");
    try {
      consumer.start();
      assertTrue(chunkSent.await(5, TimeUnit.SECONDS), "first chunk should be sent");
      consumer.join(5_000);
      assertFalse(consumer.isAlive(), "take(1) cancellation must close the blocked SSE reader");
      assertTrue(
          failure.get() == null, "cancellation should not surface an error: " + failure.get());
      assertTrue(firstFrame.get().contains("first"));
    } finally {
      releaseHandler.countDown();
      c.sessionManager().close();
      server.stop();
    }
  }

  @Test
  public void cancelBetweenOpenAndReadStillDeregistersStream() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch handlerHit = new CountDownLatch(1);
    CountDownLatch releaseHeaders = new CountDownLatch(1);
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          handlerHit.countDown();
          try {
            // Hold the response headers so the worker parks inside openStream(); the cancel
            // then lands exactly in the gap between registerStream and the first read.
            releaseHeaders.await(60, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          exchange.getResponseBody().close();
          return true;
        });
    CmaasJsonClient c = client(server);
    io.reactivex.subscribers.TestSubscriber<String> subscriber =
        new io.reactivex.subscribers.TestSubscriber<>();
    Thread consumer =
        new Thread(() -> c.stream(userRequest("hi", true)).subscribe(subscriber), "gap-cancel");
    try {
      consumer.start();
      assertTrue(handlerHit.await(10, TimeUnit.SECONDS), "gateway should be hit");
      subscriber.cancel();
      releaseHeaders.countDown();
      consumer.join(10_000);
      assertFalse(consumer.isAlive(), "worker must exit after the gap cancel");
      assertEquals(
          0,
          c.sessionManager().openStreamCount(),
          "cancel between register and read must not leak an open-stream registry entry");
    } finally {
      releaseHeaders.countDown();
      c.sessionManager().close();
      server.stop();
    }
  }

  @Test
  public void streamDecryptsReasoningToolCallsLogprobsAndMatchedStop() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          JsonObject function = new JsonObject();
          function.addProperty(
              "name", ContentCrypto.encryptContent("stream-tool-name", sessionKey));
          function.addProperty(
              "arguments", ContentCrypto.encryptContent("{\"value\":1}", sessionKey));
          JsonObject toolCall = new JsonObject();
          toolCall.addProperty("index", 0);
          toolCall.addProperty("id", "call-public-id");
          toolCall.addProperty("type", "function");
          toolCall.add("function", function);
          JsonArray toolCalls = new JsonArray();
          toolCalls.add(toolCall);

          JsonObject delta = new JsonObject();
          delta.addProperty("role", "assistant");
          delta.addProperty("content", ContentCrypto.encryptContent("stream-content", sessionKey));
          delta.addProperty(
              "reasoning_content",
              ContentCrypto.encryptContent("stream-reasoning-content", sessionKey));
          delta.addProperty(
              "reasoning", ContentCrypto.encryptContent("stream-reasoning", sessionKey));
          delta.add("tool_calls", toolCalls);
          delta.addProperty("unknown_delta", "drop-unknown-delta");

          JsonObject choice = new JsonObject();
          choice.addProperty("index", 0);
          choice.addProperty("finish_reason", "stop");
          choice.addProperty(
              "matched_stop", ContentCrypto.encryptContent("stream-matched-stop", sessionKey));
          choice.addProperty(
              "logprobs",
              ContentCrypto.encryptContent("{\"tokens\":[\"stream-logprob\"]}", sessionKey));
          choice.add("delta", delta);
          JsonArray choices = new JsonArray();
          choices.add(choice);
          JsonObject output = new JsonObject();
          output.addProperty("protocol_version", 1);
          output.add("choices", choices);
          JsonObject frame = new JsonObject();
          frame.addProperty("request_id", "stream-fields");
          frame.add("output", output);
          RecoveryTestServer.sendSse(exchange, "data: " + frame + "\n\n");
          return true;
        });
    CmaasJsonClient c = client(server);
    try {
      JsonObject frame =
          JsonParser.parseString(c.stream(userRequest("hi", true)).blockingFirst())
              .getAsJsonObject();
      JsonObject choice =
          frame.getAsJsonObject("output").getAsJsonArray("choices").get(0).getAsJsonObject();
      JsonObject delta = choice.getAsJsonObject("delta");
      assertEquals("stream-content", delta.get("content").getAsString());
      assertEquals("stream-reasoning-content", delta.get("reasoning_content").getAsString());
      assertEquals("stream-reasoning", delta.get("reasoning").getAsString());
      JsonObject decryptedFunction =
          delta.getAsJsonArray("tool_calls").get(0).getAsJsonObject().getAsJsonObject("function");
      assertEquals("stream-tool-name", decryptedFunction.get("name").getAsString());
      assertEquals("{\"value\":1}", decryptedFunction.get("arguments").getAsString());
      assertEquals("stream-matched-stop", choice.get("matched_stop").getAsString());
      assertEquals(
          "stream-logprob",
          choice.getAsJsonObject("logprobs").getAsJsonArray("tokens").get(0).getAsString());
      assertTrue(!delta.has("unknown_delta"), "unknown encrypted response fields must be dropped");
    } finally {
      c.sessionManager().close();
      server.stop();
    }
  }

  private static Message user(String content) {
    return Message.builder().role("user").content(content).build();
  }
}
