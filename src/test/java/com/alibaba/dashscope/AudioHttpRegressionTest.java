// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.resources.audio.TtsService;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.BufferedSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class AudioHttpRegressionTest {
  private MockWebServer server;
  private DashScopeClient client;
  private final List<AtomicBoolean> responseClosed = new ArrayList<>();

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .timeout(Duration.ofSeconds(5))
            .maxRetries(0)
            .httpClient(
                new OkHttpClient.Builder()
                    .addInterceptor(
                        chain -> {
                          Response response = chain.proceed(chain.request());
                          ResponseBody body = response.body();
                          AtomicBoolean closed = new AtomicBoolean();
                          responseClosed.add(closed);
                          return response
                              .newBuilder()
                              .body(
                                  new ResponseBody() {
                                    @Override
                                    public MediaType contentType() {
                                      return body.contentType();
                                    }

                                    @Override
                                    public long contentLength() {
                                      return body.contentLength();
                                    }

                                    @Override
                                    public BufferedSource source() {
                                      return body.source();
                                    }

                                    @Override
                                    public void close() {
                                      closed.set(true);
                                      body.close();
                                    }
                                  })
                              .build();
                        })
                    .build())
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  @ParameterizedTest
  @CsvSource({
    "404, false, false",
    "404, false, true",
    "200, false, false",
    "200, false, true",
    "200, true, false",
    "200, true, true"
  })
  void asrServerErrorsReturnRealEnvelopeWhenRaisingIsDisabled(
      int status, boolean sseBody, boolean streaming) throws Exception {
    server.enqueue(
        asrErrorResponse(
            status,
            sseBody,
            "{\"code\":\"InvalidParameter\",\"message\":\"Model not"
                + " exist.\",\"request_id\":\"body-request\"}"));
    AsrRecognizeParams params =
        AsrRecognizeParams.builder()
            .model("fixture-invalid-model")
            .audio(asrParams().getAudio())
            .build();
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      AsrRecognizeResult result;
      if (streaming) {
        try (ResponseStream<AsrRecognizeResult> stream =
            assertDoesNotThrow(() -> returning.audio().asr().recognizeStream(params))) {
          Iterator<AsrRecognizeResult> results = stream.iterator();
          assertTrue(results.hasNext());
          result = results.next();
          assertFalse(results.hasNext(), "a server rejection must yield exactly one error item");
          assertThrows(NoSuchElementException.class, results::next);
          assertThrows(IllegalStateException.class, stream::iterator);
        }
      } else {
        result = assertDoesNotThrow(() -> returning.audio().asr().recognize(params));
      }
      assertAll(
          () -> assertTrue(result.isError()),
          () -> assertEquals("InvalidParameter", result.getCode()),
          () -> assertEquals(status, result.getStatusCode()),
          () -> assertEquals("body-request", result.getRequestId()),
          () -> assertEquals("Model not exist.", result.getMessage()),
          () -> assertEquals("header-request", result.getHeaders().get("x-request-id")),
          () -> assertEquals("fixture-value", result.getHeaders().get("x-fixture-header")),
          () -> assertEquals("", result.getText()),
          () -> assertNull(result.getFinishReason()));
    }
    assertTrue(responseClosed.get(0).get(), "the rejected response must be released");
    okhttp3.mockwebserver.RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertNotNull(request);
    assertEquals("/services/aigc/multimodal-generation/generation", request.getPath());
    assertEquals(
        "fixture-invalid-model",
        JsonSupport.mapper().readTree(request.getBody().readUtf8()).path("model").asText());
  }

  @ParameterizedTest
  @CsvSource({
    "404, false, false",
    "404, false, true",
    "200, false, false",
    "200, false, true",
    "200, true, false",
    "200, true, true"
  })
  void asrServerErrorsStillRaiseAtTheOriginalStage(int status, boolean sseBody, boolean streaming) {
    server.enqueue(
        asrErrorResponse(
            status,
            sseBody,
            "{\"code\":\"InvalidParameter\",\"message\":\"Model not"
                + " exist.\",\"request_id\":\"body-request\"}"));
    ApiStatusException error;
    if (streaming && sseBody) {
      try (ResponseStream<AsrRecognizeResult> stream =
          assertDoesNotThrow(() -> client.audio().asr().recognizeStream(asrParams()))) {
        error = assertThrows(ApiStatusException.class, () -> stream.iterator().hasNext());
      }
    } else if (streaming) {
      error =
          assertThrows(
              ApiStatusException.class, () -> client.audio().asr().recognizeStream(asrParams()));
    } else {
      error =
          assertThrows(ApiStatusException.class, () -> client.audio().asr().recognize(asrParams()));
    }
    assertAll(
        () -> assertEquals("InvalidParameter", error.getCode()),
        () -> assertEquals(Integer.valueOf(status), error.getStatusCode()),
        () -> assertEquals("body-request", error.getRequestId()),
        () -> assertEquals("Model not exist.", error.getMessage()),
        () -> assertEquals("header-request", error.getHeaders().get("x-request-id")),
        () -> assertEquals("fixture-value", error.getHeaders().get("x-fixture-header")));
    assertTrue(responseClosed.get(0).get());
  }

  @ParameterizedTest
  @CsvSource({"404, false", "404, true", "200, false", "200, true"})
  void asrCreationErrorsWithoutCodeRemainErrorsAndUseHeaderRequestId(
      int status, boolean streaming) {
    server.enqueue(
        asrErrorResponse(status, false, "{\"error\":{\"message\":\"Model not exist.\"}}"));
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      AsrRecognizeResult result;
      if (streaming) {
        try (ResponseStream<AsrRecognizeResult> stream =
            assertDoesNotThrow(() -> returning.audio().asr().recognizeStream(asrParams()))) {
          result = stream.iterator().next();
        }
      } else {
        result = assertDoesNotThrow(() -> returning.audio().asr().recognize(asrParams()));
      }
      assertAll(
          () -> assertTrue(result.isError()),
          () ->
              assertEquals(
                  status == 200 ? PublicErrorCode.INTERNAL_ERROR.getErrorCode() : "HTTP_404",
                  result.getCode()),
          () -> assertEquals(status, result.getStatusCode()),
          () -> assertEquals("header-request", result.getRequestId()),
          () -> assertEquals("Model not exist.", result.getMessage()),
          () -> assertEquals("fixture-value", result.getHeaders().get("x-fixture-header")),
          () -> assertEquals("", result.getText()));
    }
    assertTrue(responseClosed.get(0).get());
  }

  @ParameterizedTest
  @CsvSource({"404, false", "404, true", "200, false", "200, true"})
  void asrCreationErrorsDoNotExposeOutputAsSuccessfulText(int status, boolean streaming) {
    server.enqueue(
        asrErrorResponse(
            status,
            false,
            "{\"code\":\"InvalidParameter\",\"message\":\"Model not"
                + " exist.\",\"output\":{\"text\":\"not a successful transcript\"}}"));
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      AsrRecognizeResult result;
      if (streaming) {
        try (ResponseStream<AsrRecognizeResult> stream =
            assertDoesNotThrow(() -> returning.audio().asr().recognizeStream(asrParams()))) {
          result = stream.iterator().next();
        }
      } else {
        result = assertDoesNotThrow(() -> returning.audio().asr().recognize(asrParams()));
      }
      assertTrue(result.isError());
      assertEquals("", result.getText());
      assertNull(result.getFinishReason());
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 3, 4})
  void asrCreationErrorStreamCloseDiscardsTheItemAndLeavesNextRequestHealthy(int mode) {
    server.enqueue(
        asrErrorResponse(
            404, false, "{\"code\":\"InvalidParameter\",\"message\":\"Model not exist.\"}"));
    try (DashScopeClient returning =
            client.withOptions(ClientOptions.builder().raiseOnError(false).build());
        ResponseStream<AsrRecognizeResult> stream =
            assertDoesNotThrow(() -> returning.audio().asr().recognizeStream(asrParams()))) {
      assertTrue(
          responseClosed.get(0).get(), "creation errors must release the response immediately");
      Iterator<AsrRecognizeResult> results = mode == 0 ? null : stream.iterator();
      if (mode == 2) {
        assertTrue(results.hasNext());
      }
      if (mode == 3 || mode == 4) {
        assertTrue(results.next().isError());
      }
      if (mode == 4) {
        assertFalse(results.hasNext());
      }
      stream.close();
      stream.close();
      Iterator<AsrRecognizeResult> closedResults = mode == 0 ? stream.iterator() : results;
      assertFalse(closedResults.hasNext(), "close must discard the unconsumed error item");
      assertThrows(NoSuchElementException.class, closedResults::next);
      assertFalse(closedResults.hasNext());
      assertThrows(IllegalStateException.class, stream::iterator);
      server.enqueue(sse(asrOutput("fixture-next", true)));
      AsrRecognizeResult next = returning.audio().asr().recognize(asrParams());
      assertFalse(next.isError());
      assertEquals("fixture-next", next.getText());
      assertTrue(responseClosed.get(1).get());
    }
  }

  @ParameterizedTest
  @CsvSource({"false, {}", "true, {}", "false, not-json", "true, not-json"})
  void asrMalformedAndUnexpectedJsonStillRaiseWhenRaisingIsDisabled(
      boolean streaming, String body) {
    server.enqueue(asrErrorResponse(200, false, body));
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () -> {
                if (streaming) {
                  returning.audio().asr().recognizeStream(asrParams());
                } else {
                  returning.audio().asr().recognize(asrParams());
                }
              });
      assertNull(error.getStatusCode(), "SDK parsing/shape errors are not HTTP server rejections");
      assertEquals(PublicErrorCode.INTERNAL_ERROR.getErrorCode(), error.getCode());
    }
    assertTrue(responseClosed.get(0).get());
  }

  @ParameterizedTest
  @CsvSource({"false, false", "false, true", "true, false", "true, true"})
  void asrConnectionAndTimeoutFailuresStillRaiseWhenRaisingIsDisabled(
      boolean timeout, boolean streaming) {
    IOException failure =
        timeout
            ? new SocketTimeoutException("fixture timeout")
            : new IOException("fixture failure");
    try (DashScopeClient returning =
        DashScopeClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .raiseOnError(false)
            .httpClient(
                new OkHttpClient.Builder()
                    .addInterceptor(
                        chain -> {
                          throw failure;
                        })
                    .build())
            .build()) {
      Class<? extends DashScopeException> expected =
          timeout ? ApiTimeoutException.class : ApiConnectionException.class;
      DashScopeException error =
          assertThrows(
              expected,
              () -> {
                if (streaming) {
                  returning.audio().asr().recognizeStream(asrParams());
                } else {
                  returning.audio().asr().recognize(asrParams());
                }
              });
      assertSame(failure, error.getCause());
      assertNull(error.getStatusCode());
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void asrLocalFileErrorsStillRaiseBeforeHttpWhenRaisingIsDisabled(boolean streaming) {
    AsrRecognizeParams params =
        AsrRecognizeParams.builder().audio("file:///nonexistent/asr-fixture.wav").build();
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      ApiStatusException error =
          assertThrows(
              ApiStatusException.class,
              () -> {
                if (streaming) {
                  returning.audio().asr().recognizeStream(params);
                } else {
                  returning.audio().asr().recognize(params);
                }
              });
      assertEquals(PublicErrorCode.INVALID_FILE.getErrorCode(), error.getCode());
      assertEquals(0, server.getRequestCount());
    }
  }

  @Test
  void asrStreamRetainsMessageOnlyErrorEnvelopeWhenRaisingIsDisabled() {
    server.enqueue(
        sse("{\"error\":{\"message\":\"fixture rejection\"},\"request_id\":\"asr-error\"}"));
    try (DashScopeClient returning =
            client.withOptions(ClientOptions.builder().raiseOnError(false).build());
        ResponseStream<AsrRecognizeResult> stream =
            returning.audio().asr().recognizeStream(asrParams())) {
      List<AsrRecognizeResult> results = new ArrayList<>();
      stream.forEach(results::add);
      assertEquals(1, results.size(), "message-only error must not be filtered out");
      AsrRecognizeResult result = results.get(0);
      assertAll(
          () -> assertTrue(result.isError()),
          () -> assertEquals(PublicErrorCode.INTERNAL_ERROR.getErrorCode(), result.getCode()),
          () -> assertEquals("fixture rejection", result.getMessage()),
          () -> assertEquals("asr-error", result.getRequestId()),
          () -> assertEquals(200, result.getStatusCode()),
          () -> assertEquals("header-request", result.getHeaders().get("x-request-id")));
    }
  }

  @Test
  void asrOneShotDoesNotTurnMessageOnlyErrorIntoEmptySuccess() {
    server.enqueue(sse("{\"error\":{\"message\":\"fixture rejection\"}}"));
    try (DashScopeClient returning =
        client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
      AsrRecognizeResult result = returning.audio().asr().recognize(asrParams());
      assertTrue(result.isError(), "one-shot must retain the error envelope");
      assertEquals("header-request", result.getRequestId());
    }
  }

  @Test
  void asrMessageOnlyErrorStillRaisesWhenEnabled() {
    server.enqueue(
        sse("{\"error\":{\"message\":\"fixture rejection\"},\"request_id\":\"asr-error\"}"));
    ApiStatusException error =
        assertThrows(ApiStatusException.class, () -> client.audio().asr().recognize(asrParams()));
    assertEquals("asr-error", error.getRequestId());
    assertEquals(Integer.valueOf(200), error.getStatusCode());
  }

  @Test
  void asrOneShotMapsSingleFrameWithoutFinishReasonOrModelEcho() throws Exception {
    server.enqueue(
        sse(
            "{\"request_id\":\"asr-single\",\"output\":{\"text\":\"fixture-final\","
                + "\"sentence\":{\"sentence_id\":1,\"begin_time\":0,\"end_time\":1000,"
                + "\"text\":\"fixture-final\",\"channel_id\":0,\"sentence_end\":true,\"words\":[]}},"
                + "\"usage\":{\"duration\":1,\"input_tokens\":4,\"output_tokens\":3,\"total_tokens\":7}}"));
    AsrRecognizeResult result =
        client
            .audio()
            .asr()
            .recognize(
                AsrRecognizeParams.builder()
                    .audio(asrParams().getAudio())
                    .format("wav")
                    .sampleRate(16000)
                    .build());
    assertAll(
        () -> assertEquals("fixture-final", result.getText()),
        () -> assertNull(result.getFinishReason()),
        () -> assertNull(result.getModel()),
        () -> assertEquals(200, result.getStatusCode()),
        () -> assertFalse(result.isError()),
        () -> assertEquals("asr-single", result.getRequestId()),
        () -> assertEquals("header-request", result.getHeaders().get("x-request-id")),
        () -> assertEquals(4, result.getUsage().getInputTokens()),
        () -> assertEquals(3, result.getUsage().getOutputTokens()),
        () -> assertEquals(7, result.getUsage().getTotalTokens()),
        () -> assertEquals(1, result.getUsage().getExtra().get("duration")));
    assertTrue(responseClosed.get(0).get());
    JsonNode body =
        JsonSupport.mapper().readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8());
    assertEquals("qwen-audio-3.1-asr-flash", body.path("model").asText());
    assertEquals("wav", body.path("parameters").path("format").asText());
    assertEquals(16000, body.path("parameters").path("sample_rate").asInt());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void asrStreamWithoutFinishReasonReleasesBodyAtEndAndLeavesNextRequestHealthy(
      boolean doneMarker) {
    MockResponse response = sse(asrOutput("fixture-final", true));
    if (!doneMarker) {
      response.setBody("data: " + asrOutput("fixture-final", true) + "\n");
    }
    server.enqueue(response);
    try (ResponseStream<AsrRecognizeResult> stream =
        client.audio().asr().recognizeStream(asrParams())) {
      Iterator<AsrRecognizeResult> results = stream.iterator();
      assertTrue(results.hasNext());
      AsrRecognizeResult result = results.next();
      assertAll(
          () -> assertEquals("fixture-final", result.getText()),
          () -> assertNull(result.getFinishReason()),
          () -> assertNull(result.getModel()),
          () -> assertEquals(200, result.getStatusCode()),
          () -> assertFalse(result.isError()),
          () -> assertEquals("asr-output", result.getRequestId()));
      assertFalse(results.hasNext());
      assertTrue(responseClosed.get(0).get(), "natural stream end must release the HTTP body");
      assertThrows(NoSuchElementException.class, results::next);
      stream.close();
      stream.close();
      assertFalse(results.hasNext());
      assertThrows(NoSuchElementException.class, results::next);
    }
    server.enqueue(sse(asrOutput("fixture-next", true)));
    AsrRecognizeResult next = client.audio().asr().recognize(asrParams());
    assertEquals("fixture-next", next.getText());
    assertNull(next.getFinishReason());
    assertFalse(next.isError());
    assertTrue(responseClosed.get(1).get());
  }

  @Test
  void asrStreamContinuesAfterSentenceEndAndReplacesCumulativeText() {
    server.enqueue(
        sse(
            asrOutput("fixture first", true),
            "{\"request_id\":\"asr-output\",\"output\":{\"text\":\"fixture first fixture"
                + " second\",\"sentence\":{\"sentence_id\":2,\"text\":\"fixture"
                + " second\",\"sentence_end\":true}}}",
            "{\"usage\":{\"total_tokens\":7}}"));
    List<AsrRecognizeResult> results = new ArrayList<>();
    try (ResponseStream<AsrRecognizeResult> stream =
        client.audio().asr().recognizeStream(asrParams())) {
      stream.forEach(results::add);
    }
    assertEquals(3, results.size());
    assertEquals("fixture first", results.get(0).getText());
    assertEquals("fixture first fixture second", results.get(1).getText());
    assertEquals("", results.get(2).getText());
    assertEquals(7, results.get(2).getUsage().getTotalTokens());
    for (AsrRecognizeResult result : results) {
      assertNull(result.getFinishReason());
      assertFalse(result.isError());
    }
    assertTrue(responseClosed.get(0).get());
  }

  @Test
  void asrOneShotReadsUsageAfterOptionalChoiceFinishReason() {
    server.enqueue(
        sse(
            "{\"model\":\"fixture-model\",\"output\":{\"choices\":[{\"finish_reason\":\"stop\","
                + "\"message\":{\"content\":[{\"text\":\"fixture\"},{\"text\":\" final\"}]}}]}}",
            "{\"usage\":{\"total_tokens\":7}}"));
    AsrRecognizeResult result = client.audio().asr().recognize(asrParams());
    assertAll(
        () -> assertEquals("fixture final", result.getText()),
        () -> assertEquals("stop", result.getFinishReason()),
        () -> assertEquals("fixture-model", result.getModel()),
        () -> assertEquals(7, result.getUsage().getTotalTokens()),
        () -> assertFalse(result.isError()));
    assertTrue(responseClosed.get(0).get());
  }

  @Test
  void asrStreamExposesUsageOnlyTails() {
    server.enqueue(
        sse(
            asrOutput("fixture-final", true),
            "{\"usage\":{\"input_tokens\":2,\"output_tokens\":1,\"total_tokens\":3}}",
            "{\"usage\":{\"input_tokens\":4,\"output_tokens\":3,\"total_tokens\":7,\"audio_seconds\":2}}"));
    List<AsrRecognizeResult> results = new ArrayList<>();
    try (ResponseStream<AsrRecognizeResult> stream =
        client.audio().asr().recognizeStream(asrParams())) {
      stream.forEach(results::add);
    }
    assertEquals(3, results.size(), "usage-only frames are observable stream items");
    assertEquals("fixture-final", results.get(0).getText());
    assertEquals(3, results.get(1).getUsage().getTotalTokens());
    assertEquals(7, results.get(2).getUsage().getTotalTokens());
    assertEquals(2, results.get(2).getUsage().getExtra().get("audio_seconds"));
    assertFalse(results.get(2).isError());
  }

  @Test
  void asrOneShotKeepsLatestOutputIndependentlyOfLatestUsageTail() {
    server.enqueue(
        sse(
            asrOutput("fixture-first", false),
            asrOutput("fixture-final", true),
            "{\"usage\":{\"total_tokens\":3}}",
            "{\"request_id\":null,\"output\":null,\"usage\":{\"input_tokens\":4,\"output_tokens\":3,\"total_tokens\":7}}",
            "{\"output\":null,\"usage\":null}"));
    AsrRecognizeResult result = client.audio().asr().recognize(asrParams());
    assertAll(
        () -> assertEquals("fixture-final", result.getText()),
        () -> assertNull(result.getFinishReason()),
        () -> assertNull(result.getModel()),
        () -> assertEquals("asr-output", result.getRequestId()),
        () -> assertNotNull(result.getUsage(), "latest usage tail must survive"));
    assertEquals(7, result.getUsage().getTotalTokens());
  }

  @Test
  void asrOneShotAcceptsExplicitEmptyTextAndRetainsEarlierUsage() {
    server.enqueue(sse("{\"usage\":{\"total_tokens\":7}}", asrOutput("", true)));
    AsrRecognizeResult result = client.audio().asr().recognize(asrParams());
    assertEquals("", result.getText(), "an explicitly empty transcript is still output");
    assertNull(result.getFinishReason());
    assertNotNull(result.getUsage(), "earlier usage must not be lost by output-only frame");
    assertEquals(7, result.getUsage().getTotalTokens());
  }

  @Test
  void asrParametersPreserveUnknownValuesAndOverrideTypedFields() throws Exception {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("fixture_unknown", Arrays.asList("value", 7, false));
    parameters.put("fixture_nested", java.util.Collections.singletonMap("key", "value"));
    parameters.put("fixture_null", null);
    parameters.put("format", "");
    parameters.put("sample_rate", 8000);
    parameters.put("result_format", "text");
    server.enqueue(sse(asrOutput("fixture-final", true)));
    AsrRecognizeResult result =
        client
            .audio()
            .asr()
            .recognize(
                AsrRecognizeParams.builder()
                    .audio(asrParams().getAudio())
                    .format("wav")
                    .sampleRate(16000)
                    .parameters(parameters)
                    .build());
    assertEquals("fixture-final", result.getText());
    JsonNode wire =
        JsonSupport.mapper()
            .readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8())
            .get("parameters");
    assertEquals("[\"value\",7,false]", wire.get("fixture_unknown").toString());
    assertEquals("value", wire.get("fixture_nested").get("key").asText());
    assertTrue(wire.has("fixture_null"));
    assertTrue(wire.get("fixture_null").isNull());
    assertEquals("", wire.get("format").asText());
    assertEquals(8000, wire.get("sample_rate").asInt());
    assertEquals("text", wire.get("result_format").asText());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " "})
  void asrFormatPreservesExplicitEmptyAndWhitespaceStrings(String format) throws Exception {
    server.enqueue(sse(asrOutput("fixture-final", true)));
    client
        .audio()
        .asr()
        .recognize(
            AsrRecognizeParams.builder().audio(asrParams().getAudio()).format(format).build());
    JsonNode wire =
        JsonSupport.mapper()
            .readTree(server.takeRequest(5, TimeUnit.SECONDS).getBody().readUtf8())
            .get("parameters");
    assertTrue(wire.has("format"));
    assertEquals(format, wire.get("format").asText());
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 3, 4})
  void asrEarlyCloseExhaustsIteratorAndLeavesNextRequestHealthy(int mode) {
    server.enqueue(sse(asrOutput("fixture-first", false), asrOutput("fixture-final", true)));
    try (ResponseStream<AsrRecognizeResult> stream =
        client.audio().asr().recognizeStream(asrParams())) {
      Iterator<AsrRecognizeResult> results = mode == 0 ? null : stream.iterator();
      if (mode == 2 || mode == 4) {
        assertEquals("fixture-first", results.next().getText());
      }
      if (mode == 3 || mode == 4) {
        assertTrue(results.hasNext());
      }
      stream.close();
      stream.close();
      assertTrue(responseClosed.get(0).get(), "close must release the HTTP response body");
      Iterator<AsrRecognizeResult> closedResults = mode == 0 ? stream.iterator() : results;
      assertFalse(closedResults.hasNext(), "close must discard even a prefetched item");
      assertThrows(NoSuchElementException.class, closedResults::next);
      assertFalse(closedResults.hasNext());
    }
    server.enqueue(sse(asrOutput("fixture-next", true)));
    assertEquals("fixture-next", client.audio().asr().recognize(asrParams()).getText());
    assertTrue(responseClosed.get(1).get());
  }

  @Test
  void asrConsumerFailureIsNotReplacedByCloseFailure() {
    server.enqueue(sse(asrOutput("fixture-first", false), asrOutput("fixture-final", true)));
    RuntimeException failure = new RuntimeException("fixture consumer failure");
    RuntimeException thrown =
        assertThrows(
            RuntimeException.class,
            () -> {
              try (ResponseStream<AsrRecognizeResult> stream =
                  client.audio().asr().recognizeStream(asrParams())) {
                assertEquals("fixture-first", stream.iterator().next().getText());
                throw failure;
              }
            });
    assertSame(failure, thrown);
    assertTrue(responseClosed.get(0).get());
    server.enqueue(sse(asrOutput("fixture-next", true)));
    assertEquals("fixture-next", client.audio().asr().recognize(asrParams()).getText());
  }

  @Test
  void asrBusinessFailureSurvivesEarlyClose() {
    server.enqueue(
        sse(
            "{\"code\":\"InvalidParameter\",\"message\":\"fixture"
                + " rejection\",\"request_id\":\"fixture-error\"}"));
    ResponseStream<AsrRecognizeResult> stream = client.audio().asr().recognizeStream(asrParams());
    Iterator<AsrRecognizeResult> results = stream.iterator();
    ApiStatusException failure =
        assertThrows(
            ApiStatusException.class,
            () -> {
              try (ResponseStream<AsrRecognizeResult> ignored = stream) {
                results.hasNext();
              }
            });
    assertEquals("InvalidParameter", failure.getCode());
    assertEquals("fixture-error", failure.getRequestId());
    assertEquals("fixture rejection", failure.getMessage());
    assertTrue(responseClosed.get(0).get());
    assertFalse(results.hasNext());
    assertThrows(NoSuchElementException.class, results::next);
    server.enqueue(sse(asrOutput("fixture-next", true)));
    assertEquals("fixture-next", client.audio().asr().recognize(asrParams()).getText());
  }

  @Test
  void ttsDoesNotExposeHttpSubresource() {
    assertAll(
        () -> assertThrows(NoSuchMethodException.class, () -> TtsService.class.getMethod("http")),
        () ->
            assertFalse(
                java.lang.reflect.Modifier.isPublic(
                    Class.forName("com.alibaba.dashscope.resources.audio.TtsHttpService")
                        .getModifiers())));
  }

  @Test
  void ttsUsageOnlyTailDoesNotEraseAudioMetadata() {
    server.enqueue(
        sse(
            "{\"request_id\":\"tts-output\",\"output\":{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"AQID\",\"id\":\"audio-1\",\"url\":\"fixture-audio-url\",\"expires_at\":123}}}",
            "{\"output\":{\"binary\":\"BAU=\"}}",
            "{\"usage\":{\"input_tokens\":4,\"output_tokens\":3,\"total_tokens\":7}}"));
    TtsSynthesisResult result = client.audio().tts().synthesize(ttsParams());
    assertAll(
        () -> assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, result.getAudioData()),
        () -> assertEquals("tts-output", result.getRequestId()),
        () -> assertEquals("stop", result.getFinishReason()),
        () -> assertEquals("audio-1", result.getId()),
        () -> assertEquals("fixture-audio-url", result.getUrl()),
        () -> assertEquals(Long.valueOf(123), result.getExpiresAt()),
        () -> assertEquals(7, result.getUsage().getTotalTokens()));
  }

  @Test
  void ttsMergesLatestNonNullMetadataFieldsRatherThanWholeFrames() {
    server.enqueue(
        sse(
            "{\"request_id\":\"tts-first\",\"output\":{\"finish_reason\":\"running\",\"audio\":{\"data\":\"AQID\",\"id\":\"audio-old\",\"url\":\"fixture-audio-url\",\"expires_at\":123}},\"usage\":{\"total_tokens\":3}}",
            "{\"request_id\":\"tts-latest\",\"output\":{\"finish_reason\":\"stop\",\"audio\":{\"data\":\"BAU=\",\"id\":\"audio-new\",\"url\":null,\"expires_at\":456}}}",
            "{\"request_id\":null,\"output\":{\"finish_reason\":null,\"audio\":null},\"usage\":{\"total_tokens\":7}}",
            "{\"usage\":null}"));
    TtsSynthesisResult result = client.audio().tts().synthesize(ttsParams());
    assertAll(
        () -> assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, result.getAudioData()),
        () -> assertEquals("tts-latest", result.getRequestId()),
        () -> assertEquals("stop", result.getFinishReason()),
        () -> assertEquals("audio-new", result.getId()),
        () -> assertEquals("fixture-audio-url", result.getUrl()),
        () -> assertEquals(Long.valueOf(456), result.getExpiresAt()),
        () -> assertNotNull(result.getUsage()));
    assertEquals(7, result.getUsage().getTotalTokens());
  }

  @Test
  void ttsByteStreamStillSkipsUsageOnlyTails() {
    server.enqueue(sse("{\"output\":{\"audio\":\"AQID\"}}", "{\"usage\":{\"total_tokens\":7}}"));
    List<byte[]> chunks = new ArrayList<>();
    try (ResponseStream<byte[]> stream = client.audio().tts().stream(ttsParams())) {
      stream.forEach(chunks::add);
    }
    assertEquals(1, chunks.size());
    assertArrayEquals(new byte[] {1, 2, 3}, chunks.get(0));
  }

  private static AsrRecognizeParams asrParams() {
    return AsrRecognizeParams.builder().audio("https://example.invalid/fixture.wav").build();
  }

  private static TtsSynthesizeParams ttsParams() {
    return TtsSynthesizeParams.builder().model("qwen-tts").text("fixture input").build();
  }

  private static String asrOutput(String text, boolean sentenceEnd) {
    ObjectNode root = JsonSupport.mapper().createObjectNode();
    root.put("request_id", "asr-output");
    ObjectNode output = root.putObject("output");
    output.put("text", text);
    ObjectNode sentence = output.putObject("sentence");
    sentence.put("sentence_id", 1);
    sentence.put("begin_time", 0);
    if (sentenceEnd) {
      sentence.put("end_time", 1000);
    } else {
      sentence.putNull("end_time");
    }
    sentence.put("text", text);
    sentence.put("channel_id", 0);
    sentence.put("sentence_end", sentenceEnd);
    sentence.putArray("words");
    return root.toString();
  }

  private static MockResponse asrErrorResponse(int status, boolean sseBody, String body) {
    MockResponse response =
        sseBody
            ? sse(body)
            : new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
    return response
        .setResponseCode(status)
        .setHeader("x-request-id", "header-request")
        .setHeader("x-fixture-header", "fixture-value");
  }

  private static MockResponse sse(String... frames) {
    StringBuilder body = new StringBuilder();
    for (String frame : frames) {
      body.append("data: ").append(frame).append("\n\n");
    }
    body.append("data: [DONE]\n\n");
    return new MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setHeader("x-request-id", "header-request")
        .setBody(body.toString());
  }
}
