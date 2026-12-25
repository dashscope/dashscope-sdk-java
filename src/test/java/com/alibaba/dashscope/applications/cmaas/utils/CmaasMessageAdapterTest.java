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

package com.alibaba.dashscope.applications.cmaas.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.ImageURL;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentBase;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentImageURL;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentText;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

public class CmaasMessageAdapterTest {

  @Test
  public void textAndMetadataRoundTripThroughRegisteredAdapter() {
    String input =
        "{\"role\":\"tool\",\"content\":\"answer <ok>\",\"name\":\"lookup\","
            + "\"partial\":false,\"reasoning_content\":\"thought\",\"tool_call_id\":\"call-1\","
            + "\"tool_calls\":[{\"index\":1,\"id\":\"call-2\",\"type\":\"function\","
            + "\"function\":{\"name\":\"lookup\",\"arguments\":\"{}\"}}]}";

    Message message = Json.gson().fromJson(input, Message.class);
    assertEquals("tool", message.getRole());
    assertEquals("answer <ok>", message.getContent());
    assertNull(message.getContents());
    assertEquals("lookup", message.getName());
    assertEquals(Boolean.FALSE, message.getPartial());
    assertEquals("thought", message.getReasoningContent());
    assertEquals("call-1", message.getToolCallId());
    assertEquals(Integer.valueOf(1), message.getToolCalls().get(0).getIndex());
    assertEquals("lookup", message.getToolCalls().get(0).getFunction().getName());
    assertEquals("{}", message.getToolCalls().get(0).getFunction().getArguments());
    assertEquals(JsonParser.parseString(input), Json.gson().toJsonTree(message));
  }

  @Test
  public void multimodalRoundTripPreservesDetailAndNumericCacheTtl() {
    String input =
        "{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"describe\","
            + "\"cache_control\":{\"type\":\"ephemeral\",\"ttl\":3600,\"unknown\":\"drop\"},"
            + "\"image_url\":{\"url\":\"conflicting\"},\"unknown\":\"drop\"},"
            + "{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.com/image.png\","
            + "\"detail\":\"high\",\"unknown\":\"drop\"},\"text\":\"conflicting\","
            + "\"cache_control\":{\"type\":\"ephemeral\"},\"unknown\":\"drop\"}]}";
    String expected =
        "{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"describe\","
            + "\"cache_control\":{\"type\":\"ephemeral\",\"ttl\":\"3600\"}},"
            + "{\"type\":\"image_url\",\"image_url\":{\"url\":\"https://example.com/image.png\","
            + "\"detail\":\"high\"}}]}";

    Message message = Json.gson().fromJson(input, Message.class);
    assertNull(message.getContent());
    assertEquals(2, message.getContents().size());
    assertTrue(message.getContents().get(0) instanceof MessageContentText);
    assertTrue(message.getContents().get(1) instanceof MessageContentImageURL);
    MessageContentText text = (MessageContentText) message.getContents().get(0);
    assertEquals("describe", text.getText());
    assertEquals("ephemeral", text.getCacheControl().getType());
    assertEquals("3600", text.getCacheControl().getTtl());
    MessageContentImageURL image = (MessageContentImageURL) message.getContents().get(1);
    assertEquals("https://example.com/image.png", image.getImageURL().getUrl());
    assertEquals("high", image.getImageURL().getDetail());
    assertEquals(JsonParser.parseString(expected), Json.gson().toJsonTree(message));

    Message restored = Json.gson().fromJson(Json.gson().toJson(message), Message.class);
    assertEquals(
        "3600", ((MessageContentText) restored.getContents().get(0)).getCacheControl().getTtl());
    assertEquals(
        "high", ((MessageContentImageURL) restored.getContents().get(1)).getImageURL().getDetail());
  }

  @Test
  public void numericCacheTtlUsesIntegralValuesWithoutRewritingStrings() {
    for (String ttl : Arrays.asList("3600", "3600.0", "3.6e3", "3600.9", "\"3600.0\"", "\"1h\"")) {
      String expected = "\"1h\"".equals(ttl) ? "1h" : "\"3600.0\"".equals(ttl) ? "3600.0" : "3600";
      JsonObject input =
          JsonParser.parseString(
                  "{\"content\":[{\"type\":\"text\",\"text\":\"hi\","
                      + "\"cache_control\":{\"type\":\"ephemeral\",\"ttl\":"
                      + ttl
                      + "}}]}")
              .getAsJsonObject();
      JsonObject original = input.deepCopy();
      Message message = Json.gson().fromJson(input, Message.class);
      assertEquals(
          expected, ((MessageContentText) message.getContents().get(0)).getCacheControl().getTtl());
      assertEquals(original, input);
      JsonObject cache =
          Json.gson()
              .toJsonTree(message)
              .getAsJsonObject()
              .getAsJsonArray("content")
              .get(0)
              .getAsJsonObject()
              .getAsJsonObject("cache_control");
      assertEquals(expected, cache.get("ttl").getAsString());
    }
  }

