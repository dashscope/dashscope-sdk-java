// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.TaskEvent;
import com.alibaba.dashscope.transport.ws.TaskProtocol;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for {@code audio.asr} (audio design §11). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AsrMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(server.url("/api-ws/v1/inference").toString())
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .raiseOnError(true)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  /** Server-side ws endpoint reacting to run/finish-task. */
  private static final class AsrServerSocket extends WebSocketListener {
    final CountDownLatch opened = new CountDownLatch(1);
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<WebSocket> socket = new AtomicReference<>();
    final BlockingQueue<JsonNode> texts = new LinkedBlockingQueue<>();
    final BlockingQueue<ByteString> binaries = new LinkedBlockingQueue<>();
    volatile boolean respondToRun = true;
    volatile boolean respondToFinish = true;

    @Override
    public void onOpen(WebSocket webSocket, okhttp3.Response response) {
      socket.set(webSocket);
      opened.countDown();
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      try {
        JsonNode frame = MAPPER.readTree(text);
        texts.add(frame);
        String action = frame.get("header").get("action").asText();
        String taskId = frame.get("header").get("task_id").asText();
        if ("run-task".equals(action) && respondToRun) {
          send(taskId, "task-started", null);
        } else if ("finish-task".equals(action) && respondToFinish) {
          send(
              taskId,
              "task-finished",
              "{\"output\":{},\"usage\":{\"input_tokens\":1,\"output_tokens\":2,"
                  + "\"total_tokens\":3}}");
        }
      } catch (IOException e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public void onMessage(WebSocket webSocket, ByteString bytes) {
      binaries.add(bytes);
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable failure, okhttp3.Response response) {
      closed.countDown();
    }

    void awaitOpen() throws InterruptedException {
      assertTrue(opened.await(10, TimeUnit.SECONDS), "server socket never opened");
    }

    /** Sends a task frame; {@code payloadJson} is the payload OBJECT (or null for {@code {}}). */
    void send(String taskId, String event, String payloadJson) {
      String payload = payloadJson != null ? payloadJson : "{}";
      socket
          .get()
          .send(
              "{\"header\":{\"task_id\":\""
                  + taskId
                  + "\",\"event\":\""
                  + event
                  + "\"},\"payload\":"
                  + payload
                  + "}");
    }

    JsonNode nextText() throws InterruptedException {
      JsonNode frame = texts.poll(10, TimeUnit.SECONDS);
      assertNotNull(frame, "timed out waiting for a client text frame");
      return frame;
    }
  }

  private AsrServerSocket enqueueUpgrade() {
    AsrServerSocket listener = new AsrServerSocket();
    server.enqueue(new MockResponse().withWebSocketUpgrade(listener));
    return listener;
  }

  private static AsrSessionParams params() {
    return AsrSessionParams.builder()
        .model("paraformer-realtime-v2")
        .format("pcm")
        .sampleRate(16000)
        .build();
  }

  @Test
  void recognizeFullLifecycle() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.awaitOpen();

      JsonNode runTask = socket.nextText();
      assertEquals("run-task", runTask.get("header").get("action").asText());
      assertEquals("duplex", runTask.get("header").get("streaming").asText());
      JsonNode payload = runTask.get("payload");
      assertEquals("audio", payload.get("task_group").asText());
      assertEquals("asr", payload.get("task").asText());
      assertEquals("recognition", payload.get("function").asText());
      assertEquals("paraformer-realtime-v2", payload.get("model").asText());
      assertEquals("pcm", payload.get("parameters").get("format").asText());
      assertEquals(16000, payload.get("parameters").get("sample_rate").asInt());
      String taskId = runTask.get("header").get("task_id").asText();
      assertEquals(taskId, asr.getTaskId());
      assertEquals(taskId, asr.getRequestId());

      asr.sendAudioFrame(new byte[] {1, 2, 3, 4});
      ByteString frame = socket.binaries.poll(10, TimeUnit.SECONDS);
      assertNotNull(frame);
      assertEquals(4, frame.size());

      asr.updateContext(Collections.singletonMap("context", "对话上下文"));
      JsonNode continueTask = socket.nextText();
      assertEquals("continue-task", continueTask.get("header").get("action").asText());
      assertEquals(taskId, continueTask.get("header").get("task_id").asText());
      assertEquals("对话上下文", continueTask.get("payload").get("input").get("context").asText());

      // Heartbeat sentence + a real sentence.
      socket.send(
          taskId,
          "result-generated",
          "{\"output\":{\"sentence\":{\"begin_time\":0,\"end_time\":100,"
              + "\"text\":\"\",\"heartbeat\":true}}}");
      socket.send(
          taskId,
          "result-generated",
          "{\"output\":{\"sentence\":{\"begin_time\":100,\"end_time\":900,"
              + "\"text\":\"你好\",\"sentence_end\":true}}}");

      asr.stop();
      JsonNode finishTask = socket.nextText();
      assertEquals("finish-task", finishTask.get("header").get("action").asText());

      List<AsrResult> results = new ArrayList<>();
      for (AsrResult r : asr.results()) {
        results.add(r);
      }
      // Heartbeat filtered; exactly one typed result.
      assertEquals(1, results.size());
      assertEquals("你好", results.get(0).getSentence().getText());
      assertEquals(Long.valueOf(100), results.get(0).getSentence().getBeginTime());
      assertTrue(results.get(0).getSentence().getSentenceEnd());

      assertNotNull(asr.getFirstPackageDelay());
      assertNotNull(asr.getLastPackageDelay());
      assertNotNull(asr.getUsage());
      assertEquals(3, asr.getUsage().getTotalTokens());
      assertEquals("task-finished", asr.getLastResponse().getEvent());
      assertEquals(asr.getTaskId(), asr.getLastResponse().getTaskId());
      assertEquals(asr.getRequestId(), asr.getLastResponse().getRequestId());

      // events() replays the full raw stream including task-finished.
      List<String> events = new ArrayList<>();
      for (JsonNode raw : asr.events()) {
        events.add(raw.get("header").get("event").asText());
      }
      assertTrue(events.contains("result-generated"));
      assertEquals("task-finished", events.get(events.size() - 1));
    }
  }

  @Test
  void pullFirstPackageDelayUsesWireArrivalTime() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      String taskId = asr.getTaskId();

      asr.sendAudioFrame(new byte[] {1, 2, 3, 4});
      long firstFrameSentNanos = System.nanoTime();
      assertNotNull(socket.binaries.poll(10, TimeUnit.SECONDS));

      // First result reaches the wire long before the caller stops sending audio.
      Thread.sleep(200);
      socket.send(
          taskId,
          "result-generated",
          "{\"output\":{\"sentence\":{\"begin_time\":0,\"end_time\":200,"
              + "\"text\":\"你好\",\"sentence_end\":true}}}");
      long resultSentNanos = System.nanoTime();

      // Pull mode: nothing pumps while the caller keeps "recording" without consuming.
      Thread.sleep(800);
      asr.stop();
      for (AsrResult ignored : asr.results()) {
        // drain
      }

      long wireMs = Duration.ofNanos(resultSentNanos - firstFrameSentNanos).toMillis();
      long getterMs = asr.getFirstPackageDelay().toMillis();
      assertTrue(
          Math.abs(getterMs - wireMs) < 400,
          "firstPackageDelay=" + getterMs + "ms should track wire arrival " + wireMs + "ms");
    }
  }

  @Test
  void malformedBufferedTypedResultRetainsFailureAndNeverReturnsLease() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    AsrServerSocket replacement = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      String physicalId =
          ((TaskChannel) sessionField("channel").get(asr)).connectionInfo().getConnectionId();
      socket.send(
          asr.getTaskId(),
          "result-generated",
          "{\"output\":{\"sentence\":{\"text\":\"bad\",\"begin_time\":\"invalid\"}}}");
      asr.stop();
      Iterator<AsrResult> results = asr.results().iterator();
      RuntimeException failure = assertThrows(RuntimeException.class, results::hasNext);
      // Catching a conversion error must not permit exhaustion to recycle a poisoned socket.
      assertSame(failure, assertThrows(RuntimeException.class, results::hasNext));
      assertSame(failure, assertThrows(RuntimeException.class, results::next));
      assertTrue(socket.closed.await(2, TimeUnit.SECONDS));
      try (RecognitionSession next = client.audio().asr().createSession(params())) {
        next.start();
        replacement.nextText();
        assertFalse(
            physicalId.equals(
                ((TaskChannel) sessionField("channel").get(next))
                    .connectionInfo()
                    .getConnectionId()));
        next.stop();
        assertFalse(next.results().iterator().hasNext());
      }
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void preTaskIdWinsOverRandomUuid() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(
                AsrSessionParams.builder()
                    .model("paraformer-realtime-v2")
                    .format("pcm")
                    .sampleRate(16000)
                    .preTaskId("fixed-task-id")
                    .build())) {
      asr.start();
      JsonNode runTask = socket.nextText();
      assertEquals("fixed-task-id", runTask.get("header").get("task_id").asText());
      assertEquals(
          "fixed-task-id", runTask.get("payload").get("parameters").get("pre_task_id").asText());
      assertEquals("fixed-task-id", asr.getTaskId());
    }
  }

  @Test
  void phraseIdMapsToTopLevelResources() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(
                AsrSessionParams.builder()
                    .model("paraformer-realtime-v2")
                    .phraseId("phrase-123")
                    .build())) {
      asr.start();
      JsonNode runTask = socket.nextText();
      JsonNode resources = runTask.get("payload").get("resources");
      assertNotNull(resources);
      assertEquals("phrase-123", resources.get(0).get("resource_id").asText());
      assertEquals("asr_phrase", resources.get(0).get("resource_type").asText());
      assertFalse(runTask.get("payload").get("parameters").has("phrase_id"));
    }
  }

  @Test
  void taskFailedRaisesBusinessErrorAndNoFinishedEvent() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      String taskId = asr.getTaskId();
      socket.send(taskId, "result-generated", "{\"output\":{\"sentence\":{\"text\":\"你\"}}}");
      socket
          .socket
          .get()
          .send(
              "{\"header\":{\"task_id\":\""
                  + taskId
                  + "\",\"event\":\"task-failed\","
                  + "\"error_code\":\"DecodingError\",\"error_message\":\"decode failed\"},"
                  + "\"payload\":{}}");

      List<String> texts = new ArrayList<>();
      ApiStatusException e =
          assertThrows(
              ApiStatusException.class,
              () -> {
                for (AsrResult r : asr.results()) {
                  texts.add(r.getSentence().getText());
                }
              });
      assertEquals("DecodingError", e.getCode());
      assertEquals("decode failed", e.getMessage());
      assertEquals(200, e.getStatusCode());
      assertEquals(java.util.Arrays.asList("你"), texts);
      // §6 close timing: the socket is closed before the failure reaches the caller.
      assertTrue(socket.closed.await(10, TimeUnit.SECONDS), "socket not closed after task-failed");
      // No task-finished was ever produced: the failure is the terminal truth.
      List<String> events = new ArrayList<>();
      assertThrows(
          ApiStatusException.class,
          () -> {
            for (JsonNode raw : asr.events()) {
              events.add(raw.get("header").get("event").asText());
            }
          });
      assertFalse(events.contains("task-finished"));
    }
  }

  @Test
  void stopWithoutTaskFinishedTimesOut() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      assertThrows(ApiTimeoutException.class, () -> asr.stop(Duration.ofMillis(300)));
      assertTrue(socket.closed.await(2, TimeUnit.SECONDS), "timeout did not close the session");
    }
  }

  @Test
  void taskStartedWaitHonorsRequestOptionsTimeout() {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToRun = false;
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(
                params(), RequestOptions.builder().timeout(Duration.ofMillis(200)).build())) {
      assertTimeoutPreemptively(
          Duration.ofSeconds(2), () -> assertThrows(ApiTimeoutException.class, asr::start));
    }
  }

  @Test
  void closeInterruptsTaskStartedWait() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToRun = false;
    RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(
                params(), RequestOptions.builder().timeout(Duration.ofSeconds(30)).build());
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread starter =
        new Thread(
            () -> {
              try {
                asr.start();
              } catch (Throwable e) {
                failure.set(e);
              }
            },
            "asr-start");
    starter.start();
    socket.nextText();

    asr.close();

    starter.join(1000);
    assertFalse(starter.isAlive(), "close did not interrupt task-started wait");
    assertTrue(failure.get() instanceof SdkException);
  }

  @Test
  void closeIsIdempotentAndSessionIsNotRestartable() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      socket.send(
          asr.getTaskId(), "result-generated", "{\"output\":{\"sentence\":{\"text\":\"old\"}}}");
      Iterator<AsrResult> oldResults = asr.results().iterator();
      assertTrue(oldResults.hasNext());
      asr.close();
      asr.close();

      SdkException e = assertThrows(SdkException.class, asr::start);
      assertEquals("sdk.ws.IllegalState", e.getCode());
      assertFalse(oldResults.hasNext(), "iterator survived close");
    }
  }

  @Test
  void earlyDefaultBinarySessionCloseInvalidatesConnection() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      WsConnection connection = AudioTestChannels.physical(asr);
      asr.close();
      assertTrue(socket.closed.await(2, TimeUnit.SECONDS));
      assertThrows(SdkException.class, () -> connection.attach("task-other"));
      AsrServerSocket replacement = enqueueUpgrade();
      try (RecognitionSession next = client.audio().asr().createSession(params())) {
        next.start();
        replacement.nextText();
        assertFalse(connection == AudioTestChannels.physical(next));
      }
      assertEquals(2, server.getRequestCount());
    }
  }

  @Test
  void stopDeadlineIncludesConcurrentReceiveWait() throws Exception {
    assertStopDeadlineIncludesReceiveWait(false);
  }

  @Test
  void defaultStopPreservesTimeoutForConcurrentReceiver() throws Exception {
    assertStopDeadlineIncludesReceiveWait(true);
  }

  private void assertStopDeadlineIncludesReceiveWait(boolean assertFirstCause) throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(
                params(), RequestOptions.builder().timeout(Duration.ofSeconds(30)).build())) {
      asr.start();
      socket.nextText();
      CountDownLatch receiving = new CountDownLatch(1);
      TaskChannel original = observeReceive(asr, receiving);
      CountDownLatch stopped = new CountDownLatch(1);
      AtomicReference<Throwable> stopFailure = new AtomicReference<>();
      AtomicReference<Throwable> receiveFailure = new AtomicReference<>();
      Thread receiver =
          new Thread(
              () -> {
                try {
                  asr.events().iterator().hasNext();
                } catch (Throwable e) {
                  receiveFailure.set(e);
                }
              },
              "asr-blocked-receiver");
      Thread stopper =
          new Thread(
              () -> {
                try {
                  asr.stop(Duration.ofMillis(100));
                } catch (Throwable e) {
                  stopFailure.set(e);
                } finally {
                  stopped.countDown();
                }
              },
              "asr-short-stop");
      try {
        receiver.start();
        assertTrue(receiving.await(2, TimeUnit.SECONDS), "receiver did not enter recv");
        stopper.start();
        assertTrue(stopped.await(1, TimeUnit.SECONDS), "stop waited for the 30s receiver timeout");
        assertTrue(
            stopFailure.get() instanceof ApiTimeoutException, String.valueOf(stopFailure.get()));
        assertTrue(
            socket.closed.await(1, TimeUnit.SECONDS), "stop timeout did not close the socket");
      } finally {
        releaseAndJoin(original, receiver, stopper);
      }
      if (assertFirstCause) {
        assertSame(stopFailure.get(), receiveFailure.get(), "receiver lost the original timeout");
      } else {
        assertTrue(
            receiveFailure.get() == null || receiveFailure.get() instanceof DashScopeException,
            String.valueOf(receiveFailure.get()));
      }
    }
  }

  @Test
  @Timeout(10)
  void malformedReceiveClosesDefaultConnectionAndPreservesFailure() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      Iterator<JsonNode> events = asr.events().iterator();
      socket.socket.get().send("{invalid-json");
      SdkException failure = assertThrows(SdkException.class, events::hasNext);
      assertEquals("sdk.ws.ProtocolError", failure.getCode());
      assertAll(
          () ->
              assertTrue(
                  socket.closed.await(1, TimeUnit.SECONDS), "parse failure leaked the socket"),
          () -> assertStableReceiveFailure(asr, events, failure));
    }
  }

  @Test
  void interruptedReceiveClosesDefaultConnectionAndPreservesFailure() throws Exception {
    assertInterruptedReceiveCloses(false);
  }

  @Test
  void interruptedReceiveIsolatesIndependentDefaultSession() throws Exception {
    assertInterruptedReceiveCloses(true);
  }

  private void assertInterruptedReceiveCloses(boolean withSurvivor) throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    RequestOptions options = RequestOptions.builder().timeout(Duration.ofSeconds(30)).build();
    AsrServerSocket survivorSocket = withSurvivor ? enqueueUpgrade() : null;
    try (RecognitionSession asr = client.audio().asr().createSession(params(), options);
        RecognitionSession survivor =
            withSurvivor ? client.audio().asr().createSession(params()) : null) {
      asr.start();
      socket.nextText();
      WsConnection connection = AudioTestChannels.physical(asr);
      if (survivor != null) {
        survivor.start();
        survivorSocket.nextText();
        assertFalse(connection == AudioTestChannels.physical(survivor));
      }
      CountDownLatch receiving = new CountDownLatch(1);
      TaskChannel original = observeReceive(asr, receiving);
      Iterator<JsonNode> events = asr.events().iterator();
      AtomicReference<Throwable> failure = new AtomicReference<>();
      AtomicBoolean interrupted = new AtomicBoolean();
      CountDownLatch received = new CountDownLatch(1);
      Thread receiver =
          new Thread(
              () -> {
                try {
                  events.hasNext();
                } catch (Throwable e) {
                  failure.set(e);
                } finally {
                  interrupted.set(Thread.currentThread().isInterrupted());
                  received.countDown();
                }
              },
              "asr-interrupted-receiver");
      try {
        receiver.start();
        assertTrue(receiving.await(2, TimeUnit.SECONDS));
        receiver.interrupt();
        assertTrue(received.await(1, TimeUnit.SECONDS), "interrupted recv did not return");
        assertTrue(failure.get() instanceof ApiConnectionException, String.valueOf(failure.get()));
        assertEquals(
            "sdk.ConnectionInterrupted", ((ApiConnectionException) failure.get()).getCode());
        assertTrue(interrupted.get(), "interrupt status was lost");
        assertAll(
            () -> assertStableReceiveFailure(asr, events, (RuntimeException) failure.get()),
            () ->
                assertTrue(
                    socket.closed.await(1, TimeUnit.SECONDS), "interrupted recv leaked socket"),
            () -> {
              if (withSurvivor) {
                survivor.sendAudioFrame(new byte[] {7});
                assertEquals(
                    ByteString.of((byte) 7), survivorSocket.binaries.poll(2, TimeUnit.SECONDS));
                survivor.stop();
                assertFalse(survivor.results().iterator().hasNext());
              }
            },
            () -> {
              if (withSurvivor) {
                // No task-finished: the retired physical socket must reject every new task.
                assertThrows(
                    SdkException.class,
                    () -> {
                      try (TaskChannel ignored = connection.attach("after-interrupted-asr")) {
                        // A successful attach would allow unsafe cross-task binary reuse.
                      }
                    });
              }
            });
      } finally {
        releaseAndJoin(original, receiver);
      }
    }
  }

  @Test
  void explicitQueueCapacityBoundsStopBuffer() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(params(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      asr.start();
      socket.nextText();
      scriptReceive(
          asr,
          resultEvent(asr, "one"),
          resultEvent(asr, "two"),
          resultEvent(asr, "three"),
          finishedEvent(asr));
      SdkException failure =
          assertThrows(SdkException.class, () -> asr.stop(Duration.ofSeconds(1)));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertTrue(delivered(asr).size() <= 2, "session buffer exceeded the explicit capacity");
      assertTrue(
          socket.closed.await(1, TimeUnit.SECONDS),
          "overflow must close the currently leased socket");
    }
  }

  @Test
  void defaultRequestCapacityBoundsSessionBuffer() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    socket.respondToFinish = false;
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(params(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      asr.start();
      socket.nextText();
      scriptReceive(
          asr,
          resultEvent(asr, "one"),
          resultEvent(asr, "two"),
          resultEvent(asr, "three"),
          finishedEvent(asr));
      SdkException failure =
          assertThrows(SdkException.class, () -> asr.stop(Duration.ofSeconds(1)));
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertTrue(delivered(asr).isEmpty());
      assertTrue(socket.closed.await(1, TimeUnit.SECONDS));
    }
  }

  @Test
  void explicitQueueCapacityBoundsConsumedResultHistory() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr =
        client
            .audio()
            .asr()
            .createSession(params(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      asr.start();
      socket.nextText();
      scriptReceive(
          asr,
          resultEvent(asr, "one"),
          resultEvent(asr, "two"),
          resultEvent(asr, "three"),
          finishedEvent(asr));
      List<String> actual = new ArrayList<>();
      try {
        for (AsrResult result : asr.results()) {
          actual.add(result.getSentence().getText());
          assertTrue(
              delivered(asr).size() <= 2, "consumed results are still retained without a bound");
        }
        assertEquals(
            Arrays.asList("one", "two", "three"), actual, "must not silently drop results");
      } catch (SdkException failure) {
        // Explicitly bounded mode may fail loudly or release consumed history, never grow forever.
        assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
        assertTrue(socket.closed.await(1, TimeUnit.SECONDS));
      }
      assertTrue(delivered(asr).size() <= 2);
    }
  }

  @Test
  void closeReleasesDefaultReplayHistory() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      socket.send(
          asr.getTaskId(), "result-generated", "{\"output\":{\"sentence\":{\"text\":\"one\"}}}");
      socket.send(
          asr.getTaskId(), "result-generated", "{\"output\":{\"sentence\":{\"text\":\"two\"}}}");
      asr.stop();
      // Null capacity retains the existing replay contract until explicit close, including raw
      // events.
      for (int replay = 0; replay < 2; replay++) {
        List<String> texts = new ArrayList<>();
        for (AsrResult result : asr.results()) {
          texts.add(result.getSentence().getText());
        }
        assertEquals(Arrays.asList("one", "two"), texts);
      }
      List<String> events = new ArrayList<>();
      for (JsonNode event : asr.events()) {
        events.add(event.path("header").path("event").asText());
      }
      assertEquals(Arrays.asList("result-generated", "result-generated", "task-finished"), events);
      assertFalse(delivered(asr).isEmpty());
      Iterator<AsrResult> prefetched = asr.results().iterator();
      assertTrue(prefetched.hasNext());
      asr.close();
      assertTrue(delivered(asr).isEmpty(), "close retained the replay history");
      assertFalse(prefetched.hasNext(), "close retained a prefetched result");
      assertThrows(java.util.NoSuchElementException.class, prefetched::next);
    }
  }

  @Test
  void resultsAndTerminalSnapshotCarryUsage() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      asr.start();
      socket.nextText();
      socket.send(
          asr.getTaskId(),
          "result-generated",
          "{\"output\":{\"sentence\":{\"text\":\"one\"}},"
              + "\"usage\":{\"input_tokens\":2,\"output_tokens\":5,\"total_tokens\":7}}");
      asr.stop();
      AsrResult result = asr.results().iterator().next();
      assertEquals(7, result.getUsage().getTotalTokens());
      assertEquals(3, asr.getLastResponse().getUsage().getTotalTokens());
    }
  }

  @Test
  void normalDefaultTerminalExhaustionPreservesBinaryConnectionReuse() throws Exception {
    AsrServerSocket socket = enqueueUpgrade();
    {
      for (int task = 0; task < 2; task++) {
        try (RecognitionSession asr = client.audio().asr().createSession(params())) {
          asr.start();
          assertEquals("run-task", socket.nextText().path("header").path("action").asText());
          asr.sendAudioFrame(new byte[] {(byte) task});
          assertEquals(ByteString.of((byte) task), socket.binaries.poll(2, TimeUnit.SECONDS));
          asr.stop();
          assertEquals("finish-task", socket.nextText().path("header").path("action").asText());
          assertFalse(asr.results().iterator().hasNext());
        }
      }
      assertEquals(
          1, server.getRequestCount(), "normal terminal close must reuse the physical socket");
    }
  }

  private static void assertStableReceiveFailure(
      RecognitionSession asr, Iterator<JsonNode> events, RuntimeException failure)
      throws Exception {
    // Check state before re-entering hasNext, so the unfixed implementation cannot block this test.
    assertSame(
        failure, sessionField("terminalFailure").get(asr), "recv escaped without a stable failure");
    assertEquals(Boolean.TRUE, sessionField("terminal").get(asr));
    assertSame(failure, assertThrows(RuntimeException.class, events::hasNext));
    assertSame(
        failure, assertThrows(RuntimeException.class, () -> asr.sendAudioFrame(new byte[] {1})));
  }

  private static Field sessionField(String name) throws Exception {
    Field field = RecognitionSession.class.getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  private static Collection<?> delivered(RecognitionSession asr) throws Exception {
    return (Collection<?>) sessionField("delivered").get(asr);
  }

  private static TaskChannel observeReceive(RecognitionSession asr, CountDownLatch entered)
      throws Exception {
    Field field = sessionField("channel");
    TaskChannel original = (TaskChannel) field.get(asr);
    field.set(
        asr,
        new ForwardingChannel(original) {
          @Override
          public TaskEvent recv(Duration timeout) {
            // The caller has acquired its receive/pump lock; leave the blocking operation real.
            entered.countDown();
            return super.recv(timeout);
          }
        });
    return original;
  }

  private static void scriptReceive(RecognitionSession asr, TaskEvent... events) throws Exception {
    Field field = sessionField("channel");
    TaskChannel original = (TaskChannel) field.get(asr);
    Iterator<TaskEvent> input = Arrays.asList(events).iterator();
    // Keep transport overflow from masking the session buffer limit.
    field.set(
        asr,
        new ForwardingChannel(original) {
          @Override
          public TaskEvent recv(Duration timeout) {
            return input.next();
          }
        });
  }

  private static TaskEvent resultEvent(RecognitionSession asr, String text) {
    return TaskProtocol.parse(
        "{\"header\":{\"task_id\":\""
            + asr.getTaskId()
            + "\",\"event\":\"result-generated\"},\"payload\":{\"output\":{\"sentence\":{\"text\":\""
            + text
            + "\"}}}}");
  }

  private static TaskEvent finishedEvent(RecognitionSession asr) {
    return TaskProtocol.parse(
        "{\"header\":{\"task_id\":\""
            + asr.getTaskId()
            + "\",\"event\":\"task-finished\"},\"payload\":{}}");
  }

  private static void releaseAndJoin(TaskChannel original, Thread... threads) throws Exception {
    try {
      // Bypass the session lock during cleanup even if the deadline regression is still present.
      original.close();
    } finally {
      for (Thread thread : threads) {
        thread.interrupt();
      }
      for (Thread thread : threads) {
        thread.join(2000);
      }
      for (Thread thread : threads) {
        assertFalse(thread.isAlive(), "test worker leaked: " + thread.getName());
      }
    }
  }

  private static class ForwardingChannel implements TaskChannel {
    private final TaskChannel delegate;

    ForwardingChannel(TaskChannel delegate) {
      this.delegate = delegate;
    }

    @Override
    public void awaitOpen(Duration timeout) {
      delegate.awaitOpen(timeout);
    }

    @Override
    public void release() {
      delegate.release();
    }

    @Override
    public void cancel() {
      delegate.cancel();
    }

    @Override
    public String taskId() {
      return delegate.taskId();
    }

    @Override
    public boolean isTerminalReceived() {
      return delegate.isTerminalReceived();
    }

    @Override
    public TaskEvent terminalEvent() {
      return delegate.terminalEvent();
    }

    @Override
    public com.alibaba.dashscope.transport.ws.WsConnectionInfo connectionInfo() {
      return delegate.connectionInfo();
    }

    @Override
    public void notifyTaskStarted(
        TaskEvent event,
        java.util.function.Consumer<com.alibaba.dashscope.transport.ws.WsTaskInfo> callback) {
      delegate.notifyTaskStarted(event, callback);
    }

    @Override
    public <T> void notifyLifecycle(T info, java.util.function.Consumer<T> callback) {
      delegate.notifyLifecycle(info, callback);
    }

    @Override
    public void sendText(String json) {
      delegate.sendText(json);
    }

    @Override
    public void sendBinary(ByteBuffer data) {
      delegate.sendBinary(data);
    }

    @Override
    public TaskEvent recv(Duration timeout) {
      return delegate.recv(timeout);
    }

    @Override
    public void close() {
      delegate.close();
    }
  }

  @Test
  void transcribeSubmitsAsyncJobAndWaits() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"tx-1\",\"task_status\":\"PENDING\"},"
                    + "\"request_id\":\"r-submit\"}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"tx-1\",\"task_status\":\"SUCCEEDED\","
                    + "\"results\":[{\"transcription_url\":\"http://x/1.json\"}]},"
                    + "\"usage\":{\"input_tokens\":10},\"request_id\":\"r-fetch\"}"));

    Job job =
        assertTimeoutPreemptively(
            Duration.ofSeconds(5),
            () ->
                client
                    .audio()
                    .asr()
                    .transcribe(
                        AsrTranscribeParams.builder()
                            .fileUrls(java.util.Arrays.asList("http://files/a.wav"))
                            .build()));

    assertEquals("tx-1", job.getTaskId());
    assertTrue(job.isSucceeded());
    assertTrue(job.isFinished());
    assertFalse(job.isError());
    assertEquals(200, job.getStatusCode());
    assertEquals("r-fetch", job.getRequestId());
    assertEquals(
        "http://x/1.json", job.getOutput().get("results").get(0).get("transcription_url").asText());
    assertEquals(2, server.getRequestCount());

    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(submit);
    assertEquals("POST", submit.getMethod());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    assertEquals("/services/audio/asr/transcription", submit.getPath());
    JsonNode body = MAPPER.readTree(submit.getBody().readUtf8());
    assertEquals(AsrTranscribeParams.DEFAULT_MODEL, body.get("model").asText());
    assertEquals("http://files/a.wav", body.get("input").get("file_urls").get(0).asText());

    RecordedRequest fetch = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(fetch);
    assertEquals("GET", fetch.getMethod());
    assertEquals("/tasks/tx-1", fetch.getPath());
  }

  @Test
  void transcribeReturnsSubmitErrorWithoutPollingWhenRaiseOnErrorFalse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"InvalidParameter\",\"message\":\"file_urls is invalid\","
                    + "\"request_id\":\"asr-submit-error\"}"));
    // Keep the unfixed jobs.wait(null) path finite; this response must never replace the error.
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"unexpected-poll\",\"task_status\":\"SUCCEEDED\"},"
                    + "\"request_id\":\"asr-unexpected-fetch\"}"));

    try (DashScopeClient laxClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(2))
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Job job =
          assertTimeoutPreemptively(
              Duration.ofSeconds(5),
              () ->
                  laxClient
                      .audio()
                      .asr()
                      .transcribe(
                          AsrTranscribeParams.builder()
                              .fileUrls(
                                  Collections.singletonList(server.url("/audio.wav").toString()))
                              .build()));

      assertAll(
          () -> assertTrue(job.isError()),
          () -> assertEquals(400, job.getStatusCode()),
          () -> assertEquals("InvalidParameter", job.getCode()),
          () -> assertEquals("file_urls is invalid", job.getMessage()),
          () -> assertEquals("asr-submit-error", job.getRequestId()),
          () -> assertNull(job.getTaskId()),
          () -> assertNull(job.getTaskStatus()),
          () -> assertNull(job.getOutput()),
          () -> assertEquals(1, server.getRequestCount()));
      RecordedRequest submit = server.takeRequest(1, TimeUnit.SECONDS);
      assertNotNull(submit);
      assertEquals("POST", submit.getMethod());
      assertEquals("/services/audio/asr/transcription", submit.getPath());
      assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    }
  }

  @Test
  void audioJobsWaitReturnsQueryErrorInsteadOfTimingOutWhenRaiseOnErrorFalse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"InvalidParameter\",\"message\":\"task is unavailable\","
                    + "\"request_id\":\"asr-query-error\"}"));

    try (DashScopeClient laxClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(2))
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Job job =
          assertTimeoutPreemptively(
              Duration.ofSeconds(5),
              () ->
                  laxClient
                      .audio()
                      .asr()
                      .jobs()
                      .wait("tx-query-error", Duration.ofMillis(750), RequestOptions.NONE));

      assertAll(
          () -> assertTrue(job.isError()),
          () -> assertEquals(400, job.getStatusCode()),
          () -> assertEquals("InvalidParameter", job.getCode()),
          () -> assertEquals("task is unavailable", job.getMessage()),
          () -> assertEquals("asr-query-error", job.getRequestId()),
          () -> assertNull(job.getTaskId()),
          () -> assertNull(job.getTaskStatus()),
          () -> assertNull(job.getOutput()),
          () -> assertEquals(1, server.getRequestCount()));
      RecordedRequest fetch = server.takeRequest(1, TimeUnit.SECONDS);
      assertNotNull(fetch);
      assertEquals("GET", fetch.getMethod());
      assertEquals("/tasks/tx-query-error", fetch.getPath());
    }
  }

  @Test
  void transcribePreservesMessageOnlySubmitErrorWithoutPolling() {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"message\":\"bad input\"},\"request_id\":\"no-code-submit\"}"));
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody("{\"output\":{\"task_id\":\"unexpected\",\"task_status\":\"SUCCEEDED\"}}"));
    try (DashScopeClient lax =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Job job =
          lax.audio()
              .asr()
              .transcribe(
                  AsrTranscribeParams.builder()
                      .fileUrls(Collections.singletonList(server.url("/audio.wav").toString()))
                      .build());
      assertAll(
          () -> assertTrue(job.isError()),
          () -> assertNull(job.getCode()),
          () -> assertEquals("bad input", job.getMessage()),
          () -> assertEquals("no-code-submit", job.getRequestId()),
          () -> assertEquals(200, job.getStatusCode()),
          () -> assertEquals(1, server.getRequestCount()));
    }
  }

  @Test
  void audioJobsWaitPreservesMessageOnlyQueryError() {
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody("{\"error\":{\"message\":\"unavailable\"},\"request_id\":\"no-code-fetch\"}"));
    try (DashScopeClient lax =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Job job = lax.audio().asr().jobs().wait("task", Duration.ofMillis(200), RequestOptions.NONE);
      assertTrue(job.isError());
      assertNull(job.getCode());
      assertEquals("unavailable", job.getMessage());
      assertEquals("no-code-fetch", job.getRequestId());
      assertEquals(200, job.getStatusCode());
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void transcribeReturnsTerminalFailedJobWhenRaiseOnErrorTrue() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"tx-failed\",\"task_status\":\"PENDING\"},"
                    + "\"request_id\":\"asr-failed-submit\"}"));
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"tx-failed\",\"task_status\":\"FAILED\","
                    + "\"code\":\"DecodingError\",\"message\":\"audio cannot be decoded\"},"
                    + "\"request_id\":\"asr-failed-fetch\"}"));

    Job job =
        assertTimeoutPreemptively(
            Duration.ofSeconds(5),
            () ->
                client
                    .audio()
                    .asr()
                    .transcribe(
                        AsrTranscribeParams.builder()
                            .fileUrls(
                                Collections.singletonList(server.url("/audio.wav").toString()))
                            .build()));

    assertEquals("tx-failed", job.getTaskId());
    assertEquals("FAILED", job.getTaskStatus());
    assertTrue(job.isFinished());
    assertFalse(job.isSucceeded());
    assertFalse(job.isError());
    assertEquals(200, job.getStatusCode());
    assertEquals("asr-failed-fetch", job.getRequestId());
    assertEquals("DecodingError", job.getOutput().get("code").asText());
    assertEquals("audio cannot be decoded", job.getOutput().get("message").asText());
    assertEquals(2, server.getRequestCount());
    RecordedRequest submit = server.takeRequest(1, TimeUnit.SECONDS);
    assertNotNull(submit);
    assertEquals("POST", submit.getMethod());
    assertEquals("/services/audio/asr/transcription", submit.getPath());
    RecordedRequest fetch = server.takeRequest(1, TimeUnit.SECONDS);
    assertNotNull(fetch);
    assertEquals("GET", fetch.getMethod());
    assertEquals("/tasks/tx-failed", fetch.getPath());
  }

  @Test
  void audioJobsWaitReturnsTerminalFailedJobWhenRaiseOnErrorFalse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"output\":{\"task_id\":\"tx-failed-lax\",\"task_status\":\"FAILED\","
                    + "\"code\":\"DecodingError\",\"message\":\"audio cannot be decoded\"},"
                    + "\"request_id\":\"asr-failed-lax\"}"));

    try (DashScopeClient laxClient =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(2))
            .maxRetries(0)
            .raiseOnError(false)
            .build()) {
      Job job =
          assertTimeoutPreemptively(
              Duration.ofSeconds(5),
              () ->
                  laxClient
                      .audio()
                      .asr()
                      .jobs()
                      .wait("tx-failed-lax", Duration.ofMillis(750), RequestOptions.NONE));

      assertEquals("tx-failed-lax", job.getTaskId());
      assertEquals("FAILED", job.getTaskStatus());
      assertTrue(job.isFinished());
      assertFalse(job.isSucceeded());
      assertFalse(job.isError());
      assertEquals(200, job.getStatusCode());
      assertEquals("asr-failed-lax", job.getRequestId());
      assertEquals("DecodingError", job.getOutput().get("code").asText());
      assertEquals("audio cannot be decoded", job.getOutput().get("message").asText());
      assertEquals(1, server.getRequestCount());
      RecordedRequest fetch = server.takeRequest(1, TimeUnit.SECONDS);
      assertNotNull(fetch);
      assertEquals("GET", fetch.getMethod());
      assertEquals("/tasks/tx-failed-lax", fetch.getPath());
    }
  }

  @Test
  void eventsBeforeStartFailsFastInsteadOfSpinning() {
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      // Regression: with no channel there is no blocking recv — the iterator must fail fast,
      // not busy-spin forever.
      assertTimeoutPreemptively(
          Duration.ofSeconds(5),
          () -> {
            SdkException e =
                assertThrows(
                    SdkException.class,
                    () -> {
                      for (JsonNode ignored : asr.events()) {
                        // never reached
                      }
                    });
            assertEquals("sdk.ws.IllegalState", e.getCode());
          });
    }
  }

  @Test
  void eventsAfterFailedStartFailsFastInsteadOfSpinning() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setBody("{\"code\":\"InternalError\",\"message\":\"boom\"}"));
    try (RecognitionSession asr = client.audio().asr().createSession(params())) {
      RuntimeException failure = assertThrows(RuntimeException.class, asr::start);
      assertTimeoutPreemptively(
          Duration.ofSeconds(5),
          () ->
              assertSame(
                  failure,
                  assertThrows(RuntimeException.class, () -> asr.events().iterator().hasNext())));
    }
  }

  @Test
  void recognizeStreamPostsAudioAndMapsCumulativeFrames() throws Exception {
    server.enqueue(asrSse(cumulativeFrames()));
    List<AsrRecognizeResult> chunks = new ArrayList<>();
    try (ResponseStream<AsrRecognizeResult> stream =
        client
            .audio()
            .asr()
            .recognizeStream(
                AsrRecognizeParams.builder()
                    .model("qwen-audio-3.1-asr-flash")
                    .audio("https://example.com/a.wav")
                    .format("wav")
                    .sampleRate(16000)
                    .build())) {
      for (AsrRecognizeResult chunk : stream) {
        chunks.add(chunk);
      }
    }

    assertEquals(2, chunks.size());
    assertEquals("你好", chunks.get(0).getText());
    assertEquals("你好，世界", chunks.get(1).getText());
    for (AsrRecognizeResult chunk : chunks) {
      assertNull(chunk.getFinishReason());
      assertNull(chunk.getModel());
      assertEquals(200, chunk.getStatusCode());
      assertFalse(chunk.isError());
      assertEquals("r1", chunk.getRequestId());
    }
    assertNull(chunks.get(0).getUsage());
    assertEquals(17, chunks.get(1).getUsage().getTotalTokens());
    assertEquals(1, chunks.get(1).getUsage().getExtra().get("duration"));

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
    JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
    assertEquals("qwen-audio-3.1-asr-flash", body.get("model").asText());
    JsonNode message = body.get("input").get("messages").get(0);
    assertEquals("user", message.get("role").asText());
    assertEquals("https://example.com/a.wav", message.get("content").get(0).get("audio").asText());
    assertEquals("wav", body.get("parameters").get("format").asText());
    assertEquals(16000, body.get("parameters").get("sample_rate").asInt());
    assertEquals("message", body.get("parameters").get("result_format").asText());
  }

  @Test
  void recognizeReturnsFinalCumulativeTextWithDefaultModel() throws Exception {
    server.enqueue(asrSse(cumulativeFrames()));
    AsrRecognizeResult result =
        client
            .audio()
            .asr()
            .recognize(AsrRecognizeParams.builder().audio("https://example.com/a.wav").build());

    assertEquals("你好，世界", result.getText());
    assertNull(result.getFinishReason());
    assertNull(result.getModel());
    assertEquals(200, result.getStatusCode());
    assertFalse(result.isError());
    assertEquals("r1", result.getRequestId());
    assertEquals(17, result.getUsage().getTotalTokens());
    JsonNode body = MAPPER.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals(AsrRecognizeParams.DEFAULT_MODEL, body.get("model").asText());
    assertFalse(body.get("parameters").has("format"));
    assertFalse(body.get("parameters").has("sample_rate"));
  }

  @Test
  void recognizeIgnoresTopLevelTextAndFinishReasonCollisions() throws Exception {
    // A top-level "text"/"finishReason" must never overwrite the transcript parsed from
    // output.choices; these fields are readOutput-only (@JsonIgnore on the model).
    server.enqueue(
        asrSse(
            "data: {\"request_id\":\"r1\",\"output\":{\"choices\":[{\"finish_reason\":\"stop\","
                + "\"message\":{\"role\":\"assistant\",\"content\":[{\"text\":\"你好\"}]}}]},"
                + "\"text\":\"TOPLEVEL\",\"finishReason\":\"TOPLEVEL\"}\n\n"));

    AsrRecognizeResult result =
        client
            .audio()
            .asr()
            .recognize(AsrRecognizeParams.builder().audio("https://example.com/a.wav").build());

    assertEquals("你好", result.getText());
    assertEquals("stop", result.getFinishReason());
  }

  @Test
  void recognizeMarksOssResolveForOssAudio() throws Exception {
    server.enqueue(asrSse(cumulativeFrames()));
    try (ResponseStream<AsrRecognizeResult> stream =
        client
            .audio()
            .asr()
            .recognizeStream(AsrRecognizeParams.builder().audio("oss://bucket/a.wav").build())) {
      for (AsrRecognizeResult ignored : stream) {
        // drain
      }
    }
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("enable", request.getHeader("X-DashScope-OssResourceResolve"));
    JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
    assertEquals(
        "oss://bucket/a.wav",
        body.get("input").get("messages").get(0).get("content").get(0).get("audio").asText());
  }

  @Test
  void recognizeStreamRaisesBusinessErrorFrame() {
    server.enqueue(
        asrSse(
            "data: {\"code\":\"InvalidParameter\",\"message\":\"bad audio\","
                + "\"request_id\":\"e1\"}\n\n"));
    DashScopeException error =
        assertThrows(
            DashScopeException.class,
            () -> {
              try (ResponseStream<AsrRecognizeResult> stream =
                  client
                      .audio()
                      .asr()
                      .recognizeStream(
                          AsrRecognizeParams.builder()
                              .audio("https://example.com/a.wav")
                              .build())) {
                for (AsrRecognizeResult ignored : stream) {
                  // never reached
                }
              }
            });
    assertEquals("InvalidParameter", error.getCode());
    assertEquals("e1", error.getRequestId());
  }

  @Test
  void recognizeRejectsBlankAudio() {
    assertThrows(
        IllegalArgumentException.class, () -> AsrRecognizeParams.builder().audio(" ").build());
  }

  private static MockResponse asrSse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body);
  }

  private static String cumulativeFrames() {
    return "data: {\"request_id\":\"r1\",\"output\":{\"text\":\"你好\","
        + "\"sentence\":{\"sentence_id\":1,\"text\":\"你好\",\"sentence_end\":false}}}\n\n"
        + "data: {\"request_id\":\"r1\",\"usage\":{\"duration\":1,\"input_tokens\":12,"
        + "\"output_tokens\":5,\"total_tokens\":17},\"output\":{\"text\":\"你好，世界\","
        + "\"sentence\":{\"sentence_id\":1,\"text\":\"你好，世界\",\"sentence_end\":true}}}\n\n";
  }
}
