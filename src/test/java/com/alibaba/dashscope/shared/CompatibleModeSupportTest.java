// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.config.ResolvedConfig;
import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class CompatibleModeSupportTest {
  private static ResolvedConfig config(String baseUrl) {
    return ConfigResolver.resolve(ClientOptions.builder().apiKey("k").baseUrl(baseUrl).build());
  }

  @Test
  void nativeSuffixSwapsToCompatibleMode() {
    assertEquals(
        "https://gw.example.com/compatible-mode/v1/files",
        CompatibleModeSupport.endpoint(config("https://gw.example.com/api/v1"), "/files"));
  }

  @Test
  void customRootUsedAsIs() {
    assertEquals(
        "http://localhost:8080/files",
        CompatibleModeSupport.endpoint(config("http://localhost:8080"), "/files"));
  }
}
