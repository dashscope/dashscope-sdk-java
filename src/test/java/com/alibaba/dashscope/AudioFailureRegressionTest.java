// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.errors.SdkException;
import com.alibaba.dashscope.resources.audio.RecognitionSession;
import com.alibaba.dashscope.resources.audio.SynthesisSession;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.TtsSessionParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioFailureRegressionTest {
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
  void asrTaskCapacityBoundsUnreadDefaultTransportFrames() throws Exception {
    assertTaskCapacity(true);
  }

  @Test
  void ttsTaskCapacityBoundsUnreadDefaultTransportFrames() throws Exception {
    assertTaskCapacity(false);
  }

  private void assertTaskCapacity(boolean asr) throws Exception {
    Peer peer = enqueue();
    RequestOptions options = RequestOptions.builder().wsQueueCapacity(2).build();
    {
      if (asr) {
        try (RecognitionSession session =
            client.audio().asr().createSession(asrParams(), options)) {
          session.start();
          peer.flood(session.getTaskId());
          assertTrue(
              peer.closed.await(3, TimeUnit.SECONDS), "unread overflow did not close socket");
          assertTrue(
              ((java.util.Collection<?>)
                          AudioTestChannels.field(
                              AudioTestChannels.handle(AudioTestChannels.channel(session)),
                              "inbox"))
                      .size()
                  <= 3,
              "transport retained an unbounded unread queue");
          assertEquals(
              "sdk.ws.QueueCapacityExceeded",
              assertThrows(SdkException.class, () -> session.results().iterator().hasNext())
                  .getCode());
        }
      } else {
        try (SynthesisSession session = client.audio().tts().createSession(ttsParams(), options)) {
          session.start();
          peer.flood(session.getTaskId());
          assertTrue(
              peer.closed.await(3, TimeUnit.SECONDS), "unread overflow did not close socket");
          assertTrue(
              ((java.util.Collection<?>)
                          AudioTestChannels.field(
                              AudioTestChannels.handle(AudioTestChannels.channel(session)),
                              "inbox"))
                      .size()
                  <= 3,
              "transport retained an unbounded unread queue");
          assertEquals(
              "sdk.ws.QueueCapacityExceeded",
              assertThrows(SdkException.class, () -> session.audioChunks().iterator().hasNext())
                  .getCode());
        }
      }
    }
    assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
  }

  @Test
  void asrSendBeforeReceivePreservesDefaultQueueFailure() throws Exception {
    Peer peer = enqueue();
    try (RecognitionSession session =
        client
            .audio()
            .asr()
            .createSession(asrParams(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      session.start();
      peer.flood(session.getTaskId());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      SdkException failure =
          (SdkException)
              AudioTestChannels.field(AudioTestChannels.physical(session), "terminalFailure");
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertSame(
          failure,
          assertThrows(RuntimeException.class, () -> session.sendAudioFrame(new byte[] {1})));
      assertSame(
          failure,
          assertThrows(RuntimeException.class, () -> session.results().iterator().hasNext()));
      assertSame(failure, assertThrows(RuntimeException.class, session::stop));
    }
  }

  @Test
  void ttsSendBeforeReceivePreservesDefaultQueueFailure() throws Exception {
    Peer peer = enqueue();
    try (SynthesisSession session =
        client
            .audio()
            .tts()
            .createSession(ttsParams(), RequestOptions.builder().wsQueueCapacity(2).build())) {
      session.start();
      peer.flood(session.getTaskId());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS));
      SdkException failure =
          (SdkException)
              AudioTestChannels.field(AudioTestChannels.physical(session), "terminalFailure");
      assertEquals("sdk.ws.QueueCapacityExceeded", failure.getCode());
      assertSame(failure, assertThrows(RuntimeException.class, () -> session.sendText("test")));
      assertSame(
          failure,
          assertThrows(RuntimeException.class, () -> session.audioChunks().iterator().hasNext()));
      assertSame(failure, assertThrows(RuntimeException.class, session::stop));
    }
  }

  @Test
  void asrSynchronousStartupFailureRemainsVisibleToSendersAndReaders() {
    try (RecognitionSession session =
        client
            .audio()
            .asr()
            .createSession(asrParams(), RequestOptions.builder().apiKey("").build())) {
      SdkException failure = assertThrows(SdkException.class, session::start);
      assertEquals("sdk.InvalidApiKey", failure.getCode());
      assertSame(
          failure,
          assertThrows(RuntimeException.class, () -> session.results().iterator().hasNext()));
      assertSame(
          failure,
          assertThrows(RuntimeException.class, () -> session.sendAudioFrame(new byte[] {1})));
    }
  }

  @Test
  void closeCancelsPendingAsrHandshakeWithoutWaitingForTimeout() throws Exception {
    assertHandshakeCancellation(true);
  }

  @Test
  void closeCancelsPendingTtsHandshakeWithoutWaitingForTimeout() throws Exception {
    assertHandshakeCancellation(false);
  }

  private void assertHandshakeCancellation(boolean asr) throws Exception {
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
    RequestOptions options = RequestOptions.builder().timeout(Duration.ofSeconds(3)).build();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    CountDownLatch exited = new CountDownLatch(1);
    AtomicReference<RuntimeException> failure = new AtomicReference<>();
    RecognitionSession recognition =
        asr ? client.audio().asr().createSession(asrParams(), options) : null;
    SynthesisSession synthesis =
        asr ? null : client.audio().tts().createSession(ttsParams(), options);
    try {
      executor.submit(
          () -> {
            try {
              if (asr) recognition.start();
              else synthesis.start();
            } catch (RuntimeException e) {
              failure.set(e);
            } finally {
              exited.countDown();
            }
          });
      assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
      if (asr) recognition.close();
      else synthesis.close();
      assertTrue(exited.await(700, TimeUnit.MILLISECONDS), "start remained blocked in handshake");
      assertInstanceOf(SdkException.class, failure.get());
    } finally {
      if (asr) recognition.close();
      else synthesis.close();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test
  void asrAudioSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertAsrSendFailure(session -> session.sendAudioFrame(new byte[] {1}));
  }

  @Test
  void asrContextSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertAsrSendFailure(session -> session.updateContext(java.util.Collections.emptyMap()));
  }

  @Test
  void asrFinishSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertAsrSendFailure(RecognitionSession::stop);
  }

  private void assertAsrSendFailure(Consumer<RecognitionSession> send) throws Exception {
    Peer peer = enqueue();
    try (RecognitionSession session = client.audio().asr().createSession(asrParams())) {
      session.start();
      rejectSocketSends(session);
      SdkException failure = assertThrows(SdkException.class, () -> send.accept(session));
      assertEquals("sdk.ws.UpstreamQueueFull", failure.getCode());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "send failure did not close the socket");
      assertSame(failure, assertThrows(SdkException.class, session::stop));
      assertSame(
          failure, assertThrows(SdkException.class, () -> session.results().iterator().hasNext()));
      assertSame(
          failure, assertThrows(SdkException.class, () -> session.sendAudioFrame(new byte[] {2})));
    }
  }

  @Test
  void ttsTextSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertTtsSendFailure(session -> session.sendText("test"));
  }

  @Test
  void ttsFlushSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertTtsSendFailure(SynthesisSession::flush);
  }

  @Test
  void ttsFinishSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertTtsSendFailure(SynthesisSession::stop);
  }

  @Test
  void ttsCancelSendFailureClosesTaskAndRemainsVisibleToReaders() throws Exception {
    assertTtsSendFailure(SynthesisSession::cancel);
  }

  private void assertTtsSendFailure(Consumer<SynthesisSession> send) throws Exception {
    Peer peer = enqueue();
    try (SynthesisSession session = client.audio().tts().createSession(ttsParams())) {
      session.start();
      rejectSocketSends(session);
      SdkException failure = assertThrows(SdkException.class, () -> send.accept(session));
      assertEquals("sdk.ws.UpstreamQueueFull", failure.getCode());
      assertTrue(peer.closed.await(3, TimeUnit.SECONDS), "send failure did not close the socket");
      assertSame(failure, assertThrows(SdkException.class, session::stop));
      assertSame(
          failure,
          assertThrows(SdkException.class, () -> session.audioChunks().iterator().hasNext()));
      assertSame(failure, assertThrows(SdkException.class, () -> session.sendText("again")));
    }
  }

  private static void rejectSocketSends(Object session) throws Exception {
    Field channelField = session.getClass().getDeclaredField("channel");
    channelField.setAccessible(true);
    Object channel = AudioTestChannels.physical((TaskChannel) channelField.get(session));
    Field socketField = channel.getClass().getDeclaredField("socket");
    socketField.setAccessible(true);
    WebSocket socket = (WebSocket) socketField.get(channel);
    WebSocket rejecting =
        (WebSocket)
            Proxy.newProxyInstance(
                WebSocket.class.getClassLoader(),
                new Class<?>[] {WebSocket.class},
                (proxy, method, args) -> {
                  if ("send".equals(method.getName())) return false;
                  try {
                    return method.invoke(socket, args);
                  } catch (InvocationTargetException e) {
                    throw e.getCause();
                  }
                });
    socketField.set(channel, rejecting);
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

    void flood(String taskId) {
      for (int i = 0; i < 20; i++) send(taskId, "result-generated");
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
