/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.alibaba.dashscope.applications.cmaas.tdx.CollateralProvider;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasHttpClientFactory;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/**
 * Verifies {@link HttpGateway} preserves multi-value gateway extra headers and surfaces a {@link
 * NegotiationTimeoutException} on stalled requests.
 */
@ClearEnvironmentVariable(key = "DASHSCOPE_PROXY_HOST")
@ClearEnvironmentVariable(key = "DASHSCOPE_PROXY_PORT")
@ClearEnvironmentVariable(key = "DASHSCOPE_WRITE_TIMEOUT")
@ClearEnvironmentVariable(key = "DASHSCOPE_CONNECTION_POOL_SIZE")
@ClearEnvironmentVariable(key = "DASHSCOPE_CONNECTION_IDLE_TIME")
@ClearEnvironmentVariable(key = "DASHSCOPE_MAXIMUM_ASYNC_REQUESTS")
@ClearEnvironmentVariable(key = "DASHSCOPE_MAXIMUM_ASYNC_REQUESTS_PER_HOST")
public class HttpGatewayTest {

  private static OkHttpClient freshClient() throws Exception {
    Method create = CmaasHttpClientFactory.class.getDeclaredMethod("createClient");
    create.setAccessible(true);
    return (OkHttpClient) create.invoke(null);
  }

  private static OkHttpClient sharedClient(Class<?> owner, String fieldName) throws Exception {
    Field field = owner.getDeclaredField(fieldName);
    field.setAccessible(true);
    return (OkHttpClient) field.get(null);
  }

  private static OkHttpClient instanceClient(Object owner, String fieldName) throws Exception {
    Field field = owner.getClass().getDeclaredField(fieldName);
    field.setAccessible(true);
    return (OkHttpClient) field.get(owner);
  }

