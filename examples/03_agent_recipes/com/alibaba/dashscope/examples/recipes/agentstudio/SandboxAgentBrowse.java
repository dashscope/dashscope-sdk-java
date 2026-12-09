// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.applications.agentstudio.sandbox.BailianSandboxClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentHandle;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentInstanceInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentPage;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentSessionInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentTemplateConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentTurnInfo;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.AgentsClient;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.LaunchRequest;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.TurnResult;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.time.Duration;

/**
 * 浏览托管Agent目录与实例/会话/回合历史：游标分页遍历实例，发送一回合后列出回合，最后释放实例并保留模板。
 * 平台使用DASHSCOPE_BASE_URL和DASHSCOPE_API_KEY；对话模型使用独立的DASHSCOPE_MODEL_BASE_URL和DASHSCOPE_MODEL_API_KEY。
 */
public final class SandboxAgentBrowse {
  private SandboxAgentBrowse() {}

  public static void main(String[] args) {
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
      AgentTemplateConfig config = client.agents().templateConfigInfo();
      System.out.println("images=" + config.images().size());
      AgentsClient.LaunchOperation launch =
          client.agents().launchAsync(LaunchRequest.image(OfficialImage.DEEPSEEK_HARNESS).modelConfig(model).build());
      try {
        AgentHandle agent = launch.await(Duration.ofMinutes(8));
        // 游标分页：把 nextCursor 传回同一方法，直到取空。
        int instances = 0;
        String cursor = null;
        do {
          AgentPage<AgentInstanceInfo> page = client.agents().listInstances(1, cursor);
          instances += page.items().size();
          cursor = page.nextCursor();
        } while (cursor != null);
        System.out.println("instances=" + instances);
        AgentPage<AgentSessionInfo> sessions = agent.listSessions();
        System.out.println("sessions=" + sessions.items().size());
        TurnResult reply =
            agent.defaultSession().submit("只计算7乘8并返回结果。").awaitResult(Duration.ofMinutes(3));
        AgentPage<AgentTurnInfo> turns = agent.defaultSession().listTurns();
        System.out.println("turns=" + turns.items().size() + " reply=" + reply.text());
      } finally {
        // 释放实例，保留个人模板供后续实例复用。
        client.agents().release(launch.instanceId()).await(Duration.ofMinutes(3));
      }
    }
  }
}