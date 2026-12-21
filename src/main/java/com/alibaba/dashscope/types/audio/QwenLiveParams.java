// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

/**
 * Parameters for {@code audio.live().connect} (Qwen Live session protocol).
 *
 * <p>Unlike realtime, Qwen Live is reached through a workspace-scoped MaaS endpoint. An explicit
 * {@link #getUrl()} wins over an explicitly configured client {@code wsBaseUrl}, which is used
 * as-is (path kept, model query added); without either, the workspace derives {@code
 * wss://{workspaceId}.{region}.maas.aliyuncs.com/api-ws/v1/realtime}. The connection model (the
 * deployment's model id, e.g. {@code qwen-audio-3.1-live}) rides on the query string; the session
 * model is set later with {@code session.update}.
 */
public final class QwenLiveParams {
  public static final String DEFAULT_MODEL = "qwen-audio-3.1-live";

  private final String model;
  private final String workspaceId;
  private final String url;

  private QwenLiveParams(Builder b) {
    this.model = b.model == null || b.model.trim().isEmpty() ? DEFAULT_MODEL : b.model;
    this.workspaceId = b.workspaceId;
    this.url = b.url;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Connection model, {@link #DEFAULT_MODEL} unless overridden. */
  public String getModel() {
    return model;
  }

  /** Workspace substituted for {@code {workspaceId}} in the default url template. */
  public String getWorkspaceId() {
    return workspaceId;
  }

  /** Explicit websocket url (ws/wss/http/https); http(s) is mapped to ws(s). */
  public String getUrl() {
    return url;
  }

  public static final class Builder {
    private String model;
    private String workspaceId;
    private String url;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder workspaceId(String workspaceId) {
      this.workspaceId = workspaceId;
      return this;
    }

    public Builder url(String url) {
      this.url = url;
      return this;
    }

    public QwenLiveParams build() {
      return new QwenLiveParams(this);
    }
  }
}