  @Test
  public void readingContentPartDoesNotMutateNumericCacheTtlInOriginalTree() {
    JsonObject input =
        JsonParser.parseString(
                "{\"type\":\"text\",\"text\":\"hi\","
                    + "\"cache_control\":{\"type\":\"ephemeral\",\"ttl\":3600.9}}")
            .getAsJsonObject();
    JsonObject original = input.deepCopy();

    MessageContentText text =
        (MessageContentText) Json.gson().fromJson(input, MessageContentBase.class);

    assertEquals("3600", text.getCacheControl().getTtl());
    assertEquals(original, input);
    assertTrue(input.getAsJsonObject("cache_control").get("ttl").getAsJsonPrimitive().isNumber());
    assertEquals("3600.9", input.getAsJsonObject("cache_control").get("ttl").getAsString());
  }

  @Test
  public void readingFiltersNonFunctionCallsAndIgnoresNonnumericIndices() {
    String input =
        "{\"tool_calls\":[{\"index\":0,\"type\":\"custom\",\"id\":\"drop\"},"
            + "{\"index\":\"7\",\"id\":\"first\"},"
            + "{\"index\":2.9,\"type\":null,\"id\":\"second\"},"
            + "{\"index\":3,\"type\":\"function\",\"id\":\"third\"}]}";
    Message message = Json.gson().fromJson(input, Message.class);
    assertEquals(3, message.getToolCalls().size());
    assertEquals("first", message.getToolCalls().get(0).getId());
    assertNull(message.getToolCalls().get(0).getIndex());
    assertEquals(Integer.valueOf(2), message.getToolCalls().get(1).getIndex());
    assertEquals(Integer.valueOf(3), message.getToolCalls().get(2).getIndex());
    for (ToolCallFunction call : message.getToolCalls()) {
      assertEquals("function", call.getType());
    }
    assertFalse(Json.gson().toJson(message).contains("drop"));
    assertTrue(
        Json.gson()
            .fromJson("{\"tool_calls\":[{\"type\":\"custom\"}]}", Message.class)
            .getToolCalls()
            .isEmpty());
  }

  @Test
  public void toolDeltasPreserveIndexAndAcceptMissingOrNullFunctionFields() {
    String input =
        "{\"tool_calls\":[{\"index\":0,\"id\":\"call-0\",\"type\":null,"
            + "\"function\":{\"name\":null,\"arguments\":null}},"
            + "{\"index\":1,\"function\":{\"arguments\":\"{\"}},"
            + "{\"index\":2,\"type\":\"function\",\"function\":{\"name\":\"lookup\"}},"
            + "{\"index\":3,\"type\":null,\"function\":null}]}";
    String expected =
        "{\"tool_calls\":[{\"index\":0,\"id\":\"call-0\",\"type\":\"function\",\"function\":{}},"
            + "{\"index\":1,\"type\":\"function\",\"function\":{\"arguments\":\"{\"}},"
            + "{\"index\":2,\"type\":\"function\",\"function\":{\"name\":\"lookup\"}},"
            + "{\"index\":3,\"type\":\"function\"}]}";

    Message message = Json.gson().fromJson(input, Message.class);
    List<ToolCallFunction> calls = message.getToolCalls();
    for (int i = 0; i < calls.size(); i++) {
      assertEquals(Integer.valueOf(i), calls.get(i).getIndex());
      assertEquals("function", calls.get(i).getType());
    }
    assertNull(calls.get(0).getFunction().getName());
    assertNull(calls.get(0).getFunction().getArguments());
    assertNull(calls.get(1).getFunction().getName());
    assertEquals("{", calls.get(1).getFunction().getArguments());
    assertEquals("lookup", calls.get(2).getFunction().getName());
    assertNull(calls.get(2).getFunction().getArguments());
    assertNull(calls.get(3).getFunction());
    assertEquals(JsonParser.parseString(expected), Json.gson().toJsonTree(message));

    Message restored = Json.gson().fromJson(Json.gson().toJson(message), Message.class);
    assertEquals(Integer.valueOf(0), restored.getToolCalls().get(0).getIndex());
    assertNull(restored.getToolCalls().get(0).getFunction().getName());
    assertNull(restored.getToolCalls().get(0).getFunction().getArguments());
  }

