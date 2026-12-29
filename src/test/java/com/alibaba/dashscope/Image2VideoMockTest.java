// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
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

/** MockWebServer tests for the image2video route (animate / s2v / videoretalk). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class Image2VideoMockTest {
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
  void animateMoveSubmitsAndReadsNestedVideoUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-an-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"ra1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-an-1\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":{\"video_url\":\"https://vid/animate.mp4\"}},"
                + "\"usage\":{\"video_duration\":5.2,\"video_ratio\":\"standard\"},"
                + "\"request_id\":\"ra2\"}"));
    Job job =
        client
            .videos()
            .generate(
                VideoGenerateParams.builder()
                    .model("wan2.2-animate-move")
                    .imageUrl("https://ref/person.jpeg")
                    .videoUrl("https://ref/dance.mp4")
                    .mode("wan-std")
                    .watermark(true)
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals("https://vid/animate.mp4", job.getVideoUrl());
    assertEquals("https://vid/animate.mp4", job.getResultUrl());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2video/video-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    assertEquals("wan2.2-animate-move", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("https://ref/person.jpeg", input.get("image_url").asText());
    assertEquals("https://ref/dance.mp4", input.get("video_url").asText());
    // animate documents watermark in the input section, not parameters.
    assertTrue(input.get("watermark").asBoolean());
    assertFalse(input.has("prompt"));
    assertFalse(input.has("img_url"));
    assertFalse(input.has("media"));
    assertEquals("wan-std", body.get("parameters").get("mode").asText());
    assertNull(body.get("parameters").get("watermark"));
    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-an-1", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void animateMixSharesTheAnimateContract() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-an-2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"ra3\"}"));
    client
        .videos()
        .jobs()
        .create(
            VideoGenerateParams.builder()
                .model("wan2.2-animate-mix")
                .imageUrl("https://ref/person.jpeg")
                .videoUrl("https://ref/scene.mp4")
                .mode("wan-pro")
                .parameters(Collections.singletonMap("check_image", false))
                .build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals("wan2.2-animate-mix", body.get("model").asText());
    assertEquals("wan-pro", body.get("parameters").get("mode").asText());
    assertFalse(body.get("parameters").get("check_image").asBoolean());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void s2vSubmitsAndReadsNestedVideoUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-s2v\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rs1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-s2v\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":{\"video_url\":\"https://vid/s2v.mp4\"}},"
                + "\"usage\":{\"duration\":18.13,\"SR\":480},\"request_id\":\"rs2\"}"));
    Job job =
        client
            .videos()
            .generate(
                VideoGenerateParams.builder()
                    .model("wan2.2-s2v")
                    .imageUrl("https://ref/face.jpg")
                    .audioUrl("https://ref/voice.mp3")
                    .resolution("720P")
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals("https://vid/s2v.mp4", job.getVideoUrl());
    assertEquals(480, job.getUsage().get("SR").asInt());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2video/video-synthesis", submit.getPath());
    JsonNode body = bodyOf(submit);
    JsonNode input = body.get("input");
    assertEquals("https://ref/face.jpg", input.get("image_url").asText());
    assertEquals("https://ref/voice.mp3", input.get("audio_url").asText());
    assertFalse(input.has("video_url"));
    assertEquals("720P", body.get("parameters").get("resolution").asText());
    assertEquals("/tasks/task-s2v", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void videoretalkReadsTopLevelVideoUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-rt\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rr1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-rt\",\"task_status\":\"SUCCEEDED\","
                + "\"video_url\":\"https://vid/retalk.mp4\"},\"request_id\":\"rr2\"}"));
    Job job =
        client
            .videos()
            .generate(
                VideoGenerateParams.builder()
                    .model("videoretalk")
                    .videoUrl("https://ref/talk.mp4")
                    .audioUrl("https://ref/voice.wav")
                    .refImageUrl("https://ref/face.jpg")
                    .parameters(Collections.singletonMap("video_extension", true))
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals("https://vid/retalk.mp4", job.getVideoUrl());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2video/video-synthesis", submit.getPath());
    JsonNode body = bodyOf(submit);
    JsonNode input = body.get("input");
    assertEquals("https://ref/talk.mp4", input.get("video_url").asText());
    assertEquals("https://ref/voice.wav", input.get("audio_url").asText());
    assertEquals("https://ref/face.jpg", input.get("ref_image_url").asText());
    assertFalse(input.has("image_url"));
    assertTrue(body.get("parameters").get("video_extension").asBoolean());
    assertEquals("/tasks/task-rt", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void image2videoValidation() {
    // animate: mode required and restricted to the two service modes.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.2-animate-move")
                .imageUrl("https://ref/p.jpg")
                .videoUrl("https://ref/v.mp4")
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.2-animate-move")
                .imageUrl("https://ref/p.jpg")
                .videoUrl("https://ref/v.mp4")
                .mode("fast")
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.2-animate-mix")
                .imageUrl("https://ref/p.jpg")
                .mode("wan-std")
                .build());
    // s2v: image + audio.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.2-s2v")
                .imageUrl("https://ref/p.jpg")
                .build());
    // videoretalk: video + audio.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("videoretalk")
                .videoUrl("https://ref/v.mp4")
                .build());
    // media list is not accepted on the image2video route.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoGenerateParams.builder()
                .model("wan2.2-animate-move")
                .imageUrl("https://ref/p.jpg")
                .videoUrl("https://ref/v.mp4")
                .mode("wan-std")
                .media(
                    Collections.singletonList(
                        mapOf("type", "first_frame", "url", "https://ref/f.png")))
                .build());
  }

  @Test
  void asyncImage2VideoGenerateWaits() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-aan\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"ran1\"}"));
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-aan\",\"task_status\":\"SUCCEEDED\","
                  + "\"results\":{\"video_url\":\"https://vid/async.mp4\"}},\"request_id\":\"ran2\"}"));
      Job job =
          async
              .videos()
              .generate(
                  VideoGenerateParams.builder()
                      .model("wan2.2-animate-mix")
                      .imageUrl("https://ref/p.jpg")
                      .videoUrl("https://ref/v.mp4")
                      .mode("wan-std")
                      .build())
              .get(10, TimeUnit.SECONDS);
      assertTrue(job.isSucceeded());
      assertEquals("https://vid/async.mp4", job.getVideoUrl());
      assertEquals(
          "/services/aigc/image2video/video-synthesis",
          server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/tasks/task-aan", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    }
  }

  private static Map<String, Object> mapOf(String k1, Object v1, String k2, Object v2) {
    Map<String, Object> map = new HashMap<>();
    map.put(k1, v1);
    map.put(k2, v2);
    return map;
  }
}
