// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.responses.ResponseStreamEvent;
import com.alibaba.dashscope.types.responses.StoredResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Convenience view over the Responses SSE stream (spec §2.3). Consume it ONE way: iterate the
 * events, read {@link #textStream()} / {@link #reasoningStream()}, or call {@link
 * #getFinalResponse()} — each reads the live socket once (single-use, try-with-resources).
 */
public final class ResponsesStream implements Iterable<ResponseStreamEvent>, AutoCloseable {
  private static final Set<String> TERMINAL_EVENTS =
      new HashSet<>(Arrays.asList("response.completed", "response.failed", "response.incomplete"));

  private final ResponseStream<JsonNode> inner;
  private final Map<String, String> headers;
  private final boolean raiseOnError;

  public ResponsesStream(
      ResponseStream<JsonNode> inner, Map<String, String> headers, boolean raiseOnError) {
    this.inner = inner;
    this.headers = headers;
    this.raiseOnError = raiseOnError;
  }

  @Override
  public Iterator<ResponseStreamEvent> iterator() {
    Iterator<JsonNode> frames = inner.iterator();
    return new Iterator<ResponseStreamEvent>() {
      @Override
      public boolean hasNext() {
        return frames.hasNext();
      }

      @Override
      public ResponseStreamEvent next() {
        return toEvent(frames.next());
      }
    };
  }

  private ResponseStreamEvent toEvent(JsonNode frame) {
    ResponseStreamEvent event = JsonSupport.mapper().convertValue(frame, ResponseStreamEvent.class);
    event.fillEnvelope(
        JsonSupport.requestId(frame, headers),
        200,
        JsonSupport.errorCode(frame),
        JsonSupport.errorMessage(frame),
        headers);
    return event;
  }

  public Iterable<String> textStream() {
    return deltas("response.output_text.delta");
  }

  public Iterable<String> reasoningStream() {
    return () ->
        new Iterator<String>() {
          private final Iterator<JsonNode> frames = inner.iterator();
          private String next;

          @Override
          public boolean hasNext() {
            while (next == null && frames.hasNext()) {
              JsonNode frame = frames.next();
              String type = frame.path("type").asText("");
              if (("response.reasoning_text.delta".equals(type)
                      || "response.reasoning_summary_text.delta".equals(type))
                  && frame.hasNonNull("delta")
                  && !frame.get("delta").asText().isEmpty()) {
                next = frame.get("delta").asText();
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

  private Iterable<String> deltas(String eventType) {
    return () ->
        new Iterator<String>() {
          private final Iterator<JsonNode> frames = inner.iterator();
          private String next;

          @Override
          public boolean hasNext() {
            while (next == null && frames.hasNext()) {
              JsonNode frame = frames.next();
              if (eventType.equals(frame.path("type").asText(""))
                  && frame.hasNonNull("delta")
                  && !frame.get("delta").asText().isEmpty()) {
                next = frame.get("delta").asText();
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

  /** Reads to the terminal event (completed/failed/incomplete) and returns its full response. */
  public StoredResponse getFinalResponse() {
    JsonNode terminal = null;
    JsonNode lastFrame = null;
    for (JsonNode frame : inner) {
      lastFrame = frame;
      if (TERMINAL_EVENTS.contains(frame.path("type").asText("")) && frame.hasNonNull("response")) {
        terminal = frame;
      }
    }
    if (terminal == null) {
      // raiseOnError(false): a mid-stream error frame is terminal — surface the envelope,
      // never throw (spec §5). Otherwise the stream truly ended without a terminal event.
      if (!raiseOnError && lastFrame != null && JsonSupport.isErrorFrame(lastFrame)) {
        StoredResponse error = new StoredResponse();
        error.fillEnvelope(
            JsonSupport.requestId(lastFrame, headers),
            200,
            JsonSupport.errorCode(lastFrame),
            JsonSupport.errorMessage(lastFrame),
            headers);
        return error;
      }
      throw new DashScopeException("response stream ended without a terminal response event");
    }
    StoredResponse response =
        JsonSupport.mapper().convertValue(terminal.get("response"), StoredResponse.class);
    response.fillEnvelope(
        JsonSupport.requestId(terminal, headers),
        200,
        JsonSupport.errorCode(terminal.get("response")),
        JsonSupport.errorMessage(terminal.get("response")),
        headers);
    String status = response.getStatus();
    if (raiseOnError && ("failed".equals(status) || "incomplete".equals(status))) {
      String code =
          response.getError() != null && response.getError().getCode() != null
              ? response.getError().getCode()
              : status;
      String message =
          response.getError() != null && response.getError().getMessage() != null
              ? response.getError().getMessage()
              : "response " + response.getId() + " " + status;
      throw Errors.fromBusinessCode(
          code,
          message,
          response.getRequestId(),
          JsonSupport.toPlainValue(terminal.get("response")),
          headers);
    }
    return response;
  }

  public Map<String, String> getHeaders() {
    return headers;
  }

  @Override
  public void close() {
    inner.close();
  }
}