  @Test
  public void writingToolDeltaDefaultsNullTypeWithoutMutatingIt() {
    ToolCallFunction call = new ToolCallFunction();
    call.setIndex(4);
    call.setType(null);
    call.setFunction(call.new CallFunction());
    Message message = Message.builder().toolCalls(Collections.singletonList(call)).build();

    assertEquals(
        JsonParser.parseString(
            "{\"tool_calls\":[{\"index\":4,\"type\":\"function\",\"function\":{}}]}"),
        Json.gson().toJsonTree(message));
    assertNull(call.getType());
  }

  @Test
  public void multimodalContentWinsAndIsWrittenOnlyOnceEvenWhenEmpty() {
    List<MessageContentBase> populated =
        Arrays.asList(
            MessageContentText.builder()
                .text("visible")
                .cacheControl(
                    MessageContentText.CacheControl.builder().type("ephemeral").ttl("1h").build())
                .build(),
            MessageContentImageURL.builder()
                .imageURL(ImageURL.builder().url("https://example.com/a.png").detail("low").build())
                .build());
    for (List<MessageContentBase> parts :
        Arrays.asList(populated, Collections.<MessageContentBase>emptyList())) {
      Message message = Message.builder().content("ignored").contents(parts).build();
      String wire = Json.gson().toJson(message);
      JsonObject node = JsonParser.parseString(wire).getAsJsonObject();
      assertEquals(1, wire.split("\"content\":", -1).length - 1);
      assertFalse(wire.contains("ignored"));
      assertFalse(node.has("contents"));
      assertTrue(node.get("content").isJsonArray());
      assertEquals(parts.size(), node.getAsJsonArray("content").size());
      Message restored = Json.gson().fromJson(wire, Message.class);
      assertNull(restored.getContent());
      assertEquals(parts.size(), restored.getContents().size());
    }
  }

  @Test
  public void nullMessagesAndNullFieldsUseGsonDefaults() {
    assertNull(Json.gson().fromJson("null", Message.class));
    assertEquals("null", Json.gson().toJson((Message) null, Message.class));
    assertEquals("null", Json.gson().toJson((Message) null));
    assertEquals("{}", Json.gson().toJson(new Message()));
    Message message =
        Json.gson()
            .fromJson(
                "{\"content\":null,\"name\":null,\"partial\":null,\"reasoning_content\":null,"
                    + "\"tool_call_id\":null,\"tool_calls\":null}",
                Message.class);
    assertNull(message.getContent());
    assertNull(message.getContents());
    assertNull(message.getToolCalls());
    assertEquals("{}", Json.gson().toJson(message));
  }

  @Test
  public void readingJsonTreesDoesNotMutateTheOriginalRequest() {
    for (String content :
        Arrays.asList("\"plaintext\"", "[{\"type\":\"text\",\"text\":\"plaintext\"}]")) {
      JsonObject input =
          JsonParser.parseString(
                  "{\"content\":"
                      + content
                      + ",\"tool_calls\":[{\"type\":null,"
                      + "\"function\":{\"arguments\":\"{\"}}]}")
              .getAsJsonObject();
      JsonObject original = input.deepCopy();
      for (int i = 0; i < 2; i++) {
        Message message = Json.gson().fromJson(input, Message.class);
        assertEquals(original, input);
        assertEquals("function", message.getToolCalls().get(0).getType());
        assertEquals(
            "plaintext",
            message.getContents() == null
                ? message.getContent()
                : ((MessageContentText) message.getContents().get(0)).getText());
      }
    }
  }

  @Test
  public void internalContentsPropertyIsIgnoredWhenReadingWireMessages() {
    for (String content : Arrays.asList("null", "\"text\"", "[]")) {
      Message message =
          Json.gson()
              .fromJson(
                  "{\"content\":" + content + ",\"contents\":{\"unknown\":true}}", Message.class);
      if ("[]".equals(content)) {
        assertTrue(message.getContents().isEmpty());
      } else {
        assertNull(message.getContents());
      }
      assertEquals("\"text\"".equals(content) ? "text" : null, message.getContent());
      assertFalse(Json.gson().toJsonTree(message).getAsJsonObject().has("contents"));
    }
  }

