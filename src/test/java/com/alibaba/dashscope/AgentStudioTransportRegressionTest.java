// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.applications.agentstudio.model.Agent;
import com.alibaba.dashscope.applications.agentstudio.param.AgentCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.AgentListParam;
import com.alibaba.dashscope.applications.agentstudio.param.SessionCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SkillCreateParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioEventStream;
import com.alibaba.dashscope.applications.agentstudio.resource.Files;
import com.alibaba.dashscope.applications.agentstudio.resource.Sessions;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.SdkException;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Call;
import okhttp3.Dispatcher;
import okhttp3.EventListener;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
@SetEnvironmentVariable(key = "DASHSCOPE_AGENTSTUDIO_URL", value = "http://studio.invalid/as/")
@SetEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL", value = "http://general.invalid/core")
class AgentStudioTransportRegressionTest {
  private MockWebServer server;

  @BeforeEach
  void start() throws Exception {
    server = new MockWebServer();
    server.start();
  }

  @AfterEach
  void stop() throws Exception {
    server.close();
  }

  private AgentStudioClient standalone() {
    return AgentStudioClient.builder().apiKey("test").baseUrl(server.url("/as").toString()).build();
  }

  private OkHttpClient.Builder proxied() {
    return new OkHttpClient.Builder()
        .proxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", server.getPort())));
  }

  private DashScopeClient parent(OkHttpClient http) {
    return DashScopeClient.builder().workspace("test").apiKey("test").httpClient(http).build();
  }

  @Test
  void encryptionFailsBeforeSendingOrUploading() {
    // If the guard regresses, fail promptly instead of waiting for a mock response.
    server.enqueue(new MockResponse().setResponseCode(400));
    try (AgentStudioClient c = standalone()) {
      assertThrows(
          IllegalArgumentException.class,
          () ->
              c.agents()
                  .create(
                      AgentCreateParam.builder().name("a").model("m").enableEncrypt(true).build()));
      assertThrows(
          IllegalArgumentException.class,
          () ->
              c.skills()
                  .create(SkillCreateParam.builder().file("pom.xml").enableEncrypt(true).build()));
      assertEquals(0, server.getRequestCount());
    }
  }

  private void assertNoReplay(AgentStudioClient c) throws Exception {
    int before = server.getRequestCount();
    server.enqueue(
        new MockResponse().setResponseCode(503).setHeader("Retry-After", "0").setBody("{}"));
    server.enqueue(new MockResponse().setBody("{}"));
    ApiStatusException e =
        assertThrows(
            ApiStatusException.class,
            () -> c.agents().create(AgentCreateParam.builder().name("a").model("m").build()));
    assertEquals(503, e.getStatusCode().intValue());
    assertEquals("0", e.getHeaders().get("Retry-After"));
    assertEquals(before + 1, server.getRequestCount());
    assertEquals("POST", server.takeRequest().getMethod());
  }

  @Test
  void standaloneDoesNotRepeatWrites() throws Exception {
    try (AgentStudioClient c = standalone()) {
      assertNoReplay(c);
    }
  }

  @Test
  void mountedDoesNotRepeatWrites() throws Exception {
    try (DashScopeClient c = parent(proxied().build())) {
      assertNoReplay(c.agentStudio());
    }
  }

  @Test
  void rejectsNonSseSuccessResponse() {
    try (AgentStudioClient c = standalone()) {
      server.enqueue(
          new MockResponse().setHeader("Content-Type", "application/json").setBody("{}"));
      assertThrows(SdkException.class, () -> c.sessions().events().stream("s", 1000));
    }
  }

  @Test
  void standaloneTransfersAndStreamsRespectDedicatedEndpoint() throws Exception {
    ConnectionOptions proxy =
        ConnectionOptions.builder().proxyHost("127.0.0.1").proxyPort(server.getPort()).build();
    try (Files files = new Files(null, proxy, "test")) {
      server.enqueue(new MockResponse().setBody("bytes"));
      files.download("f");
      assertEquals(
          "http://studio.invalid/as/files/f/content",
          server.takeRequest().getRequestLine().split(" ")[1]);
      server.enqueue(new MockResponse().setBody("{}"));
      files.upload("x", new ByteArrayInputStream(new byte[] {1}), null);
      assertEquals(
          "http://studio.invalid/as/files", server.takeRequest().getRequestLine().split(" ")[1]);
      server.enqueue(new MockResponse().setBody("{}"));
      files.retrieve("f");
      assertEquals(
          "http://general.invalid/core/files/f",
          server.takeRequest().getRequestLine().split(" ")[1]);
      server.enqueue(
          new MockResponse()
              .setHeader("Content-Type", "text/event-stream; charset=utf-8")
              .setBody("data: [DONE]\n\n"));
      try (AgentStudioEventStream events =
          new Sessions(null, proxy, "test").events().stream("s", 1000)) {
        assertFalse(events.iterator().hasNext());
      }
      assertEquals(
          "http://studio.invalid/as/sessions/s/events/stream",
          server.takeRequest().getRequestLine().split(" ")[1]);
    }
  }

  @Test
  void asyncCallsHonorParentDispatcher() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    server.setDispatcher(
        new okhttp3.mockwebserver.Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest req) throws InterruptedException {
            release.await(5, TimeUnit.SECONDS);
            return new MockResponse().setBody("{}");
          }
        });
    Dispatcher dispatcher = new Dispatcher();
    dispatcher.setMaxRequestsPerHost(1);
    try (DashScopeClient c = parent(proxied().dispatcher(dispatcher).build())) {
      CompletableFuture<Agent> a = c.agentStudio().agents().retrieveAsync("a");
      assertNotNull(server.takeRequest(3, TimeUnit.SECONDS));
      CompletableFuture<Agent> b = c.agentStudio().agents().retrieveAsync("b");
      assertEquals(1, dispatcher.queuedCallsCount());
      release.countDown();
      CompletableFuture.allOf(a, b).get(5, TimeUnit.SECONDS);
    } finally {
      release.countDown();
    }
  }

  @Test
  void uploadDoesNotReadAheadOfNetworkWrite() {
    AtomicBoolean writing = new AtomicBoolean();
    AtomicBoolean early = new AtomicBoolean();
    OkHttpClient http =
        proxied()
            .eventListener(
                new EventListener() {
                  @Override
                  public void requestBodyStart(Call call) {
                    writing.set(true);
                  }
                })
            .build();
    try (DashScopeClient c = parent(http)) {
      server.enqueue(new MockResponse().setBody("{}"));
      ByteArrayInputStream in =
          new ByteArrayInputStream(new byte[128 * 1024]) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
              if (!writing.get()) early.set(true);
              return super.read(b, off, len);
            }
          };
      c.agentStudio().files().upload("x", in, null);
      assertTrue(writing.get());
      assertFalse(early.get());
    }
  }

  @Test
  void oldGsonSignatureAndPreciseOverride() throws Exception {
    assertEquals(JsonObject.class, AgentListParam.class.getMethod("getHttpBody").getReturnType());
    BigDecimal value = new BigDecimal("0.12345678901234567890123456789");
    SessionCreateParam p =
        SessionCreateParam.builder().agent(Collections.singletonMap("value", value)).build();
    JsonObject legacy = p.getHttpBody();
    assertEquals(value, legacy.getAsJsonObject("agent").get("value").getAsBigDecimal());
    try (AgentStudioClient c = standalone()) {
      server.enqueue(new MockResponse().setBody("{}"));
      c.sessions().create(p);
      assertTrue(server.takeRequest().getBody().readUtf8().contains(value.toPlainString()));
    }
  }
}
