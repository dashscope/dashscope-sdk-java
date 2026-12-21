// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.types.audio.DesignedVoice;
import com.alibaba.dashscope.types.audio.DesignedVoiceList;
import com.alibaba.dashscope.types.audio.Phrase;
import com.alibaba.dashscope.types.audio.PhraseCreateParams;
import com.alibaba.dashscope.types.audio.PhraseList;
import com.alibaba.dashscope.types.audio.Vocabulary;
import com.alibaba.dashscope.types.audio.VocabularyCreateParams;
import com.alibaba.dashscope.types.audio.VocabularyList;
import com.alibaba.dashscope.types.audio.Voice;
import com.alibaba.dashscope.types.audio.VoiceCreateParams;
import com.alibaba.dashscope.types.audio.VoiceDesignCreateParams;
import com.alibaba.dashscope.types.audio.VoiceList;
import com.alibaba.dashscope.types.audio.VoiceOperationResult;
import com.alibaba.dashscope.types.common.JobStatus;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** MockWebServer tests for the audio management plane (audio design §1.4). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioManagementMockTest {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private MockWebServer server;
  private DashScopeClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  private void enqueueJson(String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body));
  }

  private static JsonNode bodyOf(RecordedRequest request) throws IOException {
    return MAPPER.readTree(request.getBody().readUtf8());
  }

  private static Map<String, Object> word(String text, double weight) {
    Map<String, Object> w = new LinkedHashMap<>();
    w.put("text", text);
    w.put("weight", weight);
    return w;
  }

  @Test
  void vocabulariesCrud() throws Exception {
    enqueueJson("{\"output\":{\"vocabulary_id\":\"vocab-1\"},\"request_id\":\"r1\"}");
    Vocabulary created =
        client
            .audio()
            .vocabularies()
            .create(
                VocabularyCreateParams.builder()
                    .targetModel("paraformer-v2")
                    .prefix("pre")
                    .vocabulary(Arrays.asList(word("阿里巴巴", 1.0)))
                    .build());
    assertEquals("vocab-1", created.getVocabularyId());
    assertEquals("r1", created.getRequestId());

    RecordedRequest create = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/audio/asr/customization", create.getPath());
    JsonNode createBody = bodyOf(create);
    assertEquals("speech-biasing", createBody.get("model").asText());
    JsonNode createInput = createBody.get("input");
    assertEquals("create_vocabulary", createInput.get("action").asText());
    assertEquals("paraformer-v2", createInput.get("target_model").asText());
    assertEquals("pre", createInput.get("prefix").asText());
    assertEquals("阿里巴巴", createInput.get("vocabulary").get(0).get("text").asText());
    assertFalse(createBody.has("parameters"));

    // list: page_index/page_size + optional prefix; items keep their wire shape.
    enqueueJson(
        "{\"output\":{\"vocabulary_list\":[{\"vocabulary_id\":\"v1\",\"prefix\":\"pre\"}]},"
            + "\"request_id\":\"r2\"}");
    VocabularyList list = client.audio().vocabularies().list("pre", 0, 10);
    assertEquals(1, list.getVocabularies().size());
    assertEquals("v1", list.getVocabularies().get(0).get("vocabulary_id"));
    JsonNode listInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("list_vocabulary", listInput.get("action").asText());
    assertEquals(0, listInput.get("page_index").asInt());
    assertEquals(10, listInput.get("page_size").asInt());
    assertEquals("pre", listInput.get("prefix").asText());

    // get / update / delete.
    enqueueJson("{\"output\":{\"vocabulary_id\":\"vocab-1\",\"vocabulary\":[{\"text\":\"阿里\"}]}}");
    Vocabulary got = client.audio().vocabularies().get("vocab-1");
    assertEquals("阿里", got.getVocabulary().get(0).get("text"));
    JsonNode getInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("query_vocabulary", getInput.get("action").asText());
    assertEquals("vocab-1", getInput.get("vocabulary_id").asText());

    enqueueJson("{\"output\":{\"status\":\"SUCCEEDED\"}}");
    JobStatus updated =
        client.audio().vocabularies().update("vocab-1", Arrays.asList(word("阿里云", 2.0)));
    assertEquals("SUCCEEDED", updated.getStatus());
    JsonNode updateInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("update_vocabulary", updateInput.get("action").asText());
    assertEquals("阿里云", updateInput.get("vocabulary").get(0).get("text").asText());

    enqueueJson("{\"output\":{\"status\":\"SUCCEEDED\"}}");
    JobStatus deleted = client.audio().vocabularies().delete("vocab-1");
    assertEquals("SUCCEEDED", deleted.getStatus());
    JsonNode deleteInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("delete_vocabulary", deleteInput.get("action").asText());
  }

  @Test
  void vocabulariesValidationRejectsBadInput() {
    assertThrows(
        IllegalArgumentException.class,
        () -> VocabularyCreateParams.builder().targetModel("paraformer-v2").prefix("pre").build());
    assertThrows(IllegalArgumentException.class, () -> client.audio().vocabularies().get("  "));
    assertThrows(IllegalArgumentException.class, () -> client.audio().vocabularies().delete(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.audio().vocabularies().update("v1", Collections.emptyList()));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void voicesCreateNamedWinOverExtraInput() throws Exception {
    enqueueJson(
        "{\"output\":{\"voice_id\":\"voice-1\",\"status\":\"OK\","
            + "\"preview_audio\":{\"url\":\"http://x/p.wav\"}},\"request_id\":\"r3\"}");
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("url", "http://hatch/loses.wav");
    extra.put("custom_field", "kept");
    Voice voice =
        client
            .audio()
            .voices()
            .create(
                VoiceCreateParams.builder()
                    .targetModel("cosyvoice-v1")
                    .prefix("pre")
                    .url("http://files/sample.wav")
                    .languageHints(Arrays.asList("zh", "en"))
                    .maxPromptAudioLength(15.0)
                    .extraInput(extra)
                    .build());
    assertEquals("voice-1", voice.getVoiceId());
    assertEquals("OK", voice.getStatus());
    assertEquals("http://x/p.wav", voice.getPreviewAudio().get("url"));

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/audio/tts/customization", request.getPath());
    JsonNode body = bodyOf(request);
    assertEquals("voice-enrollment", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("create_voice", input.get("action").asText());
    // Named url wins over the extraInput hatch; unknown keys pass through.
    assertEquals("http://files/sample.wav", input.get("url").asText());
    assertEquals("kept", input.get("custom_field").asText());
    assertEquals("zh", input.get("language_hints").get(0).asText());
    assertEquals(15.0, input.get("max_prompt_audio_length").asDouble());

    // get / update / delete ride the *_voice actions.
    enqueueJson("{\"output\":{\"voice_id\":\"voice-1\",\"status\":\"OK\"}}");
    assertEquals("voice-1", client.audio().voices().get("voice-1").getVoiceId());
    assertEquals(
        "query_voice",
        bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input").get("action").asText());

    enqueueJson("{\"output\":{},\"request_id\":\"updated\"}");
    assertEquals(
        "updated",
        client.audio().voices().update("voice-1", "http://files/new.wav").getRequestId());
    JsonNode updateInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("update_voice", updateInput.get("action").asText());
    assertEquals("voice-1", updateInput.get("voice_id").asText());
    assertEquals("http://files/new.wav", updateInput.get("url").asText());

    enqueueJson("{\"output\":{},\"request_id\":\"deleted\"}");
    assertEquals("deleted", client.audio().voices().delete("voice-1").getRequestId());
    JsonNode deleteInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("delete_voice", deleteInput.get("action").asText());
    assertEquals("voice-1", deleteInput.get("voice_id").asText());
  }

  @Test
  void voicesListAndVoiceDesignCrud() throws Exception {
    // voices().list narrows by prefix.
    enqueueJson("{\"output\":{\"voice_list\":[{\"voice_id\":\"v1\"}]}}");
    VoiceList voices = client.audio().voices().list("pre", 1, 5);
    assertEquals(1, voices.getVoices().size());
    JsonNode listInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("list_voice", listInput.get("action").asText());
    assertEquals(1, listInput.get("page_index").asInt());
    assertEquals("pre", listInput.get("prefix").asText());

    // Design uses the same enrollment controller, *_voice actions and voice_id.
    enqueueJson(
        "{\"output\":{\"voice_id\":\"vd-1\",\"target_model\":\"qwen3-tts-vd-realtime\","
            + "\"preview_audio\":{\"data\":\"UklGRg==\",\"sample_rate\":24000,"
            + "\"response_format\":\"wav\"}},\"usage\":{\"count\":1}}");
    DesignedVoice designed =
        client
            .audio()
            .voiceDesign()
            .create(
                VoiceDesignCreateParams.builder()
                    .targetModel("qwen3-tts-vd-realtime")
                    .voicePrompt("沉稳的男声")
                    .previewText("你好，世界")
                    .prefix("narrator")
                    .build());
    assertEquals("vd-1", designed.getVoice());
    assertEquals("qwen3-tts-vd-realtime", designed.getTargetModel());
    assertEquals("UklGRg==", designed.getPreviewAudio().get("data"));
    JsonNode designBody = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("voice-enrollment", designBody.get("model").asText());
    JsonNode designInput = designBody.get("input");
    assertEquals("create_voice", designInput.get("action").asText());
    assertEquals("沉稳的男声", designInput.get("voice_prompt").asText());
    assertEquals("narrator", designInput.get("prefix").asText());
    assertFalse(designInput.has("preferred_name"));
    assertFalse(designInput.has("language"));

    enqueueJson(
        "{\"output\":{\"voice_id\":\"vd-1\",\"status\":\"OK\","
            + "\"target_model\":\"qwen3-tts-vd-realtime\",\"voice_prompt\":\"沉稳的男声\","
            + "\"preview_text\":\"你好，世界\",\"gmt_create\":\"2026-11-01 10:00:00\","
            + "\"gmt_modified\":\"2026-11-01 10:01:00\"},\"usage\":{\"count\":1}}");
    assertEquals("vd-1", client.audio().voiceDesign().get("vd-1").getVoice());
    JsonNode queryInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("query_voice", queryInput.get("action").asText());
    assertEquals("vd-1", queryInput.get("voice_id").asText());
    assertFalse(queryInput.has("voice"));

    enqueueJson("{\"output\":{\"voice_list\":[{\"voice_id\":\"vd-1\"}]}}");
    DesignedVoiceList designedList = client.audio().voiceDesign().list(0, 10);
    assertEquals(1, designedList.getVoices().size());
    assertEquals("vd-1", designedList.getVoices().get(0).get("voice_id"));
    assertEquals(
        "list_voice",
        bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input").get("action").asText());

    enqueueJson("{\"output\":{},\"request_id\":\"design-deleted\"}");
    assertEquals("design-deleted", client.audio().voiceDesign().delete("vd-1").getRequestId());
    JsonNode deleteInput = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals("delete_voice", deleteInput.get("action").asText());
    assertEquals("vd-1", deleteInput.get("voice_id").asText());
    assertFalse(deleteInput.has("voice"));
  }

  @Test
  void voiceDesignCreateUsesEnrollmentWireAndParsesVoiceId() throws Exception {
    enqueueJson(
        "{\"output\":{\"voice_id\":\"vd-red\",\"target_model\":\"qwen3-tts-vd-realtime\","
            + "\"preview_audio\":{\"data\":\"UklGRg==\",\"sample_rate\":24000,"
            + "\"response_format\":\"wav\"}},\"request_id\":\"design-created\",\"usage\":{\"count\":1}}");
    DesignedVoice result =
        client
            .audio()
            .voiceDesign()
            .create(
                VoiceDesignCreateParams.builder()
                    .targetModel("qwen3-tts-vd-realtime")
                    .voicePrompt("沉稳的男声")
                    .previewText("你好，世界")
                    .prefix("narrator")
                    .build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    JsonNode body = bodyOf(request);
    assertAll(
        () -> assertEquals("POST", request.getMethod()),
        () -> assertEquals("/services/audio/tts/customization", request.getPath()),
        () -> assertEquals("voice-enrollment", body.path("model").asText()),
        () -> assertEquals("create_voice", body.path("input").path("action").asText()),
        () -> assertEquals("narrator", body.path("input").path("prefix").asText()),
        () -> assertEquals("vd-red", result.getVoice()));
  }

  @Test
  void voiceDesignQueryAndDeleteUseVoiceId() throws Exception {
    enqueueJson("{\"output\":{\"voice_id\":\"vd-id\",\"status\":\"DEPLOYING\"}}");
    DesignedVoice result = client.audio().voiceDesign().get("vd-id");
    JsonNode query = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    enqueueJson("{\"output\":{},\"request_id\":\"deleted\"}");
    assertEquals("deleted", client.audio().voiceDesign().delete("vd-id").getRequestId());
    JsonNode delete = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertAll(
        () -> assertEquals("voice-enrollment", query.path("model").asText()),
        () -> assertEquals("query_voice", query.path("input").path("action").asText()),
        () -> assertEquals("vd-id", query.path("input").path("voice_id").asText()),
        () -> assertFalse(query.path("input").has("voice")),
        () -> assertEquals("vd-id", result.getVoice()),
        () -> assertEquals("voice-enrollment", delete.path("model").asText()),
        () -> assertEquals("delete_voice", delete.path("input").path("action").asText()),
        () -> assertEquals("vd-id", delete.path("input").path("voice_id").asText()),
        () -> assertFalse(delete.path("input").has("voice")));
  }

  @Test
  void voiceDesignTypedInputWinsAndParametersStayAtRoot() throws Exception {
    enqueueJson(
        "{\"output\":{\"voice_id\":\"vd-typed\",\"target_model\":\"qwen3-tts-vd-realtime\","
            + "\"preview_audio\":{\"data\":\"UklGRg==\",\"sample_rate\":24000,"
            + "\"response_format\":\"wav\"}},\"request_id\":\"typed-created\",\"usage\":{\"count\":1}}");
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("action", "delete_voice");
    extra.put("target_model", "loses");
    extra.put("prefix", "loses");
    extra.put("voice_prompt", "loses");
    extra.put("preview_text", "loses");
    extra.put("language_hints", Arrays.asList("loses"));
    extra.put("custom_field", "kept");
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("sample_rate", 24000);
    parameters.put("response_format", "wav");
    DesignedVoice result =
        client
            .audio()
            .voiceDesign()
            .create(
                designParams()
                    .languageHints(Arrays.asList("zh", "en"))
                    .extraInput(extra)
                    .parameters(parameters)
                    .model("design-controller")
                    .build(),
                audioOptions());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    JsonNode body = bodyOf(request);
    assertEquals("design-controller", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("create_voice", input.get("action").asText());
    assertEquals("qwen3-tts-vd-realtime", input.get("target_model").asText());
    assertEquals("narrator", input.get("prefix").asText());
    assertEquals("沉稳的男声", input.get("voice_prompt").asText());
    assertEquals("你好，世界", input.get("preview_text").asText());
    assertEquals(MAPPER.readTree("[\"zh\",\"en\"]"), input.get("language_hints"));
    assertEquals("kept", input.get("custom_field").asText());
    assertFalse(input.has("preferred_name"));
    assertFalse(input.has("language"));
    assertFalse(input.has("sample_rate"));
    assertFalse(input.has("response_format"));
    assertEquals(24000, body.get("parameters").get("sample_rate").asInt());
    assertEquals("wav", body.get("parameters").get("response_format").asText());
    assertEquals("vd-typed", result.getVoice());
    assertEquals("qwen3-tts-vd-realtime", result.getTargetModel());
    assertEquals("UklGRg==", result.getPreviewAudio().get("data"));
    assertEquals(24000, result.getPreviewAudio().get("sample_rate"));
    assertEquals("wav", result.getPreviewAudio().get("response_format"));
    assertUsage(result.getUsage(), 1);
    assertEquals("typed-created", result.getRequestId());
    assertEquals(200, result.getStatusCode());
    assertFalse(result.isError());
  }

  @Test
  void voiceDesignOptionalLanguageHintsCanUseExtraInput() throws Exception {
    enqueueJson("{\"output\":{\"voice_id\":\"vd-extra\"}}");
    client
        .audio()
        .voiceDesign()
        .create(
            designParams()
                .extraInput(Collections.singletonMap("language_hints", Arrays.asList("en")))
                .build());
    JsonNode input = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
    assertEquals(MAPPER.readTree("[\"en\"]"), input.get("language_hints"));
    enqueueJson("{\"output\":{\"voice_id\":\"vd-no-language\"}}");
    client.audio().voiceDesign().create(designParams().build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertFalse(bodyOf(request).get("input").has("language_hints"));
    assertEquals("Bearer test-key", request.getHeader("Authorization"));
    assertNull(request.getHeader("X-DashScope-WorkSpace"));
    assertNull(request.getHeader("X-Audio-Test"));
  }

  @Test
  void voiceDesignQueryPreservesStatusesMetadataAndUsage() throws Exception {
    for (String status : Arrays.asList("DEPLOYING", "OK", "UNDEPLOYED")) {
      enqueueJson(
          "{\"output\":{\"voice_id\":\"vd-meta\",\"target_model\":\"qwen3-tts-vd-realtime\","
              + "\"status\":\""
              + status
              + "\",\"gmt_create\":\"2026-11-01 10:00:00\",\"gmt_modified\":\"2026-11-01"
              + " 10:01:00\",\"voice_prompt\":\"沉稳的男声\","
              + "\"preview_text\":\"你好，世界\"},\"request_id\":\"design-query\",\"usage\":{\"count\":1}}");
      DesignedVoice voice =
          client.audio().voiceDesign().get("vd-meta", "design-controller", audioOptions());
      assertEquals("vd-meta", voice.getVoice());
      assertEquals("qwen3-tts-vd-realtime", voice.getTargetModel());
      assertEquals(status, voice.getStatus());
      assertEquals("2026-11-01 10:00:00", voice.getGmtCreate());
      assertEquals("2026-11-01 10:01:00", voice.getGmtModified());
      assertEquals("沉稳的男声", voice.getVoicePrompt());
      assertEquals("你好，世界", voice.getPreviewText());
      assertNull(voice.getPreviewAudio());
      assertUsage(voice.getUsage(), 1);
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertAudioOverrides(request);
      JsonNode body = bodyOf(request);
      assertEquals("design-controller", body.get("model").asText());
      assertEquals("query_voice", body.get("input").get("action").asText());
      assertEquals("vd-meta", body.get("input").get("voice_id").asText());
      assertFalse(body.get("input").has("voice"));
    }
  }

  @Test
  void clonedVoiceQueryPreservesMetadataWithoutInventingId() throws Exception {
    enqueueJson(
        "{\"output\":{\"target_model\":\"cosyvoice-v1\",\"status\":\"OK\","
            + "\"resource_link\":\"https://example.invalid/voice\","
            + "\"gmt_create\":\"2026-11-01 10:00:00\",\"gmt_modified\":\"2026-11-01 10:01:00\"},"
            + "\"usage\":{\"count\":1}}");
    Voice voice = client.audio().voices().get("voice-1", "clone-controller", audioOptions());
    assertNull(voice.getVoiceId());
    assertNull(voice.getPreviewAudio());
    assertEquals("cosyvoice-v1", voice.getTargetModel());
    assertEquals("OK", voice.getStatus());
    assertEquals("https://example.invalid/voice", voice.getResourceLink());
    assertEquals("2026-11-01 10:00:00", voice.getGmtCreate());
    assertEquals("2026-11-01 10:01:00", voice.getGmtModified());
    assertUsage(voice.getUsage(), 1);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    JsonNode body = bodyOf(request);
    assertEquals("clone-controller", body.get("model").asText());
    assertEquals("query_voice", body.get("input").get("action").asText());
    assertEquals("voice-1", body.get("input").get("voice_id").asText());
  }

  @Test
  void voiceDesignListSupportsPrefixAndExistingUnfilteredOverloads() throws Exception {
    String fixture =
        "{\"output\":{\"voice_list\":[{\"voice_id\":\"vd-list\",\"status\":\"OK\","
            + "\"custom_metadata\":{\"kept\":true}}]},\"usage\":{\"count\":1}}";
    enqueueJson(fixture);
    DesignedVoiceList list = client.audio().voiceDesign().list("narrator", 2, 7);
    assertEquals("vd-list", list.getVoices().get(0).get("voice_id"));
    assertEquals("OK", list.getVoices().get(0).get("status"));
    assertEquals(
        Collections.singletonMap("kept", true), list.getVoices().get(0).get("custom_metadata"));
    assertUsage(list.getUsage(), 1);
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("voice-enrollment", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("list_voice", input.get("action").asText());
    assertEquals("narrator", input.get("prefix").asText());
    assertEquals(2, input.get("page_index").asInt());
    assertEquals(7, input.get("page_size").asInt());

    enqueueJson(fixture);
    client.audio().voiceDesign().list("narrator", 3, 8, "design-controller", audioOptions());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    body = bodyOf(request);
    assertEquals("design-controller", body.get("model").asText());
    assertEquals("narrator", body.get("input").get("prefix").asText());
    assertEquals("list_voice", body.get("input").get("action").asText());
    assertEquals(3, body.get("input").get("page_index").asInt());
    assertEquals(8, body.get("input").get("page_size").asInt());

    enqueueJson(fixture);
    client.audio().voiceDesign().list(0, 10, "design-controller", audioOptions());
    request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    body = bodyOf(request);
    assertEquals("design-controller", body.get("model").asText());
    assertEquals("list_voice", body.get("input").get("action").asText());
    assertFalse(body.get("input").has("prefix"));
    for (String prefix : Arrays.asList(null, "")) {
      enqueueJson(fixture);
      client.audio().voiceDesign().list(prefix, 0, 10);
      assertFalse(bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input").has("prefix"));
    }
  }

  @Test
  void clonedVoiceCreateAndListHonorOptionsAndPreserveUsage() throws Exception {
    enqueueJson("{\"output\":{\"voice_id\":\"voice-options\"},\"usage\":{\"count\":1}}");
    Voice voice =
        client
            .audio()
            .voices()
            .create(
                VoiceCreateParams.builder()
                    .targetModel("cosyvoice-v1")
                    .prefix("pre")
                    .url("http://files/sample.wav")
                    .model("clone-controller")
                    .extraInput(Collections.singletonMap("action", "delete_voice"))
                    .build(),
                audioOptions());
    assertUsage(voice.getUsage(), 1);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    JsonNode body = bodyOf(request);
    assertEquals("clone-controller", body.get("model").asText());
    assertEquals("create_voice", body.get("input").get("action").asText());
    assertEquals("http://files/sample.wav", body.get("input").get("url").asText());
    assertFalse(body.get("input").has("audio"));
    enqueueJson(
        "{\"output\":{\"voice_list\":[{\"voice_id\":\"voice-options\","
            + "\"extra_metadata\":42}]},\"usage\":{\"count\":1}}");
    VoiceList list = client.audio().voices().list("pre", 1, 5, "clone-controller", audioOptions());
    assertEquals("voice-options", list.getVoices().get(0).get("voice_id"));
    assertEquals(42, list.getVoices().get(0).get("extra_metadata"));
    assertUsage(list.getUsage(), 1);
    request = server.takeRequest(5, TimeUnit.SECONDS);
    assertAudioOverrides(request);
    body = bodyOf(request);
    assertEquals("clone-controller", body.get("model").asText());
    assertEquals("list_voice", body.get("input").get("action").asText());
    assertEquals("pre", body.get("input").get("prefix").asText());
  }

  @Test
  void voiceMutationsAcceptEmptyOutputAndCarryUsageAndEnvelope() throws Exception {
    for (String action : Arrays.asList("update_voice", "delete_voice", "design_delete")) {
      server.enqueue(
          new MockResponse()
              .setHeader("Content-Type", "application/json")
              .setHeader("X-Request-Id", "mutation-header-id")
              .setHeader("X-Audio-Response", "kept")
              .setBody("{\"output\":{},\"usage\":{\"count\":1}}"));
      VoiceOperationResult result;
      if (action.equals("update_voice")) {
        result =
            client
                .audio()
                .voices()
                .update("voice-1", "http://files/new.wav", "controller", audioOptions());
      } else if (action.equals("delete_voice")) {
        result = client.audio().voices().delete("voice-1", "controller", audioOptions());
      } else {
        result = client.audio().voiceDesign().delete("voice-1", "controller", audioOptions());
      }
      assertEquals(200, result.getStatusCode());
      assertEquals("mutation-header-id", result.getRequestId());
      assertNull(result.getCode());
      assertNull(result.getMessage());
      assertFalse(result.isError());
      assertEquals("kept", result.getHeaders().get("X-Audio-Response"));
      assertUsage(result.getUsage(), 1);
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertAudioOverrides(request);
      assertEquals("POST", request.getMethod());
      assertEquals("/services/audio/tts/customization", request.getPath());
      JsonNode body = bodyOf(request);
      assertEquals("controller", body.get("model").asText());
      JsonNode input = body.get("input");
      assertEquals(
          action.equals("design_delete") ? "delete_voice" : action, input.get("action").asText());
      assertEquals("voice-1", input.get("voice_id").asText());
      assertFalse(input.has("voice"));
      if (action.equals("update_voice")) {
        assertEquals("http://files/new.wav", input.get("url").asText());
      }
    }
  }

  @Test
  void allVoiceResponsesPreserveZeroAndMissingUsage() throws Exception {
    for (Integer count : Arrays.asList(0, null)) {
      String usage = (count == null ? "" : ",\"usage\":{\"count\":0}") + "}";
      enqueueJson(
          "{\"output\":{\"voice_id\":\"vd-usage\",\"target_model\":\"qwen3-tts-vd-realtime\","
              + "\"preview_audio\":{\"data\":\"UklGRg==\",\"sample_rate\":24000,\"response_format\":\"wav\"}}"
              + usage);
      assertUsage(client.audio().voiceDesign().create(designParams().build()).getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{\"voice_id\":\"v1\"}" + usage);
      assertUsage(
          client
              .audio()
              .voices()
              .create(
                  VoiceCreateParams.builder()
                      .targetModel("cosyvoice-v1")
                      .prefix("pre")
                      .url("http://files/sample.wav")
                      .build())
              .getUsage(),
          count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{\"voice_list\":[]}" + usage);
      assertUsage(client.audio().voiceDesign().list(0, 10).getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{\"voice_list\":[]}" + usage);
      assertUsage(client.audio().voices().list(null, 0, 10).getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{}" + usage);
      assertUsage(client.audio().voices().update("v1", "http://files/new.wav").getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{}" + usage);
      assertUsage(client.audio().voices().delete("v1").getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
      enqueueJson("{\"output\":{}" + usage);
      assertUsage(client.audio().voiceDesign().delete("v1").getUsage(), count);
      server.takeRequest(5, TimeUnit.SECONDS);
    }
  }

  @Test
  void voiceManagementPropagatesHttpAndBusinessErrors() {
    for (int status : Arrays.asList(400, 200)) {
      for (boolean designed : Arrays.asList(false, true)) {
        server.enqueue(
            new MockResponse()
                .setResponseCode(status)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    "{\"output\":{},\"code\":\"InvalidParameter\",\"message\":\"invalid voice\","
                        + "\"request_id\":\"error-id\"}"));
        BadRequestException error =
            assertThrows(
                BadRequestException.class,
                () -> {
                  if (designed) {
                    client.audio().voiceDesign().delete("vd-error");
                  } else {
                    client.audio().voices().update("v-error", "http://files/new.wav");
                  }
                });
        assertEquals("InvalidParameter", error.getCode());
        assertEquals("error-id", error.getRequestId());
      }
    }
  }

  @Test
  void voiceMutationErrorsRemainInspectableWhenRaiseOnErrorIsFalse() throws Exception {
    try (DashScopeClient quiet =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .raiseOnError(false)
            .maxRetries(0)
            .build()) {
      for (int status : Arrays.asList(400, 200)) {
        for (boolean designed : Arrays.asList(false, true)) {
          server.enqueue(
              new MockResponse()
                  .setResponseCode(status)
                  .setHeader("Content-Type", "application/json")
                  .setBody(
                      "{\"output\":{},\"code\":\"InvalidParameter\",\"message\":\"invalid voice\","
                          + "\"request_id\":\"error-id\"}"));
          VoiceOperationResult result =
              designed
                  ? quiet.audio().voiceDesign().delete("vd-error")
                  : quiet.audio().voices().update("v-error", "http://files/new.wav");
          assertTrue(result.isError());
          assertEquals(status, result.getStatusCode());
          assertEquals("InvalidParameter", result.getCode());
          assertEquals("invalid voice", result.getMessage());
          assertEquals("error-id", result.getRequestId());
          assertNull(result.getUsage());
        }
      }
    }
  }

  @Test
  void voiceDesignRequiresTypedPrefixAndValidIds() {
    for (String prefix : Arrays.asList(null, "")) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              designParams()
                  .prefix(prefix)
                  .extraInput(Collections.singletonMap("prefix", "cannot-satisfy-required-field"))
                  .build());
    }
    assertThrows(IllegalArgumentException.class, () -> designParams().targetModel("").build());
    assertThrows(IllegalArgumentException.class, () -> designParams().voicePrompt(null).build());
    assertThrows(IllegalArgumentException.class, () -> designParams().previewText("").build());
    assertThrows(IllegalArgumentException.class, () -> client.audio().voiceDesign().get(" "));
    assertThrows(IllegalArgumentException.class, () -> client.audio().voiceDesign().delete(null));
    assertThrows(IllegalArgumentException.class, () -> client.audio().voices().get(" "));
    assertThrows(IllegalArgumentException.class, () -> client.audio().voices().delete(null));
    assertThrows(IllegalArgumentException.class, () -> client.audio().voices().update("v1", ""));
    assertEquals(0, server.getRequestCount());
  }

  private static VoiceDesignCreateParams.Builder designParams() {
    return VoiceDesignCreateParams.builder()
        .targetModel("qwen3-tts-vd-realtime")
        .prefix("narrator")
        .voicePrompt("沉稳的男声")
        .previewText("你好，世界");
  }

  private static RequestOptions audioOptions() {
    return RequestOptions.builder()
        .apiKey("call-test-key")
        .workspace("audio-test-workspace")
        .header("X-Audio-Test", "override")
        .timeout(Duration.ofSeconds(2))
        .maxRetries(0)
        .build();
  }

  private static void assertAudioOverrides(RecordedRequest request) {
    assertEquals("Bearer call-test-key", request.getHeader("Authorization"));
    assertEquals("audio-test-workspace", request.getHeader("X-DashScope-WorkSpace"));
    assertEquals("override", request.getHeader("X-Audio-Test"));
  }

  private static void assertUsage(Usage usage, Integer count) {
    if (count == null) {
      assertNull(usage);
    } else {
      assertNotNull(usage);
      assertEquals(Collections.singletonMap("count", count), usage.getExtra());
    }
  }

  @Test
  void phrasesCreatePostsCompileJob() throws Exception {
    enqueueJson("{\"output\":{\"finetuned_output\":\"phrase-1\",\"status\":\"PENDING\"}}");
    Map<String, Object> phrases = new LinkedHashMap<>();
    phrases.put("阿里巴巴", 3);
    Phrase phrase =
        client
            .audio()
            .phrases()
            .create(PhraseCreateParams.builder().model("paraformer-v2").phrases(phrases).build());
    // finetuned_output is the compiled resource id (phraseId alias).
    assertEquals("phrase-1", phrase.getPhraseId());
    assertEquals("PENDING", phrase.getStatus());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/fine-tunes", request.getPath());
    JsonNode body = bodyOf(request);
    assertEquals("paraformer-v2", body.get("model").asText());
    assertEquals("compile_asr_phrase", body.get("training_type").asText());
    assertTrue(body.get("training_file_ids").isArray());
    assertEquals(0, body.get("training_file_ids").size());
    assertTrue(body.get("validation_file_ids").isArray());
    assertEquals(3, body.get("hyper_parameters").get("phrase_list").get("阿里巴巴").asInt());
    assertFalse(body.has("finetuned_output"));
  }

  @Test
  void phrasesUpdateGetListDelete() throws Exception {
    // update carries finetuned_output = phraseId.
    enqueueJson("{\"output\":{\"finetuned_output\":\"phrase-1\",\"status\":\"RUNNING\"}}");
    Phrase updated =
        client
            .audio()
            .phrases()
            .update(
                "phrase-1",
                PhraseCreateParams.builder()
                    .model("paraformer-v2")
                    .phrases(Collections.singletonMap("阿里云", 5))
                    .build());
    assertEquals("phrase-1", updated.getPhraseId());
    JsonNode updateBody = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("phrase-1", updateBody.get("finetuned_output").asText());
    assertEquals(5, updateBody.get("hyper_parameters").get("phrase_list").get("阿里云").asInt());

    // get rides /fine-tunes/outputs/{id}; job_id is the legacy id alias.
    enqueueJson("{\"output\":{\"job_id\":\"phrase-1\",\"status\":\"SUCCEEDED\"}}");
    Phrase got = client.audio().phrases().get("phrase-1");
    assertEquals("phrase-1", got.getPhraseId());
    RecordedRequest get = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("GET", get.getMethod());
    assertEquals("/fine-tunes/outputs/phrase-1", get.getPath());

    // list: page_no/page_size query; jobs + total aliases.
    enqueueJson(
        "{\"output\":{\"jobs\":[{\"job_id\":\"p1\"},{\"job_id\":\"p2\"}],"
            + "\"page_no\":2,\"page_size\":5,\"total\":7}}");
    PhraseList list = client.audio().phrases().list(2, 5);
    assertEquals(2, list.getPageNo());
    assertEquals(5, list.getPageSize());
    assertEquals(7, list.getTotalCount());
    assertEquals(2, list.getPhrases().size());
    assertEquals("p1", list.getPhrases().get(0).getPhraseId());
    RecordedRequest listReq = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/fine-tunes/outputs?page_no=2&page_size=5", listReq.getPath());

    // delete returns JobStatus.
    enqueueJson("{\"output\":{\"status\":\"SUCCEEDED\"}}");
    JobStatus deleted = client.audio().phrases().delete("phrase-1");
    assertEquals("SUCCEEDED", deleted.getStatus());
    RecordedRequest delete = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("DELETE", delete.getMethod());
    assertEquals("/fine-tunes/outputs/phrase-1", delete.getPath());
  }

  @Test
  void phrasesValidationRejectsBadInput() {
    assertThrows(
        IllegalArgumentException.class, () -> PhraseCreateParams.builder().model("m").build());
    assertThrows(IllegalArgumentException.class, () -> client.audio().phrases().get(""));
    assertThrows(IllegalArgumentException.class, () -> client.audio().phrases().delete(null));
    assertEquals(0, server.getRequestCount());
  }
}
