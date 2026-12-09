// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.Configs;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionAgent;
import com.alibaba.dashscope.applications.agentstudio.param.SessionCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.VaultListParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pure-unit assertions on the AgentStudio params' {@code getHttpBodyNode()} (Jackson {@link
 * ObjectNode}) shape: agent create/update wire bodies, model-config inference parameters, falsy
 * preservation, explicit-null semantics, model aliases, multiagent rosters, and metadata empty-map
 * rules.
 */
class AgentStudioParamsTest {

  // ======================== Agent create body ========================

  @Test
  void testAgentCreateHttpBody() {
    ObjectNode body =
        AgentCreateParam.builder()
            .name("my-agent")
            .model("qwen-plus")
            .description("desc")
            .systemPrompt("be helpful")
            .build()
            .getHttpBodyNode();
    assertEquals("my-agent", body.get("name").asText());
    assertEquals("qwen-plus", body.get("model").get("id").asText());
    assertEquals("desc", body.get("description").asText());
    assertEquals("be helpful", body.get("system").asText());
  }

  @Test
  void testAgentCreateMultiagentHttpBody() {
    Configs.MultiAgentConfig.RosterEntry self = new Configs.MultiAgentConfig.RosterEntry();
    self.setType("self");
    Configs.MultiAgentConfig.RosterEntry worker = new Configs.MultiAgentConfig.RosterEntry();
    worker.setType("agent");
    worker.setId("agent_worker");
    worker.setVersion(1);
    Configs.MultiAgentConfig roster = new Configs.MultiAgentConfig();
    roster.setType("coordinator");
    roster.setAgents(Arrays.asList(self, worker));

    ObjectNode body =
        AgentCreateParam.builder()
            .name("coordinator")
            .model("qwen-max")
            .multiagent(roster)
            .build()
            .getHttpBodyNode();
    ObjectNode ma = (ObjectNode) body.get("multiagent");
    assertEquals("coordinator", ma.get("type").asText());
    assertEquals(2, ma.get("agents").size());
    assertEquals("self", ma.get("agents").get(0).get("type").asText());
    ObjectNode w = (ObjectNode) ma.get("agents").get(1);
    assertEquals("agent", w.get("type").asText());
    assertEquals("agent_worker", w.get("id").asText());
    assertEquals(1, w.get("version").asInt());

    // omitted -> not emitted
    ObjectNode plain =
        AgentCreateParam.builder().name("plain").model("qwen-max").build().getHttpBodyNode();
    assertFalse(plain.has("multiagent"));
  }

  private static ObjectNode modelBody(Configs.ModelConfig model) {
    return (ObjectNode)
        AgentCreateParam.builder().name("a").model(model).build().getHttpBodyNode().get("model");
  }

  @Test
  void testAgentCreateModelCarriesInferenceParameters() throws Exception {
    ObjectNode model =
        modelBody(
            Configs.ModelConfig.builder()
                .id("qwen3-max")
                .temperature(0.7)
                .maxTokens(1024)
                .enableThinking(true)
                .thinkingBudget(2048)
                .build());
    assertEquals("qwen3-max", model.get("id").asText());
    assertEquals(0.7, model.get("temperature").asDouble(), 1e-9);
    assertEquals(1024, model.get("max_tokens").asInt());
    assertTrue(model.get("enable_thinking").asBoolean());
    assertEquals(2048, model.get("thinking_budget").asInt());
    // Field order follows the API reference; unset parameters are omitted, not sent as null.
    assertEquals(
        "{\"id\":\"qwen3-max\",\"temperature\":0.7,\"max_tokens\":1024,"
            + "\"enable_thinking\":true,\"thinking_budget\":2048}",
        AgentStudioJson.mapper().writeValueAsString(model));
  }

  @Test
  void testAgentCreateModelShorthandOmitsParameters() {
    ObjectNode model =
        (ObjectNode)
            AgentCreateParam.builder()
                .name("a")
                .model("qwen-max")
                .build()
                .getHttpBodyNode()
                .get("model");
    assertEquals("qwen-max", model.get("id").asText());
    assertFalse(model.has("temperature"));
    assertFalse(model.has("max_tokens"));
    assertFalse(model.has("enable_thinking"));
    assertFalse(model.has("thinking_budget"));
  }

  @Test
  void testAgentCreateModelKeepsFalsyParameters() {
    ObjectNode model =
        modelBody(
            Configs.ModelConfig.builder()
                .id("qwen3-max")
                .temperature(0.0)
                .enableThinking(false)
                .build());
    assertEquals(0.0, model.get("temperature").asDouble(), 1e-9);
    assertFalse(model.get("enable_thinking").asBoolean());
  }

