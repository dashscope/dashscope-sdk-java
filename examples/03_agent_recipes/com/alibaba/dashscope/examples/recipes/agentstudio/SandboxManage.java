// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxesClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateInfo;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** 沙箱实例管理：list/get/pause/resume/release，附带模板分页列表；退出清理本次资源。 */
public final class SandboxManage {
  private SandboxManage() {}

  public static void main(String[] args) {
    try (BailianSandboxClient client =
        BailianSandboxClient.builder()
            .baseUrl(System.getProperty("dashscope.base.url", System.getenv("DASHSCOPE_BASE_URL")))
            .apiKey(ExampleSupport.requireApiKey())
            .build()) {
      TemplateInfo template =
          client
              .templates()
              .create(
                  TemplateCreateRequest.builder()
                      .image(OfficialImage.CODE_INTERPRETER)
                      .name("sandbox-manage-" + UUID.randomUUID())
                      .cpuCount(1)
                      .memoryMB(2048)
                      .build());
      try {
        client.templates().awaitReady(template.id(), template.buildId(), Duration.ofMinutes(5));
        SandboxHandle sandbox =
            client
                .sandboxes()
                .create(
                    SandboxCreateRequest.builder()
                        .templateId(template.id())
                        .timeout(Duration.ofMinutes(10))
                        .build());
        try {
          // 列表是一次查询，不承诺完整扫描；这里按模板过滤。
          List<SandboxInfo> listed =
              client.sandboxes().list(new SandboxesClient.Query(template.id(), null, null, 10));
          System.out.println("listed=" + listed.size());
          System.out.println("state=" + client.sandboxes().get(sandbox.id()).state());
          client.sandboxes().pause(sandbox.id());
          SandboxHandle resumed = client.sandboxes().resume(sandbox.id());
          System.out.println("resumed=" + resumed.id());
          // 模板分页：页码从 1 开始。
          List<TemplateInfo> templates = client.templates().list(5, 1);
          System.out.println("templates=" + templates.size());
        } finally {
          sandbox.release();
        }
      } finally {
        client.templates().delete(template.id());
      }
    }
  }
}