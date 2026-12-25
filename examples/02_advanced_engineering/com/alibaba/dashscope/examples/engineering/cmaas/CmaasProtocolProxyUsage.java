// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.cmaas;

import com.alibaba.dashscope.applications.cmaas.Client;
import com.alibaba.dashscope.applications.cmaas.CmaasProtocolProxy;
import com.alibaba.dashscope.applications.cmaas.Options;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.function.Consumer;

/** Calls the protocol proxy's synchronous and streaming APIs for all three wire formats. */
public final class CmaasProtocolProxyUsage {

  private CmaasProtocolProxyUsage() {}

  public static void main(String[] args) {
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
    try (Client client = Client.create(options);
        CmaasProtocolProxy proxy = new CmaasProtocolProxy(client)) {
      run(proxy, model, format, System.out::println);
    }
  }

  /** Each selected format makes two billable calls; stream selection belongs to the proxy API. */
  public static void run(
      CmaasProtocolProxy proxy, String model, String format, Consumer<String> output) {
    if (!isFormat(format)) {
      throw new IllegalArgumentException("Expected all, openai, anthropic or dashscope");
    }
    String[] formats =
        "all".equals(format)
            ? new String[] {"openai", "anthropic", "dashscope"}
            : new String[] {format};
    for (String selected : formats) {
      String json = request(model, selected);
      switch (selected) {
        case "openai":
          output.accept(proxy.openAiChatCompletion(json));
          proxy.openAiChatCompletionStream(json).blockingForEach(output::accept);
          break;
        case "anthropic":
          output.accept(proxy.anthropicMessages(json));
          // Anthropic streaming emits complete SSE frames, not just JSON chunks.
          proxy.anthropicMessagesStream(json).blockingForEach(output::accept);
          break;
        case "dashscope":
          output.accept(proxy.dashScope(json));
          proxy.dashScopeStream(json).blockingForEach(output::accept);
          break;
        default:
          throw new IllegalArgumentException("Unsupported format: " + selected);
      }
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
