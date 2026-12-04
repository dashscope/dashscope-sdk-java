// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.MultiAgentConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.ReuseWorkflowsConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowInlineAgentsConfig;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowPermissionType;
import com.alibaba.dashscope.applications.agentstudio.model.Configs.WorkflowResourceReference;
import com.alibaba.dashscope.applications.agentstudio.model.DynamicWorkflow;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DynamicWorkflowVersionListParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Wire-contract tests for the dynamic workflow resource through the shared HTTP transport. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioDynamicWorkflowsMockTest {
  private MockWebServer server;
  private AgentStudioClient client;

  @BeforeEach
  public void before() throws Exception {
    server = new MockWebServer();
    server.start();
    client =
        new AgentStudioClient(
            "test-key", server.url("/api/v1/agentstudio/").toString(), "ws_test", null, null);
  }

  @AfterEach
  public void after() throws Exception {
    client.close();
    server.close();
  }

  @Test
  public void createSerializesSchemaAndParsesPublishedResponse() throws Exception {
    enqueue(workflow(1, false));
    String schemaJson = "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}";
    DynamicWorkflow created =
        client
            .dynamicWorkflows()
            .create(
                DynamicWorkflowCreateParam.builder()
                    .name("echo")
                    .description("Echo a value")
                    .script("return {value:args.value};")
                    .inputSchema(JsonParser.parseString(schemaJson).getAsJsonObject())
                    .build());
    RecordedRequest request = takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows", request.getPath());
    assertEquals(
        AgentStudioJson.mapper()
            .readTree(
                "{\"name\":\"echo\",\"description\":\"Echo a value\",\"script\":\"return"
                    + " {value:args.value};\",\"input_schema\":"
                    + schemaJson
                    + "}"),
        AgentStudioJson.mapper().readTree(request.getBody().readUtf8()));
    assertEquals("wf_test", created.getId());
    assertEquals(DynamicWorkflow.Type.DYNAMIC_WORKFLOW, created.getType());
    assertEquals(DynamicWorkflow.Status.PUBLISHED, created.getStatus());
    assertEquals(Integer.valueOf(1), created.getVersion());
    assertFalse(created.getArchived());
    assertEquals("object", created.getInputSchema().get("type"));
    assertEquals("return {value:args.value};", created.getScript());
    assertEquals("req-workflow", created.getRequestId());
  }

  @Test
  public void asyncCreateOmitsUnspecifiedOptionalFields() throws Exception {
    enqueue(workflow(1, false));
    DynamicWorkflow created =
        client
            .dynamicWorkflows()
            .createAsync(
                DynamicWorkflowCreateParam.builder().name("echo").script("return {};").build())
            .get(5, TimeUnit.SECONDS);
    assertEquals("wf_test", created.getId());
    assertEquals(
        AgentStudioJson.mapper().readTree("{\"name\":\"echo\",\"script\":\"return {};\"}"),
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()));
  }

  @Test
  public void updatesDistinguishOmittedNullAndEmptyFieldsOnTheWire() throws Exception {
    enqueue(workflow(2, false));
    client
        .dynamicWorkflows()
        .update("wf_test", DynamicWorkflowUpdateParam.builder().description("updated").build());
    RecordedRequest partial = takeRequest();
    assertEquals("POST", partial.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows/wf_test", partial.getPath());
    assertEquals(
        AgentStudioJson.mapper().readTree("{\"description\":\"updated\"}"),
        AgentStudioJson.mapper().readTree(partial.getBody().readUtf8()));

    enqueue(workflow(3, false));
    client
        .dynamicWorkflows()
        .updateAsync(
            "wf_test",
            DynamicWorkflowUpdateParam.builder()
                .clearDescription(true)
                .clearInputSchema(true)
                .build())
        .get(5, TimeUnit.SECONDS);
    ObjectNode cleared =
        (ObjectNode) AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8());
    assertEquals(2, cleared.size());
    assertTrue(cleared.get("description").isNull());
    assertTrue(cleared.get("input_schema").isNull());

    enqueue(workflow(5, false));
    client
        .dynamicWorkflows()
        .update("wf_test", DynamicWorkflowUpdateParam.builder().clearDescription(true).build());
    assertEquals(
        AgentStudioJson.mapper().readTree("{\"description\":null}"),
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()));

    enqueue(workflow(5, false));
    client
        .dynamicWorkflows()
        .update("wf_test", DynamicWorkflowUpdateParam.builder().clearInputSchema(true).build());
    assertEquals(
        AgentStudioJson.mapper().readTree("{\"input_schema\":null}"),
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()));

    enqueue(workflow(4, false));
    client
        .dynamicWorkflows()
        .update(
            "wf_test",
            DynamicWorkflowUpdateParam.builder()
                .description("")
                .inputSchema(new JsonObject())
                .build());
    assertEquals(
        AgentStudioJson.mapper().readTree("{\"description\":\"\",\"input_schema\":{}}"),
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()));

    enqueue(workflow(4, false));
    client.dynamicWorkflows().update("wf_test", DynamicWorkflowUpdateParam.builder().build());
    assertEquals(
        AgentStudioJson.mapper().createObjectNode(),
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()));
  }

  @Test
  public void definitionPaginationPreservesFiltersAndEncodesOpaqueCursors() throws Exception {
    enqueuePage(2, "next+/= cursor");
    enqueuePage(1, null);
    CursorPage<DynamicWorkflow> page =
        client
            .dynamicWorkflows()
            .listAsync(
                DynamicWorkflowListParam.builder()
                    .limit(1)
                    .page("first+/= cursor")
                    .includeArchived(true)
                    .build())
            .get(5, TimeUnit.SECONDS);
    RecordedRequest first = takeRequest();
    assertEquals("GET", first.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows", first.getRequestUrl().encodedPath());
    assertEquals("first+/= cursor", first.getRequestUrl().queryParameter("page"));
    assertEquals("1", first.getRequestUrl().queryParameter("limit"));
    assertEquals("true", first.getRequestUrl().queryParameter("include_archived"));
    assertEquals("req-page", page.getRequestId());
    assertEquals("return {value:args.value};", page.getData().get(0).getScript());
    assertEquals("object", page.getData().get(0).getInputSchema().get("type"));
    assertTrue(page.hasNext());
    CursorPage<DynamicWorkflow> next = page.getNext().get(5, TimeUnit.SECONDS);
    RecordedRequest second = takeRequest();
    assertEquals("next+/= cursor", second.getRequestUrl().queryParameter("page"));
    assertEquals("1", second.getRequestUrl().queryParameter("limit"));
    assertEquals("true", second.getRequestUrl().queryParameter("include_archived"));
    assertFalse(next.hasNext());
    assertNull(next.getNext().get(5, TimeUnit.SECONDS));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  public void versionPaginationUsesVersionPathAndRetainsLimit() throws Exception {
    enqueuePage(2, "version+/= cursor");
    enqueuePage(1, null);
    List<Integer> versions = new ArrayList<>();
    for (DynamicWorkflow item :
        client
            .dynamicWorkflows()
            .listVersions("wf_test", DynamicWorkflowVersionListParam.builder().limit(1).build())) {
      versions.add(item.getVersion());
    }
    assertEquals(Arrays.asList(2, 1), versions);
    RecordedRequest first = takeRequest();
    assertEquals(
        "/api/v1/agentstudio/dynamic_workflows/wf_test/versions",
        first.getRequestUrl().encodedPath());
    assertEquals("1", first.getRequestUrl().queryParameter("limit"));
    assertNull(first.getRequestUrl().queryParameter("page"));
    RecordedRequest second = takeRequest();
    assertEquals("version+/= cursor", second.getRequestUrl().queryParameter("page"));
    assertEquals("1", second.getRequestUrl().queryParameter("limit"));
    assertNull(second.getRequestUrl().queryParameter("include_archived"));
  }

  @Test
  public void defaultListOmitsUnsetQueryParameters() throws Exception {
    enqueuePage(1, null);
    client.dynamicWorkflows().list(DynamicWorkflowListParam.builder().build());
    assertEquals("/api/v1/agentstudio/dynamic_workflows", takeRequest().getPath());
  }

  @Test
  public void asyncRetrievalUsesDefinitionAndFixedVersionPaths() throws Exception {
    enqueue(workflow(2, false));
    enqueue(workflow(1, false));
    DynamicWorkflow latest =
        client.dynamicWorkflows().retrieveAsync("wf_test").get(5, TimeUnit.SECONDS);
    DynamicWorkflow fixed =
        client.dynamicWorkflows().retrieveVersionAsync("wf_test", 1).get(5, TimeUnit.SECONDS);
    RecordedRequest latestRequest = takeRequest();
    assertEquals("GET", latestRequest.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows/wf_test", latestRequest.getPath());
    assertEquals(
        "/api/v1/agentstudio/dynamic_workflows/wf_test/versions/1", takeRequest().getPath());
    assertEquals(Integer.valueOf(2), latest.getVersion());
    assertEquals(Integer.valueOf(1), fixed.getVersion());
  }

  @Test
  public void archivePostsToArchivePathAndParsesIndependentArchivedFlag() throws Exception {
    enqueue(workflow(2, true));
    DynamicWorkflow archived = client.dynamicWorkflows().archive("wf_test");
    RecordedRequest request = takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows/wf_test/archive", request.getPath());
    assertEquals(
        AgentStudioJson.mapper().createObjectNode(),
        AgentStudioJson.mapper().readTree(request.getBody().readUtf8()));
    assertTrue(archived.getArchived());
    assertEquals(DynamicWorkflow.Status.PUBLISHED, archived.getStatus());
    assertEquals(Integer.valueOf(2), archived.getVersion());
  }

  @Test
  public void agentWorkflowConfigurationUsesSnakeCaseAndHydratesTypedBindings() throws Exception {
    ObjectNode expected =
        (ObjectNode)
            AgentStudioJson.mapper()
                .readTree(
                    "{\"type\":\"coordinator\",\"agents\":[],\"workflows\":{\"type\":\"enabled\","
                        + "\"inline_agents\":{\"type\":\"disabled\"}},\"reuse_workflows\":"
                        + "{\"type\":\"enabled\",\"workflows\":[{\"id\":\"wf_test\","
                        + "\"version\":1}]}}");
    ObjectNode response =
        (ObjectNode)
            AgentStudioJson.mapper()
                .readTree("{\"id\":\"agent_test\",\"version\":1,\"model\":{\"id\":\"qwen-plus\"}}");
    response.set("multiagent", expected);
    enqueue(response);
    MultiAgentConfig config = new MultiAgentConfig();
    config.setType("coordinator");
    config.setAgents(Collections.emptyList());
    WorkflowInlineAgentsConfig inline = new WorkflowInlineAgentsConfig();
    inline.setType(WorkflowPermissionType.DISABLED);
    WorkflowConfig creation = new WorkflowConfig();
    creation.setType(WorkflowPermissionType.ENABLED);
    creation.setInlineAgents(inline);
    config.setWorkflows(creation);
    WorkflowResourceReference binding = new WorkflowResourceReference();
    binding.setId("wf_test");
    binding.setVersion(1);
    ReuseWorkflowsConfig reuse = new ReuseWorkflowsConfig();
    reuse.setType(WorkflowPermissionType.ENABLED);
    reuse.setWorkflows(Collections.singletonList(binding));
    config.setReuseWorkflows(reuse);
    Agent agent =
        client
            .agents()
            .create(
                AgentCreateParam.builder()
                    .name("workflow-agent")
                    .model("qwen-plus")
                    .multiagent(config)
                    .build());
    assertEquals(
        expected,
        AgentStudioJson.mapper().readTree(takeRequest().getBody().readUtf8()).get("multiagent"));
    assertEquals(
        WorkflowPermissionType.DISABLED,
        agent.getMultiagent().getWorkflows().getInlineAgents().getType());
    assertEquals(
        "wf_test", agent.getMultiagent().getReuseWorkflows().getWorkflows().get(0).getId());
    assertEquals(
        Integer.valueOf(1),
        agent.getMultiagent().getReuseWorkflows().getWorkflows().get(0).getVersion());
  }

  private void enqueue(ObjectNode body) throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(AgentStudioJson.mapper().writeValueAsString(body)));
  }

  private void enqueuePage(int version, String nextPage) throws Exception {
    ObjectNode page = AgentStudioJson.mapper().createObjectNode();
    ArrayNode data = AgentStudioJson.mapper().createArrayNode();
    data.add(workflow(version, false));
    page.set("data", data);
    page.set("next_page", nextPage == null ? NullNode.getInstance() : TextNode.valueOf(nextPage));
    page.put("request_id", "req-page");
    enqueue(page);
  }

  private RecordedRequest takeRequest() throws Exception {
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(request);
    return request;
  }

  private ObjectNode workflow(int version, boolean archived) throws Exception {
    ObjectNode response =
        (ObjectNode)
            AgentStudioJson.mapper()
                .readTree(
                    "{\"id\":\"wf_test\",\"type\":\"dynamic_workflow\",\"name\":\"echo\","
                        + "\"description\":\"Echo a value\",\"status\":\"published\",\"script\":"
                        + "\"return {value:args.value};\",\"input_schema\":{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"type\":\"string\"}}},"
                        + "\"request_id\":\"req-workflow\"}");
    response.put("version", version);
    response.put("archived", archived);
    return response;
  }
}
