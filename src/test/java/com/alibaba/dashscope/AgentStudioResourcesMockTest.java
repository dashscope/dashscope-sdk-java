// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.message.ClientEvents;
import com.alibaba.dashscope.applications.agentstudio.message.ContentBlock;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioFile;
import com.alibaba.dashscope.applications.agentstudio.model.AgentVersion;
import com.alibaba.dashscope.applications.agentstudio.model.Configs;
import com.alibaba.dashscope.applications.agentstudio.model.Credential;
import com.alibaba.dashscope.applications.agentstudio.model.Environment;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.model.Skill;
import com.alibaba.dashscope.applications.agentstudio.model.SkillVersion;
import com.alibaba.dashscope.applications.agentstudio.model.Vault;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.CredentialCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.CredentialListParam;
import com.alibaba.dashscope.applications.agentstudio.param.CredentialUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.EnvironmentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.FileListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionAgent;
import com.alibaba.dashscope.applications.agentstudio.param.SessionCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionEventListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SkillCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SkillListParam;
import com.alibaba.dashscope.applications.agentstudio.param.VaultCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.VaultListParam;
import com.alibaba.dashscope.applications.agentstudio.param.VaultUpdateParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.alibaba.dashscope.applications.agentstudio.resource.Agents;
import com.alibaba.dashscope.applications.agentstudio.resource.Environments;
import com.alibaba.dashscope.applications.agentstudio.resource.FileContent;
import com.alibaba.dashscope.applications.agentstudio.resource.Files;
import com.alibaba.dashscope.applications.agentstudio.resource.Sessions;
import com.alibaba.dashscope.applications.agentstudio.resource.Skills;
import com.alibaba.dashscope.applications.agentstudio.resource.Vaults;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.errors.InternalServerException;
import com.alibaba.dashscope.errors.NotFoundException;
import com.alibaba.dashscope.errors.PermissionDeniedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * Wire-contract tests for the AgentStudio resources over MockWebServer: agents, sessions (incl.
 * event send/list), environments, skills (with file-upload dependency), vaults/credentials, files
 * (multipart upload, byte-exact download, 403 error path), plus query encoding, the error matrix
 * and async variants. SSE {@code stream()} coverage lives in {@link AgentStudioHeadersTest}.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_API_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL")
