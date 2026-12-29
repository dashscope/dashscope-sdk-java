// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.common.Page;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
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

/** MockWebServer tests for {@code videos()}. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class VideosMockTest {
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

  private static JsonNode bodyOf(RecordedRequest request) throws IOException {
    return MAPPER.readTree(request.getBody().readUtf8());
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  @Test
  void legacyGenerateSubmitsAndWaits() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vid-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vid-1\",\"task_status\":\"SUCCEEDED\","
                + "\"video_url\":\"https://vid/1.mp4\"},\"request_id\":\"r2\"}"));

    Job job =
        client
            .videos()
            .generate(
                VideoGenerateParams.builder()
                    .model("wanx2.1-t2v-turbo")
                    .prompt("一只猫")
                    .imageUrl("https://ref/first.png")
                    .size("1280x720")
                    .duration(5)
                    .seed(7)
                    .promptExtend(true)
                    .watermark(true)
                    .parameters(Collections.singletonMap("duration", 3))
                    .build());

    assertTrue(job.isSucceeded());
    assertEquals("https://vid/1.mp4", job.getVideoUrl());
    assertEquals("https://vid/1.mp4", job.getResultUrl());

    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/video-generation/video-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    assertEquals("wanx2.1-t2v-turbo", body.get("model").asText());
    assertEquals("一只猫", body.get("input").get("prompt").asText());
    // Legacy wire spelling; the public name is imageUrl.
    assertEquals("https://ref/first.png", body.get("input").get("img_url").asText());
    assertFalse(body.get("input").has("media"));
    JsonNode parameters = body.get("parameters");
    // Videos do NOT normalize x -> * (unlike images).
    assertEquals("1280x720", parameters.get("size").asText());
    // Named kwargs win over the parameters map.
    assertEquals(5, parameters.get("duration").asInt());
    assertEquals(7, parameters.get("seed").asInt());
    assertTrue(parameters.get("prompt_extend").asBoolean());
    assertTrue(parameters.get("watermark").asBoolean());

    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-vid-1", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void mediaProtocolBuildsMediaList() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vid-2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r3\"}"));

    List<Map<String, Object>> media =
        Arrays.asList(
            mapOf("type", "last_frame", "url", "oss://dir/last.png"),
            mapOf("type", "driving_audio", "url", "oss://dir/voice.mp3"));
    Job job =
        client
            .videos()
            .jobs()
            .create(
                VideoGenerateParams.builder()
                    .model("wan2.7-i2v")
                    .imageUrl("oss://dir/first.png")
                    .media(media)
                    .resolution("1080P")
                    .ratio("16:9")
                    .build());

    assertEquals("task-vid-2", job.getTaskId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/video-generation/video-synthesis", request.getPath());
    // Existing oss:// references: resolve header without any upload traffic.
    assertEquals("enable", request.getHeader("X-DashScope-OssResourceResolve"));
    JsonNode body = bodyOf(request);
    JsonNode items = body.get("input").get("media");
    // image_url is shorthand and lands first as a first_frame asset.
    assertEquals("first_frame", items.get(0).get("type").asText());
    assertEquals("oss://dir/first.png", items.get(0).get("url").asText());
    assertEquals("last_frame", items.get(1).get("type").asText());
    assertEquals("driving_audio", items.get(2).get("type").asText());
    assertFalse(body.get("input").has("img_url"));
    assertEquals("1080P", body.get("parameters").get("resolution").asText());
    assertEquals("16:9", body.get("parameters").get("ratio").asText());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void additionalMediaFamiliesUseFirstFrameShorthand() throws Exception {
    for (String model : new String[] {"happywan-1.0", "wan3.0-video"}) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-media\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"r-media\"}"));
      client
          .videos()
          .jobs()
          .create(
              VideoGenerateParams.builder().model(model).imageUrl("https://ref/first.png").build());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/aigc/video-generation/video-synthesis", request.getPath());
      JsonNode input = bodyOf(request).get("input");
      assertTrue(input.has("media"), model + " must use the media protocol");
      assertEquals("first_frame", input.get("media").get(0).get("type").asText());
      assertEquals("https://ref/first.png", input.get("media").get(0).get("url").asText());
      assertFalse(input.has("img_url"));
    }
  }

  @Test
  void exactMediaModelsUseTheirOwnImageTypes() throws Exception {
    String[][] cases = {
      {"vidu/viduq2-pro-fast_img2video", "image"},
      {"pixverse/pixverse-v6-it2v", "image_url"},
      {"pixverse/pixverse-v6-kf2v", "first_frame"},
      {"pixverse/pixverse-v6-r2v", "image_url"}
    };
    for (String[] testCase : cases) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-media-type\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"r-media-type\"}"));
      client
          .videos()
          .jobs()
          .create(
              VideoGenerateParams.builder()
                  .model(testCase[0])
                  .imageUrl("https://ref/image.png")
                  .build());
      JsonNode input = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
      assertTrue(input.has("media"), testCase[0] + " must use the media protocol");
      assertEquals(testCase[1], input.get("media").get(0).get("type").asText());
      assertEquals("https://ref/image.png", input.get("media").get(0).get("url").asText());
      assertFalse(input.has("img_url"));
    }
  }

  @Test
  void optionalMediaFamiliesAllowPromptOnlyRequests() throws Exception {
    for (String model : new String[] {"happywan-1.0", "wan3.0-video"}) {
      assertTrue(VideoGenerateParams.usesMediaProtocol(model));
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-prompt\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"r-prompt\"}"));
      client
          .videos()
          .jobs()
          .create(VideoGenerateParams.builder().model(model).prompt("a cat").build());
      JsonNode input = bodyOf(server.takeRequest(5, TimeUnit.SECONDS)).get("input");
      assertEquals("a cat", input.get("prompt").asText());
      assertFalse(input.has("media"));
    }
  }

  @Test
  void legacyKeyframesUseRouteAndPreserveCommonFields() throws Exception {
    Map<String, Object> rawParameters = new HashMap<>();
    rawParameters.put("duration", 3);
    rawParameters.put("custom", "kept");
    for (String model :
        new String[] {"wan2.1-kf2v-plus", "wan2.2-kf2v-flash", "wanx2.1-kf2v-plus"}) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-kf\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"r-kf\"}"));
      client
          .videos()
          .jobs()
          .create(
              VideoGenerateParams.builder()
                  .model(model)
                  .prompt("a cat")
                  .imageUrl("https://ref/first.png")
                  .seed(7)
                  .size("1280x720")
                  .duration(5)
                  .resolution("720P")
                  .ratio("16:9")
                  .promptExtend(true)
                  .watermark(false)
                  .parameters(rawParameters)
                  .extraInput(Collections.singletonMap("last_frame_url", "https://ref/last.png"))
                  .build());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/aigc/image2video/video-synthesis", request.getPath());
      JsonNode body = bodyOf(request);
      JsonNode input = body.get("input");
      assertEquals("a cat", input.path("prompt").asText());
      assertEquals("https://ref/first.png", input.get("first_frame_url").asText());
      assertEquals("https://ref/last.png", input.get("last_frame_url").asText());
      assertFalse(input.has("image_url"));
      assertFalse(input.has("img_url"));
      JsonNode parameters = body.get("parameters");
      assertEquals(7, parameters.get("seed").asInt());
      assertEquals("1280x720", parameters.get("size").asText());
      assertEquals(5, parameters.get("duration").asInt());
      assertEquals("720P", parameters.get("resolution").asText());
      assertEquals("16:9", parameters.get("ratio").asText());
      assertTrue(parameters.get("prompt_extend").asBoolean());
      assertFalse(parameters.get("watermark").asBoolean());
      assertEquals("kept", parameters.get("custom").asText());
    }
  }

  @Test
  void videoRetalkUsesReferenceImageField() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-retalk\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r-retalk\"}"));
    client
        .videos()
        .jobs()
        .create(
            VideoGenerateParams.builder()
                .model("videoretalk")
                .imageUrl("https://ref/face.png")
                .videoUrl("https://ref/video.mp4")
                .audioUrl("https://ref/audio.mp3")
                .build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2video/video-synthesis", request.getPath());
    JsonNode input = bodyOf(request).get("input");
    assertTrue(input.has("ref_image_url"));
    assertEquals("https://ref/face.png", input.get("ref_image_url").asText());
    assertFalse(input.has("image_url"));
  }

  @Test
  void mediaProtocolValidation() {
    // imageUrl duplicating an explicit first_frame media item.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.7-i2v")
                .imageUrl("https://ref/first.png")
                .media(
                    Collections.singletonList(
                        mapOf("type", "first_frame", "url", "https://ref/f.png")))
                .build());
    // Media-protocol model with neither media nor imageUrl.
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> VideoGenerateParams.builder().model("wan2.7-i2v").prompt("p").build());
    assertTrue(e.getMessage().contains("wan2.7-i2v"));
  }

  @Test
  void exactMediaModelsRejectDuplicateImageShorthand() {
    String[][] cases = {
      {"vidu/viduq2-pro-fast_img2video", "image"},
      {"pixverse/pixverse-v6-it2v", "image_url"}
    };
    for (String[] testCase : cases) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () ->
                  VideoGenerateParams.builder()
                      .model(testCase[0])
                      .imageUrl("https://ref/image.png")
                      .media(
                          Collections.singletonList(
                              mapOf("type", testCase[1], "url", "https://ref/other.png")))
                      .build());
      assertTrue(e.getMessage().contains(testCase[1]));
    }
  }

  @Test
  void legacyRequiresSomeInput() {
    assertThrows(
        IllegalArgumentException.class,
        () -> VideoGenerateParams.builder().model("wanx2.1-t2v-turbo").build());
  }

  @Test
  void extraInputAndFunctionMergeIntoInput() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vid-3\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r4\"}"));
    Map<String, Object> extra = new HashMap<>();
    extra.put("ref_strength", 0.5);
    client
        .videos()
        .jobs()
        .create(
            VideoGenerateParams.builder()
                .model("wanx2.1-t2v-turbo")
                .prompt("p")
                .function("video_editing")
                .extraInput(extra)
                .build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals(0.5, body.get("input").get("ref_strength").asDouble());
    assertEquals("video_editing", body.get("input").get("function").asText());
    // An empty merge produces no parameters node at all.
    assertNull(body.get("parameters"));
  }

  @Test
  void cancelAndList() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vid-4\",\"task_status\":\"CANCELED\"},"
                + "\"request_id\":\"r5\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"data\":[{\"task_id\":\"t1\",\"task_status\":\"SUCCEEDED\"},"
                + "{\"task_id\":\"t2\",\"task_status\":\"RUNNING\"}],"
                + "\"total\":2,\"page_no\":1,\"page_size\":10},\"request_id\":\"r6\"}"));

    Job canceled = client.videos().jobs().cancel("task-vid-4", RequestOptions.NONE);
    assertEquals(Job.CANCELED, canceled.getTaskStatus());
    assertTrue(canceled.isFinished());
    RecordedRequest cancel = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", cancel.getMethod());
    assertEquals("/tasks/task-vid-4/cancel", cancel.getPath());

    Map<String, String> query = new HashMap<>();
    query.put("page_no", "1");
    query.put("page_size", "10");
    query.put("model_name", "wanx2.1-t2v-turbo");
    Page<Job> page = client.videos().jobs().list(query, RequestOptions.NONE);
    assertEquals(2, page.getTotalCount());
    assertEquals(2, page.getItems().size());
    assertEquals("t1", page.getItems().get(0).getTaskId());
    assertEquals("r6", page.getRequestId());
    RecordedRequest list = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("GET", list.getMethod());
    assertTrue(list.getPath().startsWith("/tasks?"));
    assertTrue(list.getPath().contains("page_no=1"));
    assertTrue(list.getPath().contains("model_name=wanx2.1-t2v-turbo"));
  }

  @Test
  void happyHorseI2vImageUrlBecomesFirstFrameMedia() throws Exception {
    for (String model : new String[] {"happyhorse-1.1-i2v", "happyhorse-1.0-i2v"}) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-hh\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"rh1\"}"));
      client
          .videos()
          .jobs()
          .create(
              VideoGenerateParams.builder()
                  .model(model)
                  .prompt("镜头缓缓推进")
                  .imageUrl("https://ref/first.png")
                  .resolution("720P")
                  .duration(5)
                  .watermark(false)
                  .seed(7)
                  .build());
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/aigc/video-generation/video-synthesis", request.getPath());
      assertEquals("enable", request.getHeader("X-DashScope-Async"));
      JsonNode body = bodyOf(request);
      assertEquals(model, body.get("model").asText());
      JsonNode items = body.get("input").get("media");
      assertEquals(1, items.size());
      assertEquals("first_frame", items.get(0).get("type").asText());
      assertEquals("https://ref/first.png", items.get(0).get("url").asText());
      assertFalse(body.get("input").has("img_url"));
      assertEquals("720P", body.get("parameters").get("resolution").asText());
      assertEquals(5, body.get("parameters").get("duration").asInt());
      assertFalse(body.get("parameters").get("watermark").asBoolean());
      assertEquals(7, body.get("parameters").get("seed").asInt());
    }
  }

  @Test
  void happyHorseGenerateWaitsAndReadsTopLevelVideoUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-hh2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rh2\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-hh2\",\"task_status\":\"SUCCEEDED\","
                + "\"video_url\":\"https://vid/hh.mp4\",\"orig_prompt\":\"p\"},"
                + "\"usage\":{\"duration\":5,\"video_count\":1},\"request_id\":\"rh3\"}"));
    Job job =
        client
            .videos()
            .generate(
                VideoGenerateParams.builder()
                    .model("happyhorse-1.1-i2v")
                    .imageUrl("https://ref/f.png")
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals("https://vid/hh.mp4", job.getVideoUrl());
    assertEquals(
        "/services/aigc/video-generation/video-synthesis",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
    assertEquals("/tasks/task-hh2", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void videoEditExplicitMediaAndAudioSettingPassThrough() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-ve\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rh4\"}"));
    Map<String, Object> audioSetting = new HashMap<>();
    audioSetting.put("voice", "longwan");
    // Representative non-media-prefix id: routing is prefix-based, explicit media passes through.
    client
        .videos()
        .jobs()
        .create(
            VideoGenerateParams.builder()
                .model("happyhorse-1.0-video-edit")
                .prompt("换人")
                .media(
                    Collections.singletonList(
                        mapOf("type", "reference_image", "url", "https://ref/r.png")))
                .parameters(Collections.singletonMap("audio_setting", audioSetting))
                .build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("reference_image", body.get("input").get("media").get(0).get("type").asText());
    assertEquals("longwan", body.get("parameters").get("audio_setting").get("voice").asText());
  }

  @Test
  void nonMediaPrefixKeepsImgUrlShorthand() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-w3\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rh5\"}"));
    client
        .videos()
        .jobs()
        .create(
            VideoGenerateParams.builder()
                .model("wan3.0-i2v")
                .prompt("p")
                .imageUrl("https://ref/f.png")
                .build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("https://ref/f.png", body.get("input").get("img_url").asText());
    assertFalse(body.get("input").has("media"));
  }

  @Test
  void happyHorseValidationMatchesMediaProtocol() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> VideoGenerateParams.builder().model("happyhorse-1.1-i2v").prompt("p").build());
    assertTrue(e.getMessage().contains("happyhorse-1.1-i2v"));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("happyhorse-1.0-i2v")
                .imageUrl("https://ref/f.png")
                .media(
                    Collections.singletonList(
                        mapOf("type", "first_frame", "url", "https://ref/g.png")))
                .build());
  }

  @Test
  void asyncHappyHorseGenerateWaits() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-ahh\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"rah1\"}"));
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-ahh\",\"task_status\":\"SUCCEEDED\","
                  + "\"video_url\":\"https://vid/ahh.mp4\"},\"request_id\":\"rah2\"}"));
      Job job =
          async
              .videos()
              .generate(
                  VideoGenerateParams.builder()
                      .model("happyhorse-1.0-i2v")
                      .imageUrl("https://ref/f.png")
                      .build())
              .get(10, TimeUnit.SECONDS);
      assertTrue(job.isSucceeded());
      assertEquals("https://vid/ahh.mp4", job.getVideoUrl());
      assertEquals(
          "/services/aigc/video-generation/video-synthesis",
          server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/tasks/task-ahh", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    }
  }

  private static Map<String, Object> mapOf(String k1, Object v1, String k2, Object v2) {
    Map<String, Object> map = new HashMap<>();
    map.put(k1, v1);
    map.put(k2, v2);
    return map;
  }
}
