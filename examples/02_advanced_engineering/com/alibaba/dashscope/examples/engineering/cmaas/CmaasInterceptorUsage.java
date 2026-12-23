// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.cmaas;

import com.alibaba.dashscope.applications.cmaas.Client;
import com.alibaba.dashscope.applications.cmaas.CmaasInterceptor;
import com.alibaba.dashscope.applications.cmaas.Options;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** OkHttp integration with automatic or explicit protocol selection. */
public final class CmaasInterceptorUsage {

  private CmaasInterceptorUsage() {}

  public static void main(String[] args) throws IOException {
    String apiKey = System.getProperty("dashscope.api.key", System.getenv("DASHSCOPE_API_KEY"));
    String model = System.getenv("CMAAS_MODEL");
    if (apiKey == null || apiKey.trim().isEmpty() || model == null || model.trim().isEmpty()) {
      System.err.println("Set DASHSCOPE_API_KEY (or -Ddashscope.api.key=...) and CMAAS_MODEL.");
      System.exit(1);
      return;
    }
    String format = args.length == 0 ? "all" : args[0];
    if (!isFormat(format)) {
      System.err.println("Use all, openai, anthropic or dashscope as the first argument.");
      System.exit(1);
      return;
    }

    // One client serves every request; the model travels in each request body.
    Options options = new Options().setApiKey(apiKey);
    String endpoint = System.getenv("CMAAS_ENDPOINT");
    if (endpoint != null && !endpoint.trim().isEmpty()) {
      options.setEndpoint(endpoint);
    }
    try (Client client = Client.create(options)) {
      OkHttpClient http =
          new OkHttpClient.Builder()
              .addInterceptor(interceptor(client, format))
              .followRedirects(false)
              .followSslRedirects(false)
              .retryOnConnectionFailure(false)
              .build();
      try {
        String[] formats =
            "all".equals(format)
                ? new String[] {"openai", "anthropic", "dashscope"}
                : new String[] {format};
        for (String selected : formats) {
          String path;
          if ("openai".equals(selected)) {
            path = "/v1/chat/completions";
          } else if ("anthropic".equals(selected)) {
            path = "/v1/messages";
          } else {
            path = "/api/v1/services/aigc/text-generation/generation";
          }
          System.out.println("[" + selected + "] " + post(http, path, request(model, selected)));
        }
      } finally {
        http.connectionPool().evictAll();
        http.dispatcher().executorService().shutdown();
      }
    }
  }

  public static String post(OkHttpClient http, String path, String json) throws IOException {
    // This loopback URL selects a protocol only; auto rewrites it to the CMaaS endpoint.
    Request.Builder request =
        new Request.Builder()
            .url("http://127.0.0.1" + path)
            .post(RequestBody.create(MediaType.parse("application/json; charset=utf-8"), json));
    if ("/v1/messages".equals(path)) {
      request.header("anthropic-version", "2023-06-01");
    }
    try (Response response = http.newCall(request.build()).execute()) {
      ResponseBody body = response.body();
      if (body == null) {
        throw new IOException("CMaaS returned an empty HTTP response body");
      }
      String result = body.string();
      if (!response.isSuccessful()) {
        throw new IOException("CMaaS HTTP " + response.code() + ": " + result);
      }
      return result;
    }
  }

  private static CmaasInterceptor interceptor(Client client, String format) {
    switch (format) {
      case "openai":
        return CmaasInterceptor.openAiChatCompletion(client);
      case "anthropic":
        return CmaasInterceptor.anthropicMessages(client);
      case "dashscope":
        return CmaasInterceptor.dashScope(client);
      default:
        return CmaasInterceptor.auto(client);
    }
  }

  private static boolean isFormat(String format) {
    return "all".equals(format)
        || "openai".equals(format)
        || "anthropic".equals(format)
        || "dashscope".equals(format);
  }

  private static String request(String model, String format) {
    JsonObject message = new JsonObject();
    message.addProperty("role", "user");
    message.addProperty("content", "Explain confidential computing in one sentence.");
    JsonArray messages = new JsonArray();
    messages.add(message);
    JsonObject request = new JsonObject();
    request.addProperty("model", model);
    if ("dashscope".equals(format)) {
      JsonObject input = new JsonObject();
      input.add("messages", messages);
      JsonObject parameters = new JsonObject();
      parameters.addProperty("max_tokens", 128);
      parameters.addProperty("result_format", "message");
      request.add("input", input);
      request.add("parameters", parameters);
    } else {
      request.add("messages", messages);
      request.addProperty("max_tokens", 128);
    }
    return request.toString();
  }
}
