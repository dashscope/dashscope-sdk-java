package com.alibaba.dashscope.applications.agentstudio.sandbox.template;

import com.alibaba.dashscope.applications.agentstudio.sandbox.agent.ModelConfig;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Creating a template only submits the build; wait for readiness explicitly via
 * TemplatesClient.awaitReady.
 */
public final class TemplateCreateRequest {
  private final ObjectNode fields;
  private final OfficialImage image;

  private TemplateCreateRequest(Builder builder) {
    fields = builder.fields.deepCopy();
    image = builder.image;
  }

  public static Builder builder() {
    return new Builder();
  }

  OfficialImage image() {
    return image;
  }

  /**
   * Base creation fields; enum images are resolved to fromImage by TemplatesClient before sending.
   */
  public ObjectNode json() {
    return fields.deepCopy();
  }

  /**
   * Template file ID and container target path; the file should already be uploaded and available
   * in the current workspace.
   */
  public static final class FileMount {
    private final String originFileId;
    private final String mountPath;
    private final String originFileName;

    public FileMount(String originFileId, String mountPath, String originFileName) {
      PlatformHttp.required(originFileId, "originFileId");
      PlatformHttp.required(mountPath, "mountPath");
      if (!mountPath.startsWith("/home/user/workspace/uploads/")
          || mountPath.equals("/home/user/workspace/uploads/")
          || Arrays.asList(mountPath.split("/")).contains("..")) {
        throw new IllegalArgumentException(
            "mountPath must be a file under /home/user/workspace/uploads/");
      }
      this.originFileId = originFileId;
      this.mountPath = mountPath;
      this.originFileName = originFileName;
    }

    public FileMount(String originFileId, String mountPath) {
      this(originFileId, mountPath, null);
    }

    public String originFileId() {
      return originFileId;
    }

    public String mountPath() {
      return mountPath;
    }

    public String originFileName() {
      return originFileName;
    }

    @Override
    public boolean equals(Object other) {
      if (this == other) {
        return true;
      }
      if (!(other instanceof FileMount)) {
        return false;
      }
      FileMount that = (FileMount) other;
      return Objects.equals(originFileId, that.originFileId)
          && Objects.equals(mountPath, that.mountPath)
          && Objects.equals(originFileName, that.originFileName);
    }

    @Override
    public int hashCode() {
      int hash = Objects.hashCode(originFileId);
      hash = 31 * hash + Objects.hashCode(mountPath);
      return 31 * hash + Objects.hashCode(originFileName);
    }

    @Override
    public String toString() {
      return "FileMount[originFileId="
          + originFileId
          + ", mountPath="
          + mountPath
          + ", originFileName="
          + originFileName
          + "]";
    }

    ObjectNode json() {
      ObjectNode value =
          PlatformHttp.JSON
              .createObjectNode()
              .put("originFileId", originFileId)
              .put("mountPath", mountPath);
      if (originFileName != null) {
        value.put("originFileName", originFileName);
      }
      return value;
    }
  }

  public static final class NetworkConfig {
    private final List<String> allowOut;
    private final List<String> denyOut;

    public NetworkConfig(List<String> allowOut, List<String> denyOut) {
      if (allowOut != null) {
        allowOut = Java8.immutableList(allowOut);
      }
      if (denyOut != null) {
        denyOut = Java8.immutableList(denyOut);
      }
      this.allowOut = allowOut;
      this.denyOut = denyOut;
    }

    public List<String> allowOut() {
      return allowOut;
    }

    public List<String> denyOut() {
      return denyOut;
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
      return Objects.equals(allowOut, that.allowOut) && Objects.equals(denyOut, that.denyOut);
    }

    @Override
    public int hashCode() {
      int hash = Objects.hashCode(allowOut);
      return 31 * hash + Objects.hashCode(denyOut);
    }

    @Override
    public String toString() {
      return "NetworkConfig[allowOut=" + allowOut + ", denyOut=" + denyOut + "]";
    }

    ObjectNode json() {
      ObjectNode value = PlatformHttp.JSON.createObjectNode();
      if (allowOut != null) {
        value.set("allowOut", PlatformHttp.JSON.valueToTree(allowOut));
      }
      if (denyOut != null) {
        value.set("denyOut", PlatformHttp.JSON.valueToTree(denyOut));
      }
      return value;
    }
  }

  /**
   * Field spelling follows the public DTO to avoid sending a new field the server would not read.
   */
  public static final class HookConfig {
    private final String afterClaimHookScirpt;

    public HookConfig(String afterClaimHookScirpt) {
      Objects.requireNonNull(afterClaimHookScirpt, "afterClaimHookScirpt");
      this.afterClaimHookScirpt = afterClaimHookScirpt;
    }

    public String afterClaimHookScirpt() {
      return afterClaimHookScirpt;
    }

    @Override
    public boolean equals(Object other) {
      if (this == other) {
        return true;
      }
      if (!(other instanceof HookConfig)) {
        return false;
      }
      HookConfig that = (HookConfig) other;
      return Objects.equals(afterClaimHookScirpt, that.afterClaimHookScirpt);
    }

