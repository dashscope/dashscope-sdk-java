// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import java.util.Map;

/**
 * OpenAI-compatible {@code chat.completions} resource: create / createStreaming on {@code
 * /compatible-mode/v1/chat/completions}. Reuses the native chat types — the compatible response is
 * already OpenAI-shaped, so bodies map by direct conversion. The native-only {@code
 * incrementalOutput} knob is ignored on this route; use {@code parameters} for {@code
 * stream_options}.
 */
public final class OpenAiChatCompletionsService {
  private final HttpTransport transport;

  public OpenAiChatCompletionsService(HttpTransport transport) {
    this.transport = transport;
  }

  private String endpoint() {
    return CompatibleModeSupport.endpoint(transport.config(), OpenAiChatCompletionsSupport.PATH);
  }

  public ChatCompletion create(ChatCompletionCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public ChatCompletion create(ChatCompletionCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    ResponseEnvelope envelope =
        transport.execute(
            endpoint(),
            OpenAiChatCompletionsSupport.buildBody(params, false),
            OpenAiChatCompletionsSupport.MODULE,
            opts);
    ChatCompletion result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ChatCompletion.class);
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
    return result;
  }

  /**
   * Streaming create (SSE, {@code data: [DONE]} terminated). Always close the stream
   * (try-with-resources); the iterator is single-use.
   */
  public ResponseStream<ChatCompletionChunk> createStreaming(ChatCompletionCreateParams params) {
    return createStreaming(params, RequestOptions.NONE);
  }

  public ResponseStream<ChatCompletionChunk> createStreaming(
      ChatCompletionCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    SseStream sse =
        transport.executeStream(
            endpoint(),
            OpenAiChatCompletionsSupport.buildBody(params, true),
            OpenAiChatCompletionsSupport.MODULE,
            opts);
    Map<String, String> streamHeaders = sse.headersMap();
    return new ResponseStream<>(
        sse,
        frame -> {
          // Compatible frames already carry delta-shaped choices; no message->delta rename.
          ChatCompletionChunk chunk =
              JsonSupport.mapper().convertValue(frame, ChatCompletionChunk.class);
          chunk.fillEnvelope(
              JsonSupport.requestId(frame, streamHeaders),
              200,
              JsonSupport.errorCode(frame),
              JsonSupport.errorMessage(frame),
              streamHeaders);
          return chunk;
        },
        transport.config().isRaiseOnError());
  }
}
