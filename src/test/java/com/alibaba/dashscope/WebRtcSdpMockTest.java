// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.BadRequestException;
import java.io.IOException;
import java.util.concurrent.CompletionException;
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
class WebRtcSdpMockTest {
  private static final String OFFER =
      "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n"
          + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\n";
  private static final String ANSWER =
      "v=0\r\no=- 3 4 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n"
          + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=ice-ufrag:srv\r\n";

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

  private static MockResponse sdpAnswer() {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/sdp")
        .setHeader("x-request-id", "sdp-1")
        .setBody(ANSWER);
  }

  @Test
  void roundTripPreservesSdpVerbatim() throws Exception {
    server.enqueue(sdpAnswer());
    String answer = client.audio().realtime().exchangeSdp("qwen3.8-omni-flash-realtime", OFFER);
    assertEquals(ANSWER, answer);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals("POST", request.getMethod());
    assertEquals("/webrtc/realtime?model=qwen3.8-omni-flash-realtime", request.getPath());
    // OkHttp's String RequestBody appends the UTF-8 charset parameter; the media type stays sdp.
    assertEquals("application/sdp; charset=utf-8", request.getHeader("Content-Type"));
    assertEquals("Bearer test-key", request.getHeader("Authorization"));
    assertEquals(OFFER, request.getBody().readUtf8());
  }

  @Test
  void reservedCharacterModelIsPercentEncodedOnTheWire() throws Exception {
    server.enqueue(sdpAnswer());
    String model = "omni#experimental&v=2";
    String answer = client.audio().realtime().exchangeSdp(model, OFFER);
    assertEquals(ANSWER, answer);
    RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
    assertEquals(model, request.getRequestUrl().queryParameter("model"));
    assertEquals(1, request.getRequestUrl().querySize());
  }

  @Test
  void jsonErrorMapsToErrorFamily() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setHeader("x-request-id", "sdp-err")
            .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad sdp\"}}"));
    BadRequestException e =
        assertThrows(
            BadRequestException.class, () -> client.audio().realtime().exchangeSdp("m", OFFER));
    assertEquals("InvalidParameter", e.getCode());
    assertEquals("bad sdp", e.getMessage());
    assertEquals("sdp-err", e.getRequestId());
  }

  @Test
  void plainTextErrorBackfillsHttpCode() {
    server.enqueue(new MockResponse().setResponseCode(400).setBody("plain failure"));
    BadRequestException e =
        assertThrows(
            BadRequestException.class, () -> client.audio().realtime().exchangeSdp("m", OFFER));
    assertEquals("HTTP_400", e.getCode());
  }

  @Test
  void validationNegativesFailBeforeAnyRequest() {
    assertThrows(
        IllegalArgumentException.class, () -> client.audio().realtime().exchangeSdp(" ", OFFER));
    assertThrows(
        IllegalArgumentException.class, () -> client.audio().realtime().exchangeSdp("m", " "));
    assertThrows(
        IllegalArgumentException.class, () -> client.audio().realtime().exchangeSdp(null, OFFER));
    assertThrows(
        IllegalArgumentException.class, () -> client.audio().realtime().exchangeSdp("m", null));
    assertEquals(0, server.getRequestCount());
  }

  @Test
  void asyncExchangeTwin() throws Exception {
    server.enqueue(sdpAnswer());
    String answer =
        asyncClient
            .audio()
            .realtime()
            .exchangeSdp("qwen3.8-omni-flash-realtime", OFFER)
            .get(10, TimeUnit.SECONDS);
    assertEquals(ANSWER, answer);
    assertEquals(
        "/webrtc/realtime?model=qwen3.8-omni-flash-realtime",
        server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }

  @Test
  void asyncErrorArrivesThroughFuture() {
    server.enqueue(
        new MockResponse()
            .setResponseCode(400)
            .setBody("{\"error\":{\"code\":\"InvalidParameter\",\"message\":\"bad sdp\"}}"));
    CompletionException e =
        assertThrows(
            CompletionException.class,
            () -> asyncClient.audio().realtime().exchangeSdp("m", OFFER).join());
    assertTrue(e.getCause() instanceof BadRequestException);
  }
}
