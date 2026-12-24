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

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionChunk;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.FunctionDefinition;
import com.alibaba.dashscope.applications.cmaas.model.ImageURL;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentBase;
import com.alibaba.dashscope.applications.cmaas.model.MessageContentImageURL;
import com.alibaba.dashscope.applications.cmaas.model.ToolCallFunction;
import com.alibaba.dashscope.applications.cmaas.model.ToolFunction;
import com.alibaba.dashscope.errors.ApiStatusException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifies confidential-parameter allowlisting and immutable stream snapshots. */
public class InferenceTest {

  @Test
  public void additionalPropertiesCannotSendUnknownPlaintextParameters() {
    byte[] sessionKey = new byte[32];
    ChatCompletionRequest req = new ChatCompletionRequest().setTemperature(0.5);
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("custom_secret", "must-not-leave-process");
    req.setAdditionalProperties(extra);

    ApiStatusException error =
        assertThrows(ApiStatusException.class, () -> Inference.buildParameters(req, sessionKey));
    assertTrue(error.getMessage().contains("custom_secret"));
  }

  @Test
  public void additionalPropertiesEmptyNormalizesToNull() {
    ChatCompletionRequest req = new ChatCompletionRequest();
    req.setAdditionalProperties(new LinkedHashMap<>());
    Map<String, Object> params = Inference.buildParameters(req, new byte[32]);
    assertFalse(params.containsKey("additional_properties"));
  }

  @Test
  public void additionalPropertiesCannotOverrideEncryptedParameters() {
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("tools", "plaintext-tools");
    ChatCompletionRequest req = new ChatCompletionRequest().setAdditionalProperties(extra);
    ApiStatusException error =
        assertThrows(ApiStatusException.class, () -> Inference.buildParameters(req, new byte[32]));
    assertTrue(
        error.getMessage().contains("tools"),
        "error should name the reserved parameter: " + error.getMessage());
  }

