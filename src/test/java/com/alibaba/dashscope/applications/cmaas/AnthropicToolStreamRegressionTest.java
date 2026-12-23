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

package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.reactivex.Flowable;
import io.reactivex.processors.PublishProcessor;
import io.reactivex.subscribers.TestSubscriber;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

public class AnthropicToolStreamRegressionTest {
  private static final String WEATHER_START = "{\"city\":\"Hangzhou\"";
  private static final String END_TOOLS = chunk("{}", "tool_calls");

  @Test
  public void streamsActiveToolAndDefersInterleavedBlocks() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> out = translate(upstream).test();
    upstream.onNext(tool(0, "weather", "get_weather", WEATHER_START));
    out.assertValueCount(3); // message_start, tool start, first argument delta

    upstream.onNext(
        chunk(
            "{\"content\":\"\\n"
                + "\",\"tool_calls\":["
                + "{\"index\":7,\"id\":\"time\",\"function\":{\"name\":\"get_time\",\"arguments\":\"{}\"}},"
                + "{\"index\":0,\"function\":{\"arguments\":\"}\"}}]}",
            null));
    out.assertValueCount(4); // The active tool still streams, but text and tool 7 have not opened.
    assertEquals(
        "}", event(out.values().get(3)).getAsJsonObject("delta").get("partial_json").getAsString());