  @Test
  public void gatewayAndCollateralShareBaselineConnectionPolicy() throws Exception {
    OkHttpClient gateway = sharedClient(HttpGateway.class, "BASE_CLIENT");
    OkHttpClient collateral =
        instanceClient(new CollateralProvider("https://pccs.example.invalid/"), "httpClient");
    assertSame(gateway.connectionPool(), collateral.connectionPool());
    assertSame(gateway.dispatcher(), collateral.dispatcher());
    for (OkHttpClient client : Arrays.asList(gateway, collateral, freshClient())) {
      assertEquals(60_000, client.writeTimeoutMillis());
      assertEquals(0, client.callTimeoutMillis());
      assertEquals(32, client.dispatcher().getMaxRequests());
      assertEquals(32, client.dispatcher().getMaxRequestsPerHost());
      assertEquals(Collections.singletonList(Protocol.HTTP_1_1), client.protocols());
      assertNull(client.proxy());
    }
    assertEquals(30_000, gateway.connectTimeoutMillis());
    assertEquals(3_600_000, gateway.readTimeoutMillis());
    assertEquals(30_000, collateral.connectTimeoutMillis());
    assertEquals(30_000, collateral.readTimeoutMillis());
    assertTrue(SdkUserAgent.USER_AGENT.startsWith("dashscope/"));
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_PROXY_HOST", value = "127.0.0.1")
  @SetEnvironmentVariable(key = "DASHSCOPE_PROXY_PORT", value = "3128")
  @SetEnvironmentVariable(key = "DASHSCOPE_WRITE_TIMEOUT", value = "91")
  @SetEnvironmentVariable(key = "DASHSCOPE_MAXIMUM_ASYNC_REQUESTS", value = "19")
  @SetEnvironmentVariable(key = "DASHSCOPE_MAXIMUM_ASYNC_REQUESTS_PER_HOST", value = "11")
  public void connectionPolicyHonorsExistingEnvironmentVariables() throws Exception {
    OkHttpClient client = freshClient();
    assertEquals(Proxy.Type.HTTP, client.proxy().type());
    assertEquals(new InetSocketAddress("127.0.0.1", 3128), client.proxy().address());
    assertEquals(91_000, client.writeTimeoutMillis());
    assertEquals(19, client.dispatcher().getMaxRequests());
    assertEquals(11, client.dispatcher().getMaxRequestsPerHost());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_PROXY_HOST", value = "127.0.0.1")
  @SetEnvironmentVariable(key = "DASHSCOPE_WRITE_TIMEOUT", value = "invalid")
  @SetEnvironmentVariable(key = "DASHSCOPE_MAXIMUM_ASYNC_REQUESTS", value = "invalid")
  public void connectionPolicyRetainsDefaultProxyPortAndInvalidValueFallbacks() throws Exception {
    OkHttpClient client = freshClient();
    assertEquals(new InetSocketAddress("127.0.0.1", 443), client.proxy().address());
    assertEquals(60_000, client.writeTimeoutMillis());
    assertEquals(32, client.dispatcher().getMaxRequests());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_PROXY_HOST", value = "127.0.0.1")
  @SetEnvironmentVariable(key = "DASHSCOPE_PROXY_PORT", value = "not-a-port")
  public void invalidProxyPortFallsBackToDefault() throws Exception {
    OkHttpClient client = freshClient();
    assertEquals(new InetSocketAddress("127.0.0.1", 443), client.proxy().address());
  }

  @Test
  public void clientsUseOnlyTheirOwnInjectedTransport() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          byte[] body =
              "{\"code\":\"InvalidApiKey\",\"message\":\"denied\",\"request_id\":\"r\"}"
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(400, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
    server.start();
    try {
      AtomicInteger firstHits = new AtomicInteger();
      AtomicInteger secondHits = new AtomicInteger();
      String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
      try (Client first = clientWithTransport(endpoint, countingClient(firstHits));
          Client second = clientWithTransport(endpoint, countingClient(secondHits))) {
        assertThrows(
            com.alibaba.dashscope.errors.ApiStatusException.class, () -> first.chat(probe()));
        assertEquals(1, firstHits.get(), "first client must negotiate over its own transport");
        assertEquals(0, secondHits.get(), "second transport must stay untouched");

        assertThrows(
            com.alibaba.dashscope.errors.ApiStatusException.class, () -> second.chat(probe()));
        assertEquals(1, secondHits.get(), "second client must negotiate over its own transport");
        assertEquals(1, firstHits.get(), "first transport must not be reused");
      }
    } finally {
      server.stop(0);
    }
  }

  private static Client clientWithTransport(String endpoint, OkHttpClient transport) {
    return Client.create(
        new Options()
            .setApiKey("key")
            .setModel("model")
            .setEndpoint(endpoint)
            .setHttpClient(transport));
  }

  private static OkHttpClient countingClient(AtomicInteger hits) {
    return new OkHttpClient.Builder()
        .addInterceptor(
            chain -> {
              hits.incrementAndGet();
              return chain.proceed(chain.request());
            })
        .build();
  }

  private static com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest probe() {
    return new com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest()
        .setMessages(
            Collections.singletonList(
                com.alibaba.dashscope.applications.cmaas.model.Message.builder()
                    .role("user")
                    .content("hi")
                    .build()));
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_REGION", value = "cn-hangzhou")
  @SetEnvironmentVariable(key = "DASHSCOPE_TIMEOUT", value = "invalid")
  @SetEnvironmentVariable(key = "DASHSCOPE_MAX_RETRIES", value = "invalid")
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_MAX_CONCURRENT_REQUESTS", value = "-1")
  @SetEnvironmentVariable(key = "DASHSCOPE_NETWORK_LOGGING_LEVEL", value = "invalid")
  public void connectionPolicyIgnoresUnrelatedSdkConfiguration() throws Exception {
    OkHttpClient client = freshClient();
    assertEquals(60_000, client.writeTimeoutMillis());
    assertEquals(32, client.dispatcher().getMaxRequests());
    assertEquals(Collections.singletonList(Protocol.HTTP_1_1), client.protocols());
    assertEquals(
        "https://example.invalid/sgx/certification/v4/",
        CollateralProvider.resolvePCCSURL("https://example.invalid"));
  }

  @Test
  public void rejectsNonTokenConfiguredHeaderNames() {
    for (String name :
        new String[] {
          "X:Injected", "X(Name)", "X[Name]", "X Name", "X\\Name", "X{Name}", "X/Name", "X?Name"
        }) {
      assertThrows(
          IllegalArgumentException.class, () -> HeaderUtils.parseExtraHeaders(name + "=value"));
      assertThrows(
          ValidationException.class,
          () ->
              Client.resolveGatewayExtraHeaders(
                  Collections.singletonMap(name, Collections.singletonList("value"))));
    }
    String token = "X!#$%&'*+-.^_`|~0123456789";
    assertEquals("value", HeaderUtils.parseExtraHeaders(token + "=value").get(token));
  }

  @Test
  public void configuredHeaderErrorsDoNotEchoValues() {
    String secret = "synthetic-secreté";
    IllegalArgumentException parsed =
        assertThrows(
            IllegalArgumentException.class,
            () -> HeaderUtils.parseExtraHeaders("X-Api-Key=" + secret));
    assertFalse(parsed.getMessage().contains(secret));
    assertNull(parsed.getCause());
    ValidationException configured =
        assertThrows(
            ValidationException.class,
            () ->
                Client.resolveGatewayExtraHeaders(
                    Collections.singletonMap("X-Api-Key", Collections.singletonList(secret))));
    assertFalse(configured.getMessage().contains(secret));
    assertNull(configured.getCause());
  }

  @Test
  public void percentDecodingPreservesLiteralPlus() {
    Headers headers = HeaderUtils.parseExtraHeaders("X-Value=one+two%2Bthree%2C%3D");
    assertEquals("one+two+three,=", headers.get("X-Value"));
    assertThrows(
        IllegalArgumentException.class, () -> HeaderUtils.parseExtraHeaders("X-Value=%0D%0A"));
    assertThrows(
        IllegalArgumentException.class, () -> HeaderUtils.parseExtraHeaders("X-Value=%ZZ"));
  }

  @Test
  public void duplicateRequestIdsPreserveTheFirstValue() {
    Headers headers =
        new Headers.Builder().add("X-Request-Id", "first").add("x-request-id", "").build();
    assertEquals("first", HttpGateway.gatewayRequestId("", headers));
    assertEquals("body-id", HttpGateway.gatewayRequestId("body-id", headers));
    Headers fallback =
        new Headers.Builder()
            .add("X-Request-Id", "")
            .add("X-Request-Id", "later")
            .add("X-DashScope-RequestId", "fallback-first")
            .add("X-DashScope-RequestId", "")
            .build();
    assertEquals("fallback-first", HttpGateway.gatewayRequestId("", fallback));
  }

  @Test
  public void hostResponseHeadersIgnoreUnusableNamesAndAllowNonAsciiValues() {
    Map<String, List<String>> values = new LinkedHashMap<>();
    values.put(null, Collections.singletonList("HTTP/1.1 200 OK"));
    values.put("", Collections.singletonList("malformed peer line"));
    values.put("X:Malformed", Collections.singletonList("irrelevant"));
    values.put("X-Null", null);
    values.put("X-Request-Id", Arrays.asList("first", null, ""));
    values.put("X-Value", Collections.singletonList("é"));
    Headers headers = HttpGateway.headersOf(values);
    assertEquals("first", HttpGateway.gatewayRequestId("", headers));
    assertEquals("é", headers.get("X-Value"));
    assertEquals(Arrays.asList("first", ""), headers.values("X-Request-Id"));
  }

  @Test
  public void requestSpecReplacesAndLooksUpHeadersCaseInsensitively() {
    Headers extra =
        new Headers.Builder()
            .add("content-type", "application/vnd.test+json")
            .add("x-custom", "one")
            .add("X-Custom", "two")
            .build();
    HttpRequest request =
        HttpGateway.buildSpec(
            "http://127.0.0.1/", "key", "sid", extra, buildRequest(), false, 100, 100);
    Map<String, List<String>> headers = request.getHeaders();
    assertEquals(
        Collections.singletonList("application/vnd.test+json"), headers.get("CONTENT-TYPE"));
    assertEquals(Arrays.asList("one", "two"), headers.get("X-CUSTOM"));
    assertEquals(
        1L,
        headers.keySet().stream().filter(name -> name.equalsIgnoreCase("content-type")).count());
    assertTrue(headers.keySet().stream().anyMatch("Content-Type"::equals));
  }

  @Test
  public void preservesMultiValueExtraHeaders() throws Exception {
    AtomicReference<Map<String, List<String>>> received = new AtomicReference<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          received.set(exchange.getRequestHeaders());
          writeOkJson(exchange, "{\"request_id\":\"r1\",\"output\":{},\"usage\":{}}");
        });
    server.start();
    try {
      String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
      Headers extra =
          new Headers.Builder()
              .add("X-Custom", "one")
              .add("X-Custom", "two")
              .add("X-Other", "value")
              .build();

      HttpGateway.post(endpoint, "key", "sid", extra, buildRequest());

      Map<String, List<String>> headers = received.get();
      assertNotNull(headers, "received headers missing");
      List<String> custom = headers.get("X-Custom");
      assertNotNull(custom, "X-Custom header missing");
      assertEquals(2, custom.size(), "multi-value header lost values: " + custom);
      assertTrue(custom.contains("one"), "first value missing");
      assertTrue(custom.contains("two"), "second value missing");
      assertEquals("value", headers.get("X-Other").get(0));
    } finally {
      server.stop(0);
    }
  }

  @Test
  public void negotiationRequestTimesOut() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          // Never respond; the read timeout must fire. 10s comfortably outlives the 500ms
          // client timeout while not keeping this non-daemon handler thread (and with it the
          // forked JVM) alive for long after the test.
          try {
            Thread.sleep(10_000);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    server.start();
    try {
      String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
      long start = System.currentTimeMillis();
      try {
        HttpGateway.post(
            endpoint,
            "key",
            "sid",
            null,
            buildRequest(),
            HttpGateway.DEFAULT_CONNECT_TIMEOUT_MS,
            500);
        fail("expected NegotiationTimeoutException");
      } catch (NegotiationTimeoutException e) {
        long elapsed = System.currentTimeMillis() - start;
        assertTrue(
            elapsed < 3_000, "should fail fast (~500ms), not hang for 1h: " + elapsed + "ms");
      }
    } finally {
      server.stop(0);
    }
  }

  @Test
  public void gatewayDoesNotRetryHttpFailures() throws Exception {
    java.util.concurrent.atomic.AtomicInteger requests =
        new java.util.concurrent.atomic.AtomicInteger();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          byte[] body =
              "{\"code\":\"InternalError\",\"message\":\"failed\",\"request_id\":\"r\"}"
                  .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(500, body.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
          }
        });
    server.start();
    try {
      com.alibaba.dashscope.errors.ApiStatusException error =
          assertThrows(
              com.alibaba.dashscope.errors.ApiStatusException.class,
              () ->
                  HttpGateway.post(
                      "http://127.0.0.1:" + server.getAddress().getPort() + "/",
                      "key",
                      "sid",
                      null,
                      buildRequest()));
      assertEquals(1, requests.get());
      assertEquals(Integer.valueOf(500), error.getStatusCode());
      assertEquals("InternalError", error.getCode());
      assertEquals("r", error.getRequestId());
    } finally {
      server.stop(0);
    }
  }

