// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batchchat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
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
class BatchChatAsyncMockTest {
  private MockWebServer server;
  private DashScopeAsyncClient client;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client =
        DashScopeAsyncClient.builder()
            .apiKey("test-key")
            .baseUrl(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    server.shutdown();
  }

  @Test
  void asyncCreateCompletes() throws Exception {
    server.enqueue(
        new MockResponse()
            .setResponseCode(200)
            .setBody(
                "{\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"hi\"}}]}"));
    ChatCompletion result =
        client
            .batchChat()
            .completions()
            .create(
                ChatCompletionCreateParams.builder()
                    .model("qwen-plus")
                    .messages(Collections.singletonList(Message.user("hello")))
                    .build())
            .get(10, TimeUnit.SECONDS);
    assertEquals("hi", result.getChoices().get(0).getMessage().getContent());
    assertEquals("/chat/completions", server.takeRequest(5, TimeUnit.SECONDS).getPath());
  }
}