    upstream.onNext(END_TOOLS);
    upstream.onComplete();
    out.assertComplete().assertNoErrors();
    assertEquals(
        JsonParser.parseString(
            "[{\"type\":\"tool_use\",\"id\":\"weather\",\"name\":\"get_weather\",\"input\":{\"city\":\"Hangzhou\"}},{\"type\":\"text\",\"text\":\"\\n"
                + "\"},{\"type\":\"tool_use\",\"id\":\"time\",\"name\":\"get_time\",\"input\":{}}]"),
        completedContent(out.values()));
  }

  @Test
  public void lateNameDoesNotReorderBlocksAndLateIdDoesNotRewriteEmittedId() {
    JsonArray content =
        completedContent(
            replay(
                tool(0, null, null, WEATHER_START),
                tool(7, "time", "get_time", null),
                tool(0, null, "get_weather", "}"),
                tool(0, "late_weather_id", null, null),
                END_TOOLS));
    assertEquals(2, content.size());
    JsonObject weather = content.get(0).getAsJsonObject();
    assertTrue(weather.get("id").getAsString().startsWith("toolu_"));
    assertEquals("get_weather", weather.get("name").getAsString());
    assertEquals("Hangzhou", weather.getAsJsonObject("input").get("city").getAsString());
    JsonObject time = content.get(1).getAsJsonObject();
    assertEquals("time", time.get("id").getAsString());
    assertEquals(new JsonObject(), time.get("input")); // No argument deltas means {}.
  }

  @Test
  public void upstreamFailureDoesNotFinalizeOrFlushQueuedBlocks() {
    List<String> frames =
        translate(
                Flowable.just(
                        tool(0, "weather", "get_weather", WEATHER_START),
                        tool(7, "time", "get_time", "{}"))
                    .concatWith(Flowable.error(CmaasErrors.of("upstream disconnected"))))
            .toList()
            .blockingGet();
    assertStreamError(frames, "upstream disconnected");
    assertEquals(4, frames.size()); // message_start, active tool start/delta, error
  }

  @Test
  public void downstreamCancellationUnsubscribesWithoutFinalizing() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> out = translate(upstream).take(3).test();
    upstream.onNext(tool(0, "weather", "get_weather", "{}"));
    out.assertComplete().assertNoErrors().assertValueCount(3);
    assertEquals("content_block_delta", type(event(out.values().get(2))));
    assertFalse(upstream.hasSubscribers());
  }

  @Test
  public void malformedChunkCancelsUpstreamEvenWithoutDemand() {
    PublishProcessor<String> upstream = PublishProcessor.create();
    TestSubscriber<String> out = translate(upstream).test(0);
    upstream.onNext("not json");
    assertFalse(upstream.hasSubscribers());
    out.assertNoValues();
    out.requestMore(2).assertComplete().assertNoErrors().assertValueCount(2);
    assertEquals("error", type(event(out.values().get(1))));
  }

  @Test
  public void unnamedToolPreventsSuccessfulCompletion() {
    assertStreamError(
        replay(tool(0, "weather", "get_weather", "{}"), tool(7, "time", " \t", "{}"), END_TOOLS),
        "index 7 is missing a non-empty name");
  }

  @Test
  public void malformedArgumentsNeverFinalizeAnyTool() {
    for (String args :
        Arrays.asList(
            "{\"city\":\"Hang",
            "{city:1}",
            "{\"city\":\"a\nb\"}",
            "{\"city\":\"a\\'b\"}",
            "{\"city\":\"\\u123x\"}",
            "[]",
            "{}{}")) {
      assertStreamError(
          replay(
              tool(0, "weather", "get_weather", "{}"),
              tool(7, "time", "get_time", args),
              END_TOOLS),
          "index 7 has invalid JSON object arguments");
    }
  }

  @Test
  public void tokenLimitIsNotReportedAsSuccessfulToolUse() {
    List<String> frames =
        replay(tool(0, "weather", "get_weather", WEATHER_START), chunk("{}", "length"));
    assertEquals("message_stop", type(event(frames.get(frames.size() - 1))));
    JsonObject stop = event(frames.get(frames.size() - 2)).getAsJsonObject("delta");
    assertEquals("max_tokens", stop.get("stop_reason").getAsString());
  }

  @Test
  public void invalidIndicesAndConflictingMetadataDoNotMergeTools() {
    String first = tool(0, "weather", "get_weather", "{}");
    for (String invalidIndex :
        Arrays.asList(
            "", "\"index\":\"0\",", "\"index\":-1,", "\"index\":1.5,", "\"index\":4294967296,")) {
      String second =
          chunk(
              "{\"tool_calls\":[{"
                  + invalidIndex
                  + "\"id\":\"time\",\"function\":{\"name\":\"get_time\"}}]}",
              null);
      assertStreamError(replay(first, second, END_TOOLS), "tool call index");
    }
    assertStreamError(replay(first, tool(0, "time", null, "{}"), END_TOOLS), "conflicting id");
    assertStreamError(
        replay(first, tool(0, null, "get_time", "{}"), END_TOOLS), "conflicting name");
  }

  @Test
  public void pendingBlockLimitBoundsAnInterleavedStream() {
    String alternating = chunk("{\"reasoning_content\":\"plan\",\"content\":\"text\"}", null);
    Flowable<String> upstream =
        Flowable.range(0, 2050)
            .map(i -> alternating)
            .startWith(tool(0, "weather", "get_weather", "{}"));
    List<String> frames = translate(upstream).toList().blockingGet();
    assertStreamError(frames, "too many pending Anthropic content blocks");
  }

  @Test
  public void streamedThinkingAndToolInputCanBeReplayedAsAssistantHistory() {
    JsonArray content =
        completedContent(
            replay(
                chunk("{\"reasoning_content\":\"plan\\n \"}", null),
                tool(0, "weather", "get_weather", WEATHER_START),
                chunk("{\"reasoning\":\"recheck\",\"content\":\"answer\"}", null),
                tool(0, null, null, "}"),
                END_TOOLS));
    AnthropicMessages.Parsed request =
        AnthropicMessages.toEnvelope(historyRequest(content.toString()), false);
    JsonArray messages = request.envelope.getAsJsonObject("input").getAsJsonArray("messages");
    JsonObject history = messages.get(0).getAsJsonObject();
    assertEquals("plan\n recheck", history.get("reasoning_content").getAsString());
    assertEquals("answer", history.get("content").getAsString());
    JsonObject call = history.getAsJsonArray("tool_calls").get(0).getAsJsonObject();
    assertEquals("weather", call.get("id").getAsString());
    assertEquals(
        WEATHER_START + "}", call.getAsJsonObject("function").get("arguments").getAsString());
  }

  @Test
  public void blankToolNamesAreRejectedInReplayedHistory() {
    String content = "[{\"type\":\"tool_use\",\"id\":\"weather\",\"name\":\" \\t\",\"input\":{}}]";
    ValidationException error =
        assertThrows(
            ValidationException.class,
            () -> AnthropicMessages.toEnvelope(historyRequest(content), false));
    assertTrue(error.getMessage().contains("tool_use name must be a non-empty string"));
  }

  private static String historyRequest(String content) {
    return "{\"model\":\"m\",\"max_tokens\":16,\"messages\":[{\"role\":\"assistant\",\"content\":"
        + content
        + "}]}";
  }

  private static String tool(int index, String id, String name, String args) {
    JsonObject function = new JsonObject();
    if (name != null) function.addProperty("name", name);
    if (args != null) function.addProperty("arguments", args);
    JsonObject call = new JsonObject();
    call.addProperty("index", index);
    if (id != null) call.addProperty("id", id);
    call.add("function", function);
    return chunk("{\"tool_calls\":[" + call + "]}", null);
  }

  private static String chunk(String delta, String finishReason) {
    String finish = finishReason == null ? "" : ",\"finish_reason\":\"" + finishReason + "\"";
    return "{\"output\":{\"choices\":[{\"delta\":" + delta + finish + "}]}}";
  }

  private static Flowable<String> translate(Flowable<String> chunks) {
    return AnthropicMessages.toEventStream(chunks, "m", false);
  }

  private static List<String> replay(String... chunks) {
    return translate(Flowable.fromArray(chunks)).toList().blockingGet();
  }

  private static JsonObject event(String frame) {
    String[] lines = frame.split("\n");
    JsonObject payload = JsonParser.parseString(lines[1].substring(6)).getAsJsonObject();
    assertEquals("event: " + type(payload), lines[0]);
    return payload;
  }

  private static String type(JsonObject value) {
    return value.get("type").getAsString();
  }

  private static void assertStreamError(List<String> frames, String message) {
    JsonObject last = event(frames.get(frames.size() - 1));
    assertEquals("error", type(last));
    String actual = last.getAsJsonObject("error").get("message").getAsString();
    assertTrue(actual.contains(message), actual);
    for (String frame : frames) {
      assertFalse(
          Arrays.asList("content_block_stop", "message_delta", "message_stop")
              .contains(type(event(frame))));
    }
  }

  /** Reassembles only serial blocks: opening a second block before the first stops is a failure. */
  private static JsonArray completedContent(List<String> frames) {
    assertEquals("message_start", type(event(frames.get(0))));
    assertEquals("message_delta", type(event(frames.get(frames.size() - 2))));
    assertEquals("message_stop", type(event(frames.get(frames.size() - 1))));
    JsonArray content = new JsonArray();
    JsonObject block = null;
    StringBuilder data = new StringBuilder();
    boolean signed = false;
    for (String frame : frames.subList(1, frames.size() - 2)) {
      JsonObject event = event(frame);
      assertEquals(content.size(), event.get("index").getAsInt(), "outside the current block");
      if (block == null) {
        assertEquals("content_block_start", type(event));
        block = event.getAsJsonObject("content_block");
        data.setLength(0);
        signed = false;
        if ("thinking".equals(type(block))) assertEquals("", block.get("signature").getAsString());
      } else if ("content_block_stop".equals(type(event))) {
        assertEquals("thinking".equals(type(block)), signed);
        if ("tool_use".equals(type(block))) {
          if (data.length() > 0) block.add("input", JsonParser.parseString(data.toString()));
        } else {
          block.addProperty(type(block), data.toString());
        }
        content.add(block);
        block = null;
      } else {
        assertEquals("content_block_delta", type(event));
        assertFalse(signed, "signature_delta must be the last delta");
        JsonObject delta = event.getAsJsonObject("delta");
        if ("signature_delta".equals(type(delta))) {
          assertEquals("", delta.get("signature").getAsString());
          signed = true;
        } else {
          boolean tool = "tool_use".equals(type(block));
          assertEquals(tool ? "input_json_delta" : type(block) + "_delta", type(delta));
          data.append(delta.get(tool ? "partial_json" : type(block)).getAsString());
        }
      }
    }
    assertNull(block, "message completed with an open content block");
    return content;
  }
}