  private static HttpGateway.GatewayHttpRequest buildRequest() {
    HttpGateway.GatewayHttpRequest r = new HttpGateway.GatewayHttpRequest();
    r.task = "t";
    r.model = "m";
    java.util.Map<String, Object> input = new java.util.LinkedHashMap<>();
    input.put("action", "key_negotiation");
    input.put("client_public_key", "pem");
    input.put("protocol_version", 1);
    r.input = input;
    return r;
  }

  private static void writeOkJson(HttpExchange exchange, String json) throws IOException {
    byte[] body = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(200, body.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(body);
    }
  }

  @Test
  public void configuredHeadersReplaceDefaultsCaseInsensitively() throws Exception {
    AtomicReference<Map<String, List<String>>> received = new AtomicReference<>();
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          received.set(exchange.getRequestHeaders());
          writeOkJson(exchange, "{\"request_id\":\"r\",\"output\":{},\"usage\":{}}");
        });
    server.start();
    try {
      Headers extra =
          new Headers.Builder()
              .add("user-agent", "configured-one")
              .add("USER-AGENT", "configured-two")
              .build();
      HttpGateway.post(
          "http://127.0.0.1:" + server.getAddress().getPort() + "/",
          "key",
          "sid",
          extra,
          buildRequest());
      assertEquals(
          java.util.Arrays.asList("configured-one", "configured-two"),
          received.get().get("User-agent"));
      assertEquals("Bearer key", received.get().get("Authorization").get(0));
      assertEquals(
          SdkUserAgent.USER_AGENT, received.get().get(HttpGateway.SDK_USER_AGENT_HEADER).get(0));
    } finally {
      server.stop(0);
    }
  }
}
