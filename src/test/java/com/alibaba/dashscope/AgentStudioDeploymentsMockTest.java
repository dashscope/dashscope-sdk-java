// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.message.ClientEvents;
import com.alibaba.dashscope.applications.agentstudio.model.Deployment;
import com.alibaba.dashscope.applications.agentstudio.model.DeploymentResource;
import com.alibaba.dashscope.applications.agentstudio.model.DeploymentRun;
import com.alibaba.dashscope.applications.agentstudio.model.DeploymentSandbox;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentAgentParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentResourceParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentRunListParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentScheduleParam;
import com.alibaba.dashscope.applications.agentstudio.param.DeploymentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.alibaba.dashscope.applications.agentstudio.resource.DeploymentRuns;
import com.alibaba.dashscope.applications.agentstudio.resource.Deployments;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Wire-contract tests for the deployments and deployment-run resources. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioDeploymentsMockTest {
  private static MockWebServer mockServer;
  private static JsonNode fixtures;
  private static String baseUrl;

  @BeforeAll
  public static void before() throws IOException {
    mockServer = new MockWebServer();
    mockServer.start();
    baseUrl = mockServer.url("/api/v1/agentstudio/").toString();
    byte[] content = Files.readAllBytes(Paths.get("./src/test/resources/agentstudio.json"));
    fixtures = AgentStudioJson.mapper().readTree(new String(content, StandardCharsets.UTF_8));
  }

  @AfterAll
  public static void after() throws IOException {
    mockServer.close();
  }

  private void enqueue(String fixtureKey) throws Exception {
    JsonNode response = fixtures.get(fixtureKey);
    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(AgentStudioJson.mapper().writeValueAsString(response)));
  }

  @Test
  public void testCreateAndNestedResponseModels() throws Exception {
    enqueue("deployment_response");
    Deployment deployment =
        deployments()
            .create(
                DeploymentCreateParam.builder()
                    .name("daily-summary")
                    .description("Summarize orders")
                    .agent(DeploymentAgentParam.builder().id("agent_01").version(12).build())
                    .environmentId("env_01")
                    .schedule(schedule())
                    .initialEvents(
                        Collections.singletonList(
                            ClientEvents.userMessage("Summarize yesterday's orders")))
                    .resources(
                        Collections.singletonList(
                            DeploymentResourceParam.builder()
                                .type(DeploymentResourceParam.TYPE_FILE)
                                .fileId("file_01")
                                .mountPath("/mnt/data")
                                .build()))
                    .vaultIds(Collections.singletonList("vault_01"))
                    .environmentVariables(
                        Collections.singletonMap("API_BASE_URL", "https://example.test"))
                    .metadata(Collections.singletonMap("biz", "summary"))
                    .build());

    RecordedRequest request = mockServer.takeRequest();
    JsonNode body = AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
    assertEquals("POST", request.getMethod());
    assertTrue(request.getPath().endsWith("/deployments"));
    assertEquals("agent_01", body.get("agent").get("id").asText());
    assertEquals("Asia/Shanghai", body.get("schedule").get("timezone").asText());
    assertEquals("message", body.get("initial_events").get(0).get("type").asText());
    assertEquals(
        "https://example.test", body.get("environment_variables").get("API_BASE_URL").asText());
    assertFalse(body.has("sandbox"));
    assertEquals("summary", body.get("metadata").get("biz").asText());

    assertEquals("depl_01", deployment.getId());
    assertEquals(Integer.valueOf(12), deployment.getAgent().getVersion());
    assertEquals("qwen3-max", deployment.getAgent().getModel().getId());
    assertEquals("Asia/Shanghai", deployment.getSchedule().getTimezone());
    assertEquals("file_01", deployment.getResources().get(0).getFileId());
    assertEquals("RUN_FAILED", deployment.getPausedReason().getError().getCode());
    assertEquals("https://example.test", deployment.getEnvironmentVariables().get("API_BASE_URL"));
    assertEquals("summary", deployment.getMetadata().get("biz"));
    assertEquals("req-depl-01", deployment.getRequestId());
  }

  @Test
  public void testGitAndBuiltInMemoryWithSnapshots() throws Exception {
    Map<String, String> checkout = new LinkedHashMap<>();
    checkout.put("type", "branch");
    checkout.put("name", "main");
    DeploymentResourceParam.DeploymentResourceParamBuilder builder =
        DeploymentResourceParam.builder()
            .type(DeploymentResourceParam.TYPE_GIT_REPOSITORY)
            .url("https://example.test/org/repo.git")
            .mountPath("/workspace/repo")
            .checkout(checkout)
            .authorizationToken("test-token");
    DeploymentResourceParam git = builder.build();
    DeploymentResourceParam memory =
        DeploymentResourceParam.builder()
            .type(DeploymentResourceParam.TYPE_MEMORY_STORE)
            .memoryStoreId("store-1")
            .provider("default")
            .access("read_only")
            .instructions("Use saved preferences.")
            .build();
    DeploymentSandbox snapshot =
        DeploymentSandbox.builder().enableSnapshot(true).snapshotPersistentSeconds(172800L).build();
    DeploymentCreateParam create =
        DeploymentCreateParam.builder()
            .name("demo")
            .agent(DeploymentAgentParam.builder().id("agent_01").build())
            .initialEvents(Collections.singletonList(ClientEvents.userMessage("Summarize")))
            .resources(Arrays.asList(git, memory))
            .sandbox(snapshot)
            .build();
    assertFalse(builder.toString().contains("test-token"));
    assertFalse(create.toString().contains("test-token"));

    enqueue("deployment_resources_response");
    Deployment saved = deployments().create(create);
    JsonNode body =
        AgentStudioJson.mapper().readTree(mockServer.takeRequest().getBody().readUtf8());
    JsonNode expected = fixtures.get("deployment_resources_response");
    ObjectNode expectedGit = expected.at("/resources/0").deepCopy();
    expectedGit.remove("has_authorization_token");
    expectedGit.put("authorization_token", "test-token");
    assertEquals(expectedGit, body.at("/resources/0"));
    assertEquals(expected.at("/resources/1"), body.at("/resources/1"));
    assertEquals(expected.get("sandbox"), body.get("sandbox"));
    assertEquals(snapshot, saved.getSandbox());
    assertEquals(git.getUrl(), saved.getResources().get(0).getUrl());
    assertEquals(checkout, saved.getResources().get(0).getCheckout());
    assertTrue(saved.getResources().get(0).getHasAuthorizationToken());
    assertEquals("store-1", saved.getResources().get(1).getMemoryStoreId());
    assertEquals("read_only", saved.getResources().get(1).getAccess());
    assertEquals(memory.getInstructions(), saved.getResources().get(1).getInstructions());
  }

  @Test
  public void testGitUpdateOmitsOrReplacesToken() throws Exception {
    DeploymentResourceParam git =
        DeploymentResourceParam.builder()
            .type(DeploymentResourceParam.TYPE_GIT_REPOSITORY)
            .url("https://example.test/org/repo.git")
            .build();
    DeploymentUpdateParam update =
        DeploymentUpdateParam.builder().resources(Collections.singletonList(git)).build();
    enqueue("deployment_resources_response");
    deployments().update("depl_01", update);
    JsonNode omitted =
        AgentStudioJson.mapper().readTree(mockServer.takeRequest().getBody().readUtf8());
    assertFalse(omitted.has("sandbox"));
    assertEquals(git.getUrl(), omitted.at("/resources/0/url").asText());
    assertFalse(omitted.at("/resources/0").has("authorization_token"));

    git.setAuthorizationToken("replacement-token");
    assertFalse(update.toString().contains("replacement-token"));
    enqueue("deployment_resources_response");
    deployments().update("depl_01", update);
    JsonNode body =
        AgentStudioJson.mapper().readTree(mockServer.takeRequest().getBody().readUtf8());
    assertEquals("replacement-token", body.at("/resources/0/authorization_token").asText());
    assertFalse(body.at("/resources/0").has("has_authorization_token"));
  }

  @Test
  public void testAsyncBailianMemoryAndDisabledSnapshot() throws Exception {
    DeploymentResourceParam memory =
        DeploymentResourceParam.builder()
            .type(DeploymentResourceParam.TYPE_MEMORY_STORE)
            .memoryStoreId("store-2")
            .provider("agentstudio_memory")
            .entityId("user-123")
            .projectIds(Collections.singletonList("project-1"))
            .profileSchema("preferences")
            .description("Customer preferences")
            .build();
    DeploymentUpdateParam update =
        DeploymentUpdateParam.builder()
            .resources(Collections.singletonList(memory))
            .sandbox(DeploymentSandbox.builder().enableSnapshot(false).build())
            .build();
    enqueue("deployment_bailian_memory_response");
    Deployment saved = deployments().updateAsync("depl_01", update).get();
    JsonNode body =
        AgentStudioJson.mapper().readTree(mockServer.takeRequest().getBody().readUtf8());
    JsonNode expected = fixtures.get("deployment_bailian_memory_response");
    assertEquals(expected.get("resources"), body.get("resources"));
    assertEquals(expected.get("sandbox"), body.get("sandbox"));
    assertFalse(saved.getSandbox().getEnableSnapshot());
    DeploymentResource resource = saved.getResources().get(0);
    assertEquals(memory.getProvider(), resource.getProvider());
    assertEquals(memory.getEntityId(), resource.getEntityId());
    assertEquals(memory.getProjectIds(), resource.getProjectIds());
    assertEquals(memory.getProfileSchema(), resource.getProfileSchema());
    assertEquals(memory.getDescription(), resource.getDescription());
  }

  @Test
  public void testUpdateCanExplicitlyClearNullableFields() throws Exception {
    enqueue("deployment_response");
    DeploymentUpdateParam updateParam =
        DeploymentUpdateParam.builder()
            .clearEnvironment(true)
            .clearSchedule(true)
            .resources(Collections.emptyList())
            .environmentVariables(Collections.emptyMap())
            .metadata(Collections.emptyMap())
            .build();
    assertTrue(updateParam.getClearEnvironment());
    assertTrue(updateParam.getClearSchedule());
    assertTrue(updateParam.getHttpBody().has("environment_id"));
    assertTrue(updateParam.getHttpBody().has("schedule"));
    deployments().update("depl_01", updateParam);

    RecordedRequest request = mockServer.takeRequest();
    JsonNode body = AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
    assertEquals("POST", request.getMethod());
    assertTrue(request.getPath().endsWith("/deployments/depl_01"));
    assertTrue(body.has("environment_id"), body.toString());
    assertTrue(body.get("environment_id").isNull());
    assertTrue(body.has("schedule"), body.toString());
    assertTrue(body.get("schedule").isNull());
    assertEquals(0, body.get("resources").size());
    assertEquals(0, body.get("environment_variables").size());
    assertEquals(0, body.get("metadata").size());
  }

  @Test
  public void testListFiltersAndPagination() throws Exception {
    enqueue("deployment_list_response");
    CursorPage<Deployment> page =
        deployments()
            .list(
                DeploymentListParam.builder()
                    .agentId("agent_01")
                    .keyword("daily")
                    .status("active")
                    .includeArchived(true)
                    .limit(10)
                    .createdAtGte("2026-07-01T00:00:00Z")
                    .createdAtLte("2026-07-31T23:59:59Z")
                    .build());

    RecordedRequest request = mockServer.takeRequest();
    assertEquals("agent_01", request.getRequestUrl().queryParameter("agent_id"));
    assertEquals("true", request.getRequestUrl().queryParameter("include_archived"));
    assertEquals("2026-07-01T00:00:00Z", request.getRequestUrl().queryParameter("created_at[gte]"));
    assertEquals(1, page.getData().size());
    assertEquals("next-deployment", page.getNextPage());
    Deployment item = page.getData().get(0);
    assertFalse(item.getResources().get(0).getHasAuthorizationToken());
    assertTrue(item.getSandbox().getEnableSnapshot());
    assertEquals(Long.valueOf(259200L), item.getSandbox().getSnapshotPersistentSeconds());
  }

  @Test
  public void testLifecycleAndDeploymentRunRoutes() throws Exception {
    enqueue("deployment_response");
    deployments().pause("depl_01");
    assertTrue(mockServer.takeRequest().getPath().endsWith("/deployments/depl_01/pause"));

    enqueue("deployment_response");
    deployments().unpause("depl_01");
    assertTrue(mockServer.takeRequest().getPath().endsWith("/deployments/depl_01/unpause"));

    enqueue("deployment_response");
    deployments().archive("depl_01");
    assertTrue(mockServer.takeRequest().getPath().endsWith("/deployments/depl_01/archive"));

    enqueue("deployment_run_response");
    DeploymentRun run = deployments().run("depl_01");
    assertTrue(mockServer.takeRequest().getPath().endsWith("/deployments/depl_01/run"));
    assertEquals("drun_01", run.getId());
    assertEquals(Integer.valueOf(12), run.getAgent().getVersion());
    assertEquals("RUN_FAILED", run.getError().getCode());
    assertEquals("req-run-01", run.getRequestId());

    enqueue("deployment_run_list_response");
    CursorPage<DeploymentRun> history =
        deployments().listRuns("depl_01", DeploymentRunListParam.builder().limit(20).build());
    assertTrue(mockServer.takeRequest().getPath().contains("/deployments/depl_01/runs"));
    assertEquals("drun_01", history.getData().get(0).getId());

    enqueue("deployment_run_list_response");
    CursorPage<DeploymentRun> allRuns =
        deploymentRuns().list(DeploymentRunListParam.builder().limit(20).build());
    assertTrue(mockServer.takeRequest().getPath().contains("/deployment_runs?"));
    assertEquals("depl_01", allRuns.getData().get(0).getDeploymentId());
    assertEquals("req-run-list", allRuns.getRequestId());

    enqueue("deployment_run_response");
    DeploymentRun retrieved = deploymentRuns().retrieve("drun_01");
    assertTrue(mockServer.takeRequest().getPath().endsWith("/deployment_runs/drun_01"));
    assertEquals("session_01", retrieved.getSessionId());
  }

  @Test
  public void testAsyncAndClientAccessors() throws Exception {
    try (AgentStudioClient client =
        new AgentStudioClient("test-key", baseUrl, "ws_01", null, null)) {
      assertNotNull(client.deployments());
      assertNotNull(client.deploymentRuns());
    }

    enqueue("deployment_response");
    Deployment deployment = deployments().retrieveAsync("depl_01").get();
    mockServer.takeRequest();
    assertEquals("depl_01", deployment.getId());
  }

  private static Deployments deployments() {
    return new Deployments(baseUrl, null, "test-key");
  }

  private static DeploymentRuns deploymentRuns() {
    return new DeploymentRuns(baseUrl, null, "test-key");
  }

  private static DeploymentScheduleParam schedule() {
    return DeploymentScheduleParam.builder()
        .type(DeploymentScheduleParam.TYPE_CRON)
        .expression("0 9 * * 1-5")
        .timezone("Asia/Shanghai")
        .build();
  }
}
