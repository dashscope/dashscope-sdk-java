// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.oss;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Public OSS upload: fetch a policy certificate and multipart a local file, receiving an oss://
 * reference that multimodal/video/image parameters accept in place of a public URL.
 */
public final class OssUpload {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen-vl-max");
    Path file = Files.createTempFile("oss-upload-demo", ".wav");
    Files.write(file, "RIFFdemo-wav-content".getBytes(StandardCharsets.UTF_8));
    try (DashScopeClient client = ExampleSupport.client()) {
      String ref = client.oss().upload(model, file);
      System.out.println("uploaded: " + ref);
      System.out.println("pass this oss:// reference to multimodal/video/image inputs");
    } finally {
      Files.deleteIfExists(file);
    }
  }
}
