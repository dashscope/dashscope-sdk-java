// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.responses.ResponsesSupport;
import com.alibaba.dashscope.shared.Deprecation;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.responses.ResponseTools.WebSearchTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Consolidated types.responses tests: wire parsing, tool serialization and create-body building.
 */
class ResponsesTypesTest {
  @Test
  void tenOutputItemTypesParse() throws Exception {
    String[] wires = {
      "{\"type\":\"message\",\"role\":\"assistant\",\"content\":[{\"type\":\"output_text\",\"text\":\"hi\"}]}",
      "{\"type\":\"reasoning\",\"summary\":[{\"type\":\"summary_text\",\"text\":\"s\"}],\"encrypted_content\":\"enc\"}",
      "{\"type\":\"function_call\",\"name\":\"f\",\"arguments\":\"{}\",\"call_id\":\"c1\"}",
      "{\"type\":\"web_search_call\",\"action\":{\"type\":\"search\",\"query\":\"q\"}}",
      "{\"type\":\"code_interpreter_call\",\"code\":\"print(1)\",\"container_id\":\"ct\",\"outputs\":[{\"type\":\"logs\",\"logs\":\"1\"}]}",
      "{\"type\":\"web_extractor_call\",\"goal\":\"g\",\"output\":\"o\",\"urls\":[\"https://x\"]}",
      "{\"type\":\"web_search_image_call\",\"name\":\"web_search_image\",\"arguments\":\"{}\",\"output\":\"o\"}",
      "{\"type\":\"image_search_call\",\"name\":\"image_search\",\"arguments\":\"{}\",\"output\":\"o\"}",
      "{\"type\":\"mcp_call\",\"server_label\":\"srv\",\"name\":\"t\",\"arguments\":\"{}\",\"output\":\"o\"}",
      "{\"type\":\"file_search_call\",\"queries\":[\"q\"],\"results\":[{\"file_id\":\"f1\"}]}"
    };
    for (String wire : wires) {
      ResponseOutputItem item = JsonSupport.mapper().readValue(wire, ResponseOutputItem.class);
      assertNotNull(item.getType());
    }
    ResponseOutputItem fc = JsonSupport.mapper().readValue(wires[2], ResponseOutputItem.class);
    assertEquals("c1", fc.getCallId());
    ResponseOutputItem msg = JsonSupport.mapper().readValue(wires[0], ResponseOutputItem.class);
    assertEquals("hi", msg.getContent().get(0).getText());
  }

