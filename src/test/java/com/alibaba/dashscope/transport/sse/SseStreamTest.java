// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.sse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.RequestTags;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SseStreamTest {

  private final AtomicBoolean bodyClosed = new AtomicBoolean();

  /**
   * A malformed {@code data:} frame on the audio module makes {@code next()} close the stream and
   * rethrow. Re-entering {@code hasNext()} afterwards must report end-of-stream instead of reading
   * the already-closed source: a real socket-backed body answers a read-after-close with {@code
   * IllegalStateException("closed")} (not an {@code IOException}), which {@code loadNext()} would
   * leak as a confusing secondary failure. The {@code !closed} guard in {@code hasNext()} prevents
   * that; removing it makes this test error out.
   */
  @Test
  void reenteringHasNextAfterAudioParseErrorEndsStreamCleanly() {
    SseStream sse = new SseStream(audioSseResponse("data: {oops\n\n"));
    Iterator<JsonNode> frames = sse.iterator();

    assertTrue(frames.hasNext());
    assertThrows(RuntimeException.class, frames::next);
    assertTrue(bodyClosed.get(), "an audio parse error must close the stream");

    assertFalse(frames.hasNext());
  }

  @ParameterizedTest
  @ValueSource(strings = {"\n\n", ""})
  void audioCloseDiscardsPrefetchedFrameEvenAfterEof(String suffix) {
    SseStream sse = new SseStream(audioSseResponse("data: {\"text\":\"fixture\"}" + suffix));
    Iterator<JsonNode> frames = sse.iterator();
    assertTrue(frames.hasNext());
    sse.close();
    sse.close();
    assertTrue(bodyClosed.get());
    assertFalse(frames.hasNext());
    assertThrows(NoSuchElementException.class, frames::next);
  }

  @ParameterizedTest
  @ValueSource(strings = {"\n\n", ""})
  void audioEofRetainsFinalFrameUntilConsumed(String suffix) {
    try (SseStream sse = new SseStream(audioSseResponse("data: {\"text\":\"fixture\"}" + suffix))) {
      Iterator<JsonNode> frames = sse.iterator();
      assertTrue(frames.hasNext());
      assertTrue(frames.hasNext());
      assertEquals("fixture", frames.next().get("text").asText());
      assertFalse(frames.hasNext());
      assertTrue(bodyClosed.get());
      assertThrows(NoSuchElementException.class, frames::next);
    }
  }

  @Test
  void typedAudioEofDoesNotDiscardPrefetchedFinalFrame() {
    try (ResponseStream<JsonNode> stream =
        new ResponseStream<>(
            new SseStream(audioSseResponse("data: {\"text\":\"fixture\"}")),
            frame -> frame,
            false)) {
      Iterator<JsonNode> results = stream.iterator();
      assertTrue(results.hasNext());
      assertTrue(bodyClosed.get(), "EOF closes the body before the trailing item is returned");
      assertTrue(results.hasNext());
      assertEquals("fixture", results.next().get("text").asText());
      assertFalse(results.hasNext());
    }
  }

  @Test
  void nonAudioRawCloseKeepsExistingPrefetchedBehavior() {
    SseStream sse = new SseStream(sseResponse("data: {\"text\":\"fixture\"}\n\n", "aigc"));
    Iterator<JsonNode> frames = sse.iterator();
    assertTrue(frames.hasNext());
    sse.close();
    assertTrue(bodyClosed.get());
    assertTrue(frames.hasNext());
    assertEquals("fixture", frames.next().get("text").asText());
    assertFalse(frames.hasNext());
  }

  @Test
  void nonAudioTypedCloseKeepsExistingPrefetchedBehavior() {
    ResponseStream<JsonNode> stream =
        new ResponseStream<>(
            new SseStream(sseResponse("data: {\"text\":\"fixture\"}\n\n", "aigc")),
            frame -> frame,
            false);
    Iterator<JsonNode> results = stream.iterator();
    assertTrue(results.hasNext());
    stream.close();
    assertTrue(bodyClosed.get());
    assertTrue(results.hasNext());
    assertEquals("fixture", results.next().get("text").asText());
    assertFalse(results.hasNext());
  }

  /**
   * Builds a 200 SSE response tagged with the {@code audio} module, whose source throws {@code
   * IllegalStateException("closed")} on any read once the body is closed — matching OkHttp's real
   * socket-backed behaviour. The same {@link BufferedSource} is returned from every {@code
   * source()} call, as OkHttp does, so line reads advance one shared buffer.
   */
  private Response audioSseResponse(String body) {
    return sseResponse(body, "audio");
  }

  private Response sseResponse(String body, String module) {
    Buffer data = new Buffer().writeUtf8(body);
    BufferedSource tracked =
        Okio.buffer(
            new ForwardingSource(data) {
              @Override
              public long read(Buffer sink, long byteCount) throws IOException {
                if (bodyClosed.get()) {
                  throw new IllegalStateException("closed");
                }
                return super.read(sink, byteCount);
              }
            });
    ResponseBody responseBody =
        new ResponseBody() {
          @Override
          public MediaType contentType() {
            return MediaType.get("text/event-stream");
          }

          @Override
          public long contentLength() {
            return -1;
          }

          @Override
          public BufferedSource source() {
            return tracked;
          }

          @Override
          public void close() {
            bodyClosed.set(true);
          }
        };
    Request request =
        new Request.Builder()
            .url("https://example.com/asr")
            .tag(RequestTags.Module.class, new RequestTags.Module(module))
            .build();
    return new Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(responseBody)
        .build();
  }
}
