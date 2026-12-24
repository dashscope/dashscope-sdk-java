// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.cmaas;

import com.alibaba.dashscope.applications.cmaas.Client;
import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import com.alibaba.dashscope.applications.cmaas.CmaasInterceptor;
import com.alibaba.dashscope.applications.cmaas.CmaasProtocolProxy;
import com.alibaba.dashscope.applications.cmaas.Options;
import com.alibaba.dashscope.applications.cmaas.ValidationException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Loopback-only gateway for OpenAI, Anthropic and native DashScope requests, including SSE. */
public final class CmaasGatewayServer implements AutoCloseable {

  private static final String ANTHROPIC_PATH = "/v1/messages";
  private static final Set<String> ROUTES =
      new HashSet<>(
          Arrays.asList(
              "/v1/chat/completions",
              ANTHROPIC_PATH,
              "/api/v1/services/aigc/text-generation/generation"));
  private static final Set<String> HOP_BY_HOP =
      new HashSet<>(
          Arrays.asList(
              "connection",
              "keep-alive",
              "transfer-encoding",
              "content-length",
              "host",
              "upgrade",
              "proxy-authenticate",
              "proxy-authorization",
              "te",
              "trailer"));
  private static final int MAX_REQUEST_BYTES = 1024 * 1024;

  private final HttpServer server;
  private final ExecutorService executor;
  private final OkHttpClient upstream;
  private final AtomicBoolean closed = new AtomicBoolean();

  private CmaasGatewayServer(Client client, int port) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
    executor = Executors.newFixedThreadPool(16);
    upstream =
        new OkHttpClient.Builder()
            .addInterceptor(CmaasInterceptor.auto(client))
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(600, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();
    server.setExecutor(executor);
    server.createContext("/", this::forward);
    server.start();
  }

  public static CmaasGatewayServer start(Client client, int port) throws IOException {
    return new CmaasGatewayServer(client, port);
  }

  public int port() {
    return server.getAddress().getPort();
  }

  public static void main(String[] args) throws IOException {
    String apiKey = System.getProperty("dashscope.api.key", System.getenv("DASHSCOPE_API_KEY"));
    if (apiKey == null || apiKey.trim().isEmpty()) {
      System.err.println("Set DASHSCOPE_API_KEY (or -Ddashscope.api.key=...).");
      System.exit(1);
      return;
    }
    Options options = new Options().setApiKey(apiKey);
    String endpoint = System.getenv("CMAAS_ENDPOINT");
    if (endpoint != null && !endpoint.trim().isEmpty()) {
      options.setEndpoint(endpoint);
    }
    int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
    try (Client client = Client.create(options);
        CmaasGatewayServer gateway = start(client, port)) {
      System.out.println("CMaaS gateway listening on 127.0.0.1:" + gateway.port());
      System.out.println("Each request must include an enabled CMaaS model. Press Enter to stop.");
      System.in.read();
    }
  }

  private void forward(HttpExchange exchange) throws IOException {
    boolean responseStarted = false;
    String path = exchange.getRequestURI().getPath();
    try {
      if ("/healthz".equals(path) && "GET".equals(exchange.getRequestMethod())) {
        sendJson(exchange, 200, "{\"status\":\"ok\"}");
        return;
      }
      if (!ROUTES.contains(path)) {
        sendError(exchange, 404, new ValidationException("unsupported route"));
        return;
      }
      if (!"POST".equals(exchange.getRequestMethod())) {
        exchange.getResponseHeaders().set("Allow", "POST");
        sendError(exchange, 405, new ValidationException("POST is required"));
        return;
      }
      byte[] body = readRequest(exchange.getRequestBody());
      if (body.length == 0) {
        throw new ValidationException("request body is required");
      }
      // The original URL selects a protocol; the interceptor uses the configured CMaaS gateway.
      Request.Builder request =
          new Request.Builder()
              .url("http://127.0.0.1" + exchange.getRequestURI().toASCIIString())
              .post(RequestBody.create(body, MediaType.get("application/json; charset=utf-8")));
      Set<String> blocked = blockedHeaders(exchange.getRequestHeaders());
      blocked.addAll(Arrays.asList("authorization", "x-dashscope-sessionid", "cookie"));
      for (Map.Entry<String, List<String>> header : exchange.getRequestHeaders().entrySet()) {
        if (!blocked.contains(header.getKey().toLowerCase(Locale.ROOT))) {
          for (String value : header.getValue()) {
            request.addHeader(header.getKey(), value);
          }
        }
      }
      try (Response reply = upstream.newCall(request.build()).execute()) {
        Set<String> responseBlocked = blockedHeaders(reply.headers().toMultimap());
        for (String name : reply.headers().names()) {
          if (!responseBlocked.contains(name.toLowerCase(Locale.ROOT))) {
            exchange.getResponseHeaders().put(name, reply.headers().values(name));
          }
        }
        ResponseBody responseBody = reply.body();
        boolean noBody = responseBody == null || reply.code() == 204 || reply.code() == 304;
        exchange.sendResponseHeaders(reply.code(), noBody ? -1 : 0);
        responseStarted = true;
        if (!noBody) {
          try (InputStream input = responseBody.byteStream();
              OutputStream output = exchange.getResponseBody()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
              output.write(buffer, 0, count);
              output.flush();
            }
          }
        }
      }
    } catch (Exception error) {
      if (!responseStarted) {
        sendError(exchange, CmaasErrors.statusFrom(error, 502), error);
      }
    } finally {
      exchange.close();
    }
  }

  private static byte[] readRequest(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) {
      if (output.size() + count > MAX_REQUEST_BYTES) {
        throw new ValidationException("request body exceeds 1 MiB");
      }
      output.write(buffer, 0, count);
    }
    return output.toByteArray();
  }

  private static Set<String> blockedHeaders(Map<String, List<String>> headers) {
    Set<String> blocked = new HashSet<>(HOP_BY_HOP);
    for (Map.Entry<String, List<String>> header : headers.entrySet()) {
      if ("Connection".equalsIgnoreCase(header.getKey())) {
        for (String value : header.getValue()) {
          for (String name : value.split(",")) {
            blocked.add(name.trim().toLowerCase(Locale.ROOT));
          }
        }
      }
    }
    return blocked;
  }

  private static void sendError(HttpExchange exchange, int status, Throwable error)
      throws IOException {
    String requestId = CmaasErrors.requestIdFrom(error);
    if (!requestId.isEmpty()) {
      exchange.getResponseHeaders().set("x-request-id", requestId);
    }
    if (ANTHROPIC_PATH.equals(exchange.getRequestURI().getPath())) {
      sendJson(exchange, status, CmaasProtocolProxy.toAnthropicErrorJson(error, requestId));
    } else {
      sendJson(exchange, status, CmaasProtocolProxy.toOpenAiErrorJson(error, requestId));
    }
  }

  private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream output = exchange.getResponseBody()) {
      output.write(bytes);
    }
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      server.stop(0);
      executor.shutdownNow();
      upstream.dispatcher().executorService().shutdown();
      upstream.connectionPool().evictAll();
    }
  }
}
