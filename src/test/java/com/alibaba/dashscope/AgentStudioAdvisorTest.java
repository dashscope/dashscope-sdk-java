// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioConstants;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.Configs;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Unit tests for Multi-Agent Advisor config, session capabilities, and event routing metadata. */
class AgentStudioAdvisorTest {

  @Test
  void testAdvisorConstantsAndFactory() {
    assertEquals("enabled", AgentStudioConstants.AdvisorType.ENABLED);
    assertEquals("bailian.advisor", AgentStudioConstants.ADVISOR_AGENT_NAME);

    Configs.AdvisorConfig cfg = Configs.AdvisorConfig.enabled("qwen3.8-max");
    assertEquals("enabled", cfg.getType());
    assertEquals("qwen3.8-max", cfg.getModel());
  }

  @Test
  void testAgentCreateAdvisorSerialization() {
    Configs.MultiAgentConfig ma = new Configs.MultiAgentConfig();
    ma.setType("coordinator");
    ma.setAgents(Collections.emptyList());
    ma.setAdvisor(Configs.AdvisorConfig.enabled("qwen3.8-max"));

    AgentCreateParam param =
        AgentCreateParam.builder()
            .name("coding-executor")
            .model("qwen3.8-plus")
            .multiagent(ma)
            .build();
    param.validate();
    assertFalse(param.shouldSerializeExplicitNulls());

    ObjectNode body = param.getHttpBodyNode();
    ObjectNode multiagent = (ObjectNode) body.get("multiagent");
    assertEquals("coordinator", multiagent.get("type").asText());
    assertEquals(0, multiagent.get("agents").size());
    assertFalse(multiagent.has("clearAdvisor"));
    ObjectNode advisor = (ObjectNode) multiagent.get("advisor");
    assertEquals("enabled", advisor.get("type").asText());
    assertEquals("qwen3.8-max", advisor.get("model").asText());
  }

  @Test
  void testAgentUpdateAdvisorThreeStateSemantics() {
    // 1. Omitted advisor -> advisor key absent, preserves server config
    Configs.MultiAgentConfig preserveMa = new Configs.MultiAgentConfig();
    preserveMa.setType("coordinator");
    preserveMa.setAgents(Collections.emptyList());
    AgentUpdateParam preserveParam =
        AgentUpdateParam.builder()
            .version(1)
            .name("coding-executor")
            .multiagent(preserveMa)
            .build();
    preserveParam.validate();
    assertFalse(preserveParam.shouldSerializeExplicitNulls());
    ObjectNode preserveBody = (ObjectNode) preserveParam.getHttpBodyNode().get("multiagent");
    assertFalse(preserveBody.has("advisor"));
    assertFalse(preserveBody.has("clearAdvisor"));

    // 2. Explicit clear -> advisor: null emitted and shouldSerializeExplicitNulls() == true
    Configs.MultiAgentConfig clearMa = new Configs.MultiAgentConfig();
    clearMa.setType("coordinator");
    clearMa.setAgents(Collections.emptyList());
    clearMa.setClearAdvisor(true);
    AgentUpdateParam clearParam =
        AgentUpdateParam.builder().version(2).name("coding-executor").multiagent(clearMa).build();
    clearParam.validate();
    assertTrue(clearParam.shouldSerializeExplicitNulls());
    ObjectNode clearBody = (ObjectNode) clearParam.getHttpBodyNode().get("multiagent");
    assertTrue(clearBody.has("advisor"));
    assertTrue(clearBody.get("advisor").isNull());
    assertFalse(clearBody.has("clearAdvisor"));

    // 3. Setting both advisor and clearAdvisor -> rejected
    Configs.MultiAgentConfig conflictMa = new Configs.MultiAgentConfig();
    conflictMa.setType("coordinator");
    conflictMa.setAdvisor(Configs.AdvisorConfig.enabled("qwen3.8-max"));
    conflictMa.setClearAdvisor(true);
    AgentUpdateParam conflictParam =
        AgentUpdateParam.builder()
            .version(2)
            .name("coding-executor")
            .multiagent(conflictMa)
            .build();
    assertThrows(IllegalArgumentException.class, conflictParam::validate);
    assertThrows(IllegalArgumentException.class, conflictParam::getHttpBody);
  }

