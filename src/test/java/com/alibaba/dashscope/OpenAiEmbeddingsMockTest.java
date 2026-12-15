// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.BadRequestException;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingCreateParams;
import com.alibaba.dashscope.types.openai.OpenAiEmbeddingResponse;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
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
class OpenAiEmbeddingsMockTest {
  private static final String RESPONSE_JSON =
      "{\"data\":[{\"embedding\":[0.1,0.2,-0.3],\"index\":0,\"object\":\"embedding\"}],"
          + "\"model\":\"text-embedding-v4\",\"object\":\"list\","
          + "\"usage\":{\"total_tokens\":8},\"id\":\"emb-1\"}";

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

  @Test
  void stringInputSendsFlatBodyAndMapsResponse() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setHeader("x-request-id", "hdr-emb-1")
            .setBody(RESPONSE_JSON));
    OpenAiEmbeddingResponse response =
        client
            .openai()
            .embeddings()
            .create(
                OpenAiEmbeddingCreateParams.builder()
                    .model("text-embedding-v4")
                    .input("hello world")
                    .dimensions(1024)
                    .encodingFormat("float")
                    .build());
    assertEquals(3, response.getData().get(0).getEmbedding().size());
    assertEquals(0.1, response.getData().get(0).getEmbedding().get(0));
    assertEquals(Integer.valueOf(0), response.getData().get(0).getIndex());
    assertEquals("embedding", response.getData().get(0).getObject());
    assertEquals("text-embedding-v4", response.getModel());
    assertEquals("list", response.getObject());
    assertEquals("emb-1", response.getId());
    assertEquals(Long.valueOf(8), response.getUsage().getTotalTokens());
    assertEquals("hdr-emb-1", response.getRequestId());
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/embeddings", request.getPath());
    JsonNode body = JsonSupport.readTree(request.getBody().readUtf8());
    assertEquals("text-embedding-v4", body.get("model").asText());
    assertTrue(body.get("input").isTextual());
    assertEquals("hello world", body.get("input").asText());
    assertEquals(1024, body.get("dimensions").asInt());
    assertEquals("float", body.get("encoding_format").asText());
    assertFalse(body.has("parameters"));
  }

  @Test
  void qwen37PromptTokensAreMapped() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":[{\"embedding\":[0.1],\"index\":0,\"object\":\"embedding\"}],"
                    + "\"model\":\"qwen3.7-text-embedding-flash\",\"object\":\"list\","
                    + "\"usage\":{\"prompt_tokens\":184,\"total_tokens\":184},"
                    + "\"id\":\"emb-qwen37\"}"));
    OpenAiEmbeddingResponse response =
        client
            .openai()
            .embeddings()
            .create(
                OpenAiEmbeddingCreateParams.builder()
                    .model("qwen3.7-text-embedding-flash")
                    .input("hello")
                    .build());
    assertEquals(Long.valueOf(184), response.getUsage().getPromptTokens());
    assertEquals(Long.valueOf(184), response.getUsage().getTotalTokens());
  }

  @Test
  void arrayInputAndExtraBodyPassthrough() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(RESPONSE_JSON));
    client
        .openai()
        .embeddings()
        .create(
            OpenAiEmbeddingCreateParams.builder()
                .model("text-embedding-v4")
                .input(Arrays.asList("a", "b"))
                .extraBody(Collections.singletonMap("output_type", "dense"))
                .build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertTrue(body.get("input").isArray());
    assertEquals(2, body.get("input").size());
    assertEquals("a", body.get("input").get(0).asText());
    assertEquals("dense", body.get("output_type").asText());
  }

  @Test
  void minimalBodyOmitsOptionalKeys() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(RESPONSE_JSON));
    client
        .openai()
        .embeddings()
        .create(
            OpenAiEmbeddingCreateParams.builder().model("text-embedding-v3").input("x").build());
    JsonNode body =
        JsonSupport.readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertFalse(body.has("dimensions"));
    assertFalse(body.has("encoding_format"));
  }

  @Test
  void validationRejectsBadParamsBeforeAnyRequest() {
    // build()-time guards: no request can go out, so no canned fallback is needed.
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiEmbeddingCreateParams.builder().input("x").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiEmbeddingCreateParams.builder().model("  ").input("x").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiEmbeddingCreateParams.builder().model("text-embedding-v4").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> OpenAiEmbeddingCreateParams.builder().model("text-embedding-v4").input("  ").build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiEmbeddingCreateParams.builder()
                .model("text-embedding-v4")
                .input(Collections.emptyList())
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiEmbeddingCreateParams.builder()
                .model("text-embedding-v4")
                .input(Arrays.asList("a", null))
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiEmbeddingCreateParams.builder()
                .model("text-embedding-v4")
                .input("x")
                .dimensions(0)
                .build());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void base64EmbeddingIsSurfacedThroughItsOwnAccessor() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"data\":[{\"embedding\":\"QUJDRA==\",\"index\":0,\"object\":\"embedding\"}],"
                    + "\"model\":\"text-embedding-v4\",\"object\":\"list\","
                    + "\"usage\":{\"total_tokens\":8},\"id\":\"emb-b64\"}"));
    OpenAiEmbeddingResponse response =
        client
            .openai()
            .embeddings()
            .create(
                OpenAiEmbeddingCreateParams.builder()
                    .model("text-embedding-v4")
                    .input("hello world")
                    .encodingFormat("base64")
                    .build());
    OpenAiEmbeddingResponse.Item item = response.getData().get(0);
    assertEquals("QUJDRA==", item.getEmbeddingBase64());
    assertNull(item.getEmbedding());
    assertEquals(Integer.valueOf(0), item.getIndex());
    assertEquals("emb-b64", response.getId());
  }

  @Test
  void unsupportedEncodingFormatRejectedBeforeAnyRequest() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OpenAiEmbeddingCreateParams.builder()
                .model("text-embedding-v4")
                .input("x")
                .encodingFormat("f32")
                .build());
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void nestedErrorEnvelopeMapsToTypedException() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody(
                "{\"error\":{\"message\":\"bad input\",\"type\":\"invalid_request_error\","
                    + "\"param\":\"input\",\"code\":\"InvalidParameter\"}}"));
    BadRequestException e =
        assertThrows(
            BadRequestException.class,
            () ->
                client
                    .openai()
                    .embeddings()
                    .create(
                        OpenAiEmbeddingCreateParams.builder()
                            .model("text-embedding-v4")
                            .input("x")
                            .build()));
    assertEquals("InvalidParameter", e.getCode());
  }

  @Test
  void asyncCreateTwin() throws Exception {
    server.enqueue(new MockResponse().setResponseCode(200).setBody(RESPONSE_JSON));
    OpenAiEmbeddingResponse response =
        asyncClient
            .openai()
            .embeddings()
            .create(
                OpenAiEmbeddingCreateParams.builder().model("text-embedding-v4").input("x").build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("emb-1", response.getId());
    assertEquals("/embeddings", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
