// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.images.ImageGenerateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

/** MockWebServer tests for {@code images()}. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ImagesMockTest {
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
            "{\"output\":{\"task_id\":\"task-img-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-img-1\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":[{\"url\":\"https://img/1.png\"},{\"url\":\"https://img/2.png\"}]},"
                + "\"usage\":{\"image_count\":2},\"request_id\":\"r2\"}"));

    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("wanx2.1-t2i-turbo")
                    .prompt("一只猫")
                    .negativePrompt("模糊")
                    .size("1024x1024")
                    .n(2)
                    .seed(42)
                    .style("<auto>")
                    .promptExtend(true)
                    .watermark(false)
                    .parameters(Collections.singletonMap("size", "512*512"))
                    .build());

    assertTrue(job.isSucceeded());
    assertEquals(2, job.getImageUrls().size());
    assertEquals("https://img/1.png", job.getResultUrl());
    // Service-specific counters land in usage extra (design §3).
    assertEquals(2, job.getUsage().get("image_count").asInt());

    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/text2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    assertEquals("wanx2.1-t2i-turbo", body.get("model").asText());
    assertEquals("一只猫", body.get("input").get("prompt").asText());
    // negative_prompt lives in input on the legacy protocol.
    assertEquals("模糊", body.get("input").get("negative_prompt").asText());
    JsonNode parameters = body.get("parameters");
    // x normalized to the wire form; the named kwarg wins over parameters.
    assertEquals("1024*1024", parameters.get("size").asText());
    assertEquals(2, parameters.get("n").asInt());
    assertEquals(42, parameters.get("seed").asInt());
    assertEquals("<auto>", parameters.get("style").asText());
    assertTrue(parameters.get("prompt_extend").asBoolean());
    assertFalse(parameters.get("watermark").asBoolean());

    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-img-1", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void multimodalGenerateAnswersSynchronously() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
                + "[{\"image\":\"https://img/a.png\"},{\"image\":\"https://img/b.png\"}]}}]},"
                + "\"usage\":{\"input_tokens\":5},\"request_id\":\"r3\"}"));

    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("wan2.6-t2i-preview")
                    .prompt("一座山")
                    .imageUrls(Collections.singletonList("https://ref/x.png"))
                    .negativePrompt("雪")
                    .build());

    // The sync answer is wrapped as a finished Job; choices image parts lift to results.
    assertTrue(job.isSucceeded());
    assertEquals(2, job.getImageUrls().size());
    assertEquals("https://img/b.png", job.getImageUrls().get(1));
    assertEquals("r3", job.getRequestId());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
    // One-shot sync: no async header.
    assertNull(request.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(request);
    JsonNode content = body.get("input").get("messages").get(0).get("content");
    assertEquals("user", body.get("input").get("messages").get(0).get("role").asText());
    assertEquals("一座山", content.get(0).get("text").asText());
    assertEquals("https://ref/x.png", content.get(1).get("image").asText());
    // negative_prompt lives in parameters on the multimodal protocol.
    assertEquals("雪", body.get("parameters").get("negative_prompt").asText());
    assertFalse(body.get("input").has("negative_prompt"));
    // No polling: exactly one request.
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void multimodalJobsCreateRoutesToTaskEndpoint() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-img-2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r4\"}"));

    Job job =
        client
            .images()
            .jobs()
            .create(
                ImageGenerateParams.builder()
                    .model("wan2.6-image")
                    .prompt("p")
                    .imageUrls(Collections.singletonList("oss://already/there.png"))
                    .build());

    assertEquals("task-img-2", job.getTaskId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image-generation/generation", request.getPath());
    assertEquals("enable", request.getHeader("X-DashScope-Async"));
    // Existing oss:// reference: resolve header without any upload traffic.
    assertEquals("enable", request.getHeader("X-DashScope-OssResourceResolve"));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void localImageUploadsThenSubmitsWithResolveHeader() throws Exception {
    Path image = Files.createTempFile("img-test", ".png");
    try {
      Files.write(image, new byte[] {1, 2, 3});
      String uploadHost = server.url("/").toString().replaceAll("/$", "");
      server.enqueue(
          okJson(
              "{\"data\":{\"upload_host\":\""
                  + uploadHost
                  + "\",\"oss_access_key_id\":\"ak\","
                  + "\"signature\":\"sig\",\"policy\":\"pol\",\"upload_dir\":\"dir/img\","
                  + "\"x_oss_object_acl\":\"private\",\"x_oss_forbid_overwrite\":\"true\"}}"));
      server.enqueue(new MockResponse().setResponseCode(200).setBody(""));
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-img-3\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"r5\"}"));

      client
          .images()
          .jobs()
          .create(
              ImageGenerateParams.builder()
                  .model("wan2.6-image")
                  .prompt("p")
                  .imageUrls(Collections.singletonList(image.toAbsolutePath().toString()))
                  .build());

      RecordedRequest policy = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("GET", policy.getMethod());
      assertTrue(policy.getPath().startsWith("/uploads?action=getPolicy&model=wan2.6-image"));

      RecordedRequest upload = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("POST", upload.getMethod());
      assertTrue(upload.getBody().readUtf8().contains("name=\"file\""));

      RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("enable", submit.getHeader("X-DashScope-OssResourceResolve"));
      JsonNode content = bodyOf(submit).get("input").get("messages").get(0).get("content");
      assertTrue(content.get(1).get("image").asText().startsWith("oss://dir/img/img-test"));
    } finally {
      Files.deleteIfExists(image);
    }
  }

  @Test
  void validationRejectsMissingModelOrPrompt() {
    assertThrows(
        IllegalArgumentException.class, () -> ImageGenerateParams.builder().prompt("p").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> ImageGenerateParams.builder().model("wanx2.1-t2i-turbo").build());
  }

  @Test
  void extraInputMergesIntoInput() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-img-4\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"r6\"}"));
    Map<String, Object> extra = new HashMap<>();
    extra.put("ref_strength", 0.6);
    client
        .images()
        .jobs()
        .create(
            ImageGenerateParams.builder()
                .model("wanx2.1-t2i-turbo")
                .prompt("p")
                .function("stylization_all")
                .extraInput(extra)
                .build());
    JsonNode body = bodyOf(server.takeRequest(5, TimeUnit.SECONDS));
    assertEquals(0.6, body.get("input").get("ref_strength").asDouble());
    assertEquals("stylization_all", body.get("input").get("function").asText());
  }

  @Test
  void qwenImageSyncKeepsReferenceImagesAndTypedKnobs() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
                + "[{\"image\":\"https://img/q1.png\"}]}}],\"rewrite_status\":\"success\"},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rq1\"}"));
    // RED safety: pre-fix code submits + polls; keep a second canned response so the test
    // fails on assertions instead of hanging.
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"t-red\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":[{\"url\":\"https://img/red.png\"}]},\"request_id\":\"rq1b\"}"));

    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("qwen-image-3.0-pro")
                    .prompt("把背景换成雪山")
                    .imageUrls(Arrays.asList("https://ref/a.png", "https://ref/b.png"))
                    .negativePrompt("低质量")
                    .responseFormat("url")
                    .promptExtendMode("direct")
                    .enableThinking(true)
                    .n(1)
                    .size("1328x1328")
                    .build());

    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/q1.png"), job.getImageUrls());

    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
    assertNull(request.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(request);
    JsonNode content = body.get("input").get("messages").get(0).get("content");
    assertEquals("把背景换成雪山", content.get(0).get("text").asText());
    assertEquals("https://ref/a.png", content.get(1).get("image").asText());
    assertEquals("https://ref/b.png", content.get(2).get("image").asText());
    JsonNode parameters = body.get("parameters");
    assertEquals("url", parameters.get("response_format").asText());
    assertEquals("direct", parameters.get("prompt_extend_mode").asText());
    assertTrue(parameters.get("enable_thinking").asBoolean());
    assertEquals("低质量", parameters.get("negative_prompt").asText());
    assertEquals("1328*1328", parameters.get("size").asText());
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void qwenImageAsyncCreateRoutesToTaskEndpoint() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-qimg\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rq2\"}"));
    Job job =
        client
            .images()
            .jobs()
            .create(
                ImageGenerateParams.builder().model("qwen-image-2.1-turbo").prompt("p").build());
    assertEquals("task-qimg", job.getTaskId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image-generation/generation", request.getPath());
    assertEquals("enable", request.getHeader("X-DashScope-Async"));
    assertEquals("qwen-image-2.1-turbo", bodyOf(request).get("model").asText());
  }

  @Test
  void viduGenerateSubmitsThenWaits() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vidu\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rv1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vidu\",\"task_status\":\"SUCCEEDED\","
                + "\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
                + "\"content\":[{\"image\":\"https://img/v1.png\",\"type\":\"image\"}]}}]},"
                + "\"usage\":{\"image_count\":1,\"size\":\"1024*1024\",\"SR\":\"1K\"},"
                + "\"request_id\":\"rv2\"}"));

    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("vidu/viduq2-pro_reference2image")
                    .prompt("参考图风格生成一张海报")
                    .imageUrls(Collections.singletonList("https://ref/v.png"))
                    .build());

    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/v1.png"), job.getImageUrls());

    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image-generation/generation", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode content = bodyOf(submit).get("input").get("messages").get(0).get("content");
    assertEquals("参考图风格生成一张海报", content.get(0).get("text").asText());
    assertEquals("https://ref/v.png", content.get(1).get("image").asText());

    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-vidu", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void viduJobsCreateWritesAllReferencesAndPassthroughKnobs() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-vidu2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rv3\"}"));
    List<String> refs = new ArrayList<>();
    for (int i = 0; i < 14; i++) {
      refs.add("https://ref/" + i + ".png");
    }
    Map<String, Object> knobs = new HashMap<>();
    knobs.put("resolution", "2K");
    knobs.put("aspect_ratio", "16:9");
    client
        .images()
        .jobs()
        .create(
            ImageGenerateParams.builder()
                .model("vidu/viduq3.1-fast_reference2image")
                .prompt("p")
                .imageUrls(refs)
                .parameters(knobs)
                .build());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image-generation/generation", request.getPath());
    JsonNode body = bodyOf(request);
    JsonNode content = body.get("input").get("messages").get(0).get("content");
    // 1 text part + 14 image parts, nothing dropped.
    assertEquals(15, content.size());
    assertEquals("https://ref/13.png", content.get(14).get("image").asText());
    assertEquals("2K", body.get("parameters").get("resolution").asText());
    assertEquals("16:9", body.get("parameters").get("aspect_ratio").asText());
  }

  @Test
  void asyncQwenImageAnswersSynchronously() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"choices\":[{\"message\":{\"content\":"
                  + "[{\"image\":\"https://img/aq.png\"}]}}]},\"request_id\":\"ra0\"}"));
      // RED safety: pre-fix code submits + polls.
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"t-red2\",\"task_status\":\"SUCCEEDED\","
                  + "\"results\":[{\"url\":\"https://img/red2.png\"}]},\"request_id\":\"ra0b\"}"));
      Job job =
          async
              .images()
              .generate(ImageGenerateParams.builder().model("qwen-image-3.0").prompt("p").build())
              .get(10, TimeUnit.SECONDS);
      assertTrue(job.isSucceeded());
      assertEquals("https://img/aq.png", job.getImageUrls().get(0));
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
      assertNull(request.getHeader("X-DashScope-Async"));
      assertEquals(1, server.getRequestCount());
    }
  }

  @Test
  void asyncViduGenerateSubmitsThenWaits() throws Exception {
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-avidu\",\"task_status\":\"PENDING\"},"
                  + "\"request_id\":\"ra1\"}"));
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-avidu\",\"task_status\":\"SUCCEEDED\","
                  + "\"choices\":[{\"message\":{\"content\":"
                  + "[{\"image\":\"https://img/av.png\"}]}}]},\"request_id\":\"ra2\"}"));
      Job job =
          async
              .images()
              .generate(
                  ImageGenerateParams.builder()
                      .model("vidu/vidu-image-lite_reference2image")
                      .prompt("p")
                      .build())
              .get(10, TimeUnit.SECONDS);
      assertTrue(job.isSucceeded());
      assertEquals("https://img/av.png", job.getImageUrls().get(0));
      assertEquals(
          "/services/aigc/image-generation/generation",
          server.takeRequest(5, TimeUnit.SECONDS).getPath());
      assertEquals("/tasks/task-avidu", server.takeRequest(5, TimeUnit.SECONDS).getPath());
    }
  }
}