  @Test
  void testAgentAndSessionAdvisorDeserialization() throws Exception {
    String agentJson =
        "{"
            + "\"id\":\"agent_1\","
            + "\"type\":\"agent\","
            + "\"version\":1,"
            + "\"name\":\"coding-executor\","
            + "\"multiagent\":{"
            + "\"type\":\"coordinator\","
            + "\"agents\":[],"
            + "\"advisor\":{\"type\":\"enabled\",\"model\":\"qwen3.8-max\"}"
            + "}"
            + "}";
    Agent agent = AgentStudioJson.mapper().readValue(agentJson, Agent.class);
    assertNotNull(agent.getMultiagent());
    assertNotNull(agent.getMultiagent().getAdvisor());
    assertEquals("enabled", agent.getMultiagent().getAdvisor().getType());
    assertEquals("qwen3.8-max", agent.getMultiagent().getAdvisor().getModel());

    // Enabled Session
    String sessionJson =
        "{"
            + "\"id\":\"sess_1\","
            + "\"type\":\"session\","
            + "\"status\":\"idle\","
            + "\"agent\":{"
            + "\"id\":\"agent_1\","
            + "\"version\":1,"
            + "\"multiagent\":{"
            + "\"type\":\"coordinator\","
            + "\"agents\":[],"
            + "\"advisor\":{\"type\":\"enabled\",\"model\":\"qwen3.8-max\"}"
            + "}"
            + "},"
            + "\"capabilities\":{"
            + "\"advisor\":{\"configured\":true,\"enabled\":true,\"reason\":null}"
            + "}"
            + "}";
    Session session = AgentStudioJson.mapper().readValue(sessionJson, Session.class);
    assertNotNull(session.getAgent().getMultiagent());
    assertEquals("qwen3.8-max", session.getAgent().getMultiagent().getAdvisor().getModel());
    assertNotNull(session.getCapabilities());
    assertEquals(Boolean.TRUE, session.getCapabilities().getAdvisor().getConfigured());
    assertEquals(Boolean.TRUE, session.getCapabilities().getAdvisor().getEnabled());
    assertNull(session.getCapabilities().getAdvisor().getReason());

    // Degraded Session with unknown future capability field
    String degradedJson =
        "{"
            + "\"id\":\"sess_2\","
            + "\"type\":\"session\","
            + "\"status\":\"idle\","
            + "\"capabilities\":{"
            + "\"advisor\":{\"configured\":true,\"enabled\":false,\"reason\":\"invalid_declared\"},"
            + "\"future_cap\":{\"enabled\":true}"
            + "}"
            + "}";
    Session degraded = AgentStudioJson.mapper().readValue(degradedJson, Session.class);
    assertEquals(Boolean.TRUE, degraded.getCapabilities().getAdvisor().getConfigured());
    assertEquals(Boolean.FALSE, degraded.getCapabilities().getAdvisor().getEnabled());
    assertEquals("invalid_declared", degraded.getCapabilities().getAdvisor().getReason());

    // Legacy Session without capabilities
    String legacyJson = "{\"id\":\"sess_3\",\"type\":\"session\",\"status\":\"idle\"}";
    Session legacy = AgentStudioJson.mapper().readValue(legacyJson, Session.class);
    assertNull(legacy.getCapabilities());
  }

  @Test
  void testThreadMessageRoutingIncludesAdvisorMetadata() throws Exception {
    String sentJson =
        "{"
            + "\"id\":\"evt_1\","
            + "\"type\":\"thread_message_sent\","
            + "\"role\":\"assistant\","
            + "\"metadata\":{"
            + "\"advisor_call_id\":\"advcall_123\","
            + "\"to_session_thread_id\":\"th_main\","
            + "\"to_agent_name\":\"Coordinator\""
            + "}"
            + "}";
    Message sent = AgentStudioJson.mapper().readValue(sentJson, Message.class);
    Map<String, Object> sentRouting = sent.getThreadMessageRouting();
    assertEquals("th_main", sentRouting.get("to_session_thread_id"));
    assertEquals("Coordinator", sentRouting.get("to_agent_name"));
    assertEquals("advcall_123", sentRouting.get("advisor_call_id"));

    String receivedJson =
        "{"
            + "\"id\":\"evt_2\","
            + "\"type\":\"thread_message_received\","
            + "\"role\":\"assistant\","
            + "\"metadata\":{"
            + "\"advisor_call_id\":\"advcall_123\","
            + "\"from_session_thread_id\":\"th_advisor\","
            + "\"from_agent_name\":\"bailian.advisor\","
            + "\"result_event_id\":\"evt_1\""
            + "}"
            + "}";
    Message received = AgentStudioJson.mapper().readValue(receivedJson, Message.class);
    Map<String, Object> receivedRouting = received.getThreadMessageRouting();
    assertEquals("th_advisor", receivedRouting.get("from_session_thread_id"));
    assertEquals("bailian.advisor", receivedRouting.get("from_agent_name"));
    assertEquals("advcall_123", receivedRouting.get("advisor_call_id"));
    assertEquals("evt_1", receivedRouting.get("result_event_id"));
  }
}
