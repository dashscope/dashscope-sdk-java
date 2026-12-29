// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.openai.OpenAiImageGenerateParams;
import com.alibaba.dashscope.types.openai.OpenAiImageResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * OpenAI-compatible {@code images} resource: generate on {@code
 * /compatible-mode/v1/images/generations}. Synchronous, non-streaming; image-to-image uses the
 * extension {@code image} key on the same endpoint (no /images/edits, no multipart). No task
 * submission and no oss:// upload on this route.
 */
public final class OpenAiImagesService {
  static final String PATH = "/images/generations";
  static final String MODULE = "openai";

  private final HttpTransport transport;

  public OpenAiImagesService(HttpTransport transport) {
    this.transport = transport;
  }

  public OpenAiImageResponse generate(OpenAiImageGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  public OpenAiImageResponse generate(OpenAiImageGenerateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // Image generation has no idempotency key: do not replay it unless the caller opts in.
    if (opts.getMaxRetries() == null) {
      opts = opts.toBuilder().maxRetries(0).build();
    }
    ResponseEnvelope envelope =
        transport.execute(
            CompatibleModeSupport.endpoint(transport.config(), PATH),
            buildBody(params),
            MODULE,
            opts);
    OpenAiImageResponse result =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                OpenAiImageResponse.class);
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
    return result;
  }

  private static ObjectNode buildBody(OpenAiImageGenerateParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    // Passthrough first: named keys below win on collision.
    if (params.getExtraBody() != null) {
      params.getExtraBody().forEach((k, v) -> root.set(k, mapper.valueToTree(v)));
    }
    root.put("model", params.getModel());
    root.put("prompt", params.getPrompt());
    if (params.getSize() != null) {
      root.put("size", params.getSize());
    }
    if (params.getN() != null) {
      root.put("n", params.getN());
    }
    if (params.getResponseFormat() != null) {
      root.put("response_format", params.getResponseFormat());
    }
    if (params.getImage() != null) {
      root.set("image", mapper.valueToTree(params.getImage()));
    }
    if (params.getNegativePrompt() != null) {
      root.put("negative_prompt", params.getNegativePrompt());
    }
    if (params.getSeed() != null) {
      root.put("seed", params.getSeed());
    }
    if (params.getPromptExtend() != null) {
      root.put("prompt_extend", params.getPromptExtend());
    }
    if (params.getPromptExtendMode() != null) {
      root.put("prompt_extend_mode", params.getPromptExtendMode());
    }
    if (params.getEnableThinking() != null) {
      root.put("enable_thinking", params.getEnableThinking());
    }
    if (params.getWatermark() != null) {
      root.put("watermark", params.getWatermark());
    }
    return root;
  }
}
