// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.recipes.agentstudio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.MultiAgentConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ReuseWorkflowsConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowInlineAgentsConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowPermissionType;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowResourceReference;
import com.alibaba.dashscope.applications.agentstudio.model.DynamicWorkflow;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowVersionListParam;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.google.gson.JsonObject;
import java.util.Collections;

/**
 * Create, update, inspect, bind and archive a published Dynamic Workflow.
 *
 * <p>Requires DASHSCOPE_API_KEY and a workspace configured through DASHSCOPE_WORKSPACE or the
 * client config. DASHSCOPE_AGENTSTUDIO_URL optionally overrides the service endpoint. Agent
 * Workflow tools initiate execution; this example manages definitions and fixed-version bindings.
 */
public final class AgentStudioDynamicWorkflows {
  /** Manage a definition and bind version 1 to an Agent, then archive both demo resources. */
  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      AgentStudioClient studio = client.agentStudio();
      JsonObject schema = new JsonObject();
      schema.addProperty("type", "object");
      DynamicWorkflow workflow =
          studio
              .dynamicWorkflows()
              .create(
                  DynamicWorkflowCreateParam.builder()
                      .name("echo-workflow")
                      .description("Echo the supplied value")
                      .script(
                          "export const meta={name:'echo-workflow'}; return {value:args.value};")
                      .inputSchema(schema)
                      .build());
      Agent agent = null;
      try {
        studio
            .dynamicWorkflows()
            .update(
                workflow.getId(),
                DynamicWorkflowUpdateParam.builder()
                    .description("Updated description; script and schema stay unchanged")
                    .build());
        studio
            .dynamicWorkflows()
            .update(
                workflow.getId(),
                DynamicWorkflowUpdateParam.builder()
                    .clearDescription(true)
                    .clearInputSchema(true)
                    .build());
        System.out.println(
            "latest: " + studio.dynamicWorkflows().retrieve(workflow.getId()).getVersion());
        DynamicWorkflow fixed = studio.dynamicWorkflows().retrieveVersion(workflow.getId(), 1);
        System.out.println("fixed: " + fixed.getId() + " version=" + fixed.getVersion());
        for (DynamicWorkflow item :
            studio
                .dynamicWorkflows()
                .list(
                    DynamicWorkflowListParam.builder().limit(10).includeArchived(false).build())) {
          System.out.println("workflow: " + item.getId() + " version=" + item.getVersion());
        }
        for (DynamicWorkflow item :
            studio
                .dynamicWorkflows()
                .listVersions(
                    workflow.getId(),
                    DynamicWorkflowVersionListParam.builder().limit(10).build())) {
          System.out.println("published version: " + item.getVersion());
        }

        WorkflowInlineAgentsConfig inline = new WorkflowInlineAgentsConfig();
        inline.setType(WorkflowPermissionType.ENABLED);
        WorkflowConfig creation = new WorkflowConfig();
        creation.setType(WorkflowPermissionType.ENABLED);
        creation.setInlineAgents(inline);
        WorkflowResourceReference binding = new WorkflowResourceReference();
        binding.setId(workflow.getId());
        binding.setVersion(1);
        ReuseWorkflowsConfig reuse = new ReuseWorkflowsConfig();
        reuse.setType(WorkflowPermissionType.ENABLED);
        reuse.setWorkflows(Collections.singletonList(binding));
        MultiAgentConfig multiagent = new MultiAgentConfig();
        multiagent.setType("coordinator");
        multiagent.setAgents(Collections.emptyList());
        multiagent.setWorkflows(creation);
        multiagent.setReuseWorkflows(reuse);
        agent =
            studio
                .agents()
                .create(
                    AgentCreateParam.builder()
                        .name("workflow-coordinator")
                        .model("qwen-plus")
                        .multiagent(multiagent)
                        .build());
        System.out.println("agent: " + agent.getId() + " version=" + agent.getVersion());
      } finally {
        try {
          if (agent != null) {
            studio.agents().archive(agent.getId());
          }
        } finally {
          DynamicWorkflow archived = studio.dynamicWorkflows().archive(workflow.getId());
          System.out.println("archived: " + archived.getId() + " " + archived.getArchived());
        }
      }
    }
  }

  private AgentStudioDynamicWorkflows() {}
}
