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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import okhttp3.Headers;
import org.junit.jupiter.api.Test;

/** Port of the key vectors from {@code sdk/affinity_test.go}. */
public class AffinityTest {

  @Test
  public void duplicateAffinityHeadersPreserveTheFirstValue() {
    String name = "X-DashScope-CMaaS-Proxy-Affinity";
    for (String later : new String[] {"second", ""}) {
      Headers headers = new Headers.Builder().add(name, "first").add(name, later).build();
      assertEquals("first", Affinity.resolveAffinity(headers, null, null, 0, 0));
      assertFalse(Affinity.isRandomAffinity("auto:rand:test", headers));
    }
    Headers emptyFirst = new Headers.Builder().add(name, "").add(name, "later").build();
    assertEquals("auto:empty", Affinity.resolveAffinity(emptyFirst, null, null, 0, 0));
    assertTrue(Affinity.isRandomAffinity("auto:rand:test", emptyFirst));
  }

  @Test
  public void hostAffinityMapsAllowUnrelatedCredentialsAndNullValues() {
    Map<String, String> values = new LinkedHashMap<>();
    values.put("x-dashscope-cmaas-proxy-affinity", "sessioné");
    values.put("X-Api-Key", "synthetic-secreté");
    values.put("X-Null", null);
    values.put(null, "irrelevant");
    values.put("", "irrelevant");
    Headers headers = HeaderUtils.fromMap(values);
    assertEquals("sessioné", Affinity.resolveAffinity(headers, null, null, 0, 0));
    assertEquals(
        "auto:empty", Affinity.resolveAffinity(HeaderUtils.fromMap(null), null, null, 0, 0));
  }

  @Test
  public void randomShortShardAffinityStaysWithinUnsignedRange() {
    for (int shards : new int[] {1, 3, 16, Integer.MAX_VALUE}) {
      for (int index = 0; index < 100; index++) {
        String affinity = Affinity.randomShortShardAffinity(shards);
        assertTrue(affinity.startsWith("auto:shard:"));
        long shard = Long.parseLong(affinity.substring("auto:shard:".length()));
        assertTrue(shard >= 0 && shard < shards);
      }
    }
  }

  @Test
  public void approximateTokenCalibration() {
    Message chinese = user(repeat("汉字", 1000));
    Message english = user(repeat("abcd", 1000));
    // +1 comes from the "user" role (4 ASCII bytes / 4).
    assertEquals(1201, Affinity.estimateTokens(Arrays.asList(chinese), null));
    assertEquals(1001, Affinity.estimateTokens(Arrays.asList(english), null));
  }

  @Test
  public void tokenCounterStopsAtThresholdMidString() throws Exception {
    // threshold=10 tokens = 40 ASCII bytes; a 1MB string must short-circuit at the
    // crossing point instead of being scanned to the end (Go: tokenCounter.add).
    Object counter = newTokenCounter(10);
    assertTrue((boolean) invokeAdd(counter, repeat("a", 1_000_000)));
    assertEquals(10, invokeTokens(counter));
  }

