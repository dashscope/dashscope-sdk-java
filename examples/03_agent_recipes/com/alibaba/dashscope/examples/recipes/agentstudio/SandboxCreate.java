// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.SandboxHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateCreateRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.TemplateInfo;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.time.Duration;
import java.util.UUID;

/** 创建普通模板与实例，退出时依次释放本次创建的实例和模板。 */
public final class SandboxCreate {
  private SandboxCreate() {}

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
                      .name("sandbox-example-" + UUID.randomUUID())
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
          System.out.println("sandboxId=" + sandbox.id() + " state=" + sandbox.get().state());
        } finally {
          sandbox.release();
        }
      } finally {
        client.templates().delete(template.id());
      }
    }
  }
}
