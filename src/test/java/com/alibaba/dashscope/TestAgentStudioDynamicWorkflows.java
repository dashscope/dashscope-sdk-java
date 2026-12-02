// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.TestUtils;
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
import com.alibaba.dashscope.applications.agentstudio.utils.JsonUtils;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Wire-contract tests through the shared AgentStudio HTTP transport. */
public class TestAgentStudioDynamicWorkflows {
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
    DynamicWorkflow created =
        client
            .dynamicWorkflows()
            .create(
                DynamicWorkflowCreateParam.builder()
                    .name("echo")
                    .description("Echo a value")
                    .script("return {value:args.value};")
                    .inputSchema(
                        JsonUtils.parse(
                            "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}"))
                    .build());
    RecordedRequest request = takeRequest();
    assertEquals("POST", request.getMethod());
    assertEquals("/api/v1/agentstudio/dynamic_workflows", request.getPath());
    assertEquals(
        JsonUtils.parse(
            "{\"name\":\"echo\",\"description\":\"Echo a value\",\"script\":\"return"
                + " {value:args.value};\",\"input_schema\":{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}}"),
        JsonUtils.parse(request.getBody().readUtf8()));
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
        JsonUtils.parse("{\"name\":\"echo\",\"script\":\"return {};\"}"),
        JsonUtils.parse(takeRequest().getBody().readUtf8()));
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
        JsonUtils.parse("{\"description\":\"updated\"}"),
        JsonUtils.parse(partial.getBody().readUtf8()));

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
    JsonObject cleared = JsonUtils.parse(takeRequest().getBody().readUtf8());
    assertEquals(2, cleared.size());
    assertTrue(cleared.get("description").isJsonNull());
    assertTrue(cleared.get("input_schema").isJsonNull());

    enqueue(workflow(4, false));
    client
        .dynamicWorkflows()
        .update("wf_test", DynamicWorkflowUpdateParam.builder().clearDescription(true).build());
    assertEquals(
        JsonUtils.parse("{\"description\":null}"),
        JsonUtils.parse(takeRequest().getBody().readUtf8()));

    enqueue(workflow(5, false));
    client
        .dynamicWorkflows()
        .update("wf_test", DynamicWorkflowUpdateParam.builder().clearInputSchema(true).build());
    assertEquals(
        JsonUtils.parse("{\"input_schema\":null}"),
        JsonUtils.parse(takeRequest().getBody().readUtf8()));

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
        JsonUtils.parse("{\"description\":\"\",\"input_schema\":{}}"),
        JsonUtils.parse(takeRequest().getBody().readUtf8()));

    enqueue(workflow(4, false));
    client.dynamicWorkflows().update("wf_test", DynamicWorkflowUpdateParam.builder().build());
    assertEquals(new JsonObject(), JsonUtils.parse(takeRequest().getBody().readUtf8()));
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
    assertEquals(new JsonObject(), JsonUtils.parse(request.getBody().readUtf8()));
    assertTrue(archived.getArchived());
    assertEquals(DynamicWorkflow.Status.PUBLISHED, archived.getStatus());
    assertEquals(Integer.valueOf(2), archived.getVersion());
  }

  @Test
  public void agentWorkflowConfigurationUsesSnakeCaseAndHydratesTypedBindings() throws Exception {
    JsonObject expected =
        JsonUtils.parse(
            "{\"type\":\"coordinator\",\"agents\":[],\"workflows\":{\"type\":\"enabled\",\"inline_agents\":{\"type\":\"disabled\"}},\"reuse_workflows\":{\"type\":\"enabled\",\"workflows\":[{\"id\":\"wf_test\",\"version\":1}]}}");
    JsonObject response =
        JsonUtils.parse("{\"id\":\"agent_test\",\"version\":1,\"model\":{\"id\":\"qwen-plus\"}}");
    response.add("multiagent", expected);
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
        JsonUtils.parse(takeRequest().getBody().readUtf8()).getAsJsonObject("multiagent"));
    assertEquals(
        WorkflowPermissionType.DISABLED,
        agent.getMultiagent().getWorkflows().getInlineAgents().getType());
    assertEquals(
        "wf_test", agent.getMultiagent().getReuseWorkflows().getWorkflows().get(0).getId());
    assertEquals(
        Integer.valueOf(1),
        agent.getMultiagent().getReuseWorkflows().getWorkflows().get(0).getVersion());
  }

  private void enqueue(JsonObject body) {
    server.enqueue(TestUtils.createMockResponse(JsonUtils.toJson(body), 200));
  }

  private void enqueuePage(int version, String nextPage) {
    JsonObject page = new JsonObject();
    JsonArray data = new JsonArray();
    data.add(workflow(version, false));
    page.add("data", data);
    page.add(
        "next_page",
        nextPage == null ? JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(nextPage));
    page.addProperty("request_id", "req-page");
    enqueue(page);
  }

  private RecordedRequest takeRequest() throws Exception {
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(request);
    return request;
  }

  private JsonObject workflow(int version, boolean archived) {
    JsonObject response =
        JsonUtils.parse(
            "{\"id\":\"wf_test\",\"type\":\"dynamic_workflow\",\"name\":\"echo\",\"description\":\"Echo"
                + " a value\",\"status\":\"published\",\"script\":\"return"
                + " {value:args.value};\",\"input_schema\":{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}},\"request_id\":\"req-workflow\"}");
    response.addProperty("version", version);
    response.addProperty("archived", archived);
    return response;
  }

  private MockWebServer server;
  private AgentStudioClient client;
}
