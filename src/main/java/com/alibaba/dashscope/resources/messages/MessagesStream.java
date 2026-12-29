// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.alibaba.dashscope.types.messages.AnthropicStreamEvent;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Convenience view over the Messages SSE stream (spec §4.4). Consume it ONE way: iterate the
 * events, read {@link #textStream()} / {@link #thinkingStream()}, or call {@link
 * #getFinalMessage()} — each reads the live socket once (single-use, try-with-resources).
 */
public final class MessagesStream implements Iterable<AnthropicStreamEvent>, AutoCloseable {
  private final ResponseStream<JsonNode> inner;
  private final Map<String, String> headers;
  private final boolean raiseOnError;

  public MessagesStream(
      ResponseStream<JsonNode> inner, Map<String, String> headers, boolean raiseOnError) {
    this.inner = inner;
    this.headers = headers;
    this.raiseOnError = raiseOnError;
  }

  @Override
  public Iterator<AnthropicStreamEvent> iterator() {
    Iterator<JsonNode> frames = inner.iterator();
    return new Iterator<AnthropicStreamEvent>() {
      @Override
      public boolean hasNext() {
        return frames.hasNext();
      }

      @Override
      public AnthropicStreamEvent next() {
        JsonNode frame = frames.next();
        AnthropicStreamEvent event =
            JsonSupport.mapper().convertValue(frame, AnthropicStreamEvent.class);
        event.fillEnvelope(
            JsonSupport.requestId(frame, headers),
            200,
            JsonSupport.errorCode(frame),
            JsonSupport.errorMessage(frame),
            headers);
        return event;
      }
    };
  }

  public Iterable<String> textStream() {
    return deltas("text_delta", "text");
  }

  public Iterable<String> thinkingStream() {
    return deltas("thinking_delta", "thinking");
  }

  private Iterable<String> deltas(String deltaType, String field) {
    return () ->
        new Iterator<String>() {
          private final Iterator<JsonNode> frames = inner.iterator();
          private String next;

          @Override
          public boolean hasNext() {
            while (next == null && frames.hasNext()) {
              JsonNode frame = frames.next();
              JsonNode delta = frame.path("delta");
              if ("content_block_delta".equals(frame.path("type").asText(""))
                  && deltaType.equals(delta.path("type").asText(""))
                  && delta.hasNonNull(field)
                  && !delta.get(field).asText().isEmpty()) {
                next = delta.get(field).asText();
              }
            }
            return next != null;
          }

          @Override
          public String next() {
            if (!hasNext()) {
              throw new NoSuchElementException();
            }
            String out = next;
            next = null;
            return out;
          }
        };
  }

  /** Aggregates the whole event sequence into the final message (MessageBuilder). */
  public AnthropicMessage getFinalMessage() {
    MessageBuilder builder = new MessageBuilder();
    JsonNode lastFrame = null;
    for (JsonNode frame : inner) {
      lastFrame = frame;
      builder.feed(frame);
    }
    // raiseOnError(false): a mid-stream error frame is terminal — surface the envelope,
    // never throw (spec §5). Otherwise build() reports the missing message_stop.
    if (!raiseOnError && lastFrame != null && JsonSupport.isErrorFrame(lastFrame)) {
      AnthropicMessage error = new AnthropicMessage();
      error.fillEnvelope(
          JsonSupport.requestId(lastFrame, headers),
          200,
          JsonSupport.errorCode(lastFrame),
          JsonSupport.errorMessage(lastFrame),
          headers);
      return error;
    }
    AnthropicMessage message = builder.build();
    message.fillEnvelope(JsonSupport.requestId(lastFrame, headers), 200, null, null, headers);
    return message;
  }

  public Map<String, String> getHeaders() {
    return headers;
  }

  @Override
  public void close() {
    inner.close();
  }
}
