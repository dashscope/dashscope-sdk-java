package com.alibaba.dashscope.applications.agentstudio.sandbox;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Creation parameters for a regular sandbox; templateId must be the public ID of a personal
 * template whose build is ready.
 */
public final class SandboxCreateRequest {
  private final ObjectNode fields;

  private SandboxCreateRequest(Builder builder) {
    fields = builder.fields.deepCopy();
  }

  public static Builder builder() {
    return new Builder();
  }

  public ObjectNode json() {
    return fields.deepCopy();
  }

  /** Instance network configuration; rules keep the extensible structure of the public protocol. */
  public static final class NetworkConfig {
    private final List<String> allowOut;
    private final List<String> denyOut;
    private final Boolean allowPublicTraffic;
    private final String maskRequestHost;
    private final JsonNode rules;

    public NetworkConfig(
        List<String> allowOut,
        List<String> denyOut,
        Boolean allowPublicTraffic,
        String maskRequestHost,
        JsonNode rules) {
      if (allowOut != null) {
        allowOut = Java8.immutableList(allowOut);
      }
      if (denyOut != null) {
        denyOut = Java8.immutableList(denyOut);
      }
      if (rules != null) {
        if (!rules.isObject()) {
          throw new IllegalArgumentException("network rules must be an object");
        }
        rules = rules.deepCopy();
      }
      this.allowOut = allowOut;
      this.denyOut = denyOut;
      this.allowPublicTraffic = allowPublicTraffic;
      this.maskRequestHost = maskRequestHost;
      this.rules = rules;
    }

    public NetworkConfig(List<String> allowOut, List<String> denyOut) {
      this(allowOut, denyOut, null, null, null);
    }

    public List<String> allowOut() {
      return allowOut;
    }

    public List<String> denyOut() {
      return denyOut;
    }

    public Boolean allowPublicTraffic() {
      return allowPublicTraffic;
    }

    public String maskRequestHost() {
      return maskRequestHost;
    }

    public JsonNode rules() {
      return rules == null ? null : rules.deepCopy();
    }

    @Override
    public boolean equals(Object other) {
      if (this == other) {
        return true;
      }
      if (!(other instanceof NetworkConfig)) {
        return false;
      }
      NetworkConfig that = (NetworkConfig) other;
      return Objects.equals(allowOut, that.allowOut)
          && Objects.equals(denyOut, that.denyOut)
          && Objects.equals(allowPublicTraffic, that.allowPublicTraffic)
          && Objects.equals(maskRequestHost, that.maskRequestHost)
          && Objects.equals(rules, that.rules);
    }

    @Override
    public int hashCode() {
      int hash = Objects.hashCode(allowOut);
      hash = 31 * hash + Objects.hashCode(denyOut);
      hash = 31 * hash + Objects.hashCode(allowPublicTraffic);
      hash = 31 * hash + Objects.hashCode(maskRequestHost);
      return 31 * hash + Objects.hashCode(rules);
    }

    @Override
    public String toString() {
      return "NetworkConfig[allowOut="
          + allowOut
          + ", denyOut="
          + denyOut
          + ", allowPublicTraffic="
          + allowPublicTraffic
          + ", maskRequestHost="
          + maskRequestHost
          + ", rules="
          + rules
          + "]";
    }

    ObjectNode json() {
      ObjectNode value = PlatformHttp.JSON.createObjectNode();
      if (allowOut != null) {
        value.set("allowOut", PlatformHttp.JSON.valueToTree(allowOut));
      }
      if (denyOut != null) {
        value.set("denyOut", PlatformHttp.JSON.valueToTree(denyOut));
      }
      if (allowPublicTraffic != null) {
        value.put("allowPublicTraffic", allowPublicTraffic);
      }
      if (maskRequestHost != null) {
        value.put("maskRequestHost", maskRequestHost);
      }
      if (rules != null) {
        value.set("rules", rules.deepCopy());
      }
      return value;
    }
  }

  public static final class Builder {
    private final ObjectNode fields = PlatformHttp.JSON.createObjectNode();

    private Builder() {}

    public Builder templateId(String value) {
      fields.put("templateID", PlatformHttp.required(value, "templateId"));
      return this;
    }

    /**
     * Instance lifecycle is serialized in seconds, separate from HTTP timeouts and wait budgets.
     */
    public Builder timeout(Duration value) {
      fields.put("timeout", PlatformHttp.wholeSeconds(value, "timeout"));
      return this;
    }

    public Builder envVars(Map<String, String> value) {
      fields.set("envVars", PlatformHttp.JSON.valueToTree(Java8.immutableMap(value)));
      return this;
    }

    public Builder metadata(Map<String, String> value) {
      fields.set("metadata", PlatformHttp.JSON.valueToTree(Java8.immutableMap(value)));
      return this;
    }

    public Builder allowInternetAccess(boolean value) {
      fields.put("allowInternetAccess", value);
      return this;
    }

    public Builder autoPause(boolean value) {
      fields.put("autoPause", value);
      return this;
    }

    public Builder autoPauseMemory(boolean value) {
      fields.put("autoPauseMemory", value);
      return this;
    }

    public Builder autoResume(boolean value) {
      fields.put("autoResume", value);
      return this;
    }

    public Builder secure(boolean value) {
      fields.put("secure", value);
      return this;
    }

    public Builder network(NetworkConfig value) {
      fields.set("network", value.json());
      return this;
    }

    /** Mount-protocol name/path and vendor extensions are sent under their original fields. */
    public Builder volumeMounts(List<? extends JsonNode> value) {
      ArrayNode mounts = PlatformHttp.JSON.createArrayNode();
      for (JsonNode mount : value) {
        if (!mount.isObject()) {
          throw new IllegalArgumentException("volume mount must be an object");
        }
        PlatformHttp.string(mount, "name");
        PlatformHttp.string(mount, "path");
        mounts.add(mount.deepCopy());
      }
      fields.set("volumeMounts", mounts);
      return this;
    }

    public Builder mcp(JsonNode value) {
      Objects.requireNonNull(value, "mcp");
      if (!value.isObject()) {
        throw new IllegalArgumentException("mcp must be an object");
      }
      fields.set("mcp", value.deepCopy());
      return this;
    }

    public SandboxCreateRequest build() {
      PlatformHttp.required(fields.path("templateID").asText(null), "templateId");
      return new SandboxCreateRequest(this);
    }
  }
}
