// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.cmaas;

import com.alibaba.dashscope.applications.cmaas.CmaasEngine;
import com.alibaba.dashscope.applications.cmaas.HttpRequest;
import com.alibaba.dashscope.applications.cmaas.Options;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** CMaaS with a caller-owned HTTP stack, including HTTP/SSE 422 recovery and resending. */
public final class CmaasEngineUsage {

  private CmaasEngineUsage() {}

  public static void main(String[] args) throws IOException {
    String apiKey = System.getProperty("dashscope.api.key", System.getenv("DASHSCOPE_API_KEY"));
    String model = System.getenv("CMAAS_MODEL");
    if (apiKey == null || apiKey.trim().isEmpty() || model == null || model.trim().isEmpty()) {
      System.err.println("Set DASHSCOPE_API_KEY (or -Ddashscope.api.key=...) and CMAAS_MODEL.");
      System.exit(1);
      return;
    }
    Options options = new Options().setApiKey(apiKey);
    String endpoint = System.getenv("CMAAS_ENDPOINT");
    if (endpoint != null && !endpoint.trim().isEmpty()) {
      options.setEndpoint(endpoint);
    }
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", "你好");
    JsonArray messages = new JsonArray();
    messages.add(message);
    JsonObject request = new JsonObject();
    request.addProperty("model", model);
    request.addProperty("max_tokens", 64);
    request.add("messages", messages);
    try (CmaasEngine engine = CmaasEngine.create(options)) {
      CmaasEngine.Protocol protocol = CmaasEngine.Protocol.OPENAI_CHAT_COMPLETION;
      System.out.println("[非流式] " + call(engine, protocol, request.toString()));
      request.addProperty("stream", true);
      System.out.println("[流式]");
      stream(engine, protocol, request.toString(), System.out::print);
    } finally {
      GatewayClient.close();
    }
  }

  public static String call(
      CmaasEngine engine, CmaasEngine.Protocol protocol, String originalRequest)
      throws IOException {
    CmaasEngine.SealedRequest sealed = engine.encrypt(protocol, originalRequest, null);
    try {
      while (true) {
        try (Response reply = GatewayClient.open(sealed.request())) {
          byte[] body = reply.body().bytes();
          if (reply.code() == 422) {
            sealed =
                engine.recover(sealed, protocol, reply.code(), reply.headers().toMultimap(), body);
            continue;
          }
          return engine.decrypt(sealed, reply.code(), reply.headers().toMultimap(), body);
        }
      }
    } finally {
      sealed.session().close();
    }
  }

  public static void stream(
      CmaasEngine engine,
      CmaasEngine.Protocol protocol,
      String originalRequest,
      Consumer<String> downstream)
      throws IOException {
    CmaasEngine.SealedRequest sealed = engine.encrypt(protocol, originalRequest, null);
    try {
      while (true) {
        try (Response reply = GatewayClient.open(sealed.request())) {
          ResponseBody body = reply.body();
          Map<String, List<String>> headers = reply.headers().toMultimap();
          String contentType = reply.header("Content-Type", "");
          if (!contentType.regionMatches(true, 0, "text/event-stream", 0, 17)) {
            byte[] bytes = body.bytes();
            if (reply.code() == 422) {
              sealed = engine.recover(sealed, protocol, reply.code(), headers, bytes);
              continue;
            }
            downstream.accept(engine.decrypt(sealed, reply.code(), headers, bytes));
            return;
          }
          try (CmaasEngine.SseDecryptor decryptor =
              engine.decryptStream(sealed, reply.code(), headers)) {
            StringBuilder pending = new StringBuilder();
            boolean businessWritten = false;
            String line;
            // Buffer an initial error until recovery decides whether to resend it.
            while (!decryptor.isTerminated() && (line = body.source().readUtf8Line()) != null) {
              String output = decryptor.onLine(line);
              if (businessWritten && decryptor.terminalError() == null) {
                downstream.accept(output);
              } else {
                pending.append(output);
                if (decryptor.terminalError() == null
                    && line.startsWith("data:")
                    && !line.substring(5).trim().equals("[DONE]")
                    && !output.isEmpty()) {
                  downstream.accept(pending.toString());
                  pending.setLength(0);
                  businessWritten = true;
                }
              }
            }
            String tail = decryptor.finish();
            if (businessWritten && decryptor.terminalError() == null) {
              downstream.accept(tail);
            } else {
              pending.append(tail);
            }
            Throwable failure = decryptor.terminalError();
            if (!businessWritten && isStatus(failure, 422)) {
              sealed = engine.recover(sealed, protocol, decryptor);
              continue;
            }
            downstream.accept(pending.toString());
            if (failure != null && !isStatus(failure, 422)) {
              throw new IOException("CMaaS stream failed", failure);
            }
            if (failure == null && !decryptor.isBusinessComplete()) {
              throw new IOException("CMaaS stream ended before completion");
            }
            return;
          }
        }
      }
    } finally {
      sealed.session().close();
    }
  }

  public static boolean isStatus(Throwable failure, int status) {
    return failure instanceof ApiStatusException
        && Integer.valueOf(status).equals(((ApiStatusException) failure).getStatusCode());
  }

  private static final class GatewayClient {
    private static final OkHttpClient CLIENT =
        new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build();

    private static Response open(HttpRequest spec) throws IOException {
      Request.Builder request =
          new Request.Builder().url(spec.getUrl()).post(RequestBody.create(spec.getBody(), null));
      for (Map.Entry<String, List<String>> header : spec.getHeaders().entrySet()) {
        for (String value : header.getValue()) {
          request.addHeader(header.getKey(), value);
        }
      }
      return CLIENT
          .newBuilder()
          .connectTimeout(spec.getConnectTimeoutMs(), TimeUnit.MILLISECONDS)
          .readTimeout(spec.getReadTimeoutMs(), TimeUnit.MILLISECONDS)
          .build()
          .newCall(request.build())
          .execute();
    }

    private static void close() {
      CLIENT.dispatcher().executorService().shutdown();
      CLIENT.connectionPool().evictAll();
    }
  }
}