  @Test
  public void tokenCounterBytesMatchString() throws Exception {
    // Byte input must use the same weights and early stopping as message strings
    // (valid UTF-8 only: addBytes is only ever fed Json.toJsonBytes output).
    for (String input : new String[] {"", "ascii text", "中文🙂abc", repeat("工具 definition ", 300)}) {
      for (int threshold : new int[] {0, 1, 64, 8192}) {
        Object textCounter = newTokenCounter(threshold);
        Object byteCounter = newTokenCounter(threshold);
        invokeAdd(textCounter, "prefix");
        invokeAddBytes(byteCounter, "prefix".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        boolean textResult = (boolean) invokeAdd(textCounter, input);
        boolean byteResult =
            (boolean)
                invokeAddBytes(
                    byteCounter, input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(textResult, byteResult);
        assertEquals(invokeTokens(textCounter), invokeTokens(byteCounter));
      }
    }
  }

  @Test
  public void toolCallsCountTowardWindow() {
    String arguments = "{\"content\":\"" + repeat("code", 5000) + "\"}";
    List<Message> head =
        Arrays.asList(
            user("write two files"),
            Message.builder()
                .role("assistant")
                .toolCalls(
                    Arrays.<ToolCallFunction>asList(
                        toolCall("call-1", arguments), toolCall("call-2", arguments)))
                .build());

    int expectedTokens =
        ("userwrite two filesassistant".length() + 2 * ("write_file".length() + arguments.length()))
            / 4;
    assertEquals(expectedTokens, Affinity.estimateTokens(head, null));

    String affinity = Affinity.resolveAffinity(null, head, null, 0, 0);
    assertTrue(affinity.startsWith("auto:hash:"), "long request must use hash affinity");

    // Tail growth must not change the window, even past the threshold.
    for (int replySize : new int[] {2, 40000}) {
      List<Message> later = new ArrayList<>(head);
      later.add(
          Message.builder()
              .role("tool")
              .content(repeat("r", replySize))
              .toolCallId("call-1")
              .build());
      later.add(Message.builder().role("tool").content("ok").toolCallId("call-2").build());
      later.add(user("now add tests"));
      assertEquals(affinity, Affinity.resolveAffinity(null, later, null, 0, 0));
    }

    // But changing content inside the window must change the hash.
    List<Message> modified =
        Arrays.asList(
            head.get(0),
            Message.builder()
                .role("assistant")
                .toolCalls(
                    Arrays.<ToolCallFunction>asList(
                        toolCall("call-1", arguments), toolCall("call-2", arguments + " ")))
                .build());
    assertNotEquals(affinity, Affinity.resolveAffinity(null, modified, null, 0, 0));
  }

  @Test
  public void shortRequestUsesRandomSentinelAndHeaderWins() {
    List<Message> messages = Arrays.asList(user("hi"));
    assertEquals("auto:rand:", Affinity.resolveAffinity(null, messages, null, 0, 0));

    Headers headers = Headers.of("X-DashScope-CMaaS-Proxy-Affinity", "explicit");
    assertEquals("explicit", Affinity.resolveAffinity(headers, messages, null, 0, 0));
  }

  @Test
  public void reasoningContentCountsTowardThreshold() {
    Message reasoning =
        Message.builder().role("assistant").reasoningContent(repeat("a", 4096)).build();
    String affinity = Affinity.resolveAffinity(null, Arrays.asList(reasoning), null, 100, 100);
    assertTrue(affinity.startsWith("auto:hash:"));
    assertEquals(
        affinity, Affinity.resolveAffinity(null, Arrays.asList(reasoning), null, 100, 100));
  }

  @Test
  public void hashAffinityIgnoresToolSchemaKeyOrder() {
    // Go's json.Marshal emits map keys sorted, so equivalent tool schemas always hash the same
    // there. FunctionDefinition.parameters keeps the request-side JSON key order, so
    // the hash input must be canonicalized — otherwise the same client request with permuted
    // JSON keys lands in a different session (extra key negotiations, lost affinity).
    String toolA =
        "{\"type\":\"function\",\"function\":{\"name\":\"get_weather\","
            + "\"description\":\"look up weather\","
            + "\"parameters\":{\"type\":\"object\",\"properties\":{"
            + "\"city\":{\"type\":\"string\",\"description\":\"city name\"},"
            + "\"unit\":{\"type\":\"string\",\"enum\":[\"c\",\"f\"]}},"
            + "\"required\":[\"city\"]}}}";
    String toolB =
        "{\"type\":\"function\",\"function\":{\"description\":\"look up weather\","
            + "\"parameters\":{\"properties\":{"
            + "\"unit\":{\"enum\":[\"c\",\"f\"],\"type\":\"string\"},"
            + "\"city\":{\"description\":\"city name\",\"type\":\"string\"}},"
            + "\"required\":[\"city\"],\"type\":\"object\"},\"name\":\"get_weather\"}}";
    List<Message> messages = Arrays.asList(user(repeat("a", 4096)));

    String affinityA = Affinity.resolveAffinity(null, messages, parseTools(toolA), 100, 8192);
    String affinityB = Affinity.resolveAffinity(null, messages, parseTools(toolB), 100, 8192);
    assertTrue(affinityA.startsWith("auto:hash:"), affinityA);
    assertEquals(affinityA, affinityB, "key order must not change the affinity");

    // A real content change must still change the hash.
    String toolC = toolA.replace("\"city name\"", "\"town name\"");
    assertNotEquals(
        affinityA,
        Affinity.resolveAffinity(null, messages, parseTools(toolC), 100, 8192),
        "different schema content must change the affinity");

    // Array order is semantic and must still change the hash.
    String toolD = toolA.replace("[\"c\",\"f\"]", "[\"f\",\"c\"]");
    assertNotEquals(
        affinityA,
        Affinity.resolveAffinity(null, messages, parseTools(toolD), 100, 8192),
        "different array order must change the affinity");
  }

  private static List<ToolFunction> parseTools(String toolJson) {
    return Json.gson()
        .fromJson(
            "[" + toolJson + "]",
            new com.google.gson.reflect.TypeToken<List<ToolFunction>>() {}.getType());
  }

  private static Message user(String content) {
    return Message.builder().role("user").content(content).build();
  }

  private static ToolCallFunction toolCall(String id, String arguments) {
    ToolCallFunction call = new ToolCallFunction();
    call.setId(id);
    call.setType("function");
    ToolCallFunction.CallFunction function = call.new CallFunction();
    function.setName("write_file");
    function.setArguments(arguments);
    call.setFunction(function);
    return call;
  }

  private static String repeat(String s, int times) {
    StringBuilder sb = new StringBuilder(s.length() * times);
    for (int i = 0; i < times; i++) {
      sb.append(s);
    }
    return sb.toString();
  }

  // TokenCounter is a private nested class; drive it reflectively to assert internals.
  private static Object newTokenCounter(int threshold) throws Exception {
    Class<?> cls = Class.forName("com.alibaba.dashscope.applications.cmaas.Affinity$TokenCounter");
    Constructor<?> ctor = cls.getDeclaredConstructor(int.class);
    ctor.setAccessible(true);
    return ctor.newInstance(threshold);
  }

  private static Object invokeAdd(Object counter, String value) throws Exception {
    Method add = counter.getClass().getDeclaredMethod("add", String.class);
    add.setAccessible(true);
    return add.invoke(counter, value);
  }

  private static Object invokeAddBytes(Object counter, byte[] value) throws Exception {
    Method addBytes = counter.getClass().getDeclaredMethod("addBytes", byte[].class);
    addBytes.setAccessible(true);
    return addBytes.invoke(counter, value);
  }

  private static int invokeTokens(Object counter) throws Exception {
    Method tokens = counter.getClass().getDeclaredMethod("tokens");
    tokens.setAccessible(true);
    return (int) tokens.invoke(counter);
  }
}