  @Test
  void testAgentModelConfigRoundTripsAndCarriesSiblings() throws Exception {
    // The public API returns the id plus the four parameters; name is console-only.
    Agent agent =
        AgentStudioJson.mapper()
            .readValue(
                "{\"id\":\"agent_1\",\"model\":{\"id\":\"qwen3-max\","
                    + "\"temperature\":0.3,\"max_tokens\":2048,\"enable_thinking\":true,"
                    + "\"thinking_budget\":1024}}",
                Agent.class);
    Configs.ModelConfig read = agent.getModel();
    assertEquals("qwen3-max", read.getId());
    assertNull(read.getName());
    assertEquals(0.3, read.getTemperature(), 1e-9);
    assertEquals(Integer.valueOf(2048), read.getMaxTokens());
    assertTrue(read.getEnableThinking());
    assertEquals(Integer.valueOf(1024), read.getThinkingBudget());

    Configs.ModelConfig tuned = read.toBuilder().temperature(0.9).build();
    assertEquals("qwen3-max", tuned.getId());
    assertEquals(Integer.valueOf(1024), tuned.getThinkingBudget());
    assertEquals(0.9, tuned.getTemperature(), 1e-9);
  }

  @Test
  void testAgentParamGetModelReturnsTheId() {
    assertEquals(
        "qwen-max", AgentCreateParam.builder().name("a").model("qwen-max").build().getModel());
    assertEquals(
        "qwen-max",
        AgentUpdateParam.builder()
            .version(1)
            .model(Configs.ModelConfig.of("qwen-max"))
            .build()
            .getModel());
    assertNull(AgentUpdateParam.builder().version(1).build().getModel());
  }

  @Test
  void testAgentParamEqualsAndHashCodeCoverTheWholeModelConfig() {
    AgentUpdateParam temperature =
        AgentUpdateParam.builder()
            .version(1)
            .model(Configs.ModelConfig.builder().id("qwen-max").temperature(0.7).build())
            .build();
    AgentUpdateParam same =
        AgentUpdateParam.builder()
            .version(1)
            .model(Configs.ModelConfig.builder().id("qwen-max").temperature(0.7).build())
            .build();
    AgentUpdateParam other =
        AgentUpdateParam.builder()
            .version(1)
            .model(Configs.ModelConfig.builder().id("qwen-max").temperature(0.1).build())
            .build();
    assertEquals(temperature, same);
    assertEquals(temperature.hashCode(), same.hashCode());
    assertNotEquals(temperature, other);
    assertTrue(temperature.toString().contains("temperature=0.7"), temperature.toString());
    assertFalse(other.toString().contains("temperature=0.7"), other.toString());
  }

  // ======================== Agent update body ========================

  @Test
  void testAgentUpdateModelOverwritesAndOmits() {
    ObjectNode withModel =
        AgentUpdateParam.builder()
            .version(4)
            .model(Configs.ModelConfig.builder().id("qwen-plus").temperature(0.2).build())
            .build()
            .getHttpBodyNode();
    assertEquals(0.2, withModel.get("model").get("temperature").asDouble(), 1e-9);
    // Only what the object holds is sent; the server replaces the whole config with it.
    assertFalse(withModel.get("model").has("max_tokens"));
    assertFalse(
        AgentUpdateParam.builder()
            .version(4)
            .name("renamed")
            .build()
            .getHttpBodyNode()
            .has("model"));
  }

  @Test
  void testAgentUpdateHttpBody() {
    ObjectNode body =
        AgentUpdateParam.builder()
            .version(3)
            .model("qwen-turbo")
            .systemPrompt("new prompt")
            .build()
            .getHttpBodyNode();
    assertEquals(3, body.get("version").asInt());
    assertEquals("qwen-turbo", body.get("model").get("id").asText());
    assertEquals("new prompt", body.get("system").asText());
  }

  @Test
  void testAgentModelStringNullStaysUnset() {
    // null keeps the "don't touch the model" meaning instead of an empty config object.
    AgentUpdateParam update = AgentUpdateParam.builder().version(1).model((String) null).build();
    assertFalse(update.getHttpBodyNode().has("model"));
    assertNull(update.getModel());
    assertThrows(
        NullPointerException.class,
        () -> AgentCreateParam.builder().name("a").model((String) null).build());
  }

