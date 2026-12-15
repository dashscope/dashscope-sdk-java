// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.videos;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;

/**
 * wan2.2-animate-move: transfer the motion of a reference video onto a person image. Rides the
 * image2video task endpoint (submit + wait); the finished URL nests in output.results and
 * getVideoUrl() reads it for you. Result URLs expire after 24 hours — download promptly.
 *
 * <p>Note: animate tasks take a while; please be patient.
 */
public final class WanAnimateMoveVideo {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "wan2.2-animate-move");
    String imageUrl =
        System.getenv()
            .getOrDefault(
                "DASHSCOPE_IMAGE_URL",
                "https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/zh-CN/20250919/adsyrp/move_input_image.jpeg");
    String videoUrl =
        System.getenv()
            .getOrDefault(
                "DASHSCOPE_VIDEO_URL",
                "https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/zh-CN/20250919/kaakcn/move_input_video.mp4");
    try (DashScopeClient client = ExampleSupport.client()) {
      Job job =
          client
              .videos()
              .generate(
                  VideoGenerateParams.builder()
                      .model(model)
                      .imageUrl(imageUrl)
                      .videoUrl(videoUrl)
                      .mode("wan-std") // wan-std | wan-pro
                      .build());
      if (job.isSucceeded()) {
        System.out.println("video url: " + job.getVideoUrl());
      } else {
        System.out.println("job failed: " + job.getOutput());
      }
    }
  }
}
