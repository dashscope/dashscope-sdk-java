// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateFile;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateFilesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.UploadTicket;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;

/** 模板文件全流程：multipart 上传、签名直传、下载校验，退出时删除本次上传的文件。 */
public final class SandboxTemplateFiles {
  private SandboxTemplateFiles() {}

  public static void main(String[] args) throws Exception {
    Path source = Files.createTempFile("sandbox-template-", ".txt");
    Path target = Files.createTempFile("sandbox-download-", ".txt");
    try {
      Files.write(source, "模板文件干跑内容。".getBytes(StandardCharsets.UTF_8));
      try (BailianSandboxClient client =
          BailianSandboxClient.builder()
              .baseUrl(System.getProperty("dashscope.base.url", System.getenv("DASHSCOPE_BASE_URL")))
              .apiKey(ExampleSupport.requireApiKey())
              .build()) {
        // multipart 上传：checking 是正常初始状态，等待 available 后再下载。
        TemplateFile uploaded = client.templateFiles().upload(source);
        String multipartId = uploaded.id();
        try {
          client.templateFiles().awaitAvailable(multipartId, Duration.ofMinutes(2));
          client.templateFiles().download(multipartId, target);
          if (!Arrays.equals(Files.readAllBytes(source), Files.readAllBytes(target))) {
            throw new IllegalStateException("下载内容与上传不一致");
          }
          System.out.println("multipart download=ok status=" + uploaded.status());
        } finally {
          client.templateFiles().delete(multipartId);
        }
        // 签名直传：prepareUpload → uploadContent → complete 是三个独立步骤。
        UploadTicket ticket =
            client
                .templateFiles()
                .prepareUpload(
                    new TemplateFilesClient.UploadRequest(
                        source.getFileName().toString(), "text/plain", Files.size(source)));
        String signedId = ticket.id();
        try {
          client.templateFiles().uploadContent(ticket, source);
          client.templateFiles().complete(signedId);
          String status =
              client.templateFiles().awaitAvailable(signedId, Duration.ofMinutes(2)).status();
          System.out.println("signed status=" + status);
        } finally {
          client.templateFiles().delete(signedId);
        }
      }
    } finally {
      Files.deleteIfExists(source);
      Files.deleteIfExists(target);
    }
  }
}