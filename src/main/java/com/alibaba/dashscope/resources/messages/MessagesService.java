// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.messages;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.AnthropicEndpointSupport;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.messages.AnthropicMessage;
import com.alibaba.dashscope.types.messages.MessageCreateParams;
import java.util.Map;

/** Anthropic-compatible Messages resource (spec C3): create + SSE streaming. */
public final class MessagesService {
  private final HttpTransport transport;

  public MessagesService(HttpTransport transport) {
    this.transport = transport;
  }

  private String endpoint() {
    return AnthropicEndpointSupport.endpoint(transport.config(), MessagesSupport.PATH);
  }

  public AnthropicMessage create(MessageCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public AnthropicMessage create(MessageCreateParams params, RequestOptions options) {
    ResponseEnvelope envelope =
        transport.execute(
            endpoint(),
            MessagesSupport.buildBody(params, false),
            MessagesSupport.MODULE,
            MessagesSupport.withAnthropicVersion(options));
    AnthropicMessage message =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                AnthropicMessage.class);
    fillEnvelope(message, envelope);
    return message;
  }

  /** Streaming create (spec §4.4). Single-use view; always close (try-with-resources). */
  public MessagesStream createStreaming(MessageCreateParams params) {
    return createStreaming(params, RequestOptions.NONE);
  }

  public MessagesStream createStreaming(MessageCreateParams params, RequestOptions options) {
    SseStream sse =
        transport.executeStream(
            endpoint(),
            MessagesSupport.buildBody(params, true),
            MessagesSupport.MODULE,
            MessagesSupport.withAnthropicVersion(options));
    Map<String, String> headers = sse.headersMap();
    boolean raise = transport.config().isRaiseOnError();
    return new MessagesStream(new ResponseStream<>(sse, frame -> frame, raise), headers, raise);
  }

  static void fillEnvelope(ResponseBase result, ResponseEnvelope envelope) {
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
  }
}
