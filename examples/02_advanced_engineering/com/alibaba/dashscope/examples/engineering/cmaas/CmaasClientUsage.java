// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.cmaas;

import com.alibaba.dashscope.applications.cmaas.ChatCompletion;
import com.alibaba.dashscope.applications.cmaas.Client;
import com.alibaba.dashscope.applications.cmaas.Options;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import java.util.Arrays;
import java.util.Collections;

/** Typed CMaaS client: synchronous and streaming calls with internal session recovery. */
public final class CmaasClientUsage {

  private CmaasClientUsage() {}

  public static void main(String[] args) {
    String apiKey = System.getProperty("dashscope.api.key", System.getenv("DASHSCOPE_API_KEY"));
    String model = System.getenv("CMAAS_MODEL");
    if (apiKey == null || apiKey.trim().isEmpty() || model == null || model.trim().isEmpty()) {
      System.err.println("Set DASHSCOPE_API_KEY (or -Ddashscope.api.key=...) and CMAAS_MODEL.");
      System.exit(1);
      return;
    }

    // Corporate proxy / custom TLS: optionally pass an OkHttpClient via
    // options.setHttpClient(...); when unset the shared SDK default client is used.
    Options options = new Options().setApiKey(apiKey).setModel(model);
    String endpoint = System.getenv("CMAAS_ENDPOINT");
    if (endpoint != null && !endpoint.trim().isEmpty()) {
      options.setEndpoint(endpoint);
    }
    try (Client client = Client.create(options)) {
      run(client);
    }
  }

  public static void run(Client client) {
    nonStream(client);
    stream(client);
  }

  private static void nonStream(Client client) {
    ChatCompletionRequest request =
        new ChatCompletionRequest()
            .setMessages(
                Arrays.asList(
                    Message.builder().role("system").content("你是一个有帮助的助手").build(),
                    Message.builder().role("user").content("用一句话解释什么是机密计算。").build()))
            .setMaxTokens(256)
            .setTemperature(0.7)
            .setStream(false);
    ChatCompletion completion = client.chat(request);
    System.out.println("[非流式] " + completion.getContent());
  }

  private static void stream(Client client) {
    ChatCompletionRequest request =
        new ChatCompletionRequest()
            .setMessages(
                Collections.singletonList(
                    Message.builder().role("user").content("写一句关于秋天的诗").build()))
            .setMaxTokens(256)
            .setStream(true);
    StringBuilder assembled = new StringBuilder();
    client.chat(request).stream()
        .blockingForEach(
            chunk -> {
              if (chunk.getContent() != null) {
                assembled.append(chunk.getContent());
              }
            });
    System.out.println("[流式] " + assembled);
  }
}
