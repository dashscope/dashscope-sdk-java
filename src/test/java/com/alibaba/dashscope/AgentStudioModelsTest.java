// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.message.ClientEvents;
import com.alibaba.dashscope.applications.agentstudio.message.ContentBlock;
import com.alibaba.dashscope.applications.agentstudio.message.Message;
import com.alibaba.dashscope.applications.agentstudio.model.Mount;
import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.param.SessionAgent;
import com.alibaba.dashscope.applications.agentstudio.param.SessionEventListParam;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioEventStream;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.alibaba.dashscope.applications.agentstudio.resource.SessionEvents;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Focused unit tests for the AgentStudio protocol models: ContentBlock polymorphism, Message
 * accessors, Mount/SessionResource wire keys, tool-approval ClientEvents, and the {@code types[]}
 * query builder. All parsing goes through {@link AgentStudioJson#mapper()} (the ContentBlock
 * deserializer is registered natively); ClientEvents still returns Gson {@link JsonObject},
 * asserted with the Gson API.
 */
class AgentStudioModelsTest {
  private static JsonNode fixtures;

  @BeforeAll
  static void before() throws Exception {
    byte[] content = Files.readAllBytes(Paths.get("./src/test/resources/agentstudio.json"));
    fixtures = AgentStudioJson.mapper().readTree(new String(content, StandardCharsets.UTF_8));
  }

  private static Message parseMessage(String json) throws Exception {
    return AgentStudioJson.mapper().readValue(json, Message.class);
  }

  private static ContentBlock parseBlock(String json) throws Exception {
    return AgentStudioJson.mapper().readValue(json, ContentBlock.class);
  }

  // ======================== ContentBlock ========================

  @Test
  void testContentBlockText() throws Exception {
    ContentBlock block =
        parseBlock(
            "{\"type\":\"text\",\"text\":\"hello world\","
                + "\"citations\":[{\"url\":\"http://example.com\"}]}");
    assertTrue(block instanceof ContentBlock.Text);
    ContentBlock.Text text = (ContentBlock.Text) block;
    assertEquals("hello world", text.getText());
    assertEquals(1, text.getCitations().size());
    assertEquals("http://example.com", text.getCitations().get(0).getUrl());
  }

  @Test
  void testContentBlockImage() throws Exception {
    ContentBlock block =
        parseBlock(
            "{\"type\":\"image\",\"image_url\":\"http://img.png\","
                + "\"file_id\":\"f1\",\"media_type\":\"image/png\"}");
    assertTrue(block instanceof ContentBlock.Image);
    ContentBlock.Image img = (ContentBlock.Image) block;
    assertEquals("http://img.png", img.getImageUrl());
    assertEquals("f1", img.getFileId());
    assertEquals("image/png", img.getMediaType());
  }

  @Test
  void testContentBlockAudio() throws Exception {
    ContentBlock block =
        parseBlock(
            "{\"type\":\"audio\",\"data\":\"<base64>\",\"format\":\"wav\",\"file_id\":\"f2\"}");
    assertTrue(block instanceof ContentBlock.Audio);
    ContentBlock.Audio audio = (ContentBlock.Audio) block;
    assertEquals("<base64>", audio.getData());
    assertEquals("wav", audio.getFormat());
    assertEquals("f2", audio.getFileId());
  }

  @Test
  void testContentBlockData() throws Exception {
    ContentBlock block =
        parseBlock("{\"type\":\"data\",\"data\":{\"key\":\"val\"}," + "\"name\":\"test\"}");
    assertTrue(block instanceof ContentBlock.DataContent);
    ContentBlock.DataContent data = (ContentBlock.DataContent) block;
    assertEquals("val", data.getData().get("key").getAsString());
    assertEquals("test", data.getName());
  }

  @Test
  void testContentBlockFile() throws Exception {
    ContentBlock block =
        parseBlock(
            "{\"type\":\"file\",\"file_url\":\"http://f.bin\",\"file_id\":\"f3\","
                + "\"media_type\":\"application/pdf\",\"filename\":\"doc.pdf\"}");
    assertTrue(block instanceof ContentBlock.File);
    ContentBlock.File file = (ContentBlock.File) block;
    assertEquals("http://f.bin", file.getFileUrl());
    assertEquals("f3", file.getFileId());
    assertEquals("application/pdf", file.getMediaType());
    assertEquals("doc.pdf", file.getFilename());
  }

