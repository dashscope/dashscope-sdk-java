/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.reactivex.Flowable;
import io.reactivex.processors.PublishProcessor;
import io.reactivex.subscribers.TestSubscriber;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Mirrors the Go anthropic-proxy's main_test.go coverage for the translation layer. */
public class AnthropicMessagesTest {

  private static AnthropicMessages.Parsed parse(String json) {
    return AnthropicMessages.toEnvelope(json, false);
  }

  private static String statusMessage(ValidationException e) {
    return e.getMessage();
  }

  private static String statusMessage2(ValidationException e) {
    return e.getMessage();
  }

  private static ValidationException errorOf(String json) {
    return assertThrows(ValidationException.class, () -> parse(json));
  }

  // ------------------------------------------------------------------
  // Request: field whitelist
  // ------------------------------------------------------------------

  @Test
  public void rejectsUnknownFields() {
    ValidationException e =
        errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"bogus\":1}");
    assertEquals("unknown messages field \"bogus\"", statusMessage2(e));
  }

  @Test
  public void rejectsUnsupportedSemanticFields() {
    ValidationException e =
        errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"cache_control\":{}}");
    assertEquals("unsupported messages field \"cache_control\"", statusMessage2(e));
  }

  @Test
  public void ignoresPlatformFields() {
    parse(
        "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"metadata\":{},\"extra_body\":{},"
            + "\"service_tier\":\"auto\",\"custom\":{},\"context_management\":{}}");
  }

  // ------------------------------------------------------------------
  // Request: scalar validation
  // ------------------------------------------------------------------

  @Test
  public void requiresNonEmptyModel() {
    ValidationException e =
        errorOf(
            "{\"model\":\"  \",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}");
    assertEquals("model must be a non-empty string", statusMessage2(e));
  }

  @Test
  public void maxTokensZeroOrMissingUsesRangeMessage() {
    assertEquals(
        "<400> InternalError.Algo.InvalidParameter: Range of max_tokens should be greater than 0",
        statusMessage(errorOf("{\"model\":\"m\",\"messages\":[]}")));
    assertEquals(
        "<400> InternalError.Algo.InvalidParameter: Range of max_tokens should be greater than 0",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":0,\"messages\":[]}")));
  }

  @Test
  public void maxTokensNegativeCarriesValue() {
    assertEquals(
        "-10 is lesser than the minimum of 0 - 'max_tokens'",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":-10,\"messages\":[]}")));
  }

  @Test
  public void temperatureRangeIsZeroToTwoExclusive() {
    assertEquals(
        "Temperature should be in [0.0, 2.0), got 2",
        statusMessage(
            errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"temperature\":2}")));
    assertEquals(
        "Temperature should be in [0.0, 2.0), got -0.1",
        statusMessage(
            errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"temperature\":-0.1}")));
  }

  @Test
  public void topPRangeIsZeroToOneInclusive() {
    assertEquals(
        "top_p should be in [0.0, 1.0], got 1.5",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"top_p\":1.5}")));
  }

  @Test
  public void topKTypeMismatchHasFieldSpecificMessage() {
    assertEquals(
        "Input should be a valid integer for field \"top_k\"",
        statusMessage(
            errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"top_k\":\"a\"}")));
    assertEquals(
        "Input should be a valid integer for field \"top_k\"",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"top_k\":1.5}")));
  }

  @Test
  public void topKNegativeRejected() {
    assertEquals(
        "Parameter top_k must be a non-negative integer, got -1",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],\"top_k\":-1}")));
  }

  @Test
  public void wrongFieldTypesCollapseToGenericMessage() {
    assertEquals(
        "Request body format invalid",
        statusMessage(errorOf("{\"model\":1,\"max_tokens\":1,\"messages\":[]}")));
    assertEquals(
        "Request body format invalid",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":{}}")));
  }

  @Test
  public void messagesRejectInvalidMaxTokensType() {
    for (String value : new String[] {"\"a\"", "1.5", "true", "{}", "[]"}) {
      for (boolean stream : new boolean[] {false, true}) {
        String body =
            "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],"
                + "\"max_tokens\":"
                + value
                + "}";
        ValidationException error =
            assertThrows(
                ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream), body);
        assertEquals("max_tokens must be an integer", statusMessage2(error), body);
        assertEquals(Integer.valueOf(400), error.getStatusCode(), body);
        assertEquals("InvalidParameter", error.getCode(), body);
      }
    }
  }

  // ------------------------------------------------------------------
  // Request: messages conversion
  // ------------------------------------------------------------------

  @Test
  public void emptyMessagesWithoutSystemRejected() {
    assertEquals(
        "[] is too short for messages",
        statusMessage(errorOf("{\"model\":\"m\",\"max_tokens\":1,\"messages\":[]}")));
  }

  @Test
  public void emptyMessagesWithSystemInjectsEmptyUserTurn() {
    AnthropicMessages.Parsed parsed =
        parse("{\"model\":\"m\",\"max_tokens\":1,\"system\":\"be nice\",\"messages\":[]}");
    JsonArray messages = parsed.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    assertEquals(2, messages.size());
    assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
    assertEquals("be nice", messages.get(0).getAsJsonObject().get("content").getAsString());
    assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());
    assertEquals("", messages.get(1).getAsJsonObject().get("content").getAsString());
  }

  @Test
  public void systemFieldAndSystemRoleMessagesMergeIntoOneLeadingSystem() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"top\",\"messages\":["
                + "{\"role\":\"system\",\"content\":[{\"type\":\"text\",\"text\":\"a\"},"
                + "{\"type\":\"text\",\"text\":\"b\"}]},"
                + "{\"role\":\"user\",\"content\":\"hi\"}]}");
    JsonArray messages = parsed.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    assertEquals(2, messages.size());
    assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
    assertEquals("top\n\na\n\nb", messages.get(0).getAsJsonObject().get("content").getAsString());
  }

  @Test
  public void toolUseAndToolResultExpandToOpenAiShapes() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":["
                + "{\"role\":\"user\",\"content\":\"weather?\"},"
                + "{\"role\":\"assistant\",\"content\":[{\"type\":\"text\",\"text\":\"let me check\"},"
                + "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"get_weather\","
                + "\"input\":{\"city\":\"hz\"}}]},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\","
                + "\"tool_use_id\":\"toolu_1\",\"content\":\"sunny\"}]}]}");
    JsonArray messages = parsed.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    assertEquals(3, messages.size());
    JsonObject assistant = messages.get(1).getAsJsonObject();
    assertEquals("assistant", assistant.get("role").getAsString());
    assertEquals("let me check", assistant.get("content").getAsString());
    JsonArray calls = assistant.getAsJsonArray("tool_calls");
    assertEquals(1, calls.size());
    assertEquals("toolu_1", calls.get(0).getAsJsonObject().get("id").getAsString());
    assertEquals(
        "get_weather",
        calls.get(0).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
    assertEquals(
        "{\"city\":\"hz\"}",
        calls.get(0).getAsJsonObject().getAsJsonObject("function").get("arguments").getAsString());
    JsonObject tool = messages.get(2).getAsJsonObject();
    assertEquals("tool", tool.get("role").getAsString());
    assertEquals("toolu_1", tool.get("tool_call_id").getAsString());
    assertEquals("sunny", tool.get("content").getAsString());
  }

  @Test
  public void thinkingHistoryIsPreservedOnlyForAssistantTurns() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,"
                + "\"system\":[{\"type\":\"thinking\",\"thinking\":\"ignored\"},{\"type\":\"text\",\"text\":\"system\"}],"
                + "\"messages\":[{\"role\":\"assistant\",\"content\":["
                + "{\"type\":\"thinking\",\"thinking\":\"first\\n  \"},"
                + "{\"type\":\"thinking\",\"thinking\":\"second\",\"signature\":\"opaque\"},"
                + "{\"type\":\"thinking\"},{\"type\":\"thinking\",\"thinking\":null},"
                + "{\"type\":\"thinking\",\"thinking\":{}},{\"type\":\"thinking\",\"thinking\":\"\"},"
                + "{\"type\":\"text\",\"text\":\"answer\"}]},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"ignored\"},"
                + "{\"type\":\"tool_result\",\"tool_use_id\":\"call_1\",\"content\":\"result\"}]},"
                + "{\"role\":\"assistant\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"only reasoning\"}]}]}");
    JsonArray messages = parsed.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    assertEquals(4, messages.size());
    JsonObject system = messages.get(0).getAsJsonObject();
    assertEquals("system", system.get("content").getAsString());
    assertFalse(system.has("reasoning_content"));
    JsonObject assistant = messages.get(1).getAsJsonObject();
    assertEquals("answer", assistant.get("content").getAsString());
    assertEquals("first\n  second", assistant.get("reasoning_content").getAsString());
    assertFalse(assistant.has("signature"));
    JsonObject tool = messages.get(2).getAsJsonObject();
    assertEquals("result", tool.get("content").getAsString());
    assertFalse(tool.has("reasoning_content"));
    assertEquals(
        "only reasoning", messages.get(3).getAsJsonObject().get("reasoning_content").getAsString());
    assertEquals("", messages.get(3).getAsJsonObject().get("content").getAsString());

    byte[] sessionKey = new byte[32];
    JsonObject encrypted =
        CmaasInterceptor.encryptEnvelope(parsed.envelope, sessionKey, "test-key");
    String encryptedReasoning =
        encrypted
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(1)
            .getAsJsonObject()
            .get("reasoning_content")
            .getAsString();
    assertFalse(encrypted.toString().contains("only reasoning"));
    assertEquals("first\n  second", ContentCrypto.decryptContent(encryptedReasoning, sessionKey));
  }

  @Test
  public void redactedThinkingIsNotReplayedAsPlaintext() {
    ValidationException error =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"assistant\","
                + "\"content\":[{\"type\":\"redacted_thinking\",\"data\":\"opaque\"}]}]}");
    assertTrue(statusMessage(error).contains("type \"redacted_thinking\" is not supported"));
  }

  @Test
  public void toolUseOnlyValidInAssistantMessages() {
    ValidationException e =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":"
                + "[{\"type\":\"tool_use\",\"id\":\"t\",\"name\":\"f\",\"input\":{}}]}]}");
    assertEquals(
        "messages[0].content[0] tool_use is only valid in assistant messages", statusMessage2(e));
  }

  @Test
  public void toolResultOnlyValidInUserMessages() {
    ValidationException e =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"assistant\",\"content\":"
                + "[{\"type\":\"tool_result\",\"tool_use_id\":\"t\",\"content\":\"x\"}]}]}");
    assertEquals(
        "messages[0].content[0] tool_result is only valid in user messages", statusMessage2(e));
  }

  @Test
  public void invalidImageSourceRejected() {
    ValidationException e =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":"
                + "[{\"type\":\"image\",\"source\":{}}]}]}");
    assertEquals(
        "messages[0].content[0].source.type must be base64; URL and file sources are not supported",
        statusMessage2(e));
  }

  @Test
  public void badRoleRejected() {
    ValidationException e =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"bot\",\"content\":\"x\"}]}");
    assertEquals(
        "messages[0].role must be one of ['user', 'assistant', 'system'], got \"bot\"",
        statusMessage2(e));
  }

  @Test
  public void documentTextSourceIsFlattenedWithTitle() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":"
                + "[{\"type\":\"document\",\"title\":\"Report\",\"source\":{\"type\":\"text\","
                + "\"media_type\":\"text/plain\",\"data\":\"body text\"}}]}]}");
    String content =
        parsed
            .envelope
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(0)
            .getAsJsonObject()
            .get("content")
            .getAsString();
    assertEquals("Document: Report\n\nbody text", content);
  }

  @Test
  public void documentPdfSourceRejected() {
    ValidationException e =
        errorOf(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":"
                + "[{\"type\":\"document\",\"source\":{\"type\":\"base64\",\"data\":\"...\"}}]}]}");
    assertEquals(
        "messages[0].content[0] document.source type \"base64\" is not supported (PDF documents"
            + " require text extraction unavailable in the proxy)",
        statusMessage2(e));
  }

  // ------------------------------------------------------------------
  // Request: tools / tool_choice / thinking / output_config
  // ------------------------------------------------------------------

  @Test
  public void toolsTranslateAndEmptySchemaNormalizes() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":\"x\"}],"
                + "\"tools\":[{\"name\":\"get_weather\",\"description\":\"d\"}]}");
    JsonArray tools = parsed.envelope.getAsJsonObject("parameters").getAsJsonArray("tools");
    JsonObject fn = tools.get(0).getAsJsonObject().getAsJsonObject("function");
    assertEquals("function", tools.get(0).getAsJsonObject().get("type").getAsString());
    assertEquals("get_weather", fn.get("name").getAsString());
    assertEquals("d", fn.get("description").getAsString());
    assertEquals("object", fn.getAsJsonObject("parameters").get("type").getAsString());
    assertTrue(fn.getAsJsonObject("parameters").has("properties"));
  }

  @Test
  public void toolMissingNameRejected() {
    assertEquals(
        "tools[0] missing name",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"tools\":[{\"description\":\"d\"}]}")));
  }

  @Test
  public void toolChoiceStringAndObjectForms() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                + "\"tool_choice\":\"any\"}");
    assertEquals(
        "required", parsed.envelope.getAsJsonObject("parameters").get("tool_choice").getAsString());

    parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                + "\"tools\":[{\"name\":\"f\"}],\"tool_choice\":{\"type\":\"tool\",\"name\":\"f\"}}");
    JsonObject choice =
        parsed.envelope.getAsJsonObject("parameters").getAsJsonObject("tool_choice");
    assertEquals("function", choice.get("type").getAsString());
    assertEquals("f", choice.getAsJsonObject("function").get("name").getAsString());

    assertEquals(
        "tool_choice string must be one of: auto, any, none",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"tool_choice\":\"calc\"}")));
    assertEquals(
        "tool_choice references tool \"ghost\" which is not in the tools list",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"tools\":[{\"name\":\"f\"}],"
                    + "\"tool_choice\":{\"type\":\"tool\",\"name\":\"ghost\"}}")));
  }

  @Test
  public void thinkingEnabledRequiresBudget() {
    assertEquals(
        "thinking.budget_tokens is required when thinking.type is \"enabled\"",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"thinking\":{\"type\":\"enabled\"}}")));
    assertEquals(
        "thinking.budget_tokens must be at least 1024 when thinking.type is \"enabled\", got 512",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":512}}")));
  }

  @Test
  public void thinkingEnabledSetsKwargsAndBudget() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                + "\"thinking\":{\"type\":\"enabled\",\"budget_tokens\":2048}}");
    JsonObject parameters = parsed.envelope.getAsJsonObject("parameters");
    assertEquals(2048, parameters.get("thinking_token_budget").getAsInt());
    JsonObject kwargs = parameters.getAsJsonObject("chat_template_kwargs");
    assertTrue(kwargs.get("thinking").getAsBoolean());
    assertTrue(kwargs.get("enable_thinking").getAsBoolean());
  }

  @Test
  public void adaptiveWithBudgetBecomesEnabledWithoutMinimum() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                + "\"thinking\":{\"type\":\"adaptive\",\"budget_tokens\":200}}");
    assertEquals(
        200, parsed.envelope.getAsJsonObject("parameters").get("thinking_token_budget").getAsInt());
  }

  @Test
  public void thinkingDisabledRejectsBudget() {
    assertEquals(
        "thinking.budget_tokens is not allowed when thinking.type is \"disabled\"",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                    + "\"thinking\":{\"type\":\"disabled\",\"budget_tokens\":1024}}")));
  }

  @Test
  public void messagesEffortForwarding() {
    String[][] cases = {
      {"", ""},
      {"\"reasoning_effort\":\"low\"", ""},
      {"\"reasoning_effort\":\"xhigh\"", ""},
      {"\"reasoning_effort\":\"ultra\"", ""},
      {"\"reasoning_effort\":{\"unexpected\":true}", ""},
      {"\"reasoning_effort\":7", ""},
      {"\"reasoning_effort\":true", ""},
      {"\"reasoning_effort\":null", ""},
      {"\"reasoning_effort\":\"none\",\"output_config\":{\"effort\":\"xhigh\"}", "xhigh"},
      {"\"reasoning_effort\":[],\"output_config\":{\"effort\":\"low\"}", "low"},
      {"\"reasoning_effort\":\"max\",\"output_config\":{\"effort\":\"low\"}", "low"},
      {"\"output_config\":{\"effort\":\"low\"}", "low"},
      {"\"output_config\":{\"effort\":\"medium\"}", "medium"},
      {"\"output_config\":{\"effort\":\"high\"}", "high"},
      {"\"output_config\":{\"effort\":\"xhigh\"}", "xhigh"},
      {"\"output_config\":{\"effort\":\"max\"}", "max"},
      {"\"output_config\":null", ""},
      {"\"output_config\":{}", ""},
      {"\"output_config\":{\"effort\":null}", ""},
      {"\"output_config\":{\"effort\":\"\"}", ""},
      {"\"reasoning_effort\":\"low\",\"output_config\":{\"effort\":\"\"}", ""}
    };
    for (String[] testCase : cases) {
      String body =
          "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]"
              + (testCase[0].isEmpty() ? "" : "," + testCase[0])
              + "}";
      for (boolean stream : new boolean[] {false, true}) {
        JsonObject parameters =
            AnthropicMessages.toEnvelope(body, stream).envelope.getAsJsonObject("parameters");
        assertFalse(parameters.has("chat_template_kwargs"), body);
        assertFalse(parameters.has("response_format"), body);
        assertEquals(stream, parameters.get("stream").getAsBoolean(), body);
        if (testCase[1].isEmpty()) {
          assertFalse(parameters.has("reasoning_effort"), body);
        } else {
          assertEquals(testCase[1], parameters.get("reasoning_effort").getAsString(), body);
        }
      }
    }
  }

  @Test
  public void outputConfigConvertsToResponseFormat() {
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"messages\":[],"
                + "\"reasoning_effort\":\"low\","
                + "\"output_config\":{\"effort\":\"xhigh\",\"format\":{\"type\":\"json_schema\",\"schema\":"
                + "{\"title\":\"Answer\",\"type\":\"object\"}}}}");
    JsonObject rf =
        parsed.envelope.getAsJsonObject("parameters").getAsJsonObject("response_format");
    assertEquals("json_schema", rf.get("type").getAsString());
    assertEquals("Answer", rf.getAsJsonObject("json_schema").get("name").getAsString());
    assertFalse(rf.getAsJsonObject("json_schema").get("strict").getAsBoolean());
    assertEquals(
        "xhigh",
        parsed.envelope.getAsJsonObject("parameters").get("reasoning_effort").getAsString());
  }

  @Test
  public void messagesRejectInvalidOutputEffort() {
    for (String effort :
        new String[] {
          "\"none\"", "\"minimal\"", "\"adaptive\"", "\"ultra\"", "{}", "7", "[]", "true"
        }) {
      String body =
          "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],"
              + "\"reasoning_effort\":\"low\",\"output_config\":{\"effort\":"
              + effort
              + "}}";
      for (boolean stream : new boolean[] {false, true}) {
        ValidationException error =
            assertThrows(
                ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream), body);
        assertTrue(statusMessage(error).contains("output_config.effort"), body);
      }
    }
  }

  @Test
  public void optionalPlatformFieldsNeverEnterEnvelope() {
    String base =
        "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    for (boolean stream : new boolean[] {false, true}) {
      JsonObject expected = AnthropicMessages.toEnvelope(base, stream).envelope;
      for (String field :
          new String[] {
            "safeguards",
            "diagnostics",
            "speed",
            "inference_geo",
            "thread",
            "output_format",
            "mcp_servers",
            "top_logprobs"
          }) {
        for (String value : new String[] {"null", "{}", "[]", "true", "2", "\"fast\""}) {
          JsonObject body = JsonParser.parseString(base).getAsJsonObject();
          body.add(field, JsonParser.parseString(value));
          assertEquals(
              expected,
              AnthropicMessages.toEnvelope(body.toString(), stream).envelope,
              field + "=" + value);
        }
      }
      for (String value : new String[] {"null", "\"container_id\"", "\"\""}) {
        JsonObject body = JsonParser.parseString(base).getAsJsonObject();
        body.add("container", JsonParser.parseString(value));
        assertEquals(expected, AnthropicMessages.toEnvelope(body.toString(), stream).envelope);
      }
    }
  }

  @Test
  public void containerRejectsConfigurationAndNonStringValues() {
    for (boolean stream : new boolean[] {false, true}) {
      for (String value : new String[] {"{}", "[]", "1", "false"}) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[],\"container\":" + value + "}";
        ValidationException error =
            assertThrows(
                ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream));
        assertEquals(
            "CMaaS does not support container configuration objects. Only string IDs and null are accepted and ignored.",
            statusMessage(error));
      }
    }
  }

  @Test
  public void outputFormatsPreserveSchemaRootsAndDefaultText() {
    for (boolean stream : new boolean[] {false, true}) {
      for (String format : new String[] {"null", "{\"type\":\"text\"}"}) {
        JsonObject parameters =
            AnthropicMessages.toEnvelope(
                    "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":"
                        + format
                        + "}}",
                    stream)
                .envelope
                .getAsJsonObject("parameters");
        assertFalse(parameters.has("response_format"));
      }
      for (String schema :
          new String[] {
            "{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"minItems\":1}",
            "{\"type\":\"string\",\"enum\":[\"marker\"]}",
            "{\"type\":\"integer\",\"enum\":[42]}",
            "{\"type\":\"number\",\"enum\":[1.5]}",
            "{\"type\":\"boolean\"}",
            "{\"type\":\"null\"}",
            "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}"
          }) {
        JsonObject responseFormat =
            AnthropicMessages.toEnvelope(
                    "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":{\"type\":\"json_schema\",\"schema\":"
                        + schema
                        + "}}}",
                    stream)
                .envelope
                .getAsJsonObject("parameters")
                .getAsJsonObject("response_format");
        JsonObject translated = responseFormat.getAsJsonObject("json_schema");
        assertEquals("json_schema", responseFormat.get("type").getAsString());
        assertEquals(JsonParser.parseString(schema), translated.get("schema"));
        assertEquals("output", translated.get("name").getAsString());
        assertFalse(translated.get("strict").getAsBoolean());
      }
      JsonObject objectFormat =
          AnthropicMessages.toEnvelope(
                  "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":{\"type\":\"json_object\"}}}",
                  stream)
              .envelope
              .getAsJsonObject("parameters")
              .getAsJsonObject("response_format");
      assertEquals(JsonParser.parseString("{\"type\":\"json_object\"}"), objectFormat);
    }
  }

  @Test
  public void outputFormatRequiresTypeAndSchema() {
    for (boolean stream : new boolean[] {false, true}) {
      for (String format :
          new String[] {
            "{}", "{\"schema\":{\"type\":\"integer\"}}", "{\"type\":\"\"}", "{\"type\":null}"
          }) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":"
                + format
                + "}}";
        assertEquals(
            "output_config.format.type is required",
            statusMessage(
                assertThrows(
                    ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream))));
      }
      for (String format : new String[] {"[]", "true", "{\"type\":3}"}) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":"
                + format
                + "}}";
        assertThrows(ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream));
      }
      for (String schema : new String[] {"", ",\"schema\":null"}) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":{\"type\":\"json_schema\""
                + schema
                + "}}}";
        assertEquals(
            "output_config.format.schema is required when type is json_schema",
            statusMessage(
                assertThrows(
                    ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream))));
      }
    }
    assertEquals(
        "unsupported output_config.format.type \"xml\" (must be text, json_object, or json_schema)",
        statusMessage(
            errorOf(
                "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"output_config\":{\"format\":{\"type\":\"xml\"}}}")));
  }

  // ------------------------------------------------------------------
  // Response mapping
  // ------------------------------------------------------------------

  private static JsonObject envelopeResponse(String content, String finishReason) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "assistant");
    if (content != null) {
      message.addProperty("content", content);
    }
    JsonObject choice = new JsonObject();
    choice.add("message", message);
    if (finishReason != null) {
      choice.addProperty("finish_reason", finishReason);
    }
    JsonArray choices = new JsonArray();
    choices.add(choice);
    JsonObject output = new JsonObject();
    output.add("choices", choices);
    JsonObject envelope = new JsonObject();
    envelope.addProperty("request_id", "req-1");
    envelope.add("output", output);
    return envelope;
  }

  @Test
  public void nonStreamMapsTextAndUsage() {
    JsonObject envelope = envelopeResponse("cached response", "stop");
    JsonObject usage = new JsonObject();
    usage.addProperty("input_tokens", 306);
    usage.addProperty("output_tokens", 12);
    JsonObject details = new JsonObject();
    details.addProperty("cached_tokens", 192);
    usage.add("prompt_tokens_details", details);
    envelope.add("usage", usage);

    JsonObject resp = AnthropicMessages.toMessage(envelope, "served-model", false);
    assertEquals("msg_req-1", resp.get("id").getAsString());
    assertEquals("message", resp.get("type").getAsString());
    assertEquals("assistant", resp.get("role").getAsString());
    assertEquals("served-model", resp.get("model").getAsString());
    assertEquals("end_turn", resp.get("stop_reason").getAsString());
    JsonObject u = resp.getAsJsonObject("usage");
    assertEquals(114, u.get("input_tokens").getAsInt());
    assertEquals(12, u.get("output_tokens").getAsInt());
    assertEquals(192, u.get("cache_read_input_tokens").getAsInt());
    assertEquals(0, u.get("cache_creation_input_tokens").getAsInt());
    JsonArray content = resp.getAsJsonArray("content");
    assertEquals(1, content.size());
    assertEquals("text", content.get(0).getAsJsonObject().get("type").getAsString());
    assertEquals("cached response", content.get(0).getAsJsonObject().get("text").getAsString());
  }

  @Test
  public void nonStreamMapsMatchedStopSequence() {
    JsonObject envelope = envelopeResponse("ABC", "stop");
    envelope
        .getAsJsonObject("output")
        .getAsJsonArray("choices")
        .get(0)
        .getAsJsonObject()
        .addProperty("matched_stop", "STOP");
    JsonObject resp = AnthropicMessages.toMessage(envelope, "m", false);
    assertEquals("stop_sequence", resp.get("stop_reason").getAsString());
    assertEquals("STOP", resp.get("stop_sequence").getAsString());
  }

  @Test
  public void matchedStopTokenIdStaysEndTurn() {
    JsonObject envelope = envelopeResponse("ABC", "stop");
    envelope
        .getAsJsonObject("output")
        .getAsJsonArray("choices")
        .get(0)
        .getAsJsonObject()
        .addProperty("matched_stop", 109266);
    JsonObject resp = AnthropicMessages.toMessage(envelope, "m", false);
    assertEquals("end_turn", resp.get("stop_reason").getAsString());
    assertTrue(resp.get("stop_sequence").isJsonNull());
  }

  @Test
  public void nonStreamingThinkingCanBeReplayed() {
    JsonObject envelope = envelopeResponse("answer", "stop");
    envelope
        .getAsJsonObject("output")
        .getAsJsonArray("choices")
        .get(0)
        .getAsJsonObject()
        .getAsJsonObject("message")
        .addProperty("reasoning_content", "plan\n  ");
    JsonObject resp = AnthropicMessages.toMessage(envelope, "m", false);
    JsonArray content = resp.getAsJsonArray("content");
    assertEquals("thinking", content.get(0).getAsJsonObject().get("type").getAsString());
    assertEquals("plan\n  ", content.get(0).getAsJsonObject().get("thinking").getAsString());
    assertEquals("", content.get(0).getAsJsonObject().get("signature").getAsString());
    assertEquals("text", content.get(1).getAsJsonObject().get("type").getAsString());
    JsonObject replayed =
        parse(
                "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"assistant\",\"content\":"
                    + content
                    + "}]}")
            .envelope
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(0)
            .getAsJsonObject();
    assertEquals("plan\n  ", replayed.get("reasoning_content").getAsString());
    assertEquals("answer", replayed.get("content").getAsString());
  }

  @Test
  public void toolCallsBecomeToolUseBlocks() {
    JsonObject envelope = envelopeResponse(null, "tool_calls");
    JsonObject fn = new JsonObject();
    fn.addProperty("name", "get_weather");
    fn.addProperty("arguments", "{\"city\":\"hz\"}");
    JsonObject call = new JsonObject();
    call.addProperty("id", "call_1");
    call.addProperty("type", "function");
    call.add("function", fn);
    JsonArray calls = new JsonArray();
    calls.add(call);
    envelope
        .getAsJsonObject("output")
        .getAsJsonArray("choices")
        .get(0)
        .getAsJsonObject()
        .getAsJsonObject("message")
        .add("tool_calls", calls);
    JsonObject resp = AnthropicMessages.toMessage(envelope, "m", false);
    assertEquals("tool_use", resp.get("stop_reason").getAsString());
    JsonObject block = resp.getAsJsonArray("content").get(0).getAsJsonObject();
    assertEquals("tool_use", block.get("type").getAsString());
    assertEquals("call_1", block.get("id").getAsString());
    assertEquals("get_weather", block.get("name").getAsString());
    assertEquals("hz", block.getAsJsonObject("input").get("city").getAsString());
  }

  @Test
  public void toolChoiceNoneStripsToolCalls() {
    JsonObject envelope = envelopeResponse(null, "tool_calls");
    JsonObject fn = new JsonObject();
    fn.addProperty("name", "f");
    fn.addProperty("arguments", "{}");
    JsonObject call = new JsonObject();
    call.addProperty("id", "c1");
    call.add("function", fn);
    JsonArray calls = new JsonArray();
    calls.add(call);
    envelope
        .getAsJsonObject("output")
        .getAsJsonArray("choices")
        .get(0)
        .getAsJsonObject()
        .getAsJsonObject("message")
        .add("tool_calls", calls);
    JsonObject resp = AnthropicMessages.toMessage(envelope, "m", true);
    // Tool blocks are stripped from content; the finish_reason mapping stays Go-parity tool_use.
    assertEquals("tool_use", resp.get("stop_reason").getAsString());
    assertEquals(1, resp.getAsJsonArray("content").size());
    assertEquals(
        "text", resp.getAsJsonArray("content").get(0).getAsJsonObject().get("type").getAsString());
  }

  // ------------------------------------------------------------------
  // Streaming
  // ------------------------------------------------------------------

  private static String chunk(String deltaJson, String finishReason, String usageJson) {
    JsonObject choice = new JsonObject();
    choice.add("delta", JsonParser.parseString(deltaJson));
    if (finishReason != null) {
      choice.addProperty("finish_reason", finishReason);
    }
    JsonArray choices = new JsonArray();
    choices.add(choice);
    JsonObject output = new JsonObject();
    output.add("choices", choices);
    JsonObject frame = new JsonObject();
    frame.addProperty("request_id", "req-stream");
    frame.add("output", output);
    if (usageJson != null) {
      frame.add("usage", JsonParser.parseString(usageJson));
    }
    return frame.toString();
  }

  @Test
  public void streamEmitsOrderedBlockEvents() {
    List<String> frames = new ArrayList<>();
    AnthropicMessages.toEventStream(
            Flowable.just(
                chunk("{\"reasoning_content\":\"plan\"}", null, null),
                chunk("{\"content\":\"checking\"}", null, null),
                chunk(toolDelta(0, null, null, "{\"city\":"), null, null),
                chunk("{\"content\":\"...\"}", null, null),
                chunk(
                    "{\"tool_calls\":[{\"index\":0,\"id\":\"toolu_1\",\"function\":"
                        + "{\"name\":\"get_weather\"}}]}",
                    null,
                    null),
                chunk(
                    "{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"hz\\\"}\"}}]}",
                    null,
                    null),
                chunk(
                    "{}",
                    "tool_calls",
                    "{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5}")),
            "served-model",
            false)
        .blockingForEach(frames::add);

    String body = String.join("", frames);
    List<StreamBlock> blocks = collectStreamBlocks(frames);
    // An unnamed tool reserves its position; later text cannot jump ahead of it.
    assertEquals(4, blocks.size());
    assertEquals("checking", blocks.get(1).data.toString());
    assertEquals("{\"city\":\"hz\"}", blocks.get(2).data.toString());
    assertEquals("...", blocks.get(3).data.toString());
    assertTrue(body.contains("\"type\":\"thinking_delta\""));
    assertTrue(body.contains("\"thinking\":\"plan\""));
    assertTrue(body.contains("\"text\":\"checking\""));
    assertTrue(body.contains("\"type\":\"tool_use\""));
    assertTrue(body.contains("\"id\":\"toolu_1\""));
    assertTrue(body.contains("\"partial_json\":\"{\\\"city\\\":\""));
    assertTrue(body.contains("\"stop_reason\":\"tool_use\""));
    assertTrue(body.contains("\"output_tokens\":3"));
    assertTrue(body.contains("event: message_stop"));
    assertTrue(body.indexOf("thinking_delta") < body.indexOf("text_delta"));
    assertTrue(body.indexOf("text_delta") < body.indexOf("\"type\":\"tool_use\""));
    // message_start is first and carries a msg_ id plus zeroed usage.
    assertTrue(frames.get(0).startsWith("event: message_start\n"));
    assertTrue(frames.get(0).contains("\"output_tokens\":0"));
  }

  private static JsonObject streamPayload(String frame) {
    String[] lines = frame.trim().split("\n");
    assertEquals(2, lines.length);
    assertTrue(lines[0].startsWith("event: "));
    assertTrue(lines[1].startsWith("data: "));
    JsonObject event = JsonParser.parseString(lines[1].substring(6)).getAsJsonObject();
    assertEquals(lines[0].substring(7), event.get("type").getAsString());
    return event;
  }

  private static final class StreamBlock {
    final JsonObject start;
    final StringBuilder data = new StringBuilder();
    boolean signed;

    StreamBlock(JsonObject start) {
      this.start = start;
    }
  }

  private static List<StreamBlock> collectStreamBlocks(List<String> frames) {
    assertEquals("message_start", streamPayload(frames.get(0)).get("type").getAsString());
    assertEquals(
        "message_stop", streamPayload(frames.get(frames.size() - 1)).get("type").getAsString());
    Map<Integer, StreamBlock> blocks = new LinkedHashMap<>();
    Set<Integer> active = new HashSet<>();
    int nextStopIndex = 0;
    for (String frame : frames) {
      JsonObject event = streamPayload(frame);
      String type = event.get("type").getAsString();
      if ("content_block_start".equals(type)) {
        int index = event.get("index").getAsInt();
        assertTrue(active.isEmpty(), "close the current block before starting another");
        JsonObject content = event.getAsJsonObject("content_block");
        assertEquals(blocks.size(), index, "started block indices must be contiguous");
        assertFalse(blocks.containsKey(index), "block index was reused");
        blocks.put(index, new StreamBlock(content));
        active.add(index);
      } else if ("content_block_delta".equals(type)) {
        int index = event.get("index").getAsInt();
        assertTrue(active.contains(index), "delta targets a closed or unstarted block");
        StreamBlock block = blocks.get(index);
        String kind = block.start.get("type").getAsString();
        JsonObject delta = event.getAsJsonObject("delta");
        assertFalse(block.signed, "signature_delta must be the last delta");
        if ("signature_delta".equals(delta.get("type").getAsString())) {
          assertEquals("thinking", kind);
          assertEquals("", delta.get("signature").getAsString());
          block.signed = true;
        } else {
          String field = "tool_use".equals(kind) ? "partial_json" : kind;
          block.data.append(delta.get(field).getAsString());
        }
      } else if ("content_block_stop".equals(type)) {
        int index = event.get("index").getAsInt();
        assertEquals(nextStopIndex++, index, "blocks must stop in message order");
        assertTrue(active.remove(index), "stop targets a closed or unstarted block");
        StreamBlock block = blocks.get(index);
        assertEquals("thinking".equals(block.start.get("type").getAsString()), block.signed);
      } else if ("message_delta".equals(type)) {
        assertTrue(active.isEmpty(), "message completion must follow every block stop");
      } else if ("error".equals(type)) {
        throw new AssertionError("unexpected stream error: " + event);
      }
    }
    assertTrue(active.isEmpty(), "all content blocks must be stopped");
    return new ArrayList<>(blocks.values());
  }

  private static String toolDelta(int index, String id, String name, String arguments) {
    JsonObject function = new JsonObject();
    if (name != null) {
      function.addProperty("name", name);
    }
    if (arguments != null) {
      function.addProperty("arguments", arguments);
    }
    JsonObject call = new JsonObject();
    call.addProperty("index", index);
    if (id != null) {
      call.addProperty("id", id);
    }
    call.add("function", function);
    JsonArray calls = new JsonArray();
    calls.add(call);
    JsonObject delta = new JsonObject();
    delta.add("tool_calls", calls);
    return delta.toString();
  }

  @Test
  public void streamClosesThinkingBeforeTextWithoutWaitingForCompletion() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> subscriber =
        AnthropicMessages.toEventStream(upstream, "m", false).test();
    upstream.onNext(chunk("{\"reasoning_content\":\"plan\"}", null, null));
    upstream.onNext(chunk("{\"content\":\"answer\"}", null, null));
    List<String> types = new ArrayList<>();
    for (String frame : subscriber.values()) {
      types.add(streamPayload(frame).get("type").getAsString());
    }
    assertEquals(
        Arrays.asList(
            "message_start",
            "content_block_start",
            "content_block_delta",
            "content_block_delta", // The thinking signature comes immediately before its stop.
            "content_block_stop",
            "content_block_start",
            "content_block_delta"),
        types);
    assertEquals(
        "signature_delta",
        streamPayload(subscriber.values().get(3))
            .getAsJsonObject("delta")
            .get("type")
            .getAsString());
    assertEquals(0, streamPayload(subscriber.values().get(4)).get("index").getAsInt());
    upstream.onComplete();
    subscriber.assertComplete().assertNoErrors();
    assertEquals(2, collectStreamBlocks(subscriber.values()).size());
  }

  @Test
  public void streamKeepsInterleavedToolArgumentsAndClosesBlocksInOrder() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> subscriber =
        AnthropicMessages.toEventStream(upstream, "m", false).test();
    upstream.onNext(chunk("{\"reasoning_content\":\"plan\"}", null, null));
    upstream.onNext(chunk(toolDelta(0, "call_weather", "get_weather", "{\"city\":"), null, null));
    upstream.onNext(chunk("{\"content\":\"checking\"}", null, null));
    upstream.onNext(chunk(toolDelta(7, "call_time", "get_time", "{\"zone\":"), null, null));
    upstream.onNext(chunk(toolDelta(0, null, null, "\"hz\"}"), null, null));
    upstream.onNext(chunk(toolDelta(7, null, null, "\"Asia/Shanghai\"}"), "tool_calls", null));
    assertEquals(
        1, countOccurrences(String.join("", subscriber.values()), "event: content_block_stop"));
    upstream.onComplete();
    subscriber.assertComplete().assertNoErrors();
    List<StreamBlock> blocks = collectStreamBlocks(subscriber.values());
    assertEquals(4, blocks.size());
    assertEquals("{\"city\":\"hz\"}", blocks.get(1).data.toString());
    assertEquals("checking", blocks.get(2).data.toString());
    assertEquals("{\"zone\":\"Asia/Shanghai\"}", blocks.get(3).data.toString());
  }

  @Test
  public void streamMetadataOnlyToolFragmentDoesNotSplitText() {
    List<String> frames =
        AnthropicMessages.toEventStream(
                Flowable.just(
                    chunk(toolDelta(0, null, "get_weather", "{\"city\":"), null, null),
                    chunk("{\"content\":\"checking\"}", null, null),
                    chunk(toolDelta(0, "late_backend_id", "get_weather", null), null, null),
                    chunk("{\"content\":\"...\"}", null, null),
                    chunk(toolDelta(0, null, null, "\"hz\"}"), "tool_calls", null)),
                "m",
                false)
            .toList()
            .blockingGet();
    List<StreamBlock> blocks = collectStreamBlocks(frames);
    assertEquals(2, blocks.size());
    assertTrue(blocks.get(0).start.get("id").getAsString().startsWith("toolu_"));
    assertEquals("get_weather", blocks.get(0).start.get("name").getAsString());
    assertEquals("{\"city\":\"hz\"}", blocks.get(0).data.toString());
    assertEquals("checking...", blocks.get(1).data.toString());
  }

  @Test
  public void streamErrorDoesNotFinalizeUnfinishedTools() {
    String body =
        String.join(
            "",
            AnthropicMessages.toEventStream(
                    Flowable.just(
                            chunk("{\"reasoning_content\":\"plan\"}", null, null),
                            chunk(
                                toolDelta(0, "call_weather", "get_weather", "{\"city\":"),
                                null,
                                null),
                            chunk("{\"content\":\"partial\"}", null, null))
                        .concatWith(Flowable.error(CmaasErrors.of("upstream disconnected"))),
                    "m",
                    false)
                .toList()
                .blockingGet());
    assertEquals(1, countOccurrences(body, "event: content_block_stop"));
    assertTrue(body.contains("event: error"));
    assertTrue(body.contains("upstream disconnected"));
    assertFalse(body.contains("event: message_delta"));
    assertFalse(body.contains("event: message_stop"));
  }

  @Test
  public void streamMissingToolNameFailsWithoutFinalizingTools() {
    for (String name : Arrays.asList(null, "", " \t")) {
      String body =
          String.join(
              "",
              AnthropicMessages.toEventStream(
                      Flowable.just(
                          chunk(toolDelta(0, "call_weather", "get_weather", "{}"), null, null),
                          chunk(toolDelta(7, "bad_call", name, "{}"), null, null),
                          chunk("{\"content\":\"independent text\"}", "tool_calls", null)),
                      "m",
                      false)
                  .toList()
                  .blockingGet());
      assertTrue(body.contains("index 7 is missing a non-empty name"));
      assertFalse(body.contains("independent text"), "do not flush queued text after failure");
      assertFalse(body.contains("bad_call"));
      assertFalse(body.contains("event: content_block_stop"));
      assertFalse(body.contains("event: message_stop"));
    }
  }

  @Test
  public void streamEmptyToolFragmentsDoNotSplitOrdinaryText() {
    List<String> frames =
        AnthropicMessages.toEventStream(
                Flowable.just(
                    chunk("{\"content\":\"checking\"}", null, null),
                    chunk(toolDelta(0, null, null, ""), null, null),
                    chunk("{\"content\":\"...\"}", "stop", null)),
                "m",
                false)
            .toList()
            .blockingGet();
    List<StreamBlock> blocks = collectStreamBlocks(frames);
    assertEquals(1, blocks.size());
    assertEquals("checking...", blocks.get(0).data.toString());
    assertTrue(String.join("", frames).contains("\"stop_reason\":\"end_turn\""));
  }

  @Test
  public void streamCancellationDoesNotFinalizeTools() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> subscriber =
        AnthropicMessages.toEventStream(upstream, "m", false).take(3).test();
    upstream.onNext(chunk(toolDelta(0, "call_weather", "get_weather", "{}"), null, null));
    subscriber.assertComplete().assertNoErrors().assertValueCount(3);
    assertFalse(upstream.hasSubscribers());
    assertFalse(String.join("", subscriber.values()).contains("event: content_block_stop"));
  }

  @Test
  public void streamOpenFailureSurfacesAsOnErrorWithoutFrames() {
    List<String> frames = new ArrayList<>();
    List<Throwable> errors = new ArrayList<>();
    AnthropicMessages.toEventStream(
            Flowable.error(CmaasErrors.of(401, "", "bad key", "req-9")), "m", false)
        .subscribe(frames::add, errors::add);
    assertEquals(1, errors.size());
    assertTrue(frames.isEmpty());
  }

  @Test
  public void midStreamFailureEmitsErrorEventThenCompletes() {
    List<String> frames = new ArrayList<>();
    List<Throwable> errors = new ArrayList<>();
    AnthropicMessages.toEventStream(
            Flowable.just(chunk("{\"content\":\"partial\"}", null, null))
                .concatWith(Flowable.error(CmaasErrors.of(401, "", "bad key", "req-9"))),
            "m",
            false)
        .subscribe(frames::add, errors::add);
    assertTrue(errors.isEmpty());
    String body = String.join("", frames);
    assertTrue(body.contains("event: message_start"));
    assertTrue(body.contains("event: content_block_start"));
    assertTrue(body.contains("event: error"));
    assertTrue(body.contains("\"type\":\"InvalidApiKey\""));
    assertTrue(body.contains("\"request_id\":\"req-9\""));
    assertFalse(body.contains("message_stop"));
  }

  @Test
  public void streamCacheUsageLandsInMessageDelta() {
    List<String> frames = new ArrayList<>();
    AnthropicMessages.toEventStream(
            Flowable.just(
                chunk(
                    "{}",
                    "stop",
                    "{\"input_tokens\":306,\"output_tokens\":12,"
                        + "\"prompt_tokens_details\":{\"cached_tokens\":192}}")),
            "m",
            false)
        .blockingForEach(frames::add);
    String delta =
        frames.stream().filter(f -> f.startsWith("event: message_delta")).findFirst().get();
    assertTrue(delta.contains("\"input_tokens\":114"));
    assertTrue(delta.contains("\"output_tokens\":12"));
    assertTrue(delta.contains("\"cache_read_input_tokens\":192"));
  }

  @Test
  public void streamUsageOnlyFinalFrameLandsInMessageDelta() {
    // include_usage makes the gateway send a final frame that carries only usage and no
    // choices; dropping that frame would zero out the message_delta usage.
    JsonObject usageOnly = new JsonObject();
    usageOnly.addProperty("request_id", "req-stream");
    usageOnly.add("output", new JsonObject());
    usageOnly.add(
        "usage",
        JsonParser.parseString("{\"input_tokens\":5,\"output_tokens\":9,\"total_tokens\":14}"));

    List<String> frames = new ArrayList<>();
    AnthropicMessages.toEventStream(
            Flowable.just(chunk("{\"content\":\"hi\"}", "stop", null), usageOnly.toString()),
            "m",
            false)
        .blockingForEach(frames::add);

    String delta =
        frames.stream().filter(f -> f.startsWith("event: message_delta")).findFirst().get();
    assertTrue(delta.contains("\"input_tokens\":5"));
    assertTrue(delta.contains("\"output_tokens\":9"));
  }

  // ------------------------------------------------------------------
  // Error mapping
  // ------------------------------------------------------------------

  @Test
  public void errorEnvelopeContract() {
    assertEquals(400, AnthropicMessages.errorStatus(new ValidationException("bad")));
    String json = AnthropicMessages.errorJson(new ValidationException("bad"), "req-1");
    JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
    assertEquals("error", parsed.get("type").getAsString());
    assertEquals("InvalidParameter", parsed.getAsJsonObject("error").get("type").getAsString());
    assertEquals("bad", parsed.getAsJsonObject("error").get("message").getAsString());
    assertEquals("msg_req-1", parsed.get("id").getAsString());
    assertEquals("req-1", parsed.get("request_id").getAsString());

    assertEquals(500, AnthropicMessages.errorStatus(CmaasErrors.of("boom")));
    assertTrue(
        AnthropicMessages.errorJson(CmaasErrors.of("boom"), "r")
            .contains("\"type\":\"api_error\""));
    assertTrue(
        AnthropicMessages.errorJson(CmaasErrors.of(401, "", "bad key", ""), "r")
            .contains("\"type\":\"InvalidApiKey\""));
  }

  private static int countOccurrences(String haystack, String needle) {
    int count = 0;
    for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
      count++;
    }
    return count;
  }

  @Test
  public void toolReferencesExpandDefinitionsAndPreserveMixedHistory() {
    String tools =
        "[{\"name\":\"find_tools\",\"input_schema\":{}},"
            + "{\"name\":\"get_weather\",\"description\":\"Weather lookup\",\"input_schema\":{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\",\"enum\":[\"Hangzhou\",\"Beijing\"]}},\"required\":[\"city\"]}},"
            + "{\"name\":\"get_time\",\"input_schema\":{}},"
            + "{\"name\":\"unreferenced\",\"input_schema\":{},\"defer_loading\":true}]";
    for (boolean stream : new boolean[] {false, true}) {
      for (boolean withImage : new boolean[] {false, true}) {
        String image =
            withImage
                ? ",{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/png\",\"data\":\"eA==\"}}"
                : "";
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"tools\":"
                + tools
                + ",\"messages\":["
                + "{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"find-1\",\"name\":\"find_tools\",\"input\":{\"query\":\"weather\"}}]},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"find-1\",\"content\":[{\"type\":\"text\",\"text\":\"before\"},"
                + "{\"type\":\"tool_reference\",\"tool_name\":\"get_weather\",\"cache_control\":{\"type\":\"ephemeral\"}}"
                + image
                + ",{\"type\":\"tool_reference\",\"tool_name\":\"get_time\"},{\"type\":\"text\",\"text\":\"after\"}]}]},"
                + "{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":\"weather-1\",\"name\":\"get_weather\",\"input\":{\"city\":\"Hangzhou\"}}]},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"weather-1\",\"content\":\"sunny\"}]}]}";
        JsonObject envelope = AnthropicMessages.toEnvelope(body, stream).envelope;
        JsonArray translatedTools = envelope.getAsJsonObject("parameters").getAsJsonArray("tools");
        assertEquals(4, translatedTools.size());
        assertEquals(
            "unreferenced",
            translatedTools
                .get(3)
                .getAsJsonObject()
                .getAsJsonObject("function")
                .get("name")
                .getAsString());
        JsonObject weather = translatedTools.get(1).getAsJsonObject().getAsJsonObject("function");
        JsonObject clock = translatedTools.get(2).getAsJsonObject().getAsJsonObject("function");
        assertEquals(
            JsonParser.parseString(tools)
                .getAsJsonArray()
                .get(1)
                .getAsJsonObject()
                .get("input_schema"),
            weather.get("parameters"));
        JsonArray messages = envelope.getAsJsonObject("input").getAsJsonArray("messages");
        assertEquals(4, messages.size());
        JsonObject result = messages.get(1).getAsJsonObject();
        assertEquals("tool", result.get("role").getAsString());
        assertEquals("find-1", result.get("tool_call_id").getAsString());
        if (withImage) {
          JsonArray parts = result.getAsJsonArray("content");
          assertEquals(5, parts.size());
          assertEquals("before", parts.get(0).getAsJsonObject().get("text").getAsString());
          assertEquals(
              weather,
              JsonParser.parseString(parts.get(1).getAsJsonObject().get("text").getAsString()));
          assertEquals(
              "data:image/png;base64,eA==",
              parts.get(2).getAsJsonObject().getAsJsonObject("image_url").get("url").getAsString());
          assertEquals(
              clock,
              JsonParser.parseString(parts.get(3).getAsJsonObject().get("text").getAsString()));
          assertEquals("after", parts.get(4).getAsJsonObject().get("text").getAsString());
        } else {
          assertEquals(
              "before\n" + weather + "\n\n" + clock + "\nafter",
              result.get("content").getAsString());
        }
        JsonObject call =
            messages.get(2).getAsJsonObject().getAsJsonArray("tool_calls").get(0).getAsJsonObject();
        assertEquals("weather-1", call.get("id").getAsString());
        assertEquals("get_weather", call.getAsJsonObject("function").get("name").getAsString());
        assertEquals(
            JsonParser.parseString("{\"city\":\"Hangzhou\"}"),
            JsonParser.parseString(
                call.getAsJsonObject("function").get("arguments").getAsString()));
        assertEquals(
            "weather-1", messages.get(3).getAsJsonObject().get("tool_call_id").getAsString());
        assertEquals("sunny", messages.get(3).getAsJsonObject().get("content").getAsString());
        assertFalse(envelope.toString().contains("cache_control"));
        assertFalse(envelope.toString().contains("defer_loading"));
      }
    }
  }

  @Test
  public void invalidToolReferencesRespectLocationAndValidationOrder() {
    String reference =
        "[{\"type\":\"tool_result\",\"tool_use_id\":\"find-1\",\"content\":[{\"type\":\"tool_reference\",\"tool_name\":\"lookup\"}]}]";
    String misplaced = "[{\"type\":\"tool_reference\",\"tool_name\":\"lookup\"}]";
    String[][] cases = {
      {misplaced, "[]", "-1", "place it inside tool_result.content"},
      {"[{\"type\":\"other\"}]", "{}", "-1", "type \"other\" is not supported"},
      {"\"test\"", "{}", "-1", "top_k must be a non-negative integer"},
      {reference, "[{\"name\":\"lookup\"},{}]", "1", "tools[1] missing name"},
      {reference, "{}", "-1", "tools must be an array"},
      {misplaced, "{}", "1", "place it inside tool_result.content"},
      {"\"test\"", "{}", "1", "tools must be an array"},
      {reference, "null", "1", "tool_name \"lookup\" has no matching definition in tools"},
      {reference, "[{\"name\":\" lookup \"}]", "1", "has no matching definition in tools"},
      {
        "[{\"type\":\"document\",\"source\":{\"type\":\"content\",\"content\":" + misplaced + "}}]",
        "[{\"name\":\"lookup\"}]",
        "1",
        "type \"tool_reference\" is not supported"
      }
    };
    for (boolean stream : new boolean[] {false, true}) {
      for (String[] test : cases) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":"
                + test[0]
                + "}],\"tools\":"
                + test[1]
                + ",\"top_k\":"
                + test[2]
                + "}";
        ValidationException error =
            assertThrows(
                ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream));
        assertTrue(statusMessage(error).contains(test[3]), statusMessage(error));
        assertEquals(Integer.valueOf(400), error.getStatusCode());
        assertEquals("InvalidParameter", error.getCode());
      }
      for (String name :
          new String[] {
            "",
            ",\"tool_name\":null",
            ",\"tool_name\":3",
            ",\"tool_name\":\"\"",
            ",\"tool_name\":\" \"",
            ",\"tool_name\":[]"
          }) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"find-1\",\"content\":[{\"type\":\"tool_reference\""
                + name
                + "}]}]}]}";
        assertEquals(
            "messages[0].content[0].content[0].tool_name must be a non-empty string",
            statusMessage(
                assertThrows(
                    ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream))));
      }
      for (String role : new String[] {"assistant", "system"}) {
        String body =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\""
                + role
                + "\",\"content\":"
                + reference
                + "}],\"tools\":{}}";
        assertEquals(
            "messages[0].content[0] tool_result is only valid in user messages",
            statusMessage(
                assertThrows(
                    ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream))));
      }
    }
  }

  @Test
  public void toolResultDocumentsPreserveTextAndRejectNonPlainSources() {
    for (boolean stream : new boolean[] {false, true}) {
      String body =
          "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"read-1\",\"content\":["
              + "{\"type\":\"text\",\"text\":\"before:\"},{\"type\":\"document\",\"title\":\"Record\",\"source\":{\"type\":\"text\",\"media_type\":\"text/plain\",\"data\":\"line 1\\nline 2\"}},"
              + "{\"type\":\"text\",\"text\":\":after\"}]}]}]}";
      JsonObject tool =
          AnthropicMessages.toEnvelope(body, stream)
              .envelope
              .getAsJsonObject("input")
              .getAsJsonArray("messages")
              .get(0)
              .getAsJsonObject();
      assertEquals("tool", tool.get("role").getAsString());
      assertEquals("read-1", tool.get("tool_call_id").getAsString());
      assertEquals(
          "before:Document: Record\n\nline 1\nline 2:after", tool.get("content").getAsString());
      for (String source :
          new String[] {
            "{\"type\":\"content\",\"content\":\"text\"}",
            "{\"type\":\"url\"}",
            "{\"type\":\"base64\"}",
            "{\"type\":\"file\"}",
            "{\"type\":\"text\",\"media_type\":\"application/pdf\",\"data\":\"abc\"}",
            "{\"type\":\"text\",\"media_type\":\"text/plain\",\"data\":null}",
            "{\"type\":\"text\",\"data\":\"abc\"}",
            "{\"type\":\"text\",\"media_type\":\"text/plain\",\"data\":3}",
            "null",
            "{}"
          }) {
        String invalid =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"read-1\",\"content\":[{\"type\":\"document\",\"source\":"
                + source
                + "}]}]}]}";
        assertEquals(
            "messages[0].content[0].content[0].source must be a text/plain document with type text and string data",
            statusMessage(
                assertThrows(
                    ValidationException.class,
                    () -> AnthropicMessages.toEnvelope(invalid, stream))));
      }
      for (String type : new String[] {"document", "search_result", "tool_reference", "image"}) {
        String nested =
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"document\",\"source\":{\"type\":\"content\",\"content\":[{\"type\":\""
                + type
                + "\"}]}}]}]}";
        assertTrue(
            statusMessage(
                    assertThrows(
                        ValidationException.class,
                        () -> AnthropicMessages.toEnvelope(nested, stream)))
                .contains("supports only text blocks"));
      }
    }
  }

  @Test
  public void searchResultsPreserveSuppliedDataAndMixedContentOrder() {
    String[] fields = {
      "\"source\":\"kb://record\",\"title\":\"Record\",\"content\":[{\"type\":\"text\",\"text\":\"first\"},{\"type\":\"text\",\"text\":\"second\"}]",
      "\"content\":[{\"type\":\"text\",\"text\":\"\"},{\"type\":\"text\",\"text\":\"record\"}]",
      "\"source\":null,\"title\":123,\"content\":\"record\"",
      "\"source\":\"kb://record\"",
      ""
    };
    for (boolean stream : new boolean[] {false, true}) {
      for (String data : fields) {
        for (String settings :
            new String[] {
              "",
              ",\"citations\":{\"enabled\":false}",
              ",\"citations\":{\"enabled\":true},\"cache_control\":{\"type\":\"ephemeral\"}"
            }) {
          String result =
              "{\"type\":\"search_result\"" + (data.isEmpty() ? "" : "," + data) + settings + "}";
          String body =
              "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"read-1\",\"content\":[{\"type\":\"text\",\"text\":\"before\"},"
                  + result
                  + ",{\"type\":\"text\",\"text\":\"after\"}]}]}]}";
          JsonObject tool =
              AnthropicMessages.toEnvelope(body, stream)
                  .envelope
                  .getAsJsonObject("input")
                  .getAsJsonArray("messages")
                  .get(0)
                  .getAsJsonObject();
          assertEquals("read-1", tool.get("tool_call_id").getAsString());
          String[] lines = tool.get("content").getAsString().split("\n");
          assertEquals(3, lines.length);
          assertEquals("before", lines[0]);
          assertEquals(JsonParser.parseString("{" + data + "}"), JsonParser.parseString(lines[1]));
          assertEquals("after", lines[2]);
        }
      }
      String body =
          "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"search_result\"}]}]}";
      assertEquals(
          "messages[0].content[0] type \"search_result\" is not supported",
          statusMessage(
              assertThrows(
                  ValidationException.class, () -> AnthropicMessages.toEnvelope(body, stream))));
    }
  }

  @Test
  public void mcpToolsetsAreSkippedWithoutDroppingLocalTools() {
    for (boolean stream : new boolean[] {false, true}) {
      String body =
          "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"tools\":[{\"name\":\"lookup\"},"
              + "{\"type\":\"mcp_toolset\",\"mcp_server_name\":\"docs\"},{\"name\":\"summarize\"}]}";
      JsonArray tools =
          AnthropicMessages.toEnvelope(body, stream)
              .envelope
              .getAsJsonObject("parameters")
              .getAsJsonArray("tools");
      assertEquals(2, tools.size());
      assertEquals(
          "lookup",
          tools.get(0).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
      assertEquals(
          "summarize",
          tools.get(1).getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
      String invalid =
          "{\"model\":\"m\",\"max_tokens\":1,\"system\":\"s\",\"tools\":[{\"type\":\"mcp_toolset\"},{}]}";
      assertEquals(
          "tools[1] missing name",
          statusMessage(
              assertThrows(
                  ValidationException.class, () -> AnthropicMessages.toEnvelope(invalid, stream))));
    }
  }

  @Test
  public void inlineImagesPreserveOrderAndToolResultIdentity() {
    String image =
        "{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/avif\",\"data\":\"eA==\"}}";
    String content =
        "[{\"type\":\"text\",\"text\":\"before\"},"
            + image
            + ",{\"type\":\"text\",\"text\":\"after\"},"
            + image
            + "]";
    AnthropicMessages.Parsed parsed =
        parse(
            "{\"model\":\"m\",\"max_tokens\":1,\"messages\":["
                + "{\"role\":\"user\",\"content\":"
                + content
                + "},"
                + "{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":\"t1\",\"content\":"
                + content
                + "}]}]}");
    JsonArray messages = parsed.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    assertEquals(2, messages.size());
    JsonObject tool = messages.get(1).getAsJsonObject();
    assertEquals("tool", tool.get("role").getAsString());
    assertEquals("t1", tool.get("tool_call_id").getAsString());
    for (com.google.gson.JsonElement message : messages) {
      JsonArray parts = message.getAsJsonObject().getAsJsonArray("content");
      assertEquals(4, parts.size());
      assertEquals("before", parts.get(0).getAsJsonObject().get("text").getAsString());
      assertEquals(
          "data:image/avif;base64,eA==",
          parts.get(1).getAsJsonObject().getAsJsonObject("image_url").get("url").getAsString());
      assertEquals("after", parts.get(2).getAsJsonObject().get("text").getAsString());
    }
    JsonObject encrypted =
        EncryptedInferenceTransformer.encryptEnvelope(parsed.envelope, new byte[32], "key");
    assertFalse(encrypted.toString().contains("data:image/"));
    String ciphertext =
        encrypted
            .getAsJsonObject("input")
            .getAsJsonArray("messages")
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("content")
            .get(1)
            .getAsJsonObject()
            .getAsJsonObject("image_url")
            .get("url")
            .getAsString();
    assertEquals(
        "data:image/avif;base64,eA==", ImageOffloadTest.decryptImage(ciphertext, new byte[32]));
  }

  @Test
  public void imagesAreRejectedInTextOnlyFieldsAndUnsupportedSources() {
    String image =
        "{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":\"image/png\",\"data\":\"eA==\"}}";
    assertThrows(
        ValidationException.class,
        () ->
            parse("{\"model\":\"m\",\"max_tokens\":1,\"system\":[" + image + "],\"messages\":[]}"));
    assertThrows(
        ValidationException.class,
        () ->
            parse(
                "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"document\",\"source\":{\"type\":\"content\",\"content\":["
                    + image
                    + "]}}]}]}"));
    for (String type : new String[] {"url", "file"}) {
      String block =
          "{\"type\":\"image\",\"source\":{\"type\":\""
              + type
              + "\",\"url\":\"http://localhost/private\"}}";
      assertThrows(
          ValidationException.class,
          () ->
              parse(
                  "{\"model\":\"m\",\"max_tokens\":1,\"messages\":[{\"role\":\"user\",\"content\":["
                      + block
                      + "]}]}"));
    }
  }
}
