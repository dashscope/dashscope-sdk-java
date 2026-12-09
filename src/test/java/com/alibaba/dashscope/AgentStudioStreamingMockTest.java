// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioEventStream;
import com.alibaba.dashscope.applications.agentstudio.resource.SessionEvents;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.errors.SdkErrorCode;
import java.io.IOException;
import java.util.Collections;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * SSE semantics of the agentstudio session stream (Phase 3 rebuild: transport-level {@code
 * executeGetStream} + queue consumer with an event-level idle deadline). The three idle scenarios —
 * zero bytes, keep-alive comment lines only, filtered frames only — must all raise the same {@code
 * ApiTimeoutException}, because SSE comments and filtered frames do not refresh the consumer's
 * event deadline.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioStreamingMockTest {
  private MockWebServer server;
  private SessionEvents events;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    events = new SessionEvents(server.url("/api/v1/agentstudio").toString(), null, "test-key");
  }

  @AfterEach
  void tearDown() {
    // Abandoned throttled responses (tests that close mid-stream) may still hold the dispatch
    // queue; that is expected — the assertions already ran.
    try {
      server.shutdown();
    } catch (IOException ignored) {
    }
  }

  private static MockResponse sse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream")
        .setBody(body);
  }

  @Test
  void happyPathYieldsMessagesAndCarriesTransportHeaders() throws Exception {
    server.enqueue(
        sse(
            "data: {\"type\":\"message\",\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}\n\n"
                + "data: {\"type\":\"session_status\"}\n\n"
                + "data: [DONE]\n\n"));
    try (AgentStudioEventStream stream = events.stream("s1", 5000L)) {
      int seen = 0;
      for (Message msg : stream) {
        seen++;
        if (seen == 1) {
          assertEquals("message", msg.getType());
          assertEquals("assistant", msg.getRole());
        }
      }
      assertEquals(2, seen);
      // Single-pass: a second iterator() call fails.
      assertThrows(IllegalStateException.class, stream::iterator);
    }
    RecordedRequest req = server.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().endsWith("/api/v1/agentstudio/sessions/s1/events/stream"));
    assertEquals("Bearer test-key", req.getHeader("Authorization"));
    assertEquals("text/event-stream", req.getHeader("Accept"));
    assertEquals(
        "java-sdk/" + com.alibaba.dashscope.shared.SdkInfo.VERSION + "/agentstudio3",
        req.getHeader("x-dashscope-sdk-client"));
  }

  @Test
  void idleTimeoutWhenNoBytesArrive() {
    // NO_RESPONSE leaves the connection open with no response headers at all: the synchronous
    // open times out at the read deadline.
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setSocketPolicy(SocketPolicy.NO_RESPONSE));
    long start = System.nanoTime();
    ApiTimeoutException ex =
        assertThrows(ApiTimeoutException.class, () -> events.stream("s1", 300L));
    assertTrue(
        SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode().equals(ex.getCode())
            || SdkErrorCode.SDK_TIMEOUT.getCode().equals(ex.getCode()));
    assertTrue((System.nanoTime() - start) < TimeUnit.SECONDS.toNanos(5));
  }

  /**
   * The contract that motivated the queue design: keep-alive comment lines keep the connection
   * alive (each read completes, so no read timeout ever fires) while no EVENT is delivered — the
   * consumer's event-level deadline must still fire.
   */
  @Test
  void idleTimeoutWhenOnlyKeepAliveCommentsArrive() {
    // Bytes arrive faster than the read deadline (so reads keep completing and no read timeout
    // ever fires) but none of them form an event.
    MockResponse response =
        sse(": keep-alive\n\n: still here\n\n: nothing yet\n\n: tick\n\n: tock\n\n")
            .throttleBody(2, 50, TimeUnit.MILLISECONDS);
    server.enqueue(response);
    AgentStudioEventStream stream = events.stream("s1", 300L);
    ApiTimeoutException ex =
        assertThrows(
            ApiTimeoutException.class,
            () -> {
              for (Message ignored : stream) {}
            });
    assertEquals("No event received within 300ms", ex.getMessage());
    assertEquals(SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode(), ex.getCode());
    stream.close();
  }

  /**
   * Frames the stream filters out (empty object / no {@code type}) must not refresh the event
   * deadline either.
   */
  @Test
  void idleTimeoutWhenOnlyFilteredFramesArrive() {
    MockResponse response =
        sse("data: {}\n\ndata: {\"foo\":\"bar\"}\n\n").throttleBody(2, 50, TimeUnit.MILLISECONDS);
    server.enqueue(response);
    AgentStudioEventStream stream = events.stream("s1", 300L);
    ApiTimeoutException ex =
        assertThrows(
            ApiTimeoutException.class,
            () -> {
              for (Message ignored : stream) {}
            });
    assertEquals(SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode(), ex.getCode());
    stream.close();
  }

  @Test
  void textStreamYieldsTerminalTextAndStopsAtIdleStatus() throws Exception {
    server.enqueue(
        sse(
            "data: {\"type\":\"message\",\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"final answer\"}]}\n\n"
                + "data: {\"type\":\"session_status\",\"content\":[{\"type\":\"data\","
                + "\"data\":{\"session_status\":\"idle\"}}]}\n\n"
                + "data: {\"type\":\"message\",\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"text\",\"text\":\"after idle\"}]}\n\n"
                + "data: [DONE]\n\n"));
    try (AgentStudioEventStream.TextStream text = events.stream("s1", 5000L).textStream()) {
      java.util.Iterator<String> it = text.iterator();
      assertTrue(it.hasNext());
      assertEquals("final answer", it.next());
      assertFalse(it.hasNext());
    }
  }

  @Test
  void eventDeltasOptInCarriesQueryAndYieldsDeltas() throws Exception {
    server.enqueue(
        sse(
            "data: {\"type\":\"event_start\",\"event\":{\"id\":\"e1\",\"kind\":\"message\"}}\n\n"
                + "data: {\"type\":\"event_delta\",\"delta\":{\"content\":{\"text\":\"he\"}}}\n\n"
                + "data: {\"type\":\"event_delta\",\"delta\":{\"content\":{\"text\":\"llo\"}}}\n\n"
                + "data: [DONE]\n\n"));
    try (AgentStudioEventStream.TextDeltaStream deltas =
        events.stream("s1", Collections.singletonList("message"), 5000L).textDeltas()) {
      java.util.Iterator<String> it = deltas.iterator();
      assertEquals("he", it.next());
      assertEquals("llo", it.next());
      assertFalse(it.hasNext());
    }
    RecordedRequest req = server.takeRequest();
    assertEquals(1, req.getRequestUrl().queryParameterValues("event_deltas[]").size());
    assertEquals("message", req.getRequestUrl().queryParameter("event_deltas[]"));
  }

  @Test
  void openFailureRaisesThroughErrorCatalog() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"request_id\":\"req-1\",\"error\":{\"code\":\"SessionNotFound\","
                    + "\"message\":\"session not found\"}}"));
    NotFoundException ex =
        assertThrows(NotFoundException.class, () -> events.stream("nope", 5000L));
    assertEquals(404, ex.getStatusCode());
    assertEquals("SessionNotFound", ex.getCode());
    assertEquals("req-1", ex.getRequestId());
  }

  @Test
  void closeWhileReaderIsBlockedTerminatesPromptly() throws Exception {
    // Headers arrive (open succeeds), the body trickles slower than the deadline: the reader
    // thread blocks mid-body, and close() must wake both it and the consumer promptly.
    server.enqueue(sse(": keep-alive\n\n").throttleBody(1, 60, TimeUnit.SECONDS));
    AgentStudioEventStream stream = events.stream("s1", 60_000L);
    Thread closer =
        new Thread(
            () -> {
              try {
                Thread.sleep(100);
              } catch (InterruptedException ignored) {
              }
              stream.close();
            });
    closer.start();
    long start = System.nanoTime();
    // hasNext() returns false once closed — no 60s block, no exception.
    Iterator<Message> it = stream.iterator();
    assertFalse(it.hasNext());
    assertTrue((System.nanoTime() - start) < TimeUnit.SECONDS.toNanos(5));
    closer.join(5000);
  }

  @Test
  void eofWithoutDoneFrameEndsTheStream() throws Exception {
    server.enqueue(sse("data: {\"type\":\"message\",\"role\":\"user\"}\n\n"));
    try (AgentStudioEventStream stream = events.stream("s1", 5000L)) {
      int seen = 0;
      for (Message ignored : stream) {
        seen++;
      }
      assertEquals(1, seen);
    }
  }
}
