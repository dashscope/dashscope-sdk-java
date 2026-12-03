// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxWebUi;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.io.InputStream;

/** 打开原生Web UI；默认DSH，可传OPENCLAW，按回车关闭预览。 平台填写DASHSCOPE_BASE_URL/API_KEY；模型凭据独立，留空仍可启动，实际对话需有可用模型。 */
public final class SandboxWebUiOpen {
  private SandboxWebUiOpen() {}

  public static void main(String[] args) throws Exception {
    OfficialImage image =
        args.length == 0 ? OfficialImage.DEEPSEEK_HARNESS : OfficialImage.valueOf(args[0]);
    String sandboxId = System.getenv("DASHSCOPE_SANDBOX_ID");
    boolean reuse = sandboxId != null && !sandboxId.trim().isEmpty();
    // sandboxId复用已有实例；仅templateId时新建实例；均未填时创建模板和实例。
    SandboxWebUi.Options options =
        new SandboxWebUi.Options(
            sandboxId,
            System.getenv("DASHSCOPE_SANDBOX_TEMPLATE_ID"),
            null,
            reuse ? null : System.getenv("DASHSCOPE_MODEL_BASE_URL"),
            reuse ? null : System.getenv("DASHSCOPE_MODEL"),
            reuse ? null : System.getenv("DASHSCOPE_MODEL_API_KEY"),
            null);
    try (BailianSandboxClient client =
        BailianSandboxClient.builder()
            .baseUrl(System.getProperty("dashscope.base.url", System.getenv("DASHSCOPE_BASE_URL")))
            .apiKey(ExampleSupport.requireApiKey())
            .build()) {
      SandboxWebUi preview = client.sandboxes().openWebUi(image, options);
      System.out.println("在本机浏览器打开 " + preview.previewUrl());
      System.out.println("按回车关闭预览；复用的实例和模板保留。");
      waitForExit(preview, System.in);
    }
  }

  /** 等待输入并关闭预览；只清理本次创建的资源，不关闭调用方输入流。 */
  public static void waitForExit(AutoCloseable preview, InputStream input) throws Exception {
    try {
      input.read();
    } finally {
      preview.close();
    }
  }
}