  @Test
  void unknownFieldsSurvive() throws Exception {
    ResponseOutputItem item =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"message\",\"future_field\":{\"a\":1}}", ResponseOutputItem.class);
    assertNotNull(item.getExtra().get("future_field"));
  }

  @Test
  void twoUsageGenerationsCoexist() throws Exception {
    // 旧代 cached_tokens + 新代 cache_write_tokens(+details) + 会话缓存 cache_creation*
    String wire =
        "{\"input_tokens\":10,\"output_tokens\":5,\"total_tokens\":15,"
            + "\"input_tokens_details\":{\"cached_tokens\":4,\"cache_write_tokens\":3,"
            + "\"cache_write_tokens_details\":{\"ttl_1h_tokens\":1,\"ttl_5m_tokens\":2},"
            + "\"cache_creation_input_tokens\":2,"
            + "\"cache_creation\":{\"ephemeral_5m_input_tokens\":2,\"cache_type\":\"ephemeral\"}},"
            + "\"output_tokens_details\":{\"reasoning_tokens\":3}}";
    ResponseUsage usage = JsonSupport.mapper().readValue(wire, ResponseUsage.class);
    assertEquals(4, usage.getInputTokensDetails().getCachedTokens());
    assertEquals(3, usage.getInputTokensDetails().getCacheWriteTokens());
    assertEquals(1, usage.getInputTokensDetails().getCacheWriteTokensDetails().getTtl1hTokens());
    assertEquals(2, usage.getInputTokensDetails().getCacheCreationInputTokens());
    assertEquals(3, usage.getOutputTokensDetails().getReasoningTokens());
  }

  @Test
  void toolUsageCountsParse() throws Exception {
    ToolUsage tu =
        JsonSupport.mapper()
            .readValue(
                "{\"web_search\":{\"num_requests\":2},\"pdf_page_parser\":{\"num_requests\":1,\"count\":5}}",
                ToolUsage.class);
    assertEquals(2, tu.getWebSearch().getNumRequests());
    assertEquals(Long.valueOf(5), tu.getPdfPageParser().getCount());
    // 空对象 {} 合法（无工具运行）
    assertNotNull(JsonSupport.mapper().readValue("{}", ToolUsage.class));
  }

  @Test
  void outputTextConcatenatesMessageBlocksOnly() throws Exception {
    String wire =
        "{\"id\":\"resp_1\",\"object\":\"response\",\"created_at\":1760000000,"
            + "\"status\":\"completed\",\"model\":\"qwen-plus\",\"output\":["
            + "{\"type\":\"reasoning\",\"summary\":[{\"text\":\"think\"}]},"
            + "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"},{\"type\":\"output_text\",\"text\":\""
            + " world\"},{\"type\":\"refusal\",\"text\":\"no\"}]},"
            + "{\"type\":\"function_call\",\"name\":\"f\"}]}";
    StoredResponse r = JsonSupport.mapper().readValue(wire, StoredResponse.class);
    assertEquals("Hello world", r.outputText());
    assertEquals(Long.valueOf(1760000000L), r.getCreatedAt());
    assertEquals("completed", r.getStatus());
  }

  @Test
  void reasoningAndPromptCacheOptionsEchoDeserialize() throws Exception {
    // 网关在 200 响应里回显请求侧配置对象（含 summary:null 与未知字段）
    String wire =
        "{\"id\":\"resp_1\",\"status\":\"completed\","
            + "\"reasoning\":{\"effort\":\"none\",\"summary\":null,\"future_field\":1},"
            + "\"prompt_cache_options\":{\"mode\":\"explicit\",\"ttl\":\"1h\"}}";
    StoredResponse r = JsonSupport.mapper().readValue(wire, StoredResponse.class);
    assertEquals("none", r.getReasoning().getEffort());
    assertNull(r.getReasoning().getSummary());
    assertEquals("explicit", r.getPromptCacheOptions().getMode());
    assertEquals("1h", r.getPromptCacheOptions().getTtl());
  }

  @Test
  void deletedHasNoObjectField() throws Exception {
    ResponseDeleted d =
        JsonSupport.mapper()
            .readValue("{\"id\":\"resp_1\",\"deleted\":true}", ResponseDeleted.class);
    assertTrue(d.isDeleted());
    // 类上不存在 object 属性（与 conversations 的 deleted 不同）
    assertThrows(NoSuchMethodException.class, () -> ResponseDeleted.class.getMethod("getObject"));
  }

  @Test
  void streamEventPermissive() throws Exception {
    ResponseStreamEvent e =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"response.output_text.delta\",\"sequence_number\":3,\"delta\":\"Hi\","
                    + "\"item_id\":\"msg_1\",\"output_index\":0,\"content_index\":0}",
                ResponseStreamEvent.class);
    assertEquals("Hi", e.getDelta());
    assertEquals(Integer.valueOf(3), e.getSequenceNumber());
    ResponseStreamEvent terminal =
        JsonSupport.mapper()
            .readValue(
                "{\"type\":\"response.completed\",\"response\":{\"id\":\"resp_1\",\"status\":\"completed\"}}",
                ResponseStreamEvent.class);
    assertEquals("resp_1", terminal.getResponse().getId());
    // 未知事件类型宽容保留
    ResponseStreamEvent unknown =
        JsonSupport.mapper()
            .readValue("{\"type\":\"response.future\",\"new_field\":1}", ResponseStreamEvent.class);
    assertEquals("response.future", unknown.getType());
    assertNotNull(unknown.getExtra().get("new_field"));
  }

  @Test
  void inputItemParses() throws Exception {
    InputItem item =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"user\",\"status\":\"completed\","
                    + "\"content\":[{\"type\":\"input_text\",\"text\":\"hi\"}]}",
                InputItem.class);
    assertEquals("msg_1", item.getId());
    assertEquals("hi", item.getContent().get(0).getText());
  }

  @Test
  void toolsSerializeToWireShape() {
    ObjectMapper m = JsonSupport.mapper();
    assertEquals(
        "{\"type\":\"web_search\"}", m.valueToTree(WebSearchTool.builder().build()).toString());
    JsonNode fn =
        m.valueToTree(
            FunctionTool.builder()
                .name("get_weather")
                .description("d")
                .parameters(Collections.singletonMap("type", "object"))
                .strict(true)
                .build());
    assertEquals("function", fn.path("type").asText());
    assertEquals("get_weather", fn.path("name").asText());
    assertEquals(true, fn.path("strict").asBoolean());
    JsonNode fs =
        m.valueToTree(
            FileSearchTool.builder().vectorStoreIds(Arrays.asList("vs1")).maxNumResults(5).build());
    assertEquals("vs1", fs.path("vector_store_ids").get(0).asText());
    assertEquals(5, fs.path("max_num_results").asInt());
    JsonNode mcp =
        m.valueToTree(
            McpTool.builder()
                .serverLabel("srv")
                .serverUrl("https://mcp")
                .serverProtocol("sse")
                .headers(Collections.singletonMap("Authorization", "Bearer x"))
                .build());
    assertEquals("srv", mcp.path("server_label").asText());
    assertEquals("sse", mcp.path("server_protocol").asText());
    // null 字段不上线
    assertFalse(m.valueToTree(Reasoning.builder().effort("xhigh").build()).has("summary"));
    assertEquals(
        "xhigh",
        m.valueToTree(Reasoning.builder().effort("xhigh").build()).path("effort").asText());
    // 未知 effort 档位透传（不硬校验）
    assertEquals(
        "future_tier",
        m.valueToTree(Reasoning.builder().effort("future_tier").build()).path("effort").asText());
    assertEquals(
        "document_parsing",
        m.valueToTree(OcrOptions.builder().task("document_parsing").build()).path("task").asText());
    assertEquals(
        "explicit",
        m.valueToTree(PromptCacheOptions.builder().mode("explicit").ttl("1h").build())
            .path("mode")
            .asText());
  }

  private static ResponseCreateParams.Builder base() {
    return ResponseCreateParams.builder().model("qwen-plus").input("hi");
  }

  @Test
  void flatBodyShape() {
    ObjectNode body =
        ResponsesSupport.buildBody(
            base()
                .instructions("sys")
                .previousResponseId("resp_0")
                .store(true)
                .temperature(0.7)
                .topP(0.9)
                .maxOutputTokens(1024)
                .parallelToolCalls(false)
                .toolChoice("auto")
                .reasoning(Reasoning.builder().effort("high").build())
                .promptCacheOptions(PromptCacheOptions.builder().mode("explicit").ttl("1h").build())
                .ocrOptions(OcrOptions.builder().task("document_parsing").build())
                .text(
                    Collections.singletonMap(
                        "format", Collections.singletonMap("type", "json_object")))
                .tools(Arrays.asList(WebSearchTool.builder().build()))
                .build(),
            false);
    assertEquals("qwen-plus", body.path("model").asText());
    assertEquals("hi", body.path("input").asText());
    assertEquals(false, body.path("stream").asBoolean());
    assertEquals("resp_0", body.path("previous_response_id").asText());
    assertEquals("auto", body.path("tool_choice").asText());
    assertEquals("high", body.path("reasoning").path("effort").asText());
    assertEquals("explicit", body.path("prompt_cache_options").path("mode").asText());
    assertEquals("document_parsing", body.path("ocr_options").path("task").asText());
    assertEquals("web_search", body.path("tools").get(0).path("type").asText());
    assertFalse(body.has("session_cache")); // 头参数不进 body
    assertFalse(body.has("metadata")); // 未列出参数不透传
  }

  @Test
  void streamTrueAlwaysWritten() {
    assertTrue(ResponsesSupport.buildBody(base().build(), true).path("stream").asBoolean());
  }

  @Test
  void inputItemsPassThroughUnknownFields() {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("type", "message");
    item.put("role", "user");
    item.put("content", Arrays.asList(Collections.singletonMap("type", "input_text")));
    item.put("future_field", "keep");
    ObjectNode body = ResponsesSupport.buildBody(base().input(Arrays.asList(item)).build(), false);
    assertEquals("keep", body.path("input").get(0).path("future_field").asText());
  }

  @Test
  void mutualExclusionAndRequiredFields() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ResponsesSupport.buildBody(
                base().previousResponseId("r").conversation("c").build(), false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ResponsesSupport.buildBody(ResponseCreateParams.builder().input("hi").build(), false));
    assertThrows(
        IllegalArgumentException.class,
        () -> ResponsesSupport.buildBody(ResponseCreateParams.builder().model("m").build(), false));
  }

  @Test
  void functionCallOutputMustFollowMatchingCall() {
    Map<String, Object> call = new LinkedHashMap<>();
    call.put("type", "function_call");
    call.put("call_id", "c1");
    call.put("name", "f");
    call.put("arguments", "{}");
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("type", "function_call_output");
    out.put("call_id", "c1");
    out.put("output", "42");
    // 合法：紧跟
    ResponsesSupport.buildBody(base().input(Arrays.asList(call, out)).build(), false);
    // 非法：output 在首位
    assertThrows(
        IllegalArgumentException.class,
        () -> ResponsesSupport.buildBody(base().input(Arrays.asList(out, call)).build(), false));
    // 非法：call_id 不匹配
    Map<String, Object> out2 = new LinkedHashMap<>(out);
    out2.put("call_id", "c2");
    assertThrows(
        IllegalArgumentException.class,
        () -> ResponsesSupport.buildBody(base().input(Arrays.asList(call, out2)).build(), false));
  }

  @Test
  void sessionCacheHeaderStates() {
    assertEquals(
        "enable",
        ResponsesSupport.withSessionCache(RequestOptions.NONE, true)
            .getHeaders()
            .get("x-dashscope-session-cache"));
    assertEquals(
        "disable",
        ResponsesSupport.withSessionCache(RequestOptions.NONE, false)
            .getHeaders()
            .get("x-dashscope-session-cache"));
    assertFalse(
        ResponsesSupport.withSessionCache(RequestOptions.NONE, null)
            .getHeaders()
            .containsKey("x-dashscope-session-cache"));
  }

  @Test
  void enableThinkingWarnsOnceAndStillSends() {
    Deprecation.resetForTest();
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    PrintStream old = System.err;
    System.setErr(new PrintStream(buf, true));
    ObjectNode b1;
    ObjectNode b2;
    try {
      b1 = ResponsesSupport.buildBody(base().enableThinking(true).build(), false);
      b2 = ResponsesSupport.buildBody(base().enableThinking(false).build(), false);
    } finally {
      System.setErr(old);
    }
    assertTrue(b1.path("enable_thinking").asBoolean());
    assertFalse(b2.path("enable_thinking").asBoolean());
    assertEquals(1, buf.toString().split("enable_thinking is deprecated", -1).length - 1);
  }
}