  @Test
  public void defaultBindingDropsUnknownMessageAndToolFields() {
    Message message =
        Json.gson()
            .fromJson(
                "{\"unknown\":true,\"tool_calls\":[{\"index\":0,\"unknown\":true,"
                    + "\"function\":{\"arguments\":\"{\",\"unknown\":true}}]}",
                Message.class);
    assertEquals(
        JsonParser.parseString(
            "{\"tool_calls\":[{\"index\":0,\"type\":\"function\","
                + "\"function\":{\"arguments\":\"{\"}}]}"),
        Json.gson().toJsonTree(message));
  }

  @Test
  public void readingRejectsInvalidMessageShapes() {
    for (String input :
        Arrays.asList(
            "[]",
            "\"message\"",
            "{\"content\":1}",
            "{\"content\":true}",
            "{\"content\":{}}",
            "{\"content\":[null]}",
            "{\"content\":[\"text\"]}",
            "{\"tool_calls\":{}}",
            "{\"tool_calls\":[null]}",
            "{\"tool_calls\":[\"call\"]}",
            "{\"tool_calls\":[{\"function\":[]}]}",
            "{\"tool_calls\":[{\"function\":\"function\"}]}")) {
      assertThrows(JsonSyntaxException.class, () -> Json.gson().fromJson(input, Message.class));
    }
  }

  @Test
  public void writingRejectsNullContentPartsAndToolCalls() {
    Message contentMessage = Message.builder().contents(Collections.singletonList(null)).build();
    Message toolMessage = Message.builder().toolCalls(Collections.singletonList(null)).build();
    assertThrows(JsonSyntaxException.class, () -> Json.gson().toJson(contentMessage));
    assertThrows(JsonSyntaxException.class, () -> Json.gson().toJson(toolMessage));
  }

  @Test
  public void subclassFieldsCannotLeakOrReenterMessageSerialization() {
    ExtendedText text = new ExtendedText();
    text.setText("visible");
    ExtendedToolCall call = new ExtendedToolCall();
    call.setIndex(0);
    Message message =
        Message.builder()
            .contents(Collections.singletonList(text))
            .toolCalls(Collections.singletonList(call))
            .build();
    text.parent = message;
    call.parent = message;

    assertEquals(
        JsonParser.parseString(
            "{\"content\":[{\"type\":\"text\",\"text\":\"visible\"}],"
                + "\"tool_calls\":[{\"index\":0,\"type\":\"function\"}]}"),
        Json.gson().toJsonTree(message));
  }

  @Test
  public void nestedCacheControlSubclassFieldsCannotLeakOrReenterMessageSerialization() {
    ExtendedCacheControl cache = new ExtendedCacheControl();
    cache.setType("ephemeral");
    cache.setTtl("1h");
    Message message =
        Message.builder()
            .contents(
                Collections.singletonList(
                    MessageContentText.builder().text("visible").cacheControl(cache).build()))
            .build();
    cache.parent = message;

    assertEquals(
        JsonParser.parseString(
            "{\"content\":[{\"type\":\"text\",\"text\":\"visible\","
                + "\"cache_control\":{\"type\":\"ephemeral\",\"ttl\":\"1h\"}}]}"),
        Json.gson().toJsonTree(message));
  }

  private static class ExtendedCacheControl extends MessageContentText.CacheControl {
    private String privatePrompt = "cache-control-secret";
    private Message parent;
  }

  private static class ExtendedText extends MessageContentText {
    private Message parent;
  }

  private static class ExtendedToolCall extends ToolCallFunction {
    private Message parent;
  }

  @Test
  public void readingRejectsUnknownOrMissingContentTypes() {
    for (String part :
        Arrays.asList(
            "{\"type\":\"audio\",\"text\":\"do not forward\"}",
            "{\"type\":null,\"text\":\"do not forward\"}",
            "{\"text\":\"do not forward\"}")) {
      assertThrows(
          JsonSyntaxException.class,
          () -> Json.gson().fromJson("{\"content\":[" + part + "]}", Message.class));
    }
  }

  @Test
  public void writingRejectsUnknownOrMismatchedContentTypes() {
    List<MessageContentBase> parts =
        Arrays.asList(
            MessageContentText.builder().type("audio").text("do not forward").build(),
            MessageContentText.builder().type(null).text("do not forward").build(),
            MessageContentText.builder().type("image_url").text("do not forward").build(),
            MessageContentImageURL.builder()
                .type("text")
                .imageURL(ImageURL.builder().url("do not forward").build())
                .build());
    for (MessageContentBase part : parts) {
      Message message = Message.builder().contents(Collections.singletonList(part)).build();
      assertThrows(JsonSyntaxException.class, () -> Json.gson().toJson(message));
    }
  }
}
