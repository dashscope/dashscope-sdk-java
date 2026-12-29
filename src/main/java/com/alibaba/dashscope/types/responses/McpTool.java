// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/** Remote MCP server tool; the gateway connects to the server and runs its tools. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class McpTool {
  private final String type = "mcp";

  @JsonProperty("server_protocol")
  private String serverProtocol;

  @JsonProperty("server_label")
  private String serverLabel;

  @JsonProperty("server_url")
  private String serverUrl;

  @JsonProperty("server_description")
  private String serverDescription;

  private Map<String, String> headers;

  private McpTool(Builder b) {
    this.serverProtocol = b.serverProtocol;
    this.serverLabel = b.serverLabel;
    this.serverUrl = b.serverUrl;
    this.serverDescription = b.serverDescription;
    this.headers = b.headers;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getType() {
    return type;
  }

  public String getServerProtocol() {
    return serverProtocol;
  }

  public String getServerLabel() {
    return serverLabel;
  }

  public String getServerUrl() {
    return serverUrl;
  }

  public String getServerDescription() {
    return serverDescription;
  }

  public Map<String, String> getHeaders() {
    return headers;
  }

  public static final class Builder {
    private String serverProtocol;
    private String serverLabel;
    private String serverUrl;
    private String serverDescription;
    private Map<String, String> headers;

    public Builder serverProtocol(String serverProtocol) {
      this.serverProtocol = serverProtocol;
      return this;
    }

    public Builder serverLabel(String serverLabel) {
      this.serverLabel = serverLabel;
      return this;
    }

    public Builder serverUrl(String serverUrl) {
      this.serverUrl = serverUrl;
      return this;
    }

    public Builder serverDescription(String serverDescription) {
      this.serverDescription = serverDescription;
      return this;
    }

    public Builder headers(Map<String, String> headers) {
      this.headers = headers;
      return this;
    }

    public McpTool build() {
      return new McpTool(this);
    }
  }
}
