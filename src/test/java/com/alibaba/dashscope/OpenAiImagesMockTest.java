// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ServiceUnavailableException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.openai.OpenAiImageGenerateParams;
import com.alibaba.dashscope.types.openai.OpenAiImageResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class OpenAiImagesMockTest {
  private static final String USAGE_21 = "{\"image_count\":1,\"width\":1024,\"height\":1024}";
  private static final String USAGE_30 =
      "{\"output_width\":1024,\"output_height\":1024,\"input_image_count\":2,"
          + "\"input_image_type\":\"qima_input_1k\",\"output_image_count\":1,"
          + "\"output_image_type\":\"qima_output_1k\"}";

  private MockWebServer server;
  private DashScopeClient client;
  private DashScopeAsyncClient asyncClient;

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
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
  }

  private static String answer(String usage) {
    return "{\"created\":1788339600,\"data\":[{\"url\":\"https://img.example/a.png\"}],"
        + "\"usage\":"
        + usage
        + "}";
  }

  private void useDefaultRetryClients() {
    client.close();
    asyncClient.close();
    client =
        DashScopeClient.builder().apiKey("test-key").baseUrl(server.url("/").toString()).build();
    asyncClient =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .build();
  }

  private static OpenAiImageGenerateParams params() {
    return OpenAiImageGenerateParams.builder().model("qwen-image-2.1-turbo").prompt("x").build();
  }

  private static MockResponse unavailable() {
    return new MockResponse().setResponseCode(503).setHeader("Retry-After-ms", "0").setBody("{}");
  }

  @Test
  void t2iSendsFlatOfficialBody() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "hdr-img-1")
            .setBody(answer(USAGE_21)));
    OpenAiImageResponse response =
        client
            .openai()
            .images()
            .generate(
                OpenAiImageGenerateParams.builder()
                    .model("qwen-image-2.1-turbo")
                    .prompt("a cat on a windowsill")
                    .size("1024x1024")
                    .n(1)
                    .build());
    assertEquals(Long.valueOf(1788339600L), response.getCreated());
    assertEquals("https://img.example/a.png", response.getData().get(0).getUrl());
    assertEquals(Collections.singletonList("https://img.example/a.png"), response.getImageUrls());
    assertEquals(Integer.valueOf(1), response.getUsage().getImageCount());
    assertEquals(Integer.valueOf(1024), response.getUsage().getWidth());
    assertEquals("hdr-img-1", response.getRequestId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/images/generations", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("qwen-image-2.1-turbo", body.get("model").asText());
    assertEquals("a cat on a windowsill", body.get("prompt").asText());
    assertEquals("1024x1024", body.get("size").asText());
    assertEquals(1, body.get("n").asInt());
    assertFalse(body.has("input"));
    assertFalse(body.has("parameters"));
    assertFalse(body.has("image"));
  }

  @Test
  void i2iSendsImageArrayAndExtensionKeys() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_30)));
    OpenAiImageResponse response =
        client
            .openai()
            .images()
            .generate(
                OpenAiImageGenerateParams.builder()
                    .model("qwen-image-3.0-pro")
                    .prompt("keep the face, change the outfit")
                    .image(Arrays.asList("https://img.example/1.png", "https://img.example/2.png"))
                    .negativePrompt("blurry")
                    .seed(42)
                    .promptExtend(true)
                    .promptExtendMode("direct")
                    .enableThinking(true)
                    .watermark(false)
                    .build());
    assertEquals(Integer.valueOf(2), response.getUsage().getInputImageCount());
    assertEquals("qima_input_1k", response.getUsage().getInputImageType());
    assertEquals(Integer.valueOf(1024), response.getUsage().getOutputWidth());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertTrue(body.get("image").isArray());
    assertEquals(2, body.get("image").size());
    assertEquals("blurry", body.get("negative_prompt").asText());
    assertEquals(42, body.get("seed").asInt());
    assertTrue(body.get("prompt_extend").asBoolean());
    assertEquals("direct", body.get("prompt_extend_mode").asText());
    assertTrue(body.get("enable_thinking").asBoolean());
    assertFalse(body.get("watermark").asBoolean());
  }

  @Test
  void sizeStarNormalizesToXAndAutoPassesThrough() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));
    client
        .openai()
        .images()
        .generate(
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-2.1-turbo")
                .prompt("x")
                .size("1024*1024")
                .build());
    client
        .openai()
        .images()
        .generate(
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-2.1-turbo")
                .prompt("x")
                .size("auto")
                .build());
    assertEquals(
        "1024x1024",
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8())
            .get("size")
            .asText());
    assertEquals(
        "auto",
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8())
            .get("size")
            .asText());
  }

  @Test
  void b64JsonResponseMapsData() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"created\":1788339600,\"data\":[{\"b64_json\":\"aGVsbG8=\"}],"
                    + "\"usage\":"
                    + USAGE_21
                    + "}"));
    OpenAiImageResponse response =
        client
            .openai()
            .images()
            .generate(
                OpenAiImageGenerateParams.builder()
                    .model("qwen-image-3.0")
                    .prompt("x")
                    .responseFormat("b64_json")
                    .build());
    assertEquals("aGVsbG8=", response.getData().get(0).getB64Json());
    assertNull(response.getData().get(0).getUrl());
    assertTrue(response.getImageUrls().isEmpty());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals("b64_json", body.get("response_format").asText());
  }

  @Test
  void validationNegativesFailBeforeAnyRequest() {
    // build()-time guards: no request can go out, so no canned fallback is needed.
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiImageGenerateParams.builder().prompt("x").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiImageGenerateParams.builder().model("qwen-image-3.0").prompt("  ").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiImageGenerateParams.builder().model("qwen-image-3.0").prompt("x").n(0).build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiImageGenerateParams.builder().model("qwen-image-3.0").prompt("x").n(7).build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-3.0")
                .prompt("x")
                .seed(-1)
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-3.0")
                .prompt("x")
                .image(Collections.emptyList())
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-3.0")
                .prompt("x")
                .image(Arrays.asList("https://a/1.png", " "))
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-3.0-pro")
                .prompt("x")
                .image(
                    Arrays.asList(
                        "https://a/1.png", "https://a/2.png", "https://a/3.png", "https://a/4.png"))
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-2.1-pro")
                .prompt("x")
                .image(
                    Arrays.asList(
                        "https://a/1.png",
                        "https://a/2.png",
                        "https://a/3.png",
                        "https://a/4.png",
                        "https://a/5.png",
                        "https://a/6.png",
                        "https://a/7.png",
                        "https://a/8.png",
                        "https://a/9.png",
                        "https://a/10.png",
                        "https://a/11.png"))
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-3.0")
                .prompt("x")
                .image("https://a/1.png")
                .promptExtendMode("agent")
                .build());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void negativePromptRejectedOnNon30ModelsBeforeAnyRequest() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-2.1-turbo")
                .prompt("x")
                .negativePrompt("blurry")
                .build());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void extraBodyPassthroughNamedKeysWin() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));
    client
        .openai()
        .images()
        .generate(
            OpenAiImageGenerateParams.builder()
                .model("qwen-image-2.1-turbo")
                .prompt("x")
                .watermark(false)
                .extraBody(
                    new java.util.LinkedHashMap<String, Object>() {
                      {
                        put("custom_flag", Boolean.TRUE);
                        put("watermark", Boolean.TRUE);
                      }
                    })
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertTrue(body.get("custom_flag").asBoolean());
    assertFalse(body.get("watermark").asBoolean());
  }

  @Test
  void generateDefaultsToZeroRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    assertThrows(
        ServiceUnavailableException.class, () -> client.openai().images().generate(params()));

    assertEquals(1, server.getRequestCount());
  }

  @Test
  void zeroRetriesDisableOkHttp503FollowUp() {
    useDefaultRetryClients();
    server.enqueue(new MockResponse().setResponseCode(503).setHeader("Retry-After", "0"));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));

    assertThrows(
        ServiceUnavailableException.class, () -> client.openai().images().generate(params()));
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void generateHonorsExplicitMaxRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    assertThrows(
        ServiceUnavailableException.class,
        () ->
            client
                .openai()
                .images()
                .generate(params(), RequestOptions.builder().maxRetries(1).build()));

    assertEquals(2, server.getRequestCount());
  }

  @Test
  void asyncGenerateDefaultsToZeroRetries() {
    useDefaultRetryClients();
    server.enqueue(unavailable());
    server.enqueue(unavailable());
    server.enqueue(unavailable());

    ExecutionException error =
        assertThrows(
            ExecutionException.class,
            () -> asyncClient.openai().images().generate(params()).get(10, TimeUnit.SECONDS));

    assertTrue(error.getCause() instanceof ServiceUnavailableException);
    assertEquals(1, server.getRequestCount());
  }

  @Test
  void zeroRetriesDisableOkHttpConnectionReplay() {
    useDefaultRetryClients();
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));

    assertThrows(ApiConnectionException.class, () -> client.openai().images().generate(params()));

    assertEquals(1, server.getRequestCount());
  }

  @Test
  void explicitRetryAllowsOkHttpConnectionRecovery() throws Exception {
    useDefaultRetryClients();
    server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));

    OpenAiImageResponse response =
        client.openai().images().generate(params(), RequestOptions.builder().maxRetries(1).build());

    assertEquals("https://img.example/a.png", response.getImageUrls().get(0));
    assertEquals(2, server.getRequestCount());
  }

  @Test
  void asyncGenerateTwin() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(answer(USAGE_21)));
    OpenAiImageResponse response =
        asyncClient
            .openai()
            .images()
            .generate(
                OpenAiImageGenerateParams.builder()
                    .model("qwen-image-2.1-turbo")
                    .prompt("x")
                    .build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("https://img.example/a.png", response.getImageUrls().get(0));
    assertEquals("/images/generations", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
