// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.message.ContentBlock;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.Closeable;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

/**
 * The agentstudio session event stream: one daemon reader thread drains the transport's {@link
 * SseStream} into a queue, and the consumer polls with an event-level deadline — {@code
 * ApiTimeoutException("No event received within Xms")} fires when no <em>event</em> arrives within
 * {@code timeoutMs}, even if the server keeps sending SSE comment lines or frames the stream
 * filters out. Single-pass: the queue drains into one reader; a second {@code iterator()} pass
 * fails. Open failures (non-2xx) are raised by the transport before the stream is constructed.
 */
@Slf4j
public class AgentStudioEventStream implements Iterable<Message>, Closeable {
  private static final Message POISON = new Message();

  private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();

  /** The queue drains into one reader: a second pass would block and then time out. */
  private final AtomicBoolean passStarted = new AtomicBoolean(false);

  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final SseStream stream;
  private final long timeoutMs;
  private final Thread reader;

  AgentStudioEventStream(SseStream stream, long timeoutMs) {
    this.stream = stream;
    this.timeoutMs = timeoutMs;
    this.reader = new Thread(this::drain, "agentstudio-sse-reader");
    this.reader.setDaemon(true);
    this.reader.start();
  }

  /**
   * Producer side: map each {@code data:} frame to a {@link Message} and enqueue it. Never lets a
   * blocked reader stall the consumer — the poll deadline below fires regardless of what this
   * thread is doing.
   */
  private void drain() {
    try {
      for (JsonNode frame : stream) {
        if (closed.get()) {
          return;
        }
        if (frame == null || !frame.isObject() || frame.size() == 0) {
          continue;
        }
        try {
          Message msg = AgentStudioJson.mapper().convertValue(frame, Message.class);
          if (msg != null && msg.getType() != null) {
            queue.put(msg);
          }
        } catch (Exception e) {
          queue.offer(
              Errors.fromSdkErrorCode(
                  SdkErrorCode.SDK_AGENTSTUDIO_STREAM_ERROR.getCode(),
                  "Failed to parse stream event: " + e.getMessage(),
                  e));
        }
      }
      queue.offer(POISON);
    } catch (RuntimeException e) {
      // A read failure after close() is the expected unblock, not an error to surface.
      if (closed.get()) {
        return;
      }
      queue.offer(AgentStudioErrors.translate(e));
    }
  }

  @Override
  public Iterator<Message> iterator() {
    if (!passStarted.compareAndSet(false, true)) {
      throw new IllegalStateException(
          "this stream is single-pass and was already consumed; open another stream to read the"
              + " events again");
    }
    return new Iterator<Message>() {
      private Message next;

      @Override
      public boolean hasNext() {
        if (next != null) return true;
        if (closed.get()) return false;
        try {
          Object item = queue.poll(timeoutMs, TimeUnit.MILLISECONDS);
          if (item == null) {
            // Differentiate timeout from real end-of-stream: POISON is real EOF, null is timeout.
            throw new ApiTimeoutException(
                "No event received within " + timeoutMs + "ms",
                SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode(),
                null);
          }
          if (item == POISON) {
            return false;
          }
          if (item instanceof Throwable) {
            throw AgentStudioErrors.translate((Throwable) item);
          }
          next = (Message) item;
          return true;
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return false;
        }
      }

      @Override
      public Message next() {
        if (!hasNext()) throw new NoSuchElementException();
        Message result = next;
        next = null;
        return result;
      }
    };
  }

  public TextStream textStream() {
    return new TextStream(this);
  }

  public TextDeltaStream textDeltas() {
    return new TextDeltaStream(this);
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      // Closing the response unblocks an in-flight reader-thread read; the reader swallows the
      // resulting failure (see drain()). The close itself can race with that read — never let it
      // throw. POISON wakes a consumer blocked in poll(), presenting close as end-of-stream.
      try {
        stream.close();
      } catch (RuntimeException e) {
        log.debug("ignoring failure while closing the SSE stream", e);
      }
      queue.offer(POISON);
    }
  }

  public boolean isClosed() {
    return closed.get();
  }

  public static class TextStream implements Iterable<String>, Closeable {
    private final AgentStudioEventStream source;

    TextStream(AgentStudioEventStream source) {
      this.source = source;
    }

    @Override
    public Iterator<String> iterator() {
      final Iterator<Message> msgIter = source.iterator();
      return new Iterator<String>() {
        private String next;
        private boolean done;

        @Override
        public boolean hasNext() {
          if (next != null) return true;
          if (done) return false;
          while (msgIter.hasNext()) {
            Message msg = msgIter.next();
            String type = msg.getType();
            if ("session_status".equals(type)) {
              String status = extractSessionStatus(msg);
              if ("idle".equals(status)
                  || "terminated".equals(status)
                  || "rescheduled".equals(status)
                  || "deleted".equals(status)) {
                done = true;
                return false;
              }
            }
            if ("message".equals(type) && "assistant".equals(msg.getRole())) {
              if (msg.getContent() != null) {
                for (ContentBlock block : msg.getContent()) {
                  if (block instanceof ContentBlock.Text) {
                    String text = ((ContentBlock.Text) block).getText();
                    if (text != null && !text.isEmpty()) {
                      next = text;
                      return true;
                    }
                  }
                }
              }
            }
          }
          done = true;
          return false;
        }

        @Override
        public String next() {
          if (!hasNext()) throw new NoSuchElementException();
          String result = next;
          next = null;
          return result;
        }
      };
    }

    private static String extractSessionStatus(Message msg) {
      if (msg.getContent() != null) {
        for (ContentBlock block : msg.getContent()) {
          if (block instanceof ContentBlock.DataContent) {
            com.google.gson.JsonObject data = ((ContentBlock.DataContent) block).getData();
            if (data != null
                && data.has("session_status")
                && !data.get("session_status").isJsonNull()) {
              return data.get("session_status").getAsString();
            }
          }
        }
      }
      return null;
    }

    @Override
    public void close() {
      source.close();
    }
  }

  /**
   * Incremental text chunks from {@code event_delta} frames. Requires the stream to be opened with
   * {@code event_deltas}; otherwise yields nothing (use {@link TextStream} for terminal full text).
   * Stops on terminal {@code session_status}. Consumes the stream's single pass.
   */
  public static class TextDeltaStream implements Iterable<String>, Closeable {
    private final AgentStudioEventStream source;

    TextDeltaStream(AgentStudioEventStream source) {
      this.source = source;
    }

    @Override
    public Iterator<String> iterator() {
      final Iterator<Message> msgIter = source.iterator();
      return new Iterator<String>() {
        private String next;
        private boolean done;

        @Override
        public boolean hasNext() {
          if (next != null) return true;
          if (done) return false;
          while (msgIter.hasNext()) {
            Message msg = msgIter.next();
            String type = msg.getType();
            if ("session_status".equals(type)) {
              String status = TextStream.extractSessionStatus(msg);
              if (status != null
                  && ("idle".equals(status)
                      || "terminated".equals(status)
                      || "rescheduled".equals(status)
                      || "deleted".equals(status))) {
                done = true;
                return false;
              }
            }
            if ("event_delta".equals(type)) {
              String text = msg.getDeltaText();
              if (text != null && !text.isEmpty()) {
                next = text;
                return true;
              }
            }
          }
          done = true;
          return false;
        }

        @Override
        public String next() {
          if (!hasNext()) throw new NoSuchElementException();
          String result = next;
          next = null;
          return result;
        }
      };
    }

    @Override
    public void close() {
      source.close();
    }
  }
}