  @Test
  void testContentBlockError() throws Exception {
    ContentBlock block =
        parseBlock(
            "{\"type\":\"error\",\"error_code\":\"E001\"," + "\"message\":\"something failed\"}");
    assertTrue(block instanceof ContentBlock.Error);
    assertEquals("E001", ((ContentBlock.Error) block).getErrorCode());
    assertEquals("something failed", ((ContentBlock.Error) block).getMessage());
  }

  @Test
  void testContentBlockRefusal() throws Exception {
    ContentBlock block = parseBlock("{\"type\":\"refusal\"," + "\"refusal\":\"I cannot do that\"}");
    assertTrue(block instanceof ContentBlock.Refusal);
    assertEquals("I cannot do that", ((ContentBlock.Refusal) block).getRefusal());
  }

  @Test
  void testContentBlockUnknownFallsBackToData() throws Exception {
    ContentBlock block = parseBlock("{\"type\":\"unknown_future_type\",\"data\":{\"x\":1}}");
    assertTrue(block instanceof ContentBlock.DataContent);
    assertEquals(1, ((ContentBlock.DataContent) block).getData().get("x").getAsInt());
  }

  // ======================== Message accessors ========================

  @Test
  void testThreadEventExposesThreadId() throws Exception {
    String json =
        "{\"object\":\"message\",\"type\":\"thread_status\","
            + "\"id\":\"sevt_1\",\"thread_id\":\"sthr_abc\","
            + "\"metadata\":{\"to_agent_name\":\"worker\"}}";
    Message ev = parseMessage(json);
    assertEquals("sthr_abc", ev.getThreadId());
    assertEquals("thread_status", ev.getType());
    assertEquals("worker", ev.getMetadata().get("to_agent_name"));
  }

  @Test
  void testMessageThreadMessageRouting() throws Exception {
    String json =
        "{\"type\":\"thread_message_sent\",\"thread_id\":\"sthr_abc\","
            + "\"metadata\":{\"to_session_thread_id\":\"sthr_worker\","
            + "\"to_agent_name\":\"worker\",\"unrelated\":\"x\"}}";
    Message msg = parseMessage(json);
    Map<String, Object> routing = msg.getThreadMessageRouting();
    assertNotNull(routing);
    assertEquals("sthr_worker", routing.get("to_session_thread_id"));
    assertEquals("worker", routing.get("to_agent_name"));
    assertFalse(routing.containsKey("unrelated"));
  }

  @Test
  void testMessageStopReasonFromSessionStatus() throws Exception {
    String json =
        "{\"type\":\"session_status\",\"content\":[{\"type\":\"data\",\"data\":"
            + "{\"session_status\":\"idle\",\"stop_reason\":{\"type\":\"requires_action\","
            + "\"pending_batch_id\":\"b1\",\"pending_call_ids\":[\"c1\",\"c2\"]}}}]}";
    Message msg = parseMessage(json);
    Session.StopReason sr = msg.getStopReason();
    assertNotNull(sr);
    assertEquals("requires_action", sr.getType());
    assertEquals("b1", sr.getPendingBatchId());
    assertEquals(Arrays.asList("c1", "c2"), sr.getPendingCallIds());
    // Other frames expose no stop_reason.
    assertNull(parseMessage("{\"type\":\"message\",\"content\":[]}").getStopReason());
  }

  @Test
  void testMessageDeltaText() throws Exception {
    String json =
        "{\"type\":\"event_delta\",\"event_id\":\"sevt_a\","
            + "\"delta\":{\"type\":\"content_delta\",\"index\":0,"
            + "\"content\":{\"type\":\"text\",\"text\":\"hello\"}}}";
    Message msg = parseMessage(json);
    assertEquals("event_delta", msg.getType());
    assertEquals("sevt_a", msg.getDeltaEventId());
    assertEquals("hello", msg.getDeltaText());
  }

