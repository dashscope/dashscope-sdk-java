// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.images;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.images.ImageGenerateParams;

/**
 * qwen-mt-image-2.0: translate the text inside an image. generate() picks the one-shot sync
 * endpoint for 2.0 (no task is created); 1.x models submit an async task and wait. No prompt — the
 * source/target languages drive the translation. Result URLs expire after 24 hours.
 */
public final class QwenMtImageTranslate {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen-mt-image-2.0");
    String imageUrl =
        System.getenv()
            .getOrDefault(
                "DASHSCOPE_IMAGE_URL",
                "https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/zh-CN/20250916/ordhsk/1.webp");
    try (DashScopeClient client = ExampleSupport.client()) {
      Job job =
          client
              .images()
              .generate(
                  ImageGenerateParams.builder()
                      .model(model)
                      .imageUrl(imageUrl)
                      .sourceLang("zh")
                      .targetLang("en")
                      .build());
      if (job.isSucceeded()) {
        for (String url : job.getImageUrls()) {
          System.out.println("translated image url: " + url);
        }
      } else {
        System.out.println("job failed: " + job.getOutput());
      }
    }
  }
}
