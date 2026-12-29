// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.images;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.images.ImageGenerateParams;

/**
 * wanx2.1-imageedit: instruction-based image editing (function=description_edit). Async-only —
 * generate() submits the image2image task and waits. Result URLs expire after 24 hours; note
 * wan2.5-i2i-preview defaults to n=4 on the wire (mind the cost) while this family defaults to 1.
 */
public final class WanxImageEdit {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "wanx2.1-imageedit");
    String baseImageUrl =
        System.getenv()
            .getOrDefault(
                "DASHSCOPE_IMAGE_URL",
                "http://wanx.alicdn.com/material/20250318/description_edit_2.png");
    try (DashScopeClient client = ExampleSupport.client()) {
      Job job =
          client
              .images()
              .generate(
                  ImageGenerateParams.builder()
                      .model(model)
                      .prompt("把她的头发修改为红色。")
                      .function("description_edit")
                      .baseImageUrl(baseImageUrl)
                      .n(1)
                      .build());
      if (job.isSucceeded()) {
        for (String url : job.getImageUrls()) {
          System.out.println("edited image url: " + url);
        }
      } else {
        System.out.println("job failed: " + job.getOutput());
      }
    }
  }
}