  @Test
  void testMessageWithNonObjectDeltaIsStillParsed() throws Exception {
    // A frame that cannot fit a delta object is simply not a chunk; it must not abort parsing.
    Message msg =
        parseMessage(
            "{\"object\":\"content\",\"status\":\"in_progress\",\"type\":\"text\","
                + "\"index\":0,\"delta\":true,\"text\":\"hi\"}");
    assertEquals("content", msg.getObject());
    assertNull(msg.getEventDelta());
    assertNull(msg.getDeltaText());
  }

  @Test
  void testMessageEventStart() throws Exception {
    String json = "{\"type\":\"event_start\",\"event\":{\"id\":\"sevt_a\",\"type\":\"message\"}}";
    Message msg = parseMessage(json);
    assertEquals("event_start", msg.getType());
    JsonObject event = msg.getEventStart();
    assertEquals("sevt_a", event.get("id").getAsString());
    assertEquals("message", event.get("type").getAsString());
  }

  @Test
  void testMessageToolApprovalRequestAccessor() throws Exception {
    String json =
        "{\"object\":\"message\",\"status\":\"completed\",\"id\":\"m1\","
            + "\"role\":\"assistant\",\"type\":\"tool_approval_request\","
            + "\"content\":[{\"type\":\"data\",\"data\":{\"batch_id\":\"b1\","
            + "\"call_id\":\"c1\",\"name\":\"bash\",\"tool_type\":\"builtin\"}}]}";
    Message msg = parseMessage(json);
    JsonObject ap = msg.getToolApprovalRequest();
    assertEquals("b1", ap.get("batch_id").getAsString());
    assertEquals("c1", ap.get("call_id").getAsString());
    assertEquals("bash", ap.get("name").getAsString());
    assertEquals("b1", msg.getData().get("batch_id").getAsString());
  }

  @Test
  void testMessageErrorAccessor() throws Exception {
    String json =
        "{\"type\":\"error\",\"error\":{\"code\":\"tool_approval_service_unavailable\","
            + "\"message\":\"down\"},\"metadata\":{\"pending_tool_approvals\":"
            + "{\"batch_id\":\"b1\",\"call_ids\":[\"c1\"]}}}";
    Message msg = parseMessage(json);
    assertEquals("error", msg.getType());
    assertEquals("tool_approval_service_unavailable", msg.getError().get("code").getAsString());
    assertEquals("down", msg.getError().get("message").getAsString());
    assertEquals("b1", msg.getPendingToolApprovals().get("batch_id"));
  }

  @Test
  void testMessageAccessorsReturnNullForNonMatchingType() {
    Message msg = new Message();
    msg.setType("message");
    assertNull(msg.getToolApprovalRequest());
    assertNull(msg.getError());
    assertNull(msg.getPendingToolApprovals());
    assertNull(msg.getEventStart());
    assertNull(msg.getDeltaText());
    assertNull(msg.getDeltaEventId());
    assertNull(msg.getThreadMessageRouting());
  }

  @Test
  void testStopReasonPendingFields() {
    Session.StopReason sr = new Session.StopReason();
    sr.setType("requires_action");
    sr.setPendingBatchId("response_xxx:9f2c");
    sr.setPendingCallIds(Arrays.asList("call_1", "call_2"));
    assertEquals("requires_action", sr.getType());
    assertEquals("response_xxx:9f2c", sr.getPendingBatchId());
    assertEquals(Arrays.asList("call_1", "call_2"), sr.getPendingCallIds());
  }

  @Test
  void testSessionModelDeserialization() throws Exception {
    Session session =
        AgentStudioJson.mapper().convertValue(fixtures.get("session_response"), Session.class);
    assertEquals("sess_abc123", session.getId());
    assertEquals("Test Session", session.getTitle());
    assertNotNull(session.getAgent());
    assertEquals("agent_xyz", session.getAgent().getId());
    assertEquals("test-agent", session.getAgent().getName());
    assertEquals(Integer.valueOf(1), session.getAgentVersion());
    assertEquals("env_001", session.getEnvironmentId());
    assertNotNull(session.getVaultIds());
    assertTrue(session.getVaultIds().isEmpty());
  }

