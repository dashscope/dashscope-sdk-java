// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.RateLimitException;
import com.alibaba.dashscope.resources.audio.RecognitionListener;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.audio.AsrResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * A send racing a server task-failed (e.g. Throttling.RateQuota followed by an immediate 1007
 * close) must surface the mapped business exception to the caller, not a generic send failure.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioBusinessErrorMappingTest {
  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws Exception {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .wsBaseUrl(server.url("/ws").toString())
            .timeout(Duration.ofSeconds(3))
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws Exception {
    client.close();
    server.shutdown();
  }

  @Test
  void asrSendWithPendingTaskFailedGivesCallerAndListenerTheBusinessError() throws Exception {
    Peer peer = enqueue();
    CountDownLatch resultEntered = new CountDownLatch(1);
    CountDownLatch releaseResult = new CountDownLatch(1);
    CountDownLatch errorDelivered = new CountDownLatch(1);
    AtomicReference<Throwable> listenerError = new AtomicReference<>();
    try (RecognitionSession session = client.audio().asr().createSession(asrParams())) {
      session.setListener(
          new RecognitionListener() {
            @Override
            public void onResult(AsrResult result) {
              resultEntered.countDown();
              try {
                assertTrue(releaseResult.await(5, TimeUnit.SECONDS));
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            }

            @Override
            public void onError(Throwable error) {
              listenerError.set(error);
              errorDelivered.countDown();
            }
          });
      session.start();
      peer.sendResult(session.getTaskId());
      assertTrue(resultEntered.await(3, TimeUnit.SECONDS), "listener never entered onResult");
      // The receive worker is now blocked in onResult, so task-failed stays queued unconsumed.
      peer.fail(session.getTaskId());
      peer.closeSocket();
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      RateLimitException failure =
          assertThrows(RateLimitException.class, () -> session.sendAudioFrame(new byte[] {1}));
      assertEquals("Throttling.RateQuota", failure.getCode());
      releaseResult.countDown();
      assertTrue(errorDelivered.await(3, TimeUnit.SECONDS), "listener never received onError");
      assertInstanceOf(RateLimitException.class, listenerError.get());
      assertEquals("Throttling.RateQuota", ((RateLimitException) listenerError.get()).getCode());
    } finally {
      releaseResult.countDown();
    }
  }

  @Test
  void asrPullSendAfterServerCloseSurfacesBusinessError() throws Exception {
    Peer peer = enqueue();
    try (RecognitionSession session = client.audio().asr().createSession(asrParams())) {
      session.start();
      peer.fail(session.getTaskId());
      peer.closeSocket();
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      RateLimitException failure =
          assertThrows(RateLimitException.class, () -> session.sendAudioFrame(new byte[] {1}));
      assertEquals("Throttling.RateQuota", failure.getCode());
      RateLimitException readFailure =
          assertThrows(RateLimitException.class, () -> session.results().iterator().hasNext());
      assertEquals("Throttling.RateQuota", readFailure.getCode());
    }
  }

  @Test
  void ttsPullSendAfterServerCloseSurfacesBusinessError() throws Exception {
    Peer peer = enqueue();
    try (SynthesisSession session = client.audio().tts().createSession(ttsParams())) {
      session.start();
      peer.fail(session.getTaskId());
      peer.closeSocket();
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      RateLimitException failure =
          assertThrows(RateLimitException.class, () -> session.sendText("hello"));
      assertEquals("Throttling.RateQuota", failure.getCode());
      RateLimitException readFailure =
          assertThrows(RateLimitException.class, () -> session.audioChunks().iterator().hasNext());
      assertEquals("Throttling.RateQuota", readFailure.getCode());
    }
  }

  private Peer enqueue() {
    Peer peer = new Peer();
    server.enqueue(new MockResponse().withWebSocketUpgrade(peer));
    return peer;
  }

  private static AsrSessionParams asrParams() {
    return AsrSessionParams.builder()
        .model("paraformer-realtime-v2")
        .format("pcm")
        .sampleRate(16000)
        .build();
  }

  private static TtsSessionParams ttsParams() {
    return TtsSessionParams.builder().model("cosyvoice-v2").voice("longxiaochun").build();
  }

  private static final class Peer extends WebSocketListener {
    final CountDownLatch closed = new CountDownLatch(1);
    volatile WebSocket socket;

    @Override
    public void onOpen(WebSocket webSocket, Response response) {
      socket = webSocket;
    }

    @Override
    public void onMessage(WebSocket webSocket, String text) {
      JsonNode frame = JsonSupport.readTree(text);
      if ("run-task".equals(frame.path("header").path("action").asText())) {
        send(frame.path("header").path("task_id").asText(), "task-started");
      }
    }

    void sendResult(String taskId) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + taskId
              + "\",\"event\":\"result-generated\"},"
              + "\"payload\":{\"output\":{\"sentence\":{\"text\":\"hello\"}}}}");
    }

    void fail(String taskId) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + taskId
              + "\",\"event\":\"task-failed\","
              + "\"error_code\":\"Throttling.RateQuota\","
              + "\"error_message\":\"Requests rate limit exceeded\"},\"payload\":{}}");
    }

    void closeSocket() {
      socket.close(1007, "throttled");
    }

    void send(String taskId, String event) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + taskId
              + "\",\"event\":\""
              + event
              + "\"},\"payload\":{\"output\":{}}}");
    }

    @Override
    public void onClosing(WebSocket webSocket, int code, String reason) {
      webSocket.close(code, reason);
    }

    @Override
    public void onClosed(WebSocket webSocket, int code, String reason) {
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket webSocket, Throwable error, Response response) {
      closed.countDown();
    }
  }
}
