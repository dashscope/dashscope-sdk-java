package com.alibaba.dashscope.applications.agentstudio.sandbox.template;

/**
 * Stable names of official images; the concrete URL and version are resolved from the official
 * catalog of the current platform environment.
 */
public enum OfficialImage {
  CODE_INTERPRETER("code-interpreter-v1", false),
  BROWSER("browser", false),
  ALL_IN_ONE("all-in-one", false),
  DEEPSEEK_HARNESS("deepseek-harness", true),
  OPENCLAW("openclaw", true);

  private final String imageName;
  private final boolean supportsAgent;

  OfficialImage(String imageName, boolean supportsAgent) {
    this.imageName = imageName;
    this.supportsAgent = supportsAgent;
  }

  public String imageName() {
    return imageName;
  }

  /** Only DeepSeek Harness and OpenClaw can be launched through the Agent entry point. */
  public boolean supportsAgent() {
    return supportsAgent;
  }
}
