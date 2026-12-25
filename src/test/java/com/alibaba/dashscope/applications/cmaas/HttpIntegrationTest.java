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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.errors.ApiStatusException;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Integration tests against a local mock gateway ({@link RecoveryTestServer}) that verify the
 * stream-truncation, complete-stream, and singleflight leader-fail-retry fixes.
 */
public class HttpIntegrationTest {

  private Client newClient(RecoveryTestServer server) {
    Client c =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    c.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    return c;
  }

  @Test
  public void clientUsesV3BaseUrlAndKeepsModelRouting() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    String baseUrl =
        server.endpoint().substring(0, server.endpoint().length() - "/services".length());
    try (Client client =
        Client.create(
            new Options()
                .setBaseUrl(baseUrl)
                .setApiKey("test-api-key")
                .setModel("test-qwen3.5-model")
                .setDisableTransparencyReport(true))) {
      client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      client.chat(
          new ChatCompletionRequest().setMessages(java.util.Collections.singletonList(user("hi"))));
      assertEquals(
          "/api/v1/services/aigc/multimodal-generation/generation", server.lastRequestPath());
      assertEquals("Bearer test-api-key", server.lastAuthorization());
      assertEquals(1, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void truncatedStreamReportsError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    // Inference sends one content chunk, NO finish_reason, NO [DONE], then closes.
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", null);
          RecoveryTestServer.sendSse(exchange, chunk);
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      ChatCompletion completion = client.chat(req);
      // The truncation must surface through the stream itself (onError), not only
      // via getError() — a consumer that never checks getError() cannot miss it.
      RuntimeException thrown =
          org.junit.jupiter.api.Assertions.assertThrows(
              RuntimeException.class, completion::collectChunks);
      assertTrue(
          thrown.getMessage().contains("ended before completion"),
          "error should mention truncation: " + thrown.getMessage());
      assertNotNull(completion.getError(), "getError() still exposes the same failure");
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void malformedStreamFrameReportsError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    // A data frame with neither output nor usage is malformed and must surface an error, never a
    // clean completion.
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          RecoveryTestServer.sendSse(exchange, "data: {\"request_id\":\"bad\"}\n\n");
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      ChatCompletion completion = client.chat(req);
      RuntimeException thrown =
          org.junit.jupiter.api.Assertions.assertThrows(
              RuntimeException.class, completion::collectChunks);
      assertTrue(
          thrown.getMessage().contains("missing output or usage"),
          "malformed frame should report an error: " + thrown.getMessage());
      assertNotNull(completion.getError(), "getError() exposes the same failure");
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void completeStreamSucceeds() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", "stop");
          String body = chunk + "data: [DONE]\n\n";
          RecoveryTestServer.sendSse(exchange, body);
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      ChatCompletion completion = client.chat(req);
      completion.collectChunks();
      assertNull(
          completion.getError(),
          "complete stream must not error: "
              + (completion.getError() == null ? "" : completion.getError().getMessage()));
      assertEquals("stop", completion.getFinishReason());
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void unmarkedHttpSessionErrorRecoversBeforeFirstChunk() throws Exception {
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
    try (Client client = newClient(server)) {
      ChatCompletion completion =
          client.chat(
              new ChatCompletionRequest()
                  .setStream(true)
                  .setMessages(java.util.Collections.singletonList(user("hi"))));
      assertTrue(completion.awaitStreamDone(10_000));
      assertEquals("recovered", completion.collectChunks().get(0).getContent());
      assertEquals(2, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void unmarkedHttpSessionErrorSharesOpenAndReadRecoveryBudget() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger attempts = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String error =
              "{\"code\":\"SessionKeyUnavailable\",\"message\":\"stale session\","
                  + "\"request_id\":\"failed\"}";
          if (attempts.getAndIncrement() == 0) {
            RecoveryTestServer.sendJson(exchange, 422, error);
          } else {
            RecoveryTestServer.sendSse(exchange, 422, "data: " + error + "\n\n");
          }
          return true;
        });
    try (Client client = newClient(server)) {
      ChatCompletion completion =
          client.chat(
              new ChatCompletionRequest()
                  .setStream(true)
                  .setMessages(java.util.Collections.singletonList(user("hi"))));
      assertTrue(completion.awaitStreamDone(10_000));
      ApiStatusException error = assertThrows(ApiStatusException.class, completion::collectChunks);
      assertEquals(422, error.getStatusCode().intValue());
      assertEquals("SessionKeyUnavailable", error.getCode());
      assertEquals("stale session", error.getMessage());
      assertEquals("failed", error.getRequestId());
      assertEquals(3, server.keyNegotiationCount());
    } finally {
      server.stop();
    }
  }

  @Test
  public void httpErrorWithoutPayloadDoesNotCompleteSuccessfully() throws Exception {
    for (String body : java.util.Arrays.asList("", "data: [DONE]\n\n")) {
      RecoveryTestServer server = new RecoveryTestServer();
      server.setInferenceHandler(
          (exchange, input, sessionKey, sessionKeyId) -> {
            RecoveryTestServer.sendSse(exchange, 422, body);
            return true;
          });
      try (Client client = newClient(server)) {
        ChatCompletion completion =
            client.chat(
                new ChatCompletionRequest()
                    .setStream(true)
                    .setMessages(java.util.Collections.singletonList(user("hi"))));
        assertTrue(completion.awaitStreamDone(10_000));
        ApiStatusException error =
            assertThrows(ApiStatusException.class, completion::collectChunks);
        assertEquals(422, error.getStatusCode().intValue());
        assertTrue(error.getMessage().contains(HttpGateway.STREAM_ENDED_WITHOUT_ERROR_PAYLOAD));
        assertEquals(1, server.keyNegotiationCount());
      } finally {
        server.stop();
      }
    }
  }

  @Test
  public void integerParametersReachTheGatewayAsIntegers() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setMessages(java.util.Collections.singletonList(user("hi")))
              .setMaxTokens(100)
              .setTopK(20)
              .setSeed(42)
              .setTemperature(0.5);
      client.chat(req);

      // The Go gateway decodes into typed integer fields: 100.0 is rejected, not coerced.
      // Assert on the received literal text, not on a re-parsed numeric value.
      com.google.gson.JsonObject wire =
          com.google.gson.JsonParser.parseString(server.lastRequestBodyString()).getAsJsonObject();
      com.google.gson.JsonObject params = wire.getAsJsonObject("parameters");
      assertEquals("100", params.get("max_tokens").getAsString(), server.lastRequestBodyString());
      assertEquals("20", params.get("top_k").getAsString());
      assertEquals("42", params.get("seed").getAsString());
      assertEquals("0.5", params.get("temperature").getAsString());
      assertEquals("1", wire.getAsJsonObject("input").get("protocol_version").getAsString());
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void integerParametersReachTheGatewayAsIntegersWhenStreaming() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", "stop");
          RecoveryTestServer.sendSse(exchange, chunk + "data: [DONE]\n\n");
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")))
              .setMaxTokens(100)
              .setTopK(20)
              .setSeed(42);
      client.chat(req).collectChunks();

      // The stream path snapshots the request before sending; the snapshot must not re-encode
      // integers as floats either.
      com.google.gson.JsonObject params =
          com.google.gson.JsonParser.parseString(server.lastRequestBodyString())
              .getAsJsonObject()
              .getAsJsonObject("parameters");
      assertEquals("100", params.get("max_tokens").getAsString(), server.lastRequestBodyString());
      assertEquals("20", params.get("top_k").getAsString());
      assertEquals("42", params.get("seed").getAsString());
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void singleflightRetriesAfterLeaderTimeout() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch firstStarted = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    // First key negotiation stalls (so the leader times out); later ones succeed.
    server.setNegotiationHandler(
        input -> {
          if (firstStarted.getCount() > 0) {
            firstStarted.countDown();
            try {
              releaseFirst.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          }
        });
    Client client = newClient(server);
    client.manager().negotiationTimeoutMs = 300; // short so the leader fails fast
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", "stop");
          RecoveryTestServer.sendSse(exchange, chunk + "data: [DONE]\n\n");
          return true;
        });
    // Identical long prompts take the same content-hash affinity lane, so leader and
    // waiter share one base and exercise the singleflight negotiation.
    String longPrompt = repeat("x", 40_000);
    try {
      AtomicReference<Throwable> leaderErr = new AtomicReference<>();
      Thread leader =
          new Thread(
              () -> {
                try {
                  ChatCompletionRequest req =
                      new ChatCompletionRequest()
                          .setStream(true)
                          .setMessages(java.util.Collections.singletonList(user(longPrompt)));
                  client.chat(req);
                } catch (Throwable t) {
                  leaderErr.set(t);
                }
              },
              "leader");
      leader.start();
      assertTrue(firstStarted.await(2, TimeUnit.SECONDS), "first negotiation should start");

      // Waiter: should retry after the leader's timeout and succeed.
      AtomicReference<Throwable> waiterErr = new AtomicReference<>();
      Thread waiter =
          new Thread(
              () -> {
                try {
                  ChatCompletionRequest req =
                      new ChatCompletionRequest()
                          .setStream(true)
                          .setMessages(java.util.Collections.singletonList(user(longPrompt)));
                  ChatCompletion completion = client.chat(req);
                  completion.collectChunks();
                  if (completion.getError() != null) {
                    waiterErr.set(completion.getError());
                  }
                } catch (Throwable t) {
                  waiterErr.set(t);
                }
              },
              "waiter");
      waiter.start();

      // Let the waiter's retried negotiation succeed; then release the stalled leader.
      long deadline = System.currentTimeMillis() + 8_000;
      while (server.keyNegotiationCount() < 2 && System.currentTimeMillis() < deadline) {
        Thread.sleep(20);
      }
      assertTrue(server.keyNegotiationCount() >= 2, "waiter should trigger a second negotiation");
      releaseFirst.countDown();

      waiter.join(10_000);
      leader.join(10_000);
      assertNull(
          waiterErr.get(),
          "waiter should succeed after retry: "
              + (waiterErr.get() == null ? "" : waiterErr.get().getMessage()));
      // The leader ultimately fails (its own negotiation timed out) or recovers;
      // we only assert it did not hang the process.
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void closeUnblocksIdleStream() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch chunkSent = new CountDownLatch(1);
    CountDownLatch releaseHandler = new CountDownLatch(1);
    // Inference sends one chunk, then goes silent WITHOUT [DONE], holding the connection
    // open — the reader thread stays parked in readLine(). Before the force-close fix,
    // client.close() hung until the 1h read timeout; now it must return promptly.
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", null);
          byte[] data = chunk.getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0); // chunked: stream stays open
          java.io.OutputStream out = exchange.getResponseBody();
          out.write(data);
          out.flush();
          chunkSent.countDown();
          try {
            releaseHandler.await(60, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      client.chat(req);
      assertTrue(chunkSent.await(5, TimeUnit.SECONDS), "first chunk should arrive");
      // Give the reader a moment to park on readLine().
      Thread.sleep(300);

      Thread closer = new Thread(client::close, "closer");
      closer.start();
      closer.join(15_000);
      assertFalse(closer.isAlive(), "client.close() must unblock the idle stream reader");
    } finally {
      releaseHandler.countDown();
      server.stop();
    }
  }

  @Test
  public void cancelStreamFinishesWithoutError() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch chunkSent = new CountDownLatch(1);
    CountDownLatch releaseHandler = new CountDownLatch(1);
    // One chunk, then silence: the consumer cancels while the reader is parked in readLine().
    server.setInferenceHandler(
        (exchange, input, sessionKey, sessionKeyId) -> {
          String chunk = server.sseChunk(sessionKey, "hello", null);
          byte[] data = chunk.getBytes(java.nio.charset.StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          java.io.OutputStream out = exchange.getResponseBody();
          out.write(data);
          out.flush();
          chunkSent.countDown();
          try {
            releaseHandler.await(60, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return true;
        });
    Client client = newClient(server);
    try {
      ChatCompletionRequest req =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      ChatCompletion completion = client.chat(req);
      assertTrue(chunkSent.await(5, TimeUnit.SECONDS), "first chunk should arrive");
      Thread.sleep(300); // let the reader park in readLine()

      completion.cancelStream();
      assertTrue(completion.awaitStreamDone(10_000), "cancel must finish the stream promptly");
      assertNull(
          completion.getError(),
          "consumer-initiated cancel completes without error: "
              + (completion.getError() == null ? "" : completion.getError().getMessage()));

      Thread closer = new Thread(client::close, "closer");
      closer.start();
      closer.join(10_000);
      assertFalse(closer.isAlive(), "client.close() must return promptly after cancel");
    } finally {
      releaseHandler.countDown();
      server.stop();
    }
  }

  @Test
  public void acquireRechecksClosedAfterTakingLifecycleLock() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Client client = newClient(server);
    SessionManager manager = client.manager();
    java.lang.reflect.Field lockField = SessionManager.class.getDeclaredField("lifecycleLock");
    lockField.setAccessible(true);
    java.util.concurrent.locks.ReentrantReadWriteLock lifecycleLock =
        (java.util.concurrent.locks.ReentrantReadWriteLock) lockField.get(manager);
    java.lang.reflect.Field closedField = SessionManager.class.getDeclaredField("closed");
    closedField.setAccessible(true);

    AtomicReference<Throwable> acquireError = new AtomicReference<>();
    AtomicReference<SessionManager.SessionHolder> acquired = new AtomicReference<>();
    Thread acquirer =
        new Thread(
            () -> {
              try {
                acquired.set(
                    manager.acquire(
                        "test-model", null, java.util.Collections.singletonList(user("hi")), null));
              } catch (Throwable t) {
                acquireError.set(t);
              }
            },
            "acquire-after-close-race");

    lifecycleLock.writeLock().lock();
    try {
      acquirer.start();
      long deadline = System.currentTimeMillis() + 2_000;
      while (acquirer.getState() != Thread.State.WAITING
          && acquirer.getState() != Thread.State.BLOCKED
          && System.currentTimeMillis() < deadline) {
        Thread.sleep(10);
      }
      // Simulate close() publishing the closed state while it owns the lifecycle write lock.
      // A pre-fix acquire() had already checked `closed` before blocking and would continue after
      // this lock is released; the fixed implementation checks only after obtaining its read lock.
      closedField.setBoolean(manager, true);
    } finally {
      lifecycleLock.writeLock().unlock();
    }

    try {
      acquirer.join(5_000);
      assertFalse(acquirer.isAlive(), "acquire must not hang behind close");
      assertNull(acquired.get(), "acquire must not create a session after close");
      assertNotNull(acquireError.get(), "acquire must reject a closed manager");
      assertTrue(acquireError.get().getMessage().contains("closed"));
    } finally {
      closedField.setBoolean(manager, false);
      client.close();
      server.stop();
    }
  }

  private static String repeat(String s, int times) {
    StringBuilder sb = new StringBuilder(s.length() * times);
    for (int i = 0; i < times; i++) {
      sb.append(s);
    }
    return sb.toString();
  }

  @Test
  public void exhaustedStreamOpenInvalidatesSessionBeforeNextCall() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    server.setInferenceHandler(
        (exchange, input, key, id) -> {
          RecoveryTestServer.sendJson(
              exchange, 422, "{\"code\":\"SessionKeyUnavailable\",\"message\":\"expired\"}");
          return true;
        });
    Client client =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setShortSessionShards(1)
                .setDisableTransparencyReport(true));
    client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    try {
      ChatCompletionRequest request =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      org.junit.jupiter.api.Assertions.assertThrows(
          RuntimeException.class, () -> client.chat(request));
      int first = server.keyNegotiationCount();
      assertEquals(3, first);
      org.junit.jupiter.api.Assertions.assertThrows(
          RuntimeException.class, () -> client.chat(request));
      assertEquals(
          first + 3, server.keyNegotiationCount(), "next call starts with a fresh negotiation");
    } finally {
      client.close();
      server.stop();
    }
  }