  @Test
  void testAgentParamSetModelAcceptsIdAndConfig() {
    AgentUpdateParam update = AgentUpdateParam.builder().version(1).build();
    update.setModel("qwen-max");
    assertEquals("qwen-max", update.getModel());
    assertFalse(update.getHttpBodyNode().get("model").has("temperature"));
    update.setModelConfig(Configs.ModelConfig.builder().id("qwen3-max").temperature(0.7).build());
    assertEquals("qwen3-max", update.getModel());
    assertEquals("qwen3-max", update.getModelConfig().getId());
    assertEquals(0.7, update.getHttpBodyNode().get("model").get("temperature").asDouble(), 1e-9);
    update.setModel(null);
    assertFalse(update.getHttpBodyNode().has("model"));

    AgentCreateParam create = AgentCreateParam.builder().name("a").model("qwen-max").build();
    create.setModelConfig(Configs.ModelConfig.of("qwen3-max"));
    assertEquals("qwen3-max", create.getModel());
    assertThrows(NullPointerException.class, () -> create.setModel(null));
    assertThrows(NullPointerException.class, () -> create.setModelConfig(null));
  }

  @Test
  void testPermissionPolicySerializedInToolConfig() {
    Configs.ToolConfig.DefaultConfig dc = new Configs.ToolConfig.DefaultConfig();
    dc.setEnabled(false);
    Configs.PermissionPolicy pp = new Configs.PermissionPolicy();
    pp.setType("always_ask");
    dc.setPermissionPolicy(pp);

    Configs.ToolConfig tool = new Configs.ToolConfig();
    tool.setType("builtin_toolkit");
    tool.setDefaultConfig(dc);

    ObjectNode body =
        AgentCreateParam.builder()
            .name("test")
            .model("qwen-max")
            .tools(Arrays.asList(tool))
            .build()
            .getHttpBodyNode();

    ObjectNode dcJson = (ObjectNode) body.get("tools").get(0).get("default_config");
    assertTrue(dcJson.has("permission_policy"));
    assertEquals("always_ask", dcJson.get("permission_policy").get("type").asText());
  }

  @Test
  void testToolConfigParamsSerialized() {
    Configs.ToolConfig.PerToolConfig perTool = new Configs.ToolConfig.PerToolConfig();
    perTool.setName("search_knowledgebases");
    perTool.setEnabled(true);
    Map<String, Object> params = new HashMap<>();
    params.put("knowledge_application_id", "aid_demo");
    perTool.setParams(params);

    Configs.ToolConfig tool = new Configs.ToolConfig();
    tool.setType("builtin_toolkit");
    tool.setConfigs(Arrays.asList(perTool));

    ObjectNode body =
        AgentCreateParam.builder()
            .name("rag")
            .model("qwen-max")
            .tools(Arrays.asList(tool))
            .build()
            .getHttpBodyNode();
    ObjectNode perToolJson = (ObjectNode) body.get("tools").get(0).get("configs").get(0);
    assertEquals("aid_demo", perToolJson.get("params").get("knowledge_application_id").asText());

    // Read back: Agent.tools keeps params, so read-modify-write resubmits them.
    Configs.ToolConfig parsed =
        AgentStudioJson.mapper().convertValue(body.get("tools").get(0), Configs.ToolConfig.class);
    assertEquals(
        "aid_demo", parsed.getConfigs().get(0).getParams().get("knowledge_application_id"));
  }

  // ======================== Metadata empty-map semantics ========================

  @Test
  void testAgentCreateEmptyMetadataIsOmitted() {
    // Agent metadata is optional payload: an empty map means "nothing to say" -> not emitted.
    ObjectNode body =
        AgentCreateParam.builder()
            .name("a")
            .model("qwen-max")
            .metadata(Collections.emptyMap())
            .build()
            .getHttpBodyNode();
    assertFalse(body.has("metadata"));
    assertFalse(
        AgentUpdateParam.builder()
            .version(1)
            .metadata(Collections.emptyMap())
            .build()
            .getHttpBodyNode()
            .has("metadata"));
  }

  @Test
  void testSessionUpdateEmptyCollectionsClearExplicitly() {
    // Session updates treat [] / {} as an explicit "clear" (must reach the body, not be dropped).
    ObjectNode body =
        SessionUpdateParam.builder()
            .title("更新后")
            .vaultIds(Collections.emptyList())
            .environmentVariables(new HashMap<String, String>())
            .mcpConfigs(Collections.emptyList())
            .build()
            .getHttpBodyNode();
    assertTrue(body.has("vault_ids"));
    assertTrue(body.get("vault_ids").isArray());
    assertEquals(0, body.get("vault_ids").size());
    assertTrue(body.has("environment_variables"));
    assertTrue(body.get("environment_variables").isObject());
    assertEquals(0, body.get("environment_variables").size());
    assertTrue(body.has("mcp_configs"));
    assertEquals(0, body.get("mcp_configs").size());
  }

