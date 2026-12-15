// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.videos;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;

/**
 * HappyHorse text-to-video: one-call generate (submit + wait), then read the result URL. Shares the
 * video-generation task endpoint with the wan series; the i2v variants take a first-frame image
 * (imageUrl shorthand) instead of a bare prompt.
 *
 * <p>Note: video-generation tasks take a while; please be patient.
 */
public final class HappyHorseTextToVideo {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "happyhorse-1.1-t2v");
    try (DashScopeClient client = ExampleSupport.client()) {
      Job job =
          client
              .videos()
              .generate(
                  VideoGenerateParams.builder()
                      .model(model)
                      .prompt("一匹骏马在晨雾中的草原上奔跑")
                      .resolution("720P")
                      .duration(5)
                      .build());
      if (job.isSucceeded()) {
        System.out.println("video url: " + job.getVideoUrl());
      } else {
        System.out.println("job failed: " + job.getOutput());
      }
    }
  }
}