  @Test
  public void remoteImageUrlIsRejectedInsteadOfDownloaded() {
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () -> ImageInput.normalizeImageUrl("https://example.com/cat.png"));
    assertTrue(
        error.getMessage().contains("remote URLs are not supported"),
        "error should explain remote URLs are unsupported: " + error.getMessage());
  }

  @Test
  public void inlineBase64ImageUrlIsAccepted() {
    String dataUrl =
        "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString("x".getBytes());
    assertEquals(dataUrl, ImageInput.normalizeImageUrl(dataUrl));
  }

  @Test
  public void streamingSnapshotDeepCopiesNestedMutableRequestData() {
    MessageContentImageURL imagePart =
        MessageContentImageURL.builder()
            .imageURL(ImageURL.builder().url("data:image/png;base64,eA==").detail("auto").build())
            .build();
    ToolCallFunction historyCall = new ToolCallFunction();
    historyCall.setId("call-1");
    historyCall.setType("function");
    ToolCallFunction.CallFunction historyFunction = historyCall.new CallFunction();
    historyFunction.setName("lookup");
    historyFunction.setArguments("{\"id\":1}");
    historyCall.setFunction(historyFunction);
    Message message =
        Message.builder()
            .role("assistant")
            .contents(Arrays.<MessageContentBase>asList(imagePart))
            .toolCalls(Arrays.<ToolCallFunction>asList(historyCall))
            .build();

    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put("private_field", "original");
    schema.put("properties", properties);
    ToolFunction tool =
        ToolFunction.builder()
            .function(
                FunctionDefinition.builder()
                    .name("lookup")
                    .description("original-description")
                    .parameters(
                        com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
                            .toJsonTree(schema)
                            .getAsJsonObject())
                    .build())
            .build();

    Map<String, Object> kwargs = new LinkedHashMap<>();
    Map<String, Object> nested = new LinkedHashMap<>();
    nested.put("value", "original");
    kwargs.put("nested", nested);

    ChatCompletionRequest request =
        new ChatCompletionRequest()
            .setMessages(Arrays.asList(message))
            .setTools(Arrays.asList(tool))
            .setChatTemplateKwargs(kwargs);
    ChatCompletionRequest snapshot = Inference.cloneRequest(request);

    imagePart.getImageURL().setUrl("data:image/png;base64,bXV0YXRlZA==");
    historyFunction.setArguments("{\"id\":2}");
    tool.getFunction().setDescription("mutated-description");
    properties.put("private_field", "mutated");
    nested.put("value", "mutated");

    assertEquals(
        "data:image/png;base64,eA==",
        ((MessageContentImageURL) snapshot.getMessages().get(0).getContents().get(0))
            .getImageURL()
            .getUrl());
    assertEquals(
        "{\"id\":1}",
        ((ToolCallFunction) snapshot.getMessages().get(0).getToolCalls().get(0))
            .getFunction()
            .getArguments());
    assertEquals("original-description", snapshot.getTools().get(0).getFunction().getDescription());
    assertEquals(
        "original",
        snapshot
            .getTools()
            .get(0)
            .getFunction()
            .getParameters()
            .getAsJsonObject("properties")
            .get("private_field")
            .getAsString());
    @SuppressWarnings("unchecked")
    Map<String, Object> snapshotNested =
        (Map<String, Object>) snapshot.getChatTemplateKwargs().get("nested");
    assertEquals("original", snapshotNested.get("value"));
  }

  @Test
  public void chatTemplateKwargsRejectUnknownPlaintextFields() {
    Map<String, Object> kwargs = new LinkedHashMap<>();
    kwargs.put("private_prompt", "must-not-leave-process");
    ChatCompletionRequest request = new ChatCompletionRequest().setChatTemplateKwargs(kwargs);
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class, () -> Inference.buildParameters(request, new byte[32]));
    assertTrue(error.getMessage().contains("private_prompt"));
  }

  @Test
  public void buildParametersKeepsIntegerLiterals() {
    ChatCompletionRequest req =
        new ChatCompletionRequest()
            .setMaxTokens(100)
            .setTopK(20)
            .setSeed(42)
            .setN(1)
            .setTopLogprobs(3)
            .setThinkingTokenBudget(1024)
            .setTemperature(0.5);
    Map<String, Object> params = Inference.buildParameters(req, new byte[32]);

    // The gateway is a Go service whose typed request declares these fields as integers: a
    // float-encoded 100.0 is rejected instead of coerced.
    assertEquals("100", literal(params, "max_tokens"));
    assertEquals("20", literal(params, "top_k"));
    assertEquals("42", literal(params, "seed"));
    assertEquals("1", literal(params, "n"));
    assertEquals("3", literal(params, "top_logprobs"));
    assertEquals("1024", literal(params, "thinking_token_budget"));
    assertEquals("0.5", literal(params, "temperature"));
  }

  @Test
  public void cloneRequestReplaysIdenticalParameterBytes() {
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    Map<String, Object> properties = new LinkedHashMap<>();
    Map<String, Object> count = new LinkedHashMap<>();
    count.put("type", "integer");
    count.put("maximum", 10);
    properties.put("count", count);
    schema.put("properties", properties);
    ToolFunction tool =
        ToolFunction.builder()
            .function(
                FunctionDefinition.builder()
                    .name("lookup")
                    .parameters(
                        com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
                            .toJsonTree(schema)
                            .getAsJsonObject())
                    .build())
            .build();

    Map<String, Object> kwargs = new LinkedHashMap<>();
    kwargs.put("enable_thinking", true);
    ChatCompletionRequest req =
        new ChatCompletionRequest()
            .setMessages(
                java.util.Collections.singletonList(
                    Message.builder().role("user").content("hi").build()))
            .setTools(Arrays.asList(tool))
            .setChatTemplateKwargs(kwargs)
            .setMaxTokens(100)
            .setStopTokenIds(Arrays.asList(151643, 198));

    ChatCompletionRequest snapshot = Inference.cloneRequest(req);

    // The stream path always snapshots the request, and a retry must replay byte-identical
    // ciphertext; a snapshot that re-encodes integers as floats breaks that contract.
    assertEquals(
        com.alibaba.dashscope.applications.cmaas.utils.Json.toJson(req),
        com.alibaba.dashscope.applications.cmaas.utils.Json.toJson(snapshot));
    assertEquals("100", literal(Inference.buildParameters(snapshot, new byte[32]), "max_tokens"));
  }

  @Test
  public void cloneToolsKeepsGsonRoundTripStable() {
    // A stream retry must replay byte-identical ciphertext, so the snapshot has to serialize
    // exactly like a re-bound copy of what the first attempt sent.
    java.util.List<ToolFunction> tools =
        Arrays.asList(
            ToolFunction.builder().build(),
            ToolFunction.builder()
                .function(FunctionDefinition.builder().name("lookup").build())
                .build(),
            ToolFunction.builder().type("function").build());
    ChatCompletionRequest req =
        new ChatCompletionRequest()
            .setMessages(
                java.util.Collections.singletonList(
                    Message.builder().role("user").content("hi").build()))
            .setTools(tools);

    ChatCompletionRequest snapshot = Inference.cloneRequest(req);

    for (int i = 0; i < tools.size(); i++) {
      ToolFunction before =
          com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
              .fromJson(
                  com.alibaba.dashscope.applications.cmaas.utils.Json.gson()
                      .toJsonTree(tools.get(i)),
                  ToolFunction.class);
      assertEquals(
          com.alibaba.dashscope.applications.cmaas.utils.Json.toJson(before),
          com.alibaba.dashscope.applications.cmaas.utils.Json.toJson(snapshot.getTools().get(i)));
    }
  }

  private static String literal(Map<String, Object> params, String key) {
    com.google.gson.JsonObject tree =
        com.alibaba.dashscope.applications.cmaas.utils.Json.valueToTree(params).getAsJsonObject();
    return tree.get(key).getAsString();
  }

  @Test
  public void streamUsageOnlyFinalFrameIsRecorded() {
    // include_usage makes the gateway send a final frame that carries only usage and empty
    // choices; the empty-choices drop must not discard that frame's usage.
    ChatCompletion completion = new ChatCompletion();
    DashScopeMessage.DashScopePayload payload = new DashScopeMessage.DashScopePayload();
    payload.output = com.google.gson.JsonParser.parseString("{\"choices\":[]}");
    payload.usage =
        com.google.gson.JsonParser.parseString(
            "{\"input_tokens\":11,\"output_tokens\":7,\"total_tokens\":18,"
                + "\"output_tokens_details\":{\"reasoning_tokens\":4}}");

    Inference.StreamResult result =
        Inference.handleStreamMessage(
            new DashScopeMessage(null, payload),
            new byte[32],
            completion,
            new java.util.concurrent.LinkedBlockingQueue<>());

    assertNull(result.error);
    assertFalse(result.done);
    assertFalse(result.delivered);
    assertEquals(11, completion.getUsage().getPromptTokens());
    assertEquals(7, completion.getUsage().getCompletionTokens());
    assertEquals(18, completion.getUsage().getTotalTokens());
    assertEquals(4, completion.getUsage().getReasoningTokens());
  }

  @Test
  public void streamToolCallFragmentsDecryptIntoCallFunction() {
    byte[] key = new byte[32];
    InferenceOutput.InferenceChoice choice = new InferenceOutput.InferenceChoice();
    choice.setIndex(0);
    ResponseMessage delta = new ResponseMessage();

    ToolCallFunction named = new ToolCallFunction();
    named.setIndex(0);
    named.setId("call_1");
    named.setType("function");
    ToolCallFunction.CallFunction namedFn = named.new CallFunction();
    namedFn.setName(ContentCrypto.encryptContent("lookup", key));
    namedFn.setArguments(ContentCrypto.encryptContent("{\"city\":", key));
    named.setFunction(namedFn);

    ToolCallFunction argsOnly = new ToolCallFunction();
    argsOnly.setIndex(0);
    ToolCallFunction.CallFunction argsFn = argsOnly.new CallFunction();
    argsFn.setArguments(ContentCrypto.encryptContent("\"hz\"}", key));
    argsOnly.setFunction(argsFn);

    ToolCallFunction empty = new ToolCallFunction();
    empty.setIndex(1);
    empty.setId("call_2");

    delta.setToolCalls(Arrays.asList(named, argsOnly, empty));
    choice.setDelta(delta);

    ChatCompletionChunk chunk = Inference.decryptStreamChunk(choice, key);

    assertEquals(2, chunk.getToolCalls().size(), "a fragment without name/arguments is dropped");
    ToolCallFunction first = chunk.getToolCalls().get(0);
    assertEquals(0, first.getIndex());
    assertEquals("call_1", first.getId());
    assertEquals("function", first.getType());
    assertEquals("lookup", first.getFunction().getName());
    assertEquals("{\"city\":", first.getFunction().getArguments());
    ToolCallFunction second = chunk.getToolCalls().get(1);
    assertEquals(0, second.getIndex());
    assertNull(second.getFunction().getName());
    assertEquals("\"hz\"}", second.getFunction().getArguments());
  }

  @Test
  public void typedUsageMergesInputTokensDetailsIntoPromptTokensDetails() {
    // Go parity for the typed entries: input_tokens_details is a re-classification of the prompt
    // tokens — it must be preserved and merged into prompt_tokens_details (a conflicting key is
    // overridden, unique legacy keys survive) without ever touching the token counts.
    DashScopeMessage.DashScopePayload syncPayload = new DashScopeMessage.DashScopePayload();
    syncPayload.output =
        com.google.gson.JsonParser.parseString(
            "{\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"\"}}]}");
    syncPayload.usage =
        com.google.gson.JsonParser.parseString(
            "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
                + "\"prompt_tokens_details\":{\"cached_tokens\":32,\"text_tokens\":1},"
                + "\"input_tokens_details\":{\"text_tokens\":100,\"image_tokens\":500,"
                + "\"cached_tokens\":64}}");

    Inference.ParsedInference parsed =
        Inference.parseInferenceResponse(new DashScopeMessage(null, syncPayload));

    Map<String, Object> details = parsed.usage.getPromptTokensDetails();
    assertEquals(64, ((Number) details.get("cached_tokens")).intValue(), "input details must win");
    assertEquals(100, ((Number) details.get("text_tokens")).intValue());
    assertEquals(500, ((Number) details.get("image_tokens")).intValue());
    assertEquals(
        100, ((Number) parsed.usage.getInputTokensDetails().get("text_tokens")).intValue());
    assertEquals(600, parsed.usage.getPromptTokens(), "totals must not change");
    assertEquals(7, parsed.usage.getCompletionTokens());
    assertEquals(607, parsed.usage.getTotalTokens());

    // Stream entry: a lone input_tokens_details still lands in prompt_tokens_details.
    ChatCompletion completion = new ChatCompletion();
    DashScopeMessage.DashScopePayload streamPayload = new DashScopeMessage.DashScopePayload();
    streamPayload.output = com.google.gson.JsonParser.parseString("{\"choices\":[]}");
    streamPayload.usage =
        com.google.gson.JsonParser.parseString(
            "{\"input_tokens\":600,\"output_tokens\":7,\"total_tokens\":607,"
                + "\"input_tokens_details\":{\"text_tokens\":100,\"image_tokens\":500}}");

    Inference.StreamResult result =
        Inference.handleStreamMessage(
            new DashScopeMessage(null, streamPayload),
            new byte[32],
            completion,
            new java.util.concurrent.LinkedBlockingQueue<>());

    assertNull(result.error);
    Map<String, Object> streamDetails = completion.getUsage().getPromptTokensDetails();
    assertEquals(100, ((Number) streamDetails.get("text_tokens")).intValue());
    assertEquals(500, ((Number) streamDetails.get("image_tokens")).intValue());
    assertEquals(600, completion.getUsage().getPromptTokens(), "totals must not change");
    assertEquals(607, completion.getUsage().getTotalTokens());
  }

  @Test
  public void chatTemplateKwargsAllowEnableThinkingAndThinking() {
    Map<String, Object> kwargs = new LinkedHashMap<>();
    kwargs.put("thinking", true);
    kwargs.put("enable_thinking", true);
    ChatCompletionRequest request = new ChatCompletionRequest().setChatTemplateKwargs(kwargs);
    Map<String, Object> parameters = Inference.buildParameters(request, new byte[32]);
    @SuppressWarnings("unchecked")
    Map<String, Object> sent = (Map<String, Object>) parameters.get("chat_template_kwargs");
    assertEquals(true, sent.get("enable_thinking"));
    // Go's Anthropic proxy sends both aliases; the typed path must accept them too.
    assertEquals(true, sent.get("thinking"));
    assertEquals(2, sent.size(), String.valueOf(sent));
  }

  @Test
  public void imageDataUrlMatchesGoStrictBase64AndFormatPolicy() {
    for (String url :
        Arrays.asList(
            "data:image/png;base64,eA==",
            "data:image/png;base64,Zm8=",
            "data:image/avif;base64,eA==",
            "data:IMAGE/TIFF;base64,eA==",
            "data:image/svg+xml;charset=utf-8;base64,eA==",
            "data:image/png;base64,e\r\nA==",
            "data:image/png ;base64,eA==",
            "data: IMAGE/PNG\t;name = \"a;b\";name=\"a;b\";base64,eA==",
            "data:image/png;foo=1;FOO=1;base64,eA==",
            "data:image/png;foo=\"a\\\"b\";foo=\"a\\\"b\";base64,eA==",
            "data:image/png;foo=1; ;base64,eA==")) {
      assertEquals(url, ImageInput.normalizeImageUrl(url));
    }
    for (String url :
        Arrays.asList(
            "data:image/png;base64,",
            "data:image/png;base64,\r\n",
            "data:image/png;base64junk,eA==",
            "data:image/png;base64,Zh==",
            "data:image/png;base64,Zm9=",
            "data:image/png;base64,Zg",
            "data:image/png;base64,e A==",
            "data:image/*;base64,eA==",
            "data:image/\u212A;base64,eA==",
            "data:image/\uD83D\uDE00;base64,eA==",
            "data:image/png;x\uD83D\uDE00=1;base64,eA==",
            "data:image/png;x=\uD83D\uDE00;base64,eA==",
            "data:image/png;foo=1;foo=2;base64,eA==",
            "data:image/png;foo=1;FOO=2;base64,eA==",
            "data:image/png;foo=\"a;b\";foo=\"a;c\";base64,eA==",
            "data:image/png;foo=\"a\\\"b\";foo=\"other\";base64,eA==",
            "data:image/png;foo;base64,eA==",
            "data:image/png;foo=\"unterminated;base64,eA==",
            "data:image/png;foo=1;;;base64,eA==",
            "data:text/plain;base64,eA==",
            "https://example.com/image.png",
            "file:///image.png")) {
      assertThrows(ApiStatusException.class, () -> ImageInput.normalizeImageUrl(url), url);
    }
    byte[] large = new byte[20 * 1024 * 1024 + 1];
    large[large.length - 1] = 42;
    String url = "data:image/avif;base64," + java.util.Base64.getEncoder().encodeToString(large);
    byte[] key = new byte[32];
    String object = ImageInput.encrypt(url, key);
    assertTrue(url.equals(ImageOffloadTest.decryptImage(object, key)), "large image truncated");
  }
}
