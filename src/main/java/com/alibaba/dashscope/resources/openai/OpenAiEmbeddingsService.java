// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingCreateParams;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * OpenAI-compatible {@code embeddings} resource: create on {@code /compatible-mode/v1/embeddings}.
 * Text embedding models only; the compatible endpoint supports neither multimodal embeddings nor
 * sparse output.
 */
public final class OpenAiEmbeddingsService {
  static final String PATH = "/embeddings";
  static final String MODULE = "openai";

  private final HttpTransport transport;

  public OpenAiEmbeddingsService(HttpTransport transport) {
    this.transport = transport;
  }

  public OpenAiEmbeddingResponse create(OpenAiEmbeddingCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public OpenAiEmbeddingResponse create(
      OpenAiEmbeddingCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    ResponseEnvelope envelope =
        transport.execute(
            CompatibleModeSupport.endpoint(transport.config(), PATH),
            buildBody(params),
            MODULE,
            opts);
    OpenAiEmbeddingResponse result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                OpenAiEmbeddingResponse.class);
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
    return result;
  }

  private static ObjectNode buildBody(OpenAiEmbeddingCreateParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    root.set("input", mapper.valueToTree(params.getInput()));
    if (params.getDimensions() != null) {
      root.put("dimensions", params.getDimensions());
    }
    if (params.getEncodingFormat() != null) {
      root.put("encoding_format", params.getEncodingFormat());
    }
    if (params.getExtraBody() != null) {
      params.getExtraBody().forEach((k, v) -> root.set(k, mapper.valueToTree(v)));
    }
    return root;
  }
}