@ClearEnvironmentVariable(key = "AGENTSTUDIO_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@Execution(ExecutionMode.SAME_THREAD)
class AgentStudioResourcesMockTest {
  private static MockWebServer mockServer;
  private static JsonNode fixtures;
  private static String mockBaseUrl;
  private static final String MOCK_API_KEY = "test-key";

  @BeforeAll
  public static void before() throws Exception {
    mockServer = new MockWebServer();
    mockServer.start();
    mockBaseUrl = String.format("http://127.0.0.1:%s/api/v1/", mockServer.getPort());
    byte[] content =
        java.nio.file.Files.readAllBytes(Paths.get("./src/test/resources/agentstudio.json"));
    fixtures = AgentStudioJson.mapper().readTree(new String(content, StandardCharsets.UTF_8));
  }

  @AfterAll
  public static void after() throws IOException {
    mockServer.close();
  }

  private static void enqueue(String fixtureKey) throws Exception {
    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(AgentStudioJson.mapper().writeValueAsString(fixtures.get(fixtureKey))));
  }

  private static JsonNode recordedBody(RecordedRequest request) throws Exception {
    return AgentStudioJson.mapper().readTree(request.getBody().readUtf8());
  }

  private static Agents agents() {
    return new Agents(mockBaseUrl, null, MOCK_API_KEY);
  }

  private static Sessions sessions() {
    return new Sessions(mockBaseUrl, null, MOCK_API_KEY);
  }

  // ======================== Agents ========================

  @Test
  public void testAgentCreate() throws Exception {
    enqueue("agent_response");
    Agent agent =
        agents().create(AgentCreateParam.builder().name("test-agent").model("qwen-max").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/agents"));
    assertEquals("agent_xyz", agent.getId());
    assertEquals("test-agent", agent.getName());
    assertEquals(Integer.valueOf(2), agent.getVersion());
    assertEquals("You are a helpful assistant.", agent.getSystemPrompt());
    assertEquals("qwen-max", agent.getModel().getId());
  }

  @Test
  public void testAgentRetrieve() throws Exception {
    enqueue("agent_response");
    Agent agent = agents().retrieve("agent_xyz");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/agents/agent_xyz"));
    assertEquals("A test agent", agent.getDescription());
    assertEquals("ws_001", agent.getWorkspaceId());
  }

  @Test
  public void testAgentUpdate() throws Exception {
    enqueue("agent_response");
    Agent agent =
        agents()
            .update(
                "agent_xyz", AgentUpdateParam.builder().version(2).name("updated-agent").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/agents/agent_xyz"));
    assertEquals("agent_xyz", agent.getId());
  }

  @Test
  public void testAgentUpdateRequiresVersion() {
    assertThrows(
        IllegalArgumentException.class,
        () -> agents().update("agent_xyz", AgentUpdateParam.builder().name("no-version").build()));
  }

  @Test
  public void testAgentUpdateRequiresAgentId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> agents().update("", AgentUpdateParam.builder().version(1).name("x").build()));
  }

  @Test
  public void testAgentCreateRejectsModelWithoutId() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                agents()
                    .create(
                        AgentCreateParam.builder()
                            .name("a")
                            .model(Configs.ModelConfig.builder().temperature(0.5).build())
                            .build()));
    assertTrue(e.getMessage().contains("model.id"), e.getMessage());
  }

  @Test
  public void testAgentUpdateRejectsModelWithoutId() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                agents()
                    .update(
                        "agent_xyz",
                        AgentUpdateParam.builder()
                            .version(1)
                            .model(Configs.ModelConfig.builder().id("").build())
                            .build()));
    assertTrue(e.getMessage().contains("model.id"), e.getMessage());
  }

  @Test
  public void testAgentList() throws Exception {
    enqueue("agent_list_response");
    CursorPage<Agent> page = agents().list(AgentListParam.builder().limit(20).build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("limit=20"));
    assertEquals(2, page.getData().size());
    assertEquals("agent_001", page.getData().get(0).getId());
    assertEquals("cursor_agent", page.getNextPage());
  }

  @Test
  public void testAgentListVersions() throws Exception {
    enqueue("agent_version_response");
    CursorPage<AgentVersion> page =
        agents().listVersions("agent_xyz", AgentListParam.builder().build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/agents/agent_xyz/versions"));
    assertEquals(2, page.getData().size());
    assertEquals("agent_xyz", page.getData().get(0).getAgentId());
    assertEquals(Integer.valueOf(1), page.getData().get(0).getVersion());
    assertNull(page.getNextPage());
  }

  @Test
  public void testAgentModelDeserialization() throws Exception {
    enqueue("agent_response");
    Agent agent = agents().retrieve("agent_xyz");
    mockServer.takeRequest();
    assertEquals("agent", agent.getType());
    assertEquals("test-agent", agent.getName());
    assertEquals(Integer.valueOf(2), agent.getVersion());
    assertEquals("You are a helpful assistant.", agent.getSystem());
    assertNotNull(agent.getTools());
    assertEquals(1, agent.getTools().size());
    assertNotNull(agent.getMetadata());
    assertEquals("test", agent.getMetadata().get("env"));
    assertEquals("2025-01-01T00:00:00Z", agent.getCreatedAt());
  }

  @Test
  public void testAgentAsyncVariants() throws Exception {
    enqueue("agent_response");
    Agent agent =
        agents()
            .createAsync(AgentCreateParam.builder().name("test-agent").model("qwen-max").build())
            .get();
    assertEquals("agent_xyz", agent.getId());
    assertTrue(mockServer.takeRequest().getPath().endsWith("/agents"));

    enqueue("agent_list_response");
    CursorPage<Agent> page = agents().listAsync(AgentListParam.builder().build()).get();
    assertEquals(2, page.getData().size());
    // An unset query emits a bare /agents path with no trailing '?'.
    RecordedRequest list = mockServer.takeRequest();
    assertEquals("GET", list.getMethod());
    assertTrue(list.getPath().endsWith("/agents"), list.getPath());
  }

  // ======================== Sessions ========================

  @Test
  public void testSessionCreate() throws Exception {
    enqueue("session_response");
    Session session =
        sessions()
            .create(
                SessionCreateParam.builder()
                    .agent(SessionAgent.ofString("agent_xyz"))
                    .title("Test Session")
                    .build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/sessions"));
    assertEquals("sess_abc123", session.getId());
    assertEquals("idle", session.getStatus());
    assertEquals("agent_xyz", session.getAgentId());
    assertNotNull(session.getStopReason());
    assertEquals("end_turn", session.getStopReason().getType());
    assertNotNull(session.getUsage());
    assertEquals(100L, session.getUsage().getInputTokens().longValue());
    assertEquals(42.5, session.getUsage().getSpeed(), 0.01);
  }

  @Test
  public void testSessionCreateWithVaultIds() throws Exception {
    // vault_ids is forwarded in the request body; omitted -> not emitted.
    enqueue("session_response");
    sessions()
        .create(
            SessionCreateParam.builder()
                .agent(SessionAgent.ofString("agent_xyz"))
                .vaultIds(Arrays.asList("vlt_x"))
                .metadata(Collections.singletonMap("biz_ticket_id", "1234"))
                .build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/sessions"));
    JsonNode body = recordedBody(req);
    assertTrue(body.has("vault_ids"));
    assertEquals("vlt_x", body.get("vault_ids").get(0).asText());
    assertEquals("1234", body.get("metadata").get("biz_ticket_id").asText());

    // Omitted vault_ids must not produce a null vault_ids in the body.
    enqueue("session_response");
    sessions()
        .create(SessionCreateParam.builder().agent(SessionAgent.ofString("agent_xyz")).build());
    JsonNode body2 = recordedBody(mockServer.takeRequest());
    assertFalse(body2.has("vault_ids"));
  }

  @Test
  public void testSessionCreateWithAgentOverride() throws Exception {
    // agent accepts an override object (type=agent_with_overrides) in addition to the Agent ID
    // string; environment_variables / mcp_configs are top-level fields. Omitted fields are absent.
    enqueue("session_response");
    Map<String, Object> agent = new HashMap<>();
    agent.put("type", "agent_with_overrides");
    agent.put("id", "agent_xxx");
    agent.put("version", 3);
    agent.put("system", "你是此 Session 专用的助手。");
    agent.put("tools", Collections.emptyList());
    Map<String, Object> mcpServer = new HashMap<>();
    mcpServer.put("type", "official");
    mcpServer.put("name", "weather");
    agent.put("mcp_servers", Collections.singletonList(mcpServer));

    Map<String, String> headers = new HashMap<>();
    headers.put("X-Tenant-Id", "demo");
    Map<String, Object> mcpConfig = new HashMap<>();
    mcpConfig.put("mcp_server_name", "weather");
    mcpConfig.put("headers", headers);

    sessions()
        .create(
            SessionCreateParam.builder()
                .agent(SessionAgent.ofOverride(agent))
                .title("项目分析")
                .environmentVariables(Collections.singletonMap("LANG", "zh_CN.UTF-8"))
                .mcpConfigs(Collections.singletonList(mcpConfig))
                .build());
    JsonNode body = recordedBody(mockServer.takeRequest());
    assertTrue(body.has("agent"));
    assertEquals("agent_with_overrides", body.get("agent").get("type").asText());
    assertEquals("agent_xxx", body.get("agent").get("id").asText());
    assertTrue(body.get("agent").get("tools").isArray());
    assertEquals("zh_CN.UTF-8", body.get("environment_variables").get("LANG").asText());
    assertEquals("demo", body.get("mcp_configs").get(0).get("headers").get("X-Tenant-Id").asText());
    // Omitted fields are absent — never sent as null.
    assertFalse(body.has("resources"));
    assertFalse(body.has("vault_ids"));
    assertFalse(body.has("metadata"));
  }

  @Test
  public void testSessionUpdateAgentPatchAndClear() throws Exception {
    // update: agent patch sub-fields — null revokes the override (preserved as JSON null, not
    // dropped), "" / [] override to empty, an omitted sub-field stays absent. Top-level [] / {}
    // explicitly clear.
    enqueue("session_response");
    Map<String, Object> agentPatch = new HashMap<>();
    agentPatch.put("system", "");
    agentPatch.put("tools", null);
    agentPatch.put("skills", Collections.emptyList());

    sessions()
        .update(
            "sess_abc123",
            SessionUpdateParam.builder()
                .title("更新后")
                .vaultIds(Collections.emptyList())
                .environmentVariables(new HashMap<String, String>())
                .mcpConfigs(Collections.emptyList())
                .agent(SessionAgent.ofOverride(agentPatch))
                .build());
    JsonNode body = recordedBody(mockServer.takeRequest());
    // Top-level [] / {} clear (sent, not null, not omitted).
    assertTrue(body.has("vault_ids"));
    assertEquals(0, body.get("vault_ids").size());
    assertTrue(body.has("environment_variables"));
    assertEquals(0, body.get("environment_variables").size());
    assertTrue(body.has("mcp_configs"));
    assertEquals(0, body.get("mcp_configs").size());
    // Agent patch: null preserved (revoke), "" preserved (empty prompt),
    // [] preserved (empty), omitted sub-field absent (keep).
    JsonNode agent = body.get("agent");
    assertTrue(agent.has("tools"));
    assertTrue(agent.get("tools").isNull());
    assertEquals("", agent.get("system").asText());
    assertTrue(agent.get("skills").isArray());
    assertEquals(0, agent.get("skills").size());
    assertFalse(agent.has("mcp_servers"));
  }

  @Test
  public void testSessionRetrieve() throws Exception {
    enqueue("session_response");
    Session session = sessions().retrieve("sess_abc123");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/sessions/sess_abc123"));
    assertEquals("sess_abc123", session.getId());
  }

  @Test
  public void testSessionUpdate() throws Exception {
    enqueue("session_response");
    Session session =
        sessions().update("sess_abc123", SessionUpdateParam.builder().title("Updated").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/sessions/sess_abc123"));
    assertEquals("sess_abc123", session.getId());
  }

  @Test
  public void testSessionList() throws Exception {
    enqueue("session_list_response");
    CursorPage<Session> page =
        sessions()
            .list(
                SessionListParam.builder()
                    .limit(10)
                    .agentId("agent_xyz")
                    .statuses(Arrays.asList("idle", "running"))
                    .build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    String path = req.getPath();
    assertTrue(path.contains("limit=10"));
    assertTrue(path.contains("agent_id=agent_xyz"));
    assertTrue(path.contains("statuses[]=idle"));
    assertEquals(2, page.getData().size());
    assertEquals("cursor_abc", page.getNextPage());
    assertTrue(page.hasNext());
  }

  @Test
  public void testSessionListPageParamIsUrlEncoded() throws Exception {
    enqueue("session_list_response");
    sessions().list(SessionListParam.builder().page("cursor with spaces&special=chars").build());
    RecordedRequest req = mockServer.takeRequest();
    assertTrue(
        req.getPath().contains("page=cursor+with+spaces%26special%3Dchars"),
        "actual path: " + req.getPath());
  }

  @Test
  public void testSessionDelete() throws Exception {
    enqueue("delete_response");
    AgentStudioDeletionStatus status = sessions().delete("sess_abc123");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertEquals("sess_abc123", status.getId());
    assertTrue(status.isDeleted());
  }

  @Test
  public void testSessionArchive() throws Exception {
    enqueue("session_response");
    Session session = sessions().archive("sess_abc123");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/sessions/sess_abc123/archive"));
    assertEquals("sess_abc123", session.getId());
  }

  @Test
  public void testSessionRetrieveRequiresId() {
    assertThrows(IllegalArgumentException.class, () -> sessions().retrieve(null));
  }

  @Test
  public void testSessionEventList() throws Exception {
    enqueue("event_list_response");
    CursorPage<Message> page =
        sessions().events().list("sess_abc123", SessionEventListParam.builder().limit(10).build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/sessions/sess_abc123/events"));
    assertEquals(2, page.getData().size());
    Message msg = page.getData().get(0);
    assertEquals("evt_1", msg.getId());
    assertEquals("user", msg.getRole());
    assertEquals("event", msg.getObject());
    assertEquals("completed", msg.getStatus());
    assertEquals(Long.valueOf(1), msg.getSequenceNumber());
    assertTrue(msg.getContent().get(0) instanceof ContentBlock.Text);
    assertEquals("hello", ((ContentBlock.Text) msg.getContent().get(0)).getText());
  }

  // ======================== SessionEvents.send() ========================

  @Test
  public void testSessionEventSend() throws Exception {
    enqueue("session_event_send_response");
    JsonObject event = ClientEvents.userMessage("hello");
    JsonObject result = sessions().events().send("sess_abc123", Collections.singletonList(event));
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/sessions/sess_abc123/events"));
    assertNotNull(result);
    JsonNode body = recordedBody(req);
    assertEquals("message", body.get("input").get(0).get("type").asText());
    assertEquals("user", body.get("input").get(0).get("role").asText());
    assertEquals("hello", body.get("input").get(0).get("content").get(0).get("text").asText());
  }

  @Test
  public void testSessionEventSendRequiresSessionId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> sessions().events().send(null, Collections.singletonList(new JsonObject())));
  }

  @Test
  public void testSessionEventSendRequiresEvents() {
    assertThrows(
        IllegalArgumentException.class,
        () -> sessions().events().send("sess_abc123", Collections.emptyList()));
  }

  @Test
  public void testSessionEventSendAsync() throws Exception {
    enqueue("session_event_send_response");
    JsonObject result =
        sessions()
            .events()
            .sendAsync("sess_abc123", Collections.singletonList(ClientEvents.userInterrupt()))
            .get();
    assertNotNull(result);
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    JsonNode body = recordedBody(req);
    assertEquals("interrupt", body.get("input").get(0).get("type").asText());
  }

  // ======================== Environments ========================

  @Test
  public void testEnvironmentCreate() throws Exception {
    enqueue("environment_response");
    Environment env =
        new Environments(mockBaseUrl, null, MOCK_API_KEY)
            .create(
                EnvironmentCreateParam.builder()
                    .name("Test Environment")
                    .config(Collections.singletonMap("type", "cloud"))
                    .build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/environments"));
    assertEquals("env_001", env.getId());
    assertEquals("Test Environment", env.getName());
  }

  @Test
  public void testEnvironmentRetrieve() throws Exception {
    enqueue("environment_response");
    Environment env = new Environments(mockBaseUrl, null, MOCK_API_KEY).retrieve("env_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/environments/env_001"));
    assertEquals("env_001", env.getId());
  }

  @Test
  public void testEnvironmentList() throws Exception {
    enqueue("environment_list_response");
    CursorPage<Environment> page =
        new Environments(mockBaseUrl, null, MOCK_API_KEY)
            .list(EnvironmentListParam.builder().limit(20).build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertEquals(2, page.getData().size());
    assertNull(page.getNextPage());
  }

  @Test
  public void testEnvironmentDelete() throws Exception {
    enqueue("delete_response");
    AgentStudioDeletionStatus status =
        new Environments(mockBaseUrl, null, MOCK_API_KEY).delete("env_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertTrue(req.getPath().contains("/environments/env_001"));
    assertTrue(status.isDeleted());
  }

  // ======================== Skills ========================

  @Test
  public void testSkillCreate() throws Exception {
    enqueue("skill_response");
    Skill skill =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, null)
            .create(SkillCreateParam.builder().fileId("file_001").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/skills"));
    JsonNode body = recordedBody(req);
    assertEquals("file_001", body.get("file_id").asText());
    assertEquals("skill_001", skill.getId());
    assertEquals("bash_tool", skill.getName());
  }

  @Test
  public void testSkillCreateUploadsFileDependency() throws Exception {
    // create(file) resolves the dependency first: upload to /files, then POST the
    // skill with the returned file_id.
    Skills skills =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, new Files(mockBaseUrl, null, MOCK_API_KEY));
    try {
      enqueue("file_response");
      enqueue("skill_response");
      java.io.File tempFile = java.io.File.createTempFile("skill-pkg", ".txt");
      tempFile.deleteOnExit();
      java.nio.file.Files.write(tempFile.toPath(), "skill".getBytes(StandardCharsets.UTF_8));
      Skill skill =
          skills.create(SkillCreateParam.builder().file(tempFile.getAbsolutePath()).build());
      RecordedRequest upload = mockServer.takeRequest();
      assertEquals("POST", upload.getMethod());
      assertTrue(upload.getPath().endsWith("/files"));
      assertTrue(upload.getHeader("Content-Type").startsWith("multipart/form-data"));
      RecordedRequest create = mockServer.takeRequest();
      assertEquals("POST", create.getMethod());
      assertTrue(create.getPath().endsWith("/skills"));
      assertEquals("file_001", recordedBody(create).get("file_id").asText());
      assertEquals("skill_001", skill.getId());
    } finally {
      skills.close();
    }
  }

  @Test
  public void testSkillCreateWithoutFileOrFileIdFails() {
    Skills skills = new Skills(mockBaseUrl, null, MOCK_API_KEY, null);
    assertThrows(
        IllegalArgumentException.class, () -> skills.create(SkillCreateParam.builder().build()));
  }

  @Test
  public void testSkillRetrieve() throws Exception {
    enqueue("skill_response");
    Skill skill = new Skills(mockBaseUrl, null, MOCK_API_KEY, null).retrieve("skill_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/skills/skill_001"));
    assertEquals("skill_001", skill.getId());
  }

  @Test
  public void testSkillList() throws Exception {
    enqueue("skill_list_response");
    CursorPage<Skill> page =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, null).list(SkillListParam.builder().build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertEquals(1, page.getData().size());
  }

  @Test
  public void testSkillDelete() throws Exception {
    enqueue("delete_response");
    AgentStudioDeletionStatus status =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, null).delete("skill_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertTrue(status.isDeleted());
  }

  @Test
  public void testSkillVersionCreate() throws Exception {
    enqueue("skill_version_response");
    SkillVersion sv =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, null)
            .createVersion("skill_001", SkillCreateParam.builder().fileId("file_002").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/skills/skill_001/versions"));
    assertEquals("sv_001", sv.getId());
  }

  @Test
  public void testSkillVersionList() throws Exception {
    enqueue("skill_list_response");
    CursorPage<SkillVersion> page =
        new Skills(mockBaseUrl, null, MOCK_API_KEY, null)
            .listVersions("skill_001", SkillListParam.builder().build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/skills/skill_001/versions"));
  }

  // ======================== Vaults ========================

  @Test
  public void testVaultCreate() throws Exception {
    enqueue("vault_response");
    Vault vault =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .create(VaultCreateParam.builder().displayName("Test Vault").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/vaults"));
    JsonNode body = recordedBody(req);
    assertEquals("Test Vault", body.get("display_name").asText());
    assertEquals("vault_001", vault.getId());
    assertEquals("Test Vault", vault.getDisplayName());
    assertEquals("vault", vault.getType());
  }

  @Test
  public void testVaultRetrieve() throws Exception {
    enqueue("vault_response");
    Vault vault = new Vaults(mockBaseUrl, null, MOCK_API_KEY).retrieve("vault_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001"));
    assertEquals("vault_001", vault.getId());
    assertNotNull(vault.getMetadata());
    assertEquals("security", vault.getMetadata().get("team"));
  }

  @Test
  public void testVaultUpdate() throws Exception {
    enqueue("vault_response");
    Vault vault =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .update("vault_001", VaultUpdateParam.builder().displayName("Updated Vault").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001"));
    assertEquals("vault_001", vault.getId());
  }

  @Test
  public void testVaultList() throws Exception {
    enqueue("vault_list_response");
    CursorPage<Vault> page =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .list(VaultListParam.builder().limit(20).build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("limit=20"));
    assertEquals(2, page.getData().size());
    assertEquals("vault_001", page.getData().get(0).getId());
    assertEquals("cursor_vault", page.getNextPage());
    assertTrue(page.hasNext());
  }

  @Test
  public void testVaultDelete() throws Exception {
    enqueue("delete_response");
    AgentStudioDeletionStatus status =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY).delete("vault_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001"));
    assertTrue(status.isDeleted());
  }

  @Test
  public void testVaultArchive() throws Exception {
    enqueue("vault_response");
    Vault vault = new Vaults(mockBaseUrl, null, MOCK_API_KEY).archive("vault_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/archive"));
    assertEquals("vault_001", vault.getId());
  }

  @Test
  public void testVaultRetrieveRequiresId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new Vaults(mockBaseUrl, null, MOCK_API_KEY).retrieve(null));
  }

  // ======================== Credentials ========================

  @Test
  public void testCredentialCreate() throws Exception {
    enqueue("credential_response");
    JsonObject auth = new JsonObject();
    auth.addProperty("type", "environment_variable");
    auth.addProperty("secret_name", "DASHSCOPE_API_KEY");
    auth.addProperty("secret_value", "sk-test");
    Credential cred =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .credentials()
            .create(
                "vault_001",
                CredentialCreateParam.builder().auth(auth).displayName("Test Credential").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().endsWith("/vaults/vault_001/credentials"));
    JsonNode body = recordedBody(req);
    assertEquals("environment_variable", body.get("auth").get("type").asText());
    assertEquals("Test Credential", body.get("display_name").asText());
    assertEquals("cred_001", cred.getId());
    assertEquals("vault_001", cred.getVaultId());
    assertEquals("Test Credential", cred.getDisplayName());
  }

  @Test
  public void testCredentialRetrieve() throws Exception {
    enqueue("credential_response");
    Credential cred =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY).credentials().retrieve("vault_001", "cred_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/credentials/cred_001"));
    assertEquals("cred_001", cred.getId());
    assertNotNull(cred.getAuth());
    assertEquals("environment_variable", cred.getAuth().getType());
  }

  @Test
  public void testCredentialUpdate() throws Exception {
    enqueue("credential_response");
    Credential cred =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .credentials()
            .update(
                "vault_001",
                "cred_001",
                CredentialUpdateParam.builder().displayName("Updated Cred").build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/credentials/cred_001"));
    assertNotNull(cred);
  }

  @Test
  public void testCredentialList() throws Exception {
    enqueue("credential_list_response");
    CursorPage<Credential> page =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY)
            .credentials()
            .list("vault_001", CredentialListParam.builder().build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/credentials"));
    assertEquals(2, page.getData().size());
    assertEquals("cred_001", page.getData().get(0).getId());
    assertNull(page.getNextPage());
  }

  @Test
  public void testCredentialDelete() throws Exception {
    enqueue("delete_response");
    AgentStudioDeletionStatus status =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY).credentials().delete("vault_001", "cred_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/credentials/cred_001"));
    assertTrue(status.isDeleted());
  }

  @Test
  public void testCredentialArchive() throws Exception {
    enqueue("credential_response");
    Credential cred =
        new Vaults(mockBaseUrl, null, MOCK_API_KEY).credentials().archive("vault_001", "cred_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("POST", req.getMethod());
    assertTrue(req.getPath().contains("/vaults/vault_001/credentials/cred_001/archive"));
    assertNotNull(cred);
  }

  @Test
  public void testCredentialCreateRequiresVaultId() {
    JsonObject auth = new JsonObject();
    auth.addProperty("type", "environment_variable");
    auth.addProperty("secret_name", "TEST_KEY");
    auth.addProperty("secret_value", "test-val");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new Vaults(mockBaseUrl, null, MOCK_API_KEY)
                .credentials()
                .create(null, CredentialCreateParam.builder().auth(auth).build()));
  }

  @Test
  public void testCredentialRetrieveRequiresIds() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new Vaults(mockBaseUrl, null, MOCK_API_KEY).credentials().retrieve("vault_001", null));
  }

  // ======================== Files ========================

  @Test
  public void testFileUpload() throws Exception {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    try {
      enqueue("file_response");
      java.io.File tempFile = java.io.File.createTempFile("test-upload", ".txt");
      tempFile.deleteOnExit();
      java.nio.file.Files.write(tempFile.toPath(), "hello".getBytes(StandardCharsets.UTF_8));
      AgentStudioFile file = filesResource.upload(tempFile.getAbsolutePath(), "text/plain");
      RecordedRequest req = mockServer.takeRequest();
      assertEquals("POST", req.getMethod());
      assertTrue(req.getPath().endsWith("/files"));
      String contentType = req.getHeader("Content-Type");
      assertTrue(contentType.startsWith("multipart/form-data"), contentType);
      String body = req.getBody().readUtf8();
      assertTrue(body.contains("name=\"file\""), body);
      // createTempFile inserts random digits before the suffix; match the pattern.
      assertTrue(body.matches("(?s).*filename=\"test-upload\\d+\\.txt\".*"), body);
      assertTrue(body.contains("Content-Type: text/plain"), body);
      assertTrue(body.contains("hello"), body);
      assertEquals("file_001", file.getId());
      assertEquals("test.pdf", file.getFilename());
      assertEquals("application/pdf", file.getMimeType());
      assertEquals(Long.valueOf(12345), file.getSizeBytes());
    } finally {
      filesResource.close();
    }
  }

  @Test
  public void testFileUploadInputStream() throws Exception {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    try {
      enqueue("file_response");
      final boolean[] closed = {false};
      InputStream is =
          new ByteArrayInputStream("test content".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public void close() throws IOException {
              closed[0] = true;
              super.close();
            }
          };
      AgentStudioFile file = filesResource.upload("test.txt", is, "text/plain");
      mockServer.takeRequest();
      assertEquals("file_001", file.getId());
      assertTrue(closed[0], "InputStream should be closed after upload");
    } finally {
      filesResource.close();
    }
  }

  @Test
  public void testFileUploadAsyncReadsOffCallerThread() throws Exception {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    try {
      enqueue("file_response");
      Thread caller = Thread.currentThread();
      java.util.concurrent.atomic.AtomicReference<Thread> readThread =
          new java.util.concurrent.atomic.AtomicReference<>();
      InputStream is =
          new ByteArrayInputStream("test content".getBytes(StandardCharsets.UTF_8)) {
            @Override
            public int read(byte[] b, int off, int len) {
              readThread.set(Thread.currentThread());
              return super.read(b, off, len);
            }
          };
      filesResource
          .uploadAsync("test.txt", is, "text/plain")
          .get(10, java.util.concurrent.TimeUnit.SECONDS);
      mockServer.takeRequest();
      assertNotNull(readThread.get(), "the stream should have been read");
      assertNotSame(
          caller, readThread.get(), "uploadAsync must not read the stream on the caller thread");
    } finally {
      filesResource.close();
    }
  }

  @Test
  public void testFileUploadStreamFailureTranslatesToConnectionException() {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    try {
      InputStream failing =
          new InputStream() {
            @Override
            public int read() throws IOException {
              throw new IOException("stream broke");
            }
          };
      ApiConnectionException ex =
          assertThrows(
              ApiConnectionException.class,
              () -> filesResource.upload("test.txt", failing, "text/plain"));
      assertTrue(ex.getMessage().contains("stream broke"), ex.getMessage());
    } finally {
      filesResource.close();
    }
  }

  @Test
  public void testFileRetrieve() throws Exception {
    enqueue("file_response");
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    AgentStudioFile file = filesResource.retrieve("file_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("/files/file_001"));
    assertEquals("file_001", file.getId());
    assertEquals("completed", file.getStatus());
  }

  @Test
  public void testFileList() throws Exception {
    enqueue("file_list_response");
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    CursorPage<AgentStudioFile> page =
        filesResource.list(FileListParam.builder().limit(20).build());
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("GET", req.getMethod());
    assertTrue(req.getPath().contains("limit=20"));
    assertEquals(2, page.getData().size());
    assertEquals("file_001", page.getData().get(0).getId());
    assertEquals("cursor_file", page.getNextPage());
  }

  @Test
  public void testFileDownload() throws Exception {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    try {
      byte[] expected = "file content".getBytes(StandardCharsets.UTF_8);
      mockServer.enqueue(
          new MockResponse().setResponseCode(200).setBody(new Buffer().write(expected)));
      FileContent content = filesResource.download("file_001");
      RecordedRequest req = mockServer.takeRequest();
      assertEquals("GET", req.getMethod());
      assertTrue(req.getPath().endsWith("/files/file_001/content"));
      assertEquals("Bearer " + MOCK_API_KEY, req.getHeader("Authorization"));
      assertEquals(expected.length, content.length());
      assertArrayEquals(expected, content.getBytes());

      java.io.File out = java.io.File.createTempFile("download", ".bin");
      out.deleteOnExit();
      content.writeToFile(out.getAbsolutePath());
      assertArrayEquals(expected, java.nio.file.Files.readAllBytes(out.toPath()));
    } finally {
      filesResource.close();
    }
  }

  @Test
  public void testFileDownloadForbidden() throws Exception {
    // Only downloadable files may be fetched; the service answers 403 otherwise.
    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(403)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"FileNotDownloadable\",\"message\":\"file not downloadable\","
                    + "\"request_id\":\"req-403\"}"));
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    PermissionDeniedException ex =
        assertThrows(PermissionDeniedException.class, () -> filesResource.download("file_001"));
    assertEquals(403, ex.getStatusCode());
    assertEquals("FileNotDownloadable", ex.getCode());
    // Drain the recorded request so later tests see only their own requests.
    assertEquals("GET", mockServer.takeRequest().getMethod());
  }

  @Test
  public void testFileDelete() throws Exception {
    enqueue("delete_response");
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    AgentStudioDeletionStatus status = filesResource.delete("file_001");
    RecordedRequest req = mockServer.takeRequest();
    assertEquals("DELETE", req.getMethod());
    assertTrue(req.getPath().contains("/files/file_001"));
    assertTrue(status.isDeleted());
  }

  @Test
  public void testFileUploadNullFilePath() {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    assertThrows(IllegalArgumentException.class, () -> filesResource.upload(null, null));
  }

  @Test
  public void testFileUploadNullInputStream() {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    assertThrows(
        IllegalArgumentException.class,
        () -> filesResource.upload("test.txt", (InputStream) null, null));
  }

  @Test
  public void testFileRetrieveRequiresId() {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    assertThrows(IllegalArgumentException.class, () -> filesResource.retrieve(null));
  }

  @Test
  public void testFileDeleteRequiresId() {
    Files filesResource = new Files(mockBaseUrl, null, MOCK_API_KEY);
    assertThrows(IllegalArgumentException.class, () -> filesResource.delete(null));
  }

  // ======================== Error matrix ========================

  @Test
  public void testErrorMatrixMapsHttpStatusToExceptionFamily() throws Exception {
    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(404)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"AgentNotFound\",\"message\":\"agent not found\","
                    + "\"request_id\":\"req-404\"}"));
    NotFoundException notFound =
        assertThrows(NotFoundException.class, () -> agents().retrieve("nope"));
    assertEquals(404, notFound.getStatusCode());
    assertEquals("AgentNotFound", notFound.getCode());
    assertEquals("agent not found", notFound.getMessage());
    assertEquals("req-404", notFound.getRequestId());
    mockServer.takeRequest();

    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"InvalidParameter\",\"message\":\"bad param\","
                    + "\"request_id\":\"req-400\"}"));
    BadRequestException badRequest =
        assertThrows(BadRequestException.class, () -> agents().retrieve("bad"));
    assertEquals(400, badRequest.getStatusCode());
    assertEquals("InvalidParameter", badRequest.getCode());
    mockServer.takeRequest();

    mockServer.enqueue(
        new MockResponse()
            .setResponseCode(500)
            .setHeader("Content-Type", "application/json")
            .setBody(
                "{\"code\":\"InternalError\",\"message\":\"boom\",\"request_id\":\"req-500\"}"));
    InternalServerException serverError =
        assertThrows(InternalServerException.class, () -> agents().retrieve("boom"));
    assertEquals(500, serverError.getStatusCode());
    assertEquals("InternalError", serverError.getCode());
    mockServer.takeRequest();
  }

  // ======================== AgentStudioClient ========================

  @Test
  public void testAgentStudioClientBuilder() {
    String baseUrl = String.format("http://127.0.0.1:%s/api/v1/agentstudio", mockServer.getPort());
    AgentStudioClient client =
        AgentStudioClient.builder().apiKey("test-key").baseUrl(baseUrl).build();
    try {
      assertNotNull(client.agents());
      assertNotNull(client.sessions());
      assertNotNull(client.environments());
      assertNotNull(client.skills());
      assertNotNull(client.vaults());
      assertNotNull(client.files());
      assertEquals(baseUrl, client.getBaseUrl());
    } finally {
      client.close();
    }
  }

  @Test
  public void testAgentStudioClientClose() {
    String baseUrl = String.format("http://127.0.0.1:%s/api/v1/agentstudio", mockServer.getPort());
    AgentStudioClient client =
        AgentStudioClient.builder().apiKey("test-key").baseUrl(baseUrl).build();
    client.close();
  }

  // ======================== Lists of JsonObject events (Gson) ========================

  @Test
  public void testSessionEventSendMultipleEvents() throws Exception {
    enqueue("session_event_send_response");
    List<JsonObject> events =
        Arrays.asList(ClientEvents.userMessage("first"), ClientEvents.userMessage("second"));
    sessions().events().send("sess_abc123", events);
    JsonNode body = recordedBody(mockServer.takeRequest());
    assertEquals(2, body.get("input").size());
    assertEquals("first", body.get("input").get(0).get("content").get(0).get("text").asText());
    assertEquals("second", body.get("input").get(1).get("content").get(0).get("text").asText());
  }

  @Test
  public void testSessionEventSendKeepsParsedNumberPrecision() throws Exception {
    enqueue("session_event_send_response");
    // Numbers parsed from JSON text (LazilyParsedNumber) must reach the wire untruncated.
    JsonObject event =
        com.google.gson.JsonParser.parseString(
                "{\"type\":\"message\",\"role\":\"user\",\"content\":[{\"type\":\"text\","
                    + "\"text\":\"hi\"}],\"ts\":1700000000000,\"id\":7600000000000000000,"
                    + "\"ratio\":0.5}")
            .getAsJsonObject();
    sessions().events().send("sess_abc123", Collections.singletonList(event));
    JsonNode body = recordedBody(mockServer.takeRequest());
    assertEquals(1700000000000L, body.get("input").get(0).get("ts").asLong());
    assertEquals(
        new java.math.BigInteger("7600000000000000000"),
        body.get("input").get(0).get("id").bigIntegerValue());
    assertEquals(0.5, body.get("input").get(0).get("ratio").asDouble(), 0.0);
  }
}
