// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.ResponseDeleted;
import com.alibaba.dashscope.types.responses.StoredResponse;
import java.util.Map;

/** OpenAI-compatible Responses resource (spec C1): create / get / delete (+ inputItems, Task 7). */
public final class ResponsesService {
  private final HttpTransport transport;
  private final InputItemsService inputItems;

  public ResponsesService(HttpTransport transport) {
    this.transport = transport;
    this.inputItems = new InputItemsService(transport);
  }

  /** Stored input items sub-resource: cursor-paginated list (spec §2.4). */
  public InputItemsService inputItems() {
    return inputItems;
  }

  private String endpoint(String path) {
    return CompatibleModeSupport.endpoint(transport.config(), path);
  }

  public StoredResponse create(ResponseCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public StoredResponse create(ResponseCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    opts = ResponsesSupport.withSessionCache(opts, params.getSessionCache());
    return toResponse(
        transport.execute(
            endpoint(ResponsesSupport.PATH),
            ResponsesSupport.buildBody(params, false),
            ResponsesSupport.MODULE,
            opts));
  }

  /** Streaming create (spec §2.3). Single-use view; always close (try-with-resources). */
  public ResponsesStream createStreaming(ResponseCreateParams params) {
    return createStreaming(params, RequestOptions.NONE);
  }

  public ResponsesStream createStreaming(ResponseCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    opts = ResponsesSupport.withSessionCache(opts, params.getSessionCache());
    SseStream sse =
        transport.executeStream(
            endpoint(ResponsesSupport.PATH),
            ResponsesSupport.buildBody(params, true),
            ResponsesSupport.MODULE,
            opts);
    Map<String, String> streamHeaders = sse.headersMap();
    boolean raise = transport.config().isRaiseOnError();
    return new ResponsesStream(
        new ResponseStream<>(sse, frame -> frame, raise), streamHeaders, raise);
  }

  public StoredResponse get(String responseId) {
    return get(responseId, RequestOptions.NONE);
  }

  public StoredResponse get(String responseId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String id = ResourceIds.encodePathId(responseId, "response_id");
    return toResponse(
        transport.executeGet(
            endpoint(ResponsesSupport.PATH + "/" + id),
            (Map<String, String>) null,
            ResponsesSupport.MODULE,
            opts));
  }

  public ResponseDeleted delete(String responseId) {
    return delete(responseId, RequestOptions.NONE);
  }

  public ResponseDeleted delete(String responseId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String id = ResourceIds.encodePathId(responseId, "response_id");
    ResponseEnvelope envelope =
        transport.executeDelete(
            endpoint(ResponsesSupport.PATH + "/" + id), ResponsesSupport.MODULE, opts);
    ResponseDeleted deleted =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ResponseDeleted.class);
    fillEnvelope(deleted, envelope);
    return deleted;
  }

  private StoredResponse toResponse(ResponseEnvelope envelope) {
    StoredResponse response =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                StoredResponse.class);
    fillEnvelope(response, envelope);
    return response;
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
