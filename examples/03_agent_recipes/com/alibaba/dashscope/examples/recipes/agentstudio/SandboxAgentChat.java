// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentsClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.LaunchRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.TurnResult;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.time.Duration;

/**
 * 一键启动托管Agent、发送问题并释放实例，保留模板供复用；可传OPENCLAW。 平台使用DASHSCOPE_BASE_URL和DASHSCOPE_API_KEY；对话模型使用独立的
 * DASHSCOPE_MODEL_BASE_URL和DASHSCOPE_MODEL_API_KEY。
 */
public final class SandboxAgentChat {
  private SandboxAgentChat() {}

  public static void main(String[] args) {
    OfficialImage image =
        args.length == 0 ? OfficialImage.DEEPSEEK_HARNESS : OfficialImage.valueOf(args[0]);
    // 模型配置独立于平台认证；省略时沿用镜像配置，不复用平台Key或URL。
    ModelConfig model =
        ModelConfig.builder()
            .baseUrl(System.getenv("DASHSCOPE_MODEL_BASE_URL"))
            .modelId(System.getenv("DASHSCOPE_MODEL"))
            .apiKey(System.getenv("DASHSCOPE_MODEL_API_KEY"))
            .build();
    try (BailianSandboxClient client =
        BailianSandboxClient.builder()
            .baseUrl(System.getProperty("dashscope.base.url", System.getenv("DASHSCOPE_BASE_URL")))
            .apiKey(ExampleSupport.requireApiKey())
            .build()) {
      AgentsClient.LaunchOperation launch =
          client.agents().launchAsync(LaunchRequest.image(image).modelConfig(model).build());
      try {
        AgentHandle agent = launch.await(Duration.ofMinutes(8));
        TurnResult reply =
            agent.defaultSession().submit("只计算7乘8并返回结果。").awaitResult(Duration.ofMinutes(3));
        if (!"SUCCEEDED".equals(reply.status())) {
          throw new IllegalStateException("对话未成功：" + reply.status());
        }
        System.out.println(reply.text());
      } finally {
        // 释放实例，保留个人模板供后续实例复用。
        client.agents().release(launch.instanceId()).await(Duration.ofMinutes(3));
      }
    }
  }
}
