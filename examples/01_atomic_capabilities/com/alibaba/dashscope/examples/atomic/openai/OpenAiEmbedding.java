// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.openai;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingCreateParams;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingResponse;

/**
 * OpenAI-compatible embeddings: flat input (string or string array) plus dimensions. Text models
 * only — the compatible endpoint supports neither multimodal embeddings nor sparse output.
 */
public final class OpenAiEmbedding {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "text-embedding-v4");
    String text = System.getenv().getOrDefault("DASHSCOPE_TEXT", "杭州是浙江省的省会");

    try (DashScopeClient client = ExampleSupport.client()) {
      OpenAiEmbeddingResponse resp =
          client
              .openai()
              .embeddings()
              .create(
                  OpenAiEmbeddingCreateParams.builder()
                      .model(model)
                      .input(text)
                      .dimensions(1024)
                      .build());
      for (OpenAiEmbeddingResponse.Item item : resp.getData()) {
        System.out.println(
            "index=" + item.getIndex() + ", embedding dim=" + item.getEmbedding().size());
      }
      System.out.println("usage: " + resp.getUsage().getTotalTokens() + " tokens");
    }
  }
}