  @Test
  void testSessionEventListTypesRepeatedQuery() {
    // types must be repeated types[]= keys, not a single comma-joined value.
    String query =
        SessionEventListParam.builder()
            .types(Arrays.asList("message", "tool_call", "tool_approval_request"))
            .limit(50)
            .build()
            .toQueryString();
    assertTrue(query.contains("types[]=message"), query);
    assertTrue(query.contains("types[]=tool_call"), query);
    assertTrue(query.contains("types[]=tool_approval_request"), query);
    assertFalse(query.contains(","), "types should not be comma-joined: " + query);
  }

  @Test
  void testUrlEncodingInSessionEventListParam() {
    String qs =
        SessionEventListParam.builder()
            .createdAtGt("2025-01-01T00:00:00+08:00")
            .build()
            .toQueryString();
    assertTrue(qs.contains("created_at[gt]=2025-01-01T00%3A00%3A00%2B08%3A00"));
  }

  // ======================== Tool-approval ClientEvents (Gson API) ========================

  @Test
  void testUserToolApprovalResponseWire() {
    JsonObject allow = ClientEvents.userToolApprovalResponse("b1", "c1", "allow", null);
    assertEquals("tool_approval_response", allow.get("type").getAsString());
    assertEquals("user", allow.get("role").getAsString());
    JsonObject data =
        allow.getAsJsonArray("content").get(0).getAsJsonObject().getAsJsonObject("data");
    assertEquals("b1", data.get("batch_id").getAsString());
    assertEquals("c1", data.get("call_id").getAsString());
    assertEquals("allow", data.get("result").getAsString());
    assertFalse(data.has("deny_message"));

    JsonObject deny = ClientEvents.userToolApprovalResponse("b1", "c2", "deny", "nope");
    JsonObject denyData =
        deny.getAsJsonArray("content").get(0).getAsJsonObject().getAsJsonObject("data");
    assertEquals("deny", denyData.get("result").getAsString());
    assertEquals("nope", denyData.get("deny_message").getAsString());
  }