    @Override
    public int hashCode() {
      return Objects.hashCode(afterClaimHookScirpt);
    }

    @Override
    public String toString() {
      return "HookConfig[afterClaimHookScirpt=" + afterClaimHookScirpt + "]";
    }

    ObjectNode json() {
      return PlatformHttp.JSON.createObjectNode().put("afterClaimHookScirpt", afterClaimHookScirpt);
    }
  }

  static long lifecycleSeconds(Duration value, String name) {
    long seconds = PlatformHttp.wholeSeconds(value, name);
    if (seconds < 300 || seconds > 604800) {
      throw new IllegalArgumentException(name + " must be between 300 and 604800 seconds");
    }
    return seconds;
  }

  static String validatedHarnessType(String value) {
    if (!Arrays.asList("dsh", "openclaw", "codex", "hermes").contains(value)) {
      throw new IllegalArgumentException("harnessType must be dsh, openclaw, codex or hermes");
    }
    return value;
  }

  static int positive(int value, String name) {
    if (value <= 0) {
      throw new IllegalArgumentException(name + " must be positive");
    }
    return value;
  }

  static ArrayNode mountsJson(List<FileMount> mounts) {
    ArrayNode value = PlatformHttp.JSON.createArrayNode();
    for (FileMount mount : mounts) {
      value.add(mount.json());
    }
    return value;
  }

  public static final class Builder {
    private final ObjectNode fields = PlatformHttp.JSON.createObjectNode();
    private OfficialImage image;

    private Builder() {}

    public Builder name(String value) {
      fields.put("name", PlatformHttp.required(value, "name"));
      return this;
    }

    public Builder cpuCount(int value) {
      fields.put("cpuCount", positive(value, "cpuCount"));
      return this;
    }

    public Builder memoryMB(int value) {
      fields.put("memoryMB", positive(value, "memoryMB"));
      return this;
    }

    /**
     * Selects an image from the current platform's official catalog; no address or version is
     * hard-coded in the SDK.
     */
    public Builder image(OfficialImage value) {
      image = Objects.requireNonNull(value, "image");
      return this;
    }

    /**
     * Exact image address; when set together with the enum, it must match that image's official
     * catalog entry.
     */
    public Builder fromImage(String value) {
      fields.put("fromImage", PlatformHttp.required(value, "fromImage"));
      return this;
    }

    /**
     * Declares the Harness when creating a MANAGED template directly from fromImage; official enums
     * fill it in automatically.
     */
    public Builder harnessType(String value) {
      fields.put("harnessType", validatedHarnessType(value));
      return this;
    }

    /**
     * For regular templates, imageName is only a display name; use image or fromImage to select an
     * image.
     */
    public Builder imageName(String value) {
      fields.put("imageName", PlatformHttp.required(value, "imageName"));
      return this;
    }

    public Builder mount(String fileId, String path) {
      fields.withArray("mntConfig").add(new FileMount(fileId, path).json());
      return this;
    }

    public Builder mounts(List<FileMount> value) {
      fields.set("mntConfig", mountsJson(value));
      return this;
    }

    /**
     * Shares the model-config structure with the console; credentials are converted to private
     * references by the platform.
     */
    public Builder modelConfig(ModelConfig value) {
      ObjectNode supplied = value.json();
      if (supplied.isEmpty()) {
        fields.remove("modelConfig");
        return this;
      }
      ObjectNode model = PlatformHttp.JSON.createObjectNode();
      if (supplied.has("model_id")) {
        model.set("modelName", supplied.get("model_id"));
      } else if (supplied.has("base_url")) {
        model.put("modelName", "qwen3.7-plus");
      }
      if (supplied.has("base_url")) {
        model.set("baseUrl", supplied.get("base_url"));
      }
      if (supplied.has("api_key")) {
        model.set("apiKey", supplied.get("api_key"));
      }
      fields.set("modelConfig", model);
      return this;
    }

    public Builder networkConfig(NetworkConfig value) {
      fields.set("networkConfig", value.json());
      return this;
    }

    public Builder envConfig(Map<String, String> value) {
      fields.set("envConfig", PlatformHttp.JSON.valueToTree(Java8.immutableMap(value)));
      return this;
    }

    public Builder hookConfig(HookConfig value) {
      fields.set("hookConfig", value.json());
      return this;
    }

    public Builder autoPauseTime(Duration value) {
      fields.put("autoPauseTime", lifecycleSeconds(value, "autoPauseTime"));
      return this;
    }

    public Builder maxRunningTimeout(Duration value) {
      fields.put("maxRunningTimeout", lifecycleSeconds(value, "maxRunningTimeout"));
      return this;
    }

    public Builder description(String value) {
      fields.put("description", Objects.requireNonNull(value, "description"));
      return this;
    }

    public TemplateCreateRequest build() {
      PlatformHttp.required(fields.path("name").asText(null), "name");
      if (!fields.has("cpuCount") || !fields.has("memoryMB")) {
        throw new IllegalArgumentException("cpuCount and memoryMB are required");
      }
      return new TemplateCreateRequest(this);
    }
  }
}
