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
import java.util.Arrays;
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

/** MockWebServer tests for the image2image route (mt-image / i2i / imageedit / erase). */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class Image2ImageMockTest {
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
  void mtImageAsyncSubmitsAndReadsTopLevelImageUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-mt-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rm1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-mt-1\",\"task_status\":\"SUCCEEDED\","
                + "\"image_url\":\"https://img/translated.jpg\"},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rm2\"}"));
    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("qwen-mt-image")
                    .imageUrl("https://ref/poster.webp")
                    .sourceLang("zh")
                    .targetLang("en")
                    .extraInput(
                        Collections.singletonMap(
                            "ext", Collections.singletonMap("domainHint", "e-commerce listing")))
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/translated.jpg"), job.getImageUrls());
    assertEquals("https://img/translated.jpg", job.getResultUrl());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    assertEquals("qwen-mt-image", body.get("model").asText());
    JsonNode input = body.get("input");
    assertEquals("https://ref/poster.webp", input.get("image_url").asText());
    assertEquals("zh", input.get("source_lang").asText());
    assertEquals("en", input.get("target_lang").asText());
    assertEquals("e-commerce listing", input.get("ext").get("domainHint").asText());
    // mt-image takes no prompt and no named parameters.
    assertFalse(input.has("prompt"));
    assertNull(body.get("parameters"));
    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-mt-1", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void wan25I2iSubmitsImagesArrayAndReadsResults() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-i2i-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"ri1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-i2i-1\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":[{\"orig_prompt\":\"merge\",\"actual_prompt\":\"merge the two\","
                + "\"url\":\"https://img/i2i.png\"}],"
                + "\"task_metrics\":{\"TOTAL\":1,\"SUCCEEDED\":1,\"FAILED\":0}},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"ri2\"}"));
    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("wan2.5-i2i-preview")
                    .prompt("merge the two references into one poster")
                    .imageUrls(Arrays.asList("https://ref/a.png", "https://ref/b.png"))
                    .negativePrompt("blurry")
                    .size("1024x1024")
                    .n(2)
                    .watermark(false)
                    .promptExtend(true)
                    .seed(42)
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/i2i.png"), job.getImageUrls());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    JsonNode input = body.get("input");
    assertEquals("merge the two references into one poster", input.get("prompt").asText());
    assertEquals(2, input.get("images").size());
    assertEquals("https://ref/a.png", input.get("images").get(0).asText());
    assertEquals("https://ref/b.png", input.get("images").get(1).asText());
    assertEquals("blurry", input.get("negative_prompt").asText());
    JsonNode parameters = body.get("parameters");
    assertEquals("1024*1024", parameters.get("size").asText());
    assertEquals(2, parameters.get("n").asInt());
    assertFalse(parameters.get("watermark").asBoolean());
    assertTrue(parameters.get("prompt_extend").asBoolean());
    assertEquals(42, parameters.get("seed").asInt());
    assertEquals("/tasks/task-i2i-1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void imageEditSendsFunctionAndMaskFields() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-ie-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"re1\"}"));
    Job pending =
        client
            .images()
            .jobs()
            .create(
                ImageGenerateParams.builder()
                    .model("wanx2.1-imageedit")
                    .prompt("change the background to snow mountains")
                    .function("description_edit_with_mask")
                    .baseImageUrl("https://ref/base.png")
                    .maskImageUrl("https://ref/mask.png")
                    .n(1)
                    .seed(7)
                    .build());
    assertEquals("task-ie-1", pending.getTaskId());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    JsonNode input = body.get("input");
    assertEquals("change the background to snow mountains", input.get("prompt").asText());
    assertEquals("description_edit_with_mask", input.get("function").asText());
    assertEquals("https://ref/base.png", input.get("base_image_url").asText());
    // imageedit spells the mask field mask_image_url, not mask_url.
    assertEquals("https://ref/mask.png", input.get("mask_image_url").asText());
    assertFalse(input.has("mask_url"));
    assertFalse(input.has("image_url"));
    JsonNode parameters = body.get("parameters");
    assertEquals(1, parameters.get("n").asInt());
    assertEquals(7, parameters.get("seed").asInt());
    assertNull(parameters.get("size"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-ie-1\",\"task_status\":\"SUCCEEDED\","
                + "\"results\":[{\"url\":\"https://img/edited.png\"}]},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"re2\"}"));
    Job done = client.images().jobs().wait(pending.getTaskId(), RequestOptions.NONE);
    assertEquals(Collections.singletonList("https://img/edited.png"), done.getImageUrls());
    RecordedRequest poll = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/tasks/task-ie-1", poll.getPath());
    assertEquals("GET", poll.getMethod());
  }

  @Test
  void eraseSendsMaskAndReadsTopLevelOutputImageUrl() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-er-1\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rr1\"}"));
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-er-1\",\"task_status\":\"SUCCEEDED\","
                + "\"output_image_url\":\"https://img/erased.png\"},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rr2\"}"));
    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("image-erase-completion")
                    .imageUrl("https://ref/photo.png")
                    .maskUrl("https://ref/mask.png")
                    .foregroundUrl("https://ref/keep.png")
                    .parameters(mapOf("fast_mode", true, "add_watermark", false))
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/erased.png"), job.getImageUrls());
    assertEquals("https://img/erased.png", job.getResultUrl());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    JsonNode body = bodyOf(submit);
    JsonNode input = body.get("input");
    assertEquals("https://ref/photo.png", input.get("image_url").asText());
    assertEquals("https://ref/mask.png", input.get("mask_url").asText());
    assertEquals("https://ref/keep.png", input.get("foreground_url").asText());
    assertFalse(input.has("prompt"));
    JsonNode parameters = body.get("parameters");
    assertTrue(parameters.get("fast_mode").asBoolean());
    assertFalse(parameters.get("add_watermark").asBoolean());
    // erase has no named watermark knob; add_watermark is passthrough only.
    assertNull(parameters.get("watermark"));
    assertEquals("/tasks/task-er-1", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void image2imageValidation() {
    // mt-image: imageUrl + two different languages; prompt is not required.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ImageGenerateParams.builder()
                .model("qwen-mt-image")
                .sourceLang("zh")
                .targetLang("en")
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ImageGenerateParams.builder()
                .model("qwen-mt-image")
                .imageUrl("https://ref/i.png")
                .sourceLang("zh")
                .targetLang("zh")
                .build());
    // wan2.5-i2i: prompt + 1..3 images.
    assertThrows(
        IllegalArgumentException.class,
        () -> ImageGenerateParams.builder().model("wan2.5-i2i-preview").prompt("p").build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ImageGenerateParams.builder()
                .model("wan2.5-i2i-preview")
                .prompt("p")
                .imageUrls(Arrays.asList("a", "b", "c", "d"))
                .build());
    // imageedit: description_edit_with_mask requires maskImageUrl.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ImageGenerateParams.builder()
                .model("wanx2.1-imageedit")
                .prompt("p")
                .function("description_edit_with_mask")
                .baseImageUrl("https://ref/b.png")
                .build());
    // erase: maskUrl required.
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ImageGenerateParams.builder()
                .model("image-erase-completion")
                .imageUrl("https://ref/i.png")
                .build());
    // mt-image builds fine without a prompt.
    assertEquals(
        "qwen-mt-image",
        ImageGenerateParams.builder()
            .model("qwen-mt-image")
            .imageUrl("https://ref/i.png")
            .sourceLang("zh")
            .targetLang("en")
            .build()
            .getModel());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void mtImage2SyncGenerateAnswersInOneRequest() throws Exception {
    server.enqueue(
        okJson(
            "{\"output\":{\"image_url\":\"https://img/translated-sync.jpg\"},"
                + "\"usage\":{\"image_count\":1},\"request_id\":\"rms1\"}"));
    // Fallback so the pre-change submit-and-wait path fails fast instead of hanging.
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-red\",\"task_status\":\"SUCCEEDED\","
                + "\"image_url\":\"https://img/translated-sync.jpg\"},\"request_id\":\"rms-red\"}"));
    Job job =
        client
            .images()
            .generate(
                ImageGenerateParams.builder()
                    .model("qwen-mt-image-2.0")
                    .imageUrl("https://ref/poster.webp")
                    .sourceLang("zh")
                    .targetLang("en")
                    .build());
    assertTrue(job.isSucceeded());
    assertEquals(Collections.singletonList("https://img/translated-sync.jpg"), job.getImageUrls());
    assertEquals("https://img/translated-sync.jpg", job.getResultUrl());
    assertEquals(1, server.getRequestCount());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", request.getPath());
    assertNull(request.getHeader("X-DashScope-Async"));
    JsonNode input = bodyOf(request).get("input");
    assertEquals("https://ref/poster.webp", input.get("image_url").asText());
    assertEquals("zh", input.get("source_lang").asText());
    assertEquals("en", input.get("target_lang").asText());
    assertFalse(input.has("prompt"));
  }

  @Test
  void mtImage2JobsCreateAsyncAndAsyncTwinSync() throws Exception {
    // jobs().create stays async even for 2.0.
    server.enqueue(
        okJson(
            "{\"output\":{\"task_id\":\"task-mt-2\",\"task_status\":\"PENDING\"},"
                + "\"request_id\":\"rms2\"}"));
    Job pending =
        client
            .images()
            .jobs()
            .create(
                ImageGenerateParams.builder()
                    .model("qwen-mt-image-2.0")
                    .imageUrl("https://ref/poster.webp")
                    .sourceLang("zh")
                    .targetLang("en")
                    .build());
    assertEquals("task-mt-2", pending.getTaskId());
    RecordedRequest submit = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("/services/aigc/image2image/image-synthesis", submit.getPath());
    assertEquals("enable", submit.getHeader("X-DashScope-Async"));
    // The async client's generate() rides the same one-shot sync endpoint.
    try (DashScopeAsyncClient async =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build()) {
      server.enqueue(
          okJson(
              "{\"output\":{\"image_url\":\"https://img/translated-async.jpg\"},"
                  + "\"usage\":{\"image_count\":1},\"request_id\":\"rms3\"}"));
      // Fallback for the pre-change submit-and-wait path (unused once green).
      server.enqueue(
          okJson(
              "{\"output\":{\"task_id\":\"task-red2\",\"task_status\":\"SUCCEEDED\","
                  + "\"image_url\":\"https://img/translated-async.jpg\"},"
                  + "\"request_id\":\"rms-red2\"}"));
      Job job =
          async
              .images()
              .generate(
                  ImageGenerateParams.builder()
                      .model("qwen-mt-image-2.0")
                      .imageUrl("https://ref/poster.webp")
                      .sourceLang("zh")
                      .targetLang("en")
                      .build())
              .get(10, TimeUnit.SECONDS);
      assertTrue(job.isSucceeded());
      assertEquals(
          Collections.singletonList("https://img/translated-async.jpg"), job.getImageUrls());
      RecordedRequest twin = server.takeRequest(5, TimeUnit.SECONDS);
      assertEquals("/services/aigc/image2image/image-synthesis", twin.getPath());
      assertNull(twin.getHeader("X-DashScope-Async"));
    }
    assertEquals(2, server.getRequestCount());
  }

  private static Map<String, Object> mapOf(String k1, Object v1, String k2, Object v2) {
    Map<String, Object> map = new HashMap<>();
    map.put(k1, v1);
    map.put(k2, v2);
    return map;
  }
}