  @Test
  public void queuedTypedStreamCompletesOnClientCloseWithReports() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    CountDownLatch release = new CountDownLatch(1);
    server.setInferenceHandler(
        (exchange, input, key, id) -> {
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          exchange.getResponseBody().flush();
          try {
            release.await(10, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          return true;
        });
    java.nio.file.Path reports = java.nio.file.Files.createTempDirectory("typed-queue-report");
    Client client =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setTransparencyReportDir(reports.toString()));
    client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    java.lang.reflect.Field field = SessionManager.class.getDeclaredField("streamExecutor");
    field.setAccessible(true);
    StreamExecutor original = (StreamExecutor) field.get(client.manager());
    original.shutdown();
    field.set(client.manager(), new StreamExecutor(1));
    try {
      ChatCompletionRequest request =
          new ChatCompletionRequest()
              .setStream(true)
              .setMessages(java.util.Collections.singletonList(user("hi")));
      ChatCompletion running = client.chat(request);
      ChatCompletion queued = client.chat(request);
      org.junit.jupiter.api.Assertions.assertThrows(
          RuntimeException.class, () -> client.chat(request));
      assertEquals(
          2, client.manager().openStreamCount(), "rejected submission closes its opened response");
      Thread closer = new Thread(client::close);
      closer.setDaemon(true);
      closer.start();
      closer.join(3000);
      assertFalse(closer.isAlive(), "close must not wait forever for a never-started worker");
      assertTrue(running.awaitStreamDone(1000));
      assertTrue(queued.awaitStreamDone(1000));
      assertEquals(0, client.manager().openStreamCount());
    } finally {
      release.countDown();
      client.close();
      server.stop();
    }
  }

  private static Message user(String content) {
    return Message.builder().role("user").content(content).build();
  }
}
