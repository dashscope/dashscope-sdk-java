// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

/** Region safe-passthrough policy: unknown regions with a workspace pass with one warning. */
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@ClearEnvironmentVariable(key = "DASHSCOPE_WEBSOCKET_BASE_URL")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class ConfigRegionPolicyTest {
  @Test
  void unknownRegionWithWorkspacePassesAndWarns() {
    List<String> warnings = new ArrayList<>();
    Consumer<String> original = ConfigResolver.regionWarner;
    ConfigResolver.regionWarner = warnings::add;
    try {
      ResolvedConfig cfg =
          ConfigResolver.resolve(
              ClientOptions.builder().apiKey("k").region("cn-nowhere").workspace("ws-1").build());
      assertEquals("https://ws-1.cn-nowhere.maas.aliyuncs.com/api/v1", cfg.getBaseUrl());
      assertEquals(
          "wss://ws-1.cn-nowhere.maas.aliyuncs.com/api-ws/v1/inference", cfg.getWsBaseUrl());
      assertEquals(1, warnings.size()); // http 与 ws 共用一次警告
      assertTrue(warnings.get(0).contains("cn-nowhere"));
    } finally {
      ConfigResolver.regionWarner = original;
    }
  }

  @Test
  void unknownRegionWithoutWorkspaceRejectedWithHint() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                ConfigResolver.resolve(
                    ClientOptions.builder().apiKey("k").region("cn-nowhere").build()));
    assertTrue(e.getMessage().contains("cn-nowhere"));
    assertTrue(e.getMessage().contains("workspace"));
    assertTrue(e.getMessage().contains("baseUrl"));
  }

  @Test
  void unsafeLabelsRejectedRegardlessOfWorkspace() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ConfigResolver.resolve(
                ClientOptions.builder().apiKey("k").region("Bad_Region").workspace("ws").build()));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("k")
                    .region("cn-beijing")
                    .workspace("ws/../x")
                    .build()));
    StringBuilder tooLong = new StringBuilder();
    for (int i = 0; i < 64; i++) {
      tooLong.append('a');
    }
    assertFalse(ConfigResolver.isSafeRegionLabel(tooLong.toString()));
    assertTrue(ConfigResolver.isSafeRegionLabel("cn-beijing"));
    assertFalse(ConfigResolver.isSafeRegionLabel("-bad"));
    assertFalse(ConfigResolver.isSafeRegionLabel(null));
  }

  @Test
  void explicitBaseUrlsBypassPolicyPerBranch() {
    // 无 workspace + 未知地域：显式 baseUrl 绕过 http 策略，但 ws 仍走策略 → 拒绝
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .apiKey("k")
                    .region("cn-nowhere")
                    .baseUrl("http://127.0.0.1:1")
                    .build()));
    // 两者都显式 → 完全绕过
    ResolvedConfig cfg =
        ConfigResolver.resolve(
            ClientOptions.builder()
                .apiKey("k")
                .region("cn-nowhere")
                .baseUrl("http://127.0.0.1:1")
                .wsBaseUrl("ws://127.0.0.1:1")
                .build());
    assertEquals("http://127.0.0.1:1", cfg.getBaseUrl());
    assertEquals("cn-nowhere", cfg.getRegion());
  }

  @Test
  void knownRegionsKeepLegacyFallback() {
    ResolvedConfig cfg = ConfigResolver.resolve(ClientOptions.builder().apiKey("k").build());
    assertEquals("https://dashscope.aliyuncs.com/api/v1", cfg.getBaseUrl());
    assertTrue(ConfigResolver.isValidRegion("ap-southeast-1"));
    assertFalse(ConfigResolver.isValidRegion("cn-nowhere"));
  }
}
