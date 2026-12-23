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

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionChoice;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionChunk;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.TokenUsage;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.google.gson.JsonElement;
import io.reactivex.Flowable;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A chat completion response (port of {@code sdk.ChatCompletion}). For streaming requests, consume
 * {@link #stream()} (an RxJava 2 {@link Flowable}, aligned with dashscope-sdk-java): it terminates
 * with {@code onComplete} on success and {@code onError} on stream failure; {@link #getError()}
 * exposes the same failure for imperative consumers.
 */
public class ChatCompletion {

  private String content;
  private String reasoningContent;
  private String reasoning;
  private JsonElement logprobs;
  private List<ChatCompletionChoice> choices;
  private List<ToolCallFunction> toolCalls;

  private String finishReason;
  private JsonElement matchedStop;
  private JsonElement finishMatchedStop;
  private JsonElement finishLogprobs;
  private List<ChatCompletionChoice> finishChoices;

  private TokenUsage usage = new TokenUsage();

  private volatile RuntimeException error;
  private String requestId;
  private String initialRequestId;
  private String taskId;
  private AttestationResult attestation;

  private final BlockingQueue<ChatCompletionChunk> chunkQueue = new LinkedBlockingQueue<>(10);
  private final CountDownLatch streamDoneLatch = new CountDownLatch(1);
  private volatile boolean streamDone;
  private boolean streamHandle;
  private volatile List<Message> reportMessages;
  private volatile boolean streamCancelled;
  private volatile Runnable streamCancelHook;

  public String getContent() {
    return content;
  }

  public ChatCompletion setContent(String content) {
    this.content = content;
    return this;
  }

  public String getReasoningContent() {
    return reasoningContent;
  }

  public ChatCompletion setReasoningContent(String reasoningContent) {
    this.reasoningContent = reasoningContent;
    return this;
  }

  public String getReasoning() {
    return reasoning;
  }

  public ChatCompletion setReasoning(String reasoning) {
    this.reasoning = reasoning;
    return this;
  }

  public JsonElement getLogprobs() {
    return logprobs;
  }

  public ChatCompletion setLogprobs(JsonElement logprobs) {
    this.logprobs = logprobs;
    return this;
  }

  public List<ChatCompletionChoice> getChoices() {
    return choices;
  }

  public ChatCompletion setChoices(List<ChatCompletionChoice> choices) {
    this.choices = choices;
    return this;
  }

  public List<ToolCallFunction> getToolCalls() {
    return toolCalls;
  }

  public ChatCompletion setToolCalls(List<ToolCallFunction> toolCalls) {
    this.toolCalls = toolCalls;
    return this;
  }

  public String getFinishReason() {
    return finishReason;
  }

  public ChatCompletion setFinishReason(String finishReason) {
    this.finishReason = finishReason;
    return this;
  }

  public JsonElement getMatchedStop() {
    return matchedStop;
  }

  public ChatCompletion setMatchedStop(JsonElement matchedStop) {
    this.matchedStop = matchedStop;
    return this;
  }

  public JsonElement getFinishMatchedStop() {
    return finishMatchedStop;
  }

  public ChatCompletion setFinishMatchedStop(JsonElement finishMatchedStop) {
    this.finishMatchedStop = finishMatchedStop;
    return this;
  }

  public JsonElement getFinishLogprobs() {
    return finishLogprobs;
  }

  public ChatCompletion setFinishLogprobs(JsonElement finishLogprobs) {
    this.finishLogprobs = finishLogprobs;
    return this;
  }

  public List<ChatCompletionChoice> getFinishChoices() {
    return finishChoices;
  }

  public ChatCompletion setFinishChoices(List<ChatCompletionChoice> finishChoices) {
    this.finishChoices = finishChoices;
    return this;
  }

  public TokenUsage getUsage() {
    return usage;
  }

  public ChatCompletion setUsage(TokenUsage usage) {
    this.usage = usage == null ? new TokenUsage() : usage;
    return this;
  }

  public RuntimeException getError() {
    return error;
  }

  public ChatCompletion setError(RuntimeException error) {
    this.error = error;
    return this;
  }

  public String getRequestId() {
    return requestId;
  }

  public ChatCompletion setRequestId(String requestId) {
    this.requestId = requestId;
    return this;
  }

  public String getInitialRequestId() {
    return initialRequestId;
  }

  public ChatCompletion setInitialRequestId(String initialRequestId) {
    this.initialRequestId = initialRequestId;
    return this;
  }

  public String getTaskId() {
    return taskId;
  }

  public ChatCompletion setTaskId(String taskId) {
    this.taskId = taskId;
    return this;
  }

  public AttestationResult getAttestation() {
    return attestation;
  }

  public ChatCompletion setAttestation(AttestationResult attestation) {
    this.attestation = attestation;
    return this;
  }

  /**
   * The buffered chunk queue used by transports to push decrypted chunks. Note: the stream is
   * single-consumer — consuming both this queue and {@link #stream()} splits chunks between the
   * two. Prefer {@link #stream()} (or {@link #collectChunks()}) in application code.
   */
  public BlockingQueue<ChatCompletionChunk> getChunks() {
    return chunkQueue;
  }

  /**
   * A blocking {@link Flowable} over the decrypted stream chunks. Aligned with dashscope-sdk-java's
   * RxJava 2 streaming model. Chunks are delivered via {@code onNext}; when the transport finishes,
   * the flowable terminates with {@code onComplete} on a clean finish or {@code onError} if the
   * stream failed (including truncation), so failures cannot be mistaken for a complete response.
   * {@link #getError()} remains available for inspection.
   */
  public Flowable<ChatCompletionChunk> stream() {
    return Flowable.create(
        emitter -> {
          // Disposing the subscription (e.g. take(1)/first()) must cancel the producer too,
          // otherwise the worker keeps polling the bounded queue until client close.
          emitter.setCancellable(this::cancelStream);
          while (!emitter.isCancelled()) {
            ChatCompletionChunk chunk;
            try {
              chunk = chunkQueue.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              emitter.onComplete();
              return;
            }
            if (chunk != null) {
              emitter.onNext(chunk);
            } else if (streamDone && chunkQueue.isEmpty()) {
              RuntimeException streamError = error;
              if (streamError != null) {
                emitter.onError(streamError);
              } else {
                emitter.onComplete();
              }
              return;
            }
          }
        },
        io.reactivex.BackpressureStrategy.BUFFER);
  }

  /**
   * Collects all chunks until the stream completes. Throws the stream error (if any) once the
   * buffered chunks are drained.
   */
  public List<ChatCompletionChunk> collectChunks() {
    return stream().toList().blockingGet();
  }

  public boolean isStreamDone() {
    return streamDone;
  }

  /**
   * Cancels the background stream reader and closes the underlying HTTP stream. The stream
   * completes without an error. No-op for non-streaming completions or after the stream has
   * finished.
   */
  public void cancelStream() {
    streamCancelled = true;
    Runnable hook = streamCancelHook;
    if (hook != null) {
      hook.run();
    }
  }

  /** Whether {@link #cancelStream()} was called. */
  public boolean isStreamCancelled() {
    return streamCancelled;
  }

  void setStreamCancelHook(Runnable hook) {
    this.streamCancelHook = hook;
  }

  public boolean awaitStreamDone() throws InterruptedException {
    streamDoneLatch.await();
    return true;
  }

  public boolean awaitStreamDone(long timeoutMillis) throws InterruptedException {
    return streamDoneLatch.await(timeoutMillis, TimeUnit.MILLISECONDS);
  }

  boolean hasStreamHandle() {
    return streamHandle;
  }

  void markStreamHandle() {
    this.streamHandle = true;
  }

  void completeStream() {
    streamDone = true;
    streamDoneLatch.countDown();
  }

  List<Message> getReportMessages() {
    return reportMessages;
  }

  void setReportMessages(List<Message> reportMessages) {
    this.reportMessages = reportMessages;
  }
}
