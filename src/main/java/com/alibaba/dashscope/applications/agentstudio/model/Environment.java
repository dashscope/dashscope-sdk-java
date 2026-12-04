// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Environment extends FlattenResultBase {
  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("name")
  private String name;

  @JsonProperty("description")
  private String description;

  @JsonProperty("status")
  private String status;

  @JsonProperty("config")
  private Config config;

  @JsonProperty("metadata")
  private Map<String, String> metadata;

  @JsonProperty("scope")
  private String scope;

  @JsonProperty("archived_at")
  private String archivedAt;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("updated_at")
  private String updatedAt;

  @Data
  public static class Config {
    @JsonProperty("type")
    private String type;

    @JsonProperty("networking")
    private Networking networking;

    @JsonProperty("packages")
    private Packages packages;

    @Data
    public static class Networking {
      @JsonProperty("type")
      private String type;
    }

    @Data
    public static class Packages {
      @JsonProperty("apt")
      private List<String> apt;

      @JsonProperty("gem")
      private List<String> gem;

      @JsonProperty("pip")
      private List<String> pip;

      @JsonProperty("cargo")
      private List<String> cargo;

      @JsonProperty("go")
      private List<String> go;

      @JsonProperty("npm")
      private List<String> npm;
    }
  }
}