  @Test
  void testUserToolApprovalResponseInvalidResult() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ClientEvents.userToolApprovalResponse("b1", "c1", "maybe", null));
  }

  // ======================== SessionAgent union ========================

  @Test
  void testSessionAgentUnionSerialization() {
    // string form -> JSON string primitive
    JsonElement s = SessionAgent.ofString("agent_01").toJsonElement();
    assertTrue(s.isJsonPrimitive());
    assertEquals("agent_01", s.getAsString());

    // override form preserves null sub-fields (revoke override) and [] / ""
    Map<String, Object> patch = new HashMap<>();
    patch.put("system", "");
    patch.put("tools", null);
    patch.put("skills", Collections.emptyList());
    JsonElement o = SessionAgent.ofOverride(patch).toJsonElement();
    assertTrue(o.isJsonObject());
    assertTrue(o.getAsJsonObject().get("tools").isJsonNull());
    assertEquals("", o.getAsJsonObject().get("system").getAsString());
    assertTrue(o.getAsJsonObject().getAsJsonArray("skills").isEmpty());

    // static toJsonElement accepts String / Map / SessionAgent
    assertEquals("agent_01", SessionAgent.toJsonElement("agent_01").getAsString());
    assertTrue(SessionAgent.toJsonElement(patch).isJsonObject());
    // unsupported type -> IllegalArgumentException
    assertThrows(IllegalArgumentException.class, () -> SessionAgent.toJsonElement(42));
    assertThrows(IllegalArgumentException.class, () -> SessionAgent.toJsonElement(null));
  }

  // ======================== Mount / SessionResource ========================

  @Test
  void testMountUsesWireKeys() {
    Mount bailian =
        Mount.bailianMemory("0123", "customer_001")
            .projectIds(Arrays.asList("fact_rule_1"))
            .profileSchema("schema_demo")
            .description("ctx")
            .readOnly();
    assertEquals(
        new HashSet<>(
            Arrays.asList(
                "type",
                "provider",
                "memory_store_id",
                "entity_id",
                "project_ids",
                "profile_schema",
                "description",
                "access")),
        bailian.keySet());
    assertEquals("agentstudio_memory", bailian.get("provider"));
    assertEquals("read_only", bailian.get("access"));

    Mount oss = Mount.oss("cn-beijing", "bkt", "datasets/", "/data").readOnly();
    assertEquals(
        new HashSet<>(
            Arrays.asList("type", "region", "bucket", "oss_path", "mount_path", "access")),
        oss.keySet());
  }

  @Test
  void testSessionResourceParsesMountFields() throws Exception {
    Session.SessionResource memory =
        AgentStudioJson.mapper()
            .readValue(
                "{\"id\":\"mount_1\",\"type\":\"memory_store\",\"memory_store_id\":\"0123\","
                    + "\"provider\":\"agentstudio_memory\",\"entity_id\":\"customer_001\","
                    + "\"project_ids\":[\"fact_rule_1\"],\"profile_schema\":\"schema_demo\","
                    + "\"description\":\"ctx\",\"access\":\"read_only\"}",
                Session.SessionResource.class);
    assertEquals("agentstudio_memory", memory.getProvider());
    assertEquals("customer_001", memory.getEntityId());
    assertEquals(Arrays.asList("fact_rule_1"), memory.getProjectIds());
    assertEquals("schema_demo", memory.getProfileSchema());
    assertEquals("read_only", memory.getAccess());
    assertNull(memory.getMountPath());

    Session.SessionResource oss =
        AgentStudioJson.mapper()
            .readValue(
                "{\"id\":\"sesrsc_1\",\"type\":\"oss\",\"region\":\"cn-beijing\","
                    + "\"bucket\":\"agentstudio-ma-oss-mnt\",\"oss_path\":\"datasets/\","
                    + "\"mount_path\":\"/data\",\"access\":\"read_only\"}",
                Session.SessionResource.class);
    assertEquals("cn-beijing", oss.getRegion());
    assertEquals("agentstudio-ma-oss-mnt", oss.getBucket());
    assertEquals("datasets/", oss.getOssPath());
    assertEquals("/data", oss.getMountPath());

    // Historical built-in mounts predate provider; those fields stay null.
    Session.SessionResource legacy =
        AgentStudioJson.mapper()
            .readValue(
                "{\"id\":\"mount_2\",\"type\":\"memory_store\",\"memory_store_id\":\"memstore_1\","
                    + "\"mount_path\":\"/uploads/memory\"}",
                Session.SessionResource.class);
    assertNull(legacy.getProvider());
    assertNull(legacy.getEntityId());
    assertEquals("memstore_1", legacy.getMemoryStoreId());
    assertEquals("/uploads/memory", legacy.getMountPath());
  }

  // ======================== Event stream single pass ========================

  @Test
  void testStreamIsSinglePass() throws IOException {
    MockWebServer server = new MockWebServer();
    server.enqueue(
        new MockResponse()
            .setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"type\":\"session_status\"}\n\n"));
    server.start();
    SessionEvents events =
        new SessionEvents(server.url("/api/v1/agentstudio").toString(), null, "test-key");
    try (AgentStudioEventStream stream = events.stream("s1", 5000L)) {
      int seen = 0;
      for (Message ignored : stream) {
        seen++;
      }
      assertEquals(1, seen);
      assertThrows(IllegalStateException.class, stream::iterator);
    } finally {
      server.shutdown();
    }
  }

  // ======================== Bridge number fidelity ========================

  @Test
  void bridgeKeepsPrecisionOfGsonParsedNumbers() {
    // Gson parses JSON text into LazilyParsedNumber — the bridge must not truncate it to int.
    com.google.gson.JsonObject parsed =
        com.google.gson.JsonParser.parseString(
                "{\"ts\":1700000000000,\"id\":7600000000000000000,"
                    + "\"ratio\":0.5,\"small\":42,\"neg\":-12345678901}")
            .getAsJsonObject();
    JsonNode node =
        com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge.toJsonNode(parsed);
    assertEquals(1700000000000L, node.get("ts").asLong());
    assertEquals(new java.math.BigInteger("7600000000000000000"), node.get("id").bigIntegerValue());
    assertEquals(0.5, node.get("ratio").asDouble(), 0.0);
    assertEquals(42, node.get("small").asInt());
    assertEquals(-12345678901L, node.get("neg").asLong());
  }
}
