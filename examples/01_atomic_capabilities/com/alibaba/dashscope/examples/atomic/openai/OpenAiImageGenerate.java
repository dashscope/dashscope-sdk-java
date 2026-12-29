// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.openai;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.openai.OpenAiImageGenerateParams;
import com.alibaba.dashscope.types.openai.OpenAiImageResponse;
import java.time.Duration;

/**
 * OpenAI-compatible image generation (qwen-image series): synchronous generate only — the
 * compatible endpoint has no async task or streaming variant. size uses letter x ("1024x1024"); a
 * "*" separator is normalized automatically. Result URLs expire after 24 hours; generation can take
 * minutes, so raise the client timeout (official guidance: at least 600s).
 */
public final class OpenAiImageGenerate {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen-image-2.1-turbo");
    String prompt = System.getenv().getOrDefault("DASHSCOPE_PROMPT", "一间有着精致窗户的花店");

    try (DashScopeClient base = ExampleSupport.client();
        DashScopeClient client =
            base.withOptions(ClientOptions.builder().timeout(Duration.ofSeconds(600)).build())) {
      OpenAiImageResponse resp =
          client
              .openai()
              .images()
              .generate(
                  OpenAiImageGenerateParams.builder()
                      .model(model)
                      .prompt(prompt)
                      .size("1024x1024")
                      .n(1)
                      .build());
      for (String url : resp.getImageUrls()) {
        System.out.println("image url: " + url);
      }
      System.out.println("created: " + resp.getCreated());
    }
  }
}