  @Test
  void testSessionCreateEmptyCollectionsAreOmitted() {
    // Session creates only send non-empty optional collections.
    ObjectNode body =
        SessionCreateParam.builder()
            .agent(SessionAgent.ofString("agent_xyz"))
            .vaultIds(Collections.emptyList())
            .environmentVariables(Collections.emptyMap())
            .mcpConfigs(Collections.emptyList())
            .metadata(Collections.emptyMap())
            .build()
            .getHttpBodyNode();
    assertFalse(body.has("vault_ids"));
    assertFalse(body.has("environment_variables"));
    assertFalse(body.has("mcp_configs"));
    assertFalse(body.has("metadata"));
    assertFalse(body.has("resources"));
  }

  @Test
  void testSessionCreateAgentOverrideBody() {
    // agent accepts an override object (type=agent_with_overrides) in addition to the Agent ID
    // string; null sub-fields revoke the override and must survive as JSON null.
    Map<String, Object> agent = new HashMap<>();
    agent.put("type", "agent_with_overrides");
    agent.put("id", "agent_xxx");
    agent.put("version", 3);
    agent.put("system", "你是此 Session 专用的助手。");
    agent.put("tools", null);
    agent.put("skills", Collections.emptyList());

    ObjectNode body =
        SessionCreateParam.builder()
            .agent(SessionAgent.ofOverride(agent))
            .environmentVariables(Collections.singletonMap("LANG", "zh_CN.UTF-8"))
            .build()
            .getHttpBodyNode();
    assertTrue(body.has("agent"));
    ObjectNode agentNode = (ObjectNode) body.get("agent");
    assertEquals("agent_with_overrides", agentNode.get("type").asText());
    assertEquals("agent_xxx", agentNode.get("id").asText());
    assertEquals(3, agentNode.get("version").asInt());
    assertEquals("你是此 Session 专用的助手。", agentNode.get("system").asText());
    assertTrue(agentNode.get("tools").isNull(), "null sub-field must be preserved as JSON null");
    assertTrue(agentNode.get("skills").isArray());
    assertEquals(0, agentNode.get("skills").size());
    assertEquals("zh_CN.UTF-8", body.get("environment_variables").get("LANG").asText());
  }

  @Test
  void testSessionUpdateAgentPatchBody() {
    // Agent patch sub-fields — null revokes the override (preserved as JSON null), "" / []
    // override to empty, an omitted sub-field stays absent.
    Map<String, Object> agentPatch = new HashMap<>();
    agentPatch.put("system", "");
    agentPatch.put("tools", null);
    agentPatch.put("skills", Collections.emptyList());

    ObjectNode body =
        SessionUpdateParam.builder()
            .title("更新后")
            .agent(SessionAgent.ofOverride(agentPatch))
            .build()
            .getHttpBodyNode();
    ObjectNode agent = (ObjectNode) body.get("agent");
    assertTrue(agent.has("tools"));
    assertTrue(agent.get("tools").isNull());
    assertEquals("", agent.get("system").asText());
    assertTrue(agent.get("skills").isArray());
    assertEquals(0, agent.get("skills").size());
    assertFalse(agent.has("mcp_servers"));
  }

  // ======================== Query-string builders ========================

  @Test
  void testAgentListWithIncludeArchived() {
    String qs = AgentListParam.builder().limit(10).includeArchived(true).build().toQueryString();
    assertTrue(qs.contains("limit=10"));
    assertTrue(qs.contains("include_archived=true"));
  }

  @Test
  void testVaultListWithIncludeArchived() {
    String qs = VaultListParam.builder().includeArchived(true).limit(10).build().toQueryString();
    assertTrue(qs.contains("include_archived=true"));
    assertTrue(qs.contains("limit=10"));
  }

  @Test
  void testSessionListParamQueryString() {
    String qs =
        SessionListParam.builder()
            .limit(5)
            .page("cursor_abc")
            .agentId("agent_1")
            .statuses(Arrays.asList("idle", "running"))
            .createdAtGt("2025-01-01")
            .build()
            .toQueryString();
    assertTrue(qs.contains("limit=5"));
    assertTrue(qs.contains("page=cursor_abc"));
    assertTrue(qs.contains("agent_id=agent_1"));
    assertTrue(qs.contains("statuses[]=idle"));
    assertTrue(qs.contains("created_at[gt]=2025-01-01"));
  }

  @Test
  void testSessionListParamEmptyQuery() {
    assertEquals("", SessionListParam.builder().build().toQueryString());
  }

  @Test
  void testUrlEncodingInQueryParams() {
    String qs =
        SessionListParam.builder().page("cursor with spaces&special=chars").build().toQueryString();
    assertTrue(qs.contains("page=cursor+with+spaces%26special%3Dchars"));
  }
}
