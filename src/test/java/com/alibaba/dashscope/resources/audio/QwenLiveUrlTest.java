// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.audio.QwenLiveParams;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class QwenLiveUrlTest {
  private static String sessionUrl(DashScopeClient client, QwenLiveParams params) throws Exception {
    return sessionUrl(client, params, RequestOptions.NONE);
  }

  private static String sessionUrl(
      DashScopeClient client, QwenLiveParams params, RequestOptions options) throws Exception {
    try (QwenLiveSession session = client.audio().live().createSession(params, options)) {
      Field field = QwenLiveSession.class.getDeclaredField("url");
      field.setAccessible(true);
      return (String) field.get(session);
    }
  }

  @Test
  void explicitWsBaseUrlIsUsedAsIs() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .workspace("ws-1")
            .wsBaseUrl("wss://custom.example.com/api-ws/v1/inference")
            .build()) {
      assertEquals(
          "wss://custom.example.com/api-ws/v1/inference?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void explicitSharedGatewayUrlIsUsedAsIs() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .wsBaseUrl("wss://dashscope.aliyuncs.com/api-ws/v1/inference")
            .build()) {
      assertEquals(
          "wss://dashscope.aliyuncs.com/api-ws/v1/inference?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void explicitCustomPathIsPreserved() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .wsBaseUrl("wss://proxy.example.com/live-ws")
            .build()) {
      assertEquals(
          "wss://proxy.example.com/live-ws?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void paramsUrlWinsOverExplicitWsBaseUrl() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .workspace("ws-1")
            .wsBaseUrl("wss://custom.example.com/api-ws/v1/inference")
            .build()) {
      assertEquals(
          "wss://explicit.example.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(
              client,
              QwenLiveParams.builder()
                  .model("qwen-live")
                  .url("wss://explicit.example.com/api-ws/v1/realtime")
                  .build()));
    }
  }

  @Test
  void workspaceDerivedWsBaseUrlIsFollowed() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder().apiKey("sk-test").workspace("ws-1").build()) {
      assertEquals(
          "wss://ws-1.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void regionFollowsClientConfig() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .workspace("ws-1")
            .region("ap-southeast-1")
            .build()) {
      assertEquals(
          "wss://ws-1.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void paramsWorkspaceWithoutClientWorkspaceDerivesRegionalHost() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder().apiKey("sk-test").region("ap-southeast-1").build()) {
      assertEquals(
          "wss://ws-p.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(
              client, QwenLiveParams.builder().model("qwen-live").workspaceId("ws-p").build()));
    }
  }

  @Test
  void paramsWorkspaceOverridesClientWorkspace() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder().apiKey("sk-test").workspace("client-ws").build()) {
      assertEquals(
          "wss://params-ws.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(
              client,
              QwenLiveParams.builder().model("qwen-live").workspaceId("params-ws").build()));
    }
  }

  @Test
  void requestWorkspaceOverridesClientWorkspace() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder().apiKey("sk-test").workspace("client-ws").build()) {
      assertEquals(
          "wss://request-ws.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(
              client,
              QwenLiveParams.builder().model("qwen-live").build(),
              RequestOptions.builder().workspace("request-ws").build()));
    }
  }

  @Test
  void paramsWorkspaceOverridesRequestWorkspaceAndKeepsRegion() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .workspace("client-ws")
            .region("ap-southeast-1")
            .build()) {
      assertEquals(
          "wss://params-ws.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(
              client,
              QwenLiveParams.builder().model("qwen-live").workspaceId("params-ws").build(),
              RequestOptions.builder().workspace("request-ws").build()));
    }
  }

  @Test
  void workspaceOverridesDoNotRewriteExplicitWsBaseUrl() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder()
            .apiKey("sk-test")
            .workspace("client-ws")
            .wsBaseUrl("wss://proxy.example.com/custom-live")
            .build()) {
      assertEquals(
          "wss://proxy.example.com/custom-live?model=qwen-live",
          sessionUrl(
              client,
              QwenLiveParams.builder().model("qwen-live").workspaceId("params-ws").build(),
              RequestOptions.builder().workspace("request-ws").build()));
    }
  }

  @Test
  void noWorkspaceAndNoExplicitWsBaseUrlFailsFast() {
    try (DashScopeClient client = DashScopeClient.builder().apiKey("sk-test").build()) {
      IllegalArgumentException error =
          assertThrows(
              IllegalArgumentException.class,
              () ->
                  client
                      .audio()
                      .live()
                      .createSession(QwenLiveParams.builder().model("qwen-live").build()));
      assertEquals(true, error.getMessage().contains("workspace"));
    }
  }

  @Test
  @SetEnvironmentVariable(
      key = "DASHSCOPE_WEBSOCKET_QWEN_LIVE_BASE_URL",
      value = "wss://family-env.example.com/api-ws/v1/realtime")
  void familyLiveEnvOverrideIsNoLongerConsumed() throws Exception {
    try (DashScopeClient client =
        DashScopeClient.builder().apiKey("sk-test").workspace("ws-1").build()) {
      assertEquals(
          "wss://ws-1.cn-beijing.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-live",
          sessionUrl(client, QwenLiveParams.builder().model("qwen-live").build()));
    }
  }

  @Test
  void explicitUrlPlaceholderSubstitutesWorkspace() {
    assertEquals(
        "wss://ws-1.example.com/api-ws/v1/realtime?model=qwen-live",
        QwenLiveService.resolveUrl(
            "wss://{workspaceId}.example.com/api-ws/v1/realtime", null, "ws-1", "qwen-live"));
  }

  @Test
  void explicitUrlWinsAndKeepsHttpSchemeAsWs() {
    assertEquals(
        "ws://127.0.0.1:8080/api-ws/v1/realtime?model=qwen-live",
        QwenLiveService.resolveUrl(
            "http://127.0.0.1:8080/api-ws/v1/realtime", null, null, "qwen-live"));
    assertEquals(
        "wss://example.com/api-ws/v1/realtime?model=qwen-live",
        QwenLiveService.resolveUrl(
            "https://example.com/api-ws/v1/realtime", null, null, "qwen-live"));
  }

  @Test
  void explicitModelQueryIsNotDuplicated() {
    assertEquals(
        "wss://example.com/api-ws/v1/realtime?model=other&x=1",
        QwenLiveService.resolveUrl(
            "wss://example.com/api-ws/v1/realtime?model=other&x=1", null, null, "qwen-live"));
  }

  @Test
  void workspacePlaceholderWithoutWorkspaceFails() {
    IllegalArgumentException error =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                QwenLiveService.resolveUrl(
                    "wss://{workspaceId}.example.com/api-ws/v1/realtime", null, null, "qwen-live"));
    assertEquals(true, error.getMessage().contains("workspaceId"));
  }
}
