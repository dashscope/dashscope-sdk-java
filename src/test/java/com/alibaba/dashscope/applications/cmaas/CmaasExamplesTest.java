// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.examples.engineering.cmaas.CmaasClientUsage;
import com.alibaba.dashscope.examples.engineering.cmaas.CmaasGatewayServer;
import com.alibaba.dashscope.examples.engineering.cmaas.CmaasInterceptorUsage;
import com.alibaba.dashscope.examples.engineering.cmaas.CmaasProtocolProxyUsage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.jupiter.api.Test;

class CmaasExamplesTest {

  private static Client client(RecoveryTestServer server) {
    Client client =
        Client.create(
            new Options()
                .setBaseUrl(server.endpoint().replace("/services", ""))
                .setApiKey("test-api-key")
                .setModel("test-model")
                .setDisableTransparencyReport(true));
    client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    return client;
  }

  private static AtomicInteger respond(RecoveryTestServer server) {
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, key, keyId) -> {
          calls.incrementAndGet();
          String chunk = server.sseChunk(key, "hello", "stop");
          if ("enable".equals(exchange.getRequestHeaders().getFirst("X-DashScope-SSE"))
              || "text/event-stream".equals(exchange.getRequestHeaders().getFirst("Accept"))) {
            RecoveryTestServer.sendSse(exchange, chunk + "data: [DONE]\n\n");
          } else {
            JsonObject body = JsonParser.parseString(chunk.substring(6).trim()).getAsJsonObject();
            JsonObject choice =
                body.getAsJsonObject("output").getAsJsonArray("choices").get(0).getAsJsonObject();
            choice.add("message", choice.remove("delta"));
            RecoveryTestServer.sendJson(
                exchange, 200, body.toString().getBytes(StandardCharsets.UTF_8));
          }
          return true;
        });
    return calls;
  }

  private static String request(String format, boolean stream) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", "secret-input");
    JsonArray messages = new JsonArray();
    messages.add(message);
    JsonObject body = new JsonObject();
    body.addProperty("model", "test-model");
    if ("dashscope".equals(format)) {
      JsonObject input = new JsonObject();
      input.add("messages", messages);
      body.add("input", input);
      JsonObject parameters = new JsonObject();
      parameters.addProperty("result_format", "message");
      parameters.addProperty("stream", stream);
      parameters.addProperty("incremental_output", stream);
      body.add("parameters", parameters);
    } else {
      body.add("messages", messages);
      body.addProperty("max_tokens", 64);
      body.addProperty("stream", stream);
    }
    return body.toString();
  }

  private static String path(String format) {
    switch (format) {
      case "openai":
        return "/v1/chat/completions";
      case "anthropic":
        return "/v1/messages";
      default:
        return "/api/v1/services/aigc/text-generation/generation";
    }
  }

  private static Request post(int port, String path, String json) {
    return new Request.Builder()
        .url("http://127.0.0.1:" + port + path)
        .post(RequestBody.create(MediaType.get("application/json"), json))
        .build();
  }

  private static void close(OkHttpClient http) {
    http.dispatcher().executorService().shutdown();
    http.connectionPool().evictAll();
  }

  @Test
  void typedExampleRunsSyncAndStreaming() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = respond(server);
    try (Client client = client(server)) {
      CmaasClientUsage.run(client);
      assertEquals(2, calls.get());
    } finally {
      server.stop();
    }
  }

  @Test
  void proxyExampleRunsAllSixApis() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = respond(server);
    try (Client client = client(server);
        CmaasProtocolProxy proxy = new CmaasProtocolProxy(client)) {
      List<String> output = new ArrayList<>();
      CmaasProtocolProxyUsage.run(proxy, "test-model", "all", output::add);
      assertEquals(6, calls.get());
      String text = String.join("\n", output);
      assertTrue(text.contains("chat.completion"), text);
      assertTrue(text.contains("message_stop"), text);
      assertTrue(text.contains("hello"), text);
      assertFalse(server.lastRequestBodyString().contains("Explain confidential computing"));
    } finally {
      server.stop();
    }
  }

  @Test
  void interceptorExampleEncryptsThreeProtocols() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = respond(server);
    try (Client client = client(server)) {
      OkHttpClient http =
          new OkHttpClient.Builder().addInterceptor(CmaasInterceptor.auto(client)).build();
      try {
        for (String format : new String[] {"openai", "anthropic", "dashscope"}) {
          String text = CmaasInterceptorUsage.post(http, path(format), request(format, false));
          assertTrue(text.contains("hello"), text);
          assertFalse(server.lastRequestBodyString().contains("secret-input"));
        }
        assertEquals(3, calls.get());
        assertThrows(
            ValidationException.class,
            () -> CmaasInterceptorUsage.post(http, "/v1/embeddings", request("openai", false)));
        assertEquals(3, calls.get());
      } finally {
        close(http);
      }
    } finally {
      server.stop();
    }
  }

  @Test
  void gatewayRelaysThreeProtocolsAndStripsCallerCredentialsAndHopHeaders() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = respond(server);
    OkHttpClient http = new OkHttpClient();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      for (String format : new String[] {"openai", "anthropic", "dashscope"}) {
        Request request =
            post(gateway.port(), path(format), request(format, false))
                .newBuilder()
                .header("Authorization", "Bearer caller-secret")
                .header("Cookie", "caller-secret")
                .header("Connection", "keep-alive, X-Private-Hop")
                .header("X-Private-Hop", "caller-secret")
                .header("anthropic-version", "2023-06-01")
                .build();
        try (Response response = http.newCall(request).execute()) {
          assertEquals(200, response.code());
          assertTrue(response.body().string().contains("hello"));
        }
        assertEquals("Bearer test-api-key", server.lastAuthorization());
        assertFalse(server.lastRequestBodyString().contains("secret-input"));
        com.sun.net.httpserver.Headers headers =
            server.inferenceRequestHeaders().get(server.inferenceRequestHeaders().size() - 1);
        assertEquals(null, headers.getFirst("Cookie"));
        assertEquals(null, headers.getFirst("X-Private-Hop"));
      }
      assertEquals(3, calls.get());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void gatewayRelaysSseForThreeProtocols() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = respond(server);
    OkHttpClient http = new OkHttpClient();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      for (String format : new String[] {"openai", "anthropic", "dashscope"}) {
        try (Response response =
            http.newCall(post(gateway.port(), path(format), request(format, true))).execute()) {
          assertEquals(200, response.code());
          assertTrue(response.header("Content-Type").startsWith("text/event-stream"));
          String body = response.body().string();
          assertTrue(body.contains("hello"), body);
          assertTrue(body.contains("anthropic".equals(format) ? "message_stop" : "[DONE]"), body);
        }
      }
      assertEquals(3, calls.get());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void gatewayPreservesUpstreamStatusAndRequestIdAfterRetryExhaustion() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    AtomicInteger calls = new AtomicInteger();
    server.setInferenceHandler(
        (exchange, input, key, keyId) -> {
          calls.incrementAndGet();
          RecoveryTestServer.sendJson(
              exchange,
              422,
              "{\"request_id\":\"req-422\",\"code\":\"UnprocessableEntity\","
                  + "\"message\":\"session expired\"}");
          return true;
        });
    OkHttpClient http = new OkHttpClient();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      for (String format : new String[] {"openai", "anthropic"}) {
        Request request = post(gateway.port(), path(format), request(format, false));
        try (Response response = http.newCall(request).execute()) {
          assertEquals(422, response.code(), format);
          assertEquals("req-422", response.header("x-request-id"), format);
          String body = response.body().string();
          assertTrue(body.contains("req-422"), format + ": " + body);
          assertTrue(body.contains("UnprocessableEntity"), format + ": " + body);
        }
      }
      assertEquals(6, calls.get());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void gatewayRejectsInvalidRequestsWithoutCallingUpstream() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient http = new OkHttpClient();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      for (String body : new String[] {"", "not-json", "[]", "{}"}) {
        for (String format : new String[] {"openai", "anthropic", "dashscope"}) {
          try (Response response =
              http.newCall(post(gateway.port(), path(format), body)).execute()) {
            assertEquals(400, response.code(), format + ": " + body);
            if ("anthropic".equals(format)) {
              assertTrue(response.body().string().contains("\"type\":\"error\""));
            }
          }
        }
      }
      try (Response response =
          http.newCall(post(gateway.port(), "/v1/embeddings", "{}")).execute()) {
        assertEquals(404, response.code());
      }
      Request get =
          new Request.Builder().url("http://127.0.0.1:" + gateway.port() + path("openai")).build();
      try (Response response = http.newCall(get).execute()) {
        assertEquals(405, response.code());
        assertEquals("POST", response.header("Allow"));
      }
      assertEquals(0, server.keyNegotiationCount());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void gatewayBoundsRequestSize() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient http = new OkHttpClient();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      String oversized = new String(new char[1024 * 1024 + 1]).replace('\0', 'x');
      try (Response response =
          http.newCall(post(gateway.port(), path("openai"), oversized)).execute()) {
        assertEquals(400, response.code());
        assertTrue(response.body().string().contains("exceeds 1 MiB"));
      }
      assertEquals(0, server.keyNegotiationCount());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void gatewayClosesItsListenerAndCanBeClosedTwice() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    OkHttpClient http = new OkHttpClient.Builder().retryOnConnectionFailure(false).build();
    try (Client client = client(server);
        CmaasGatewayServer gateway = CmaasGatewayServer.start(client, 0)) {
      Request get =
          new Request.Builder().url("http://127.0.0.1:" + gateway.port() + "/healthz").build();
      try (Response response = http.newCall(get).execute()) {
        assertEquals(200, response.code());
      }
      gateway.close();
      gateway.close();
      assertThrows(IOException.class, () -> http.newCall(get).execute());
    } finally {
      close(http);
      server.stop();
    }
  }

  @Test
  void allFiveEntrypointsRejectMissingCredentials() throws Exception {
    String prefix = "com.alibaba.dashscope.examples.engineering.cmaas.";
    for (String name :
        new String[] {
          "CmaasClientUsage",
          "CmaasEngineUsage",
          "CmaasInterceptorUsage",
          "CmaasProtocolProxyUsage",
          "CmaasGatewayServer"
        }) {
      ProcessBuilder builder =
          new ProcessBuilder(
                  System.getProperty("java.home") + "/bin/java",
                  "-cp",
                  System.getProperty("java.class.path"),
                  prefix + name)
              .redirectErrorStream(true);
      builder.environment().remove("DASHSCOPE_API_KEY");
      builder.environment().remove("CMAAS_MODEL");
      builder.environment().remove("JAVA_TOOL_OPTIONS");
      builder.environment().remove("_JAVA_OPTIONS");
      Process child = builder.start();
      boolean finished = child.waitFor(10, TimeUnit.SECONDS);
      if (!finished) {
        child.destroyForcibly();
      }
      assertTrue(finished, name);
      assertEquals(1, child.exitValue(), name);
      byte[] output = new byte[4096];
      int count = child.getInputStream().read(output);
      assertTrue(count > 0, name);
      assertTrue(
          new String(output, 0, count, StandardCharsets.UTF_8).contains("DASHSCOPE_API_KEY"));
    }
  }
}
