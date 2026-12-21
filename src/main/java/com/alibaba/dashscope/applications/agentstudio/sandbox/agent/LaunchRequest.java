package com.alibaba.dashscope.applications.agentstudio.sandbox.agent;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.alibaba.dashscope.applications.agentstudio.sandbox.template.OfficialImage;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.Objects;

/** Immutable instance creation request. Model credentials are write-only. */
public final class LaunchRequest {
  private final ObjectNode fields;

  private LaunchRequest(Builder builder) {
    fields = builder.fields.deepCopy();
    if (fields.has("sandbox_id")) {
      // The platform derives the Harness type from the sandbox's template.
      fields.remove("harness_type");
    } else if (builder.catalogImageName != null
        && !fields.has("template_id")
        && !fields.has("image_name")) {
      fields.put("image_name", builder.catalogImageName);
    }
  }

  public static Builder deepSeek() {
    return new Builder(OfficialImage.DEEPSEEK_HARNESS.imageName());
  }

  public static Builder openClaw() {
    return new Builder(OfficialImage.OPENCLAW.imageName());
  }

  /**
   * Selects a Harness via the official enum; for regular images use templates() and sandboxes().
   */
  public static Builder image(OfficialImage image) {
    Objects.requireNonNull(image, "image");
    if (!image.supportsAgent()) {
      throw new IllegalArgumentException(
          "Image does not provide a Harness agent: " + image.imageName());
    }
    String harness = image.imageName();
    return new Builder(harness, harness);
  }

  ObjectNode json() {
    return fields.deepCopy();
  }

  public static final class Builder {
    private final ObjectNode fields = JsonNodeFactory.instance.objectNode();
    private final String catalogImageName;

    private Builder(String harness) {
      this(harness, null);
    }

    private Builder(String harness, String catalogImageName) {
      fields.put("harness_type", harness);
      this.catalogImageName = catalogImageName;
    }

    /** Optional official catalog display name or canonical Harness name. */
    public Builder imageName(String value) {
      fields.put("image_name", PlatformHttp.required(value, "imageName"));
      return this;
    }

    /** Optional exact catalog image reference, including its version tag or digest. */
    public Builder imageUrl(String value) {
      fields.put("image_url", PlatformHttp.required(value, "imageUrl"));
      return this;
    }

    /**
     * Attaches the Agent to an existing Harness sandbox instead of creating a new one. The
     * sandbox's template decides the Harness type, and the runtime budget then governs its
     * lifetime; the Harness and image chosen by the factory are not sent.
     */
    public Builder sandboxId(String value) {
      fields.put("sandbox_id", PlatformHttp.required(value, "sandboxId"));
      return this;
    }

    /** Reuse an existing personal Agent template owned by the caller's workspace. */
    public Builder templateId(String value) {
      fields.put("template_id", PlatformHttp.required(value, "templateId"));
      return this;
    }

    /** Display name for the personal template created by the platform. */
    public Builder templateName(String value) {
      fields.put("template_name", PlatformHttp.required(value, "templateName"));
      return this;
    }

    /** Select one of the CPU/memory pairs advertised by templateConfig(). */
    public Builder compute(int cpu, int memoryMiB) {
      if (cpu <= 0 || memoryMiB <= 0) {
        throw new IllegalArgumentException("cpu and memoryMiB must be positive");
      }
      fields.set(
          "compute",
          JsonNodeFactory.instance.objectNode().put("cpu", cpu).put("memory_mib", memoryMiB));
      return this;
    }

    /** Replaces the entire model config, also overriding any key previously set via agentApiKey. */
    public Builder modelConfig(ModelConfig value) {
      ObjectNode model = value.json();
      if (model.isEmpty()) {
        fields.remove("model_config");
      } else {
        fields.set("model_config", model);
      }
      return this;
    }

    /**
     * Sets only the model key, keeping the existing model URL and ID; a blank value clears the key.
     */
    public Builder agentApiKey(String value) {
      ObjectNode model = (ObjectNode) fields.get("model_config");
      if (value == null || Java8.isBlank(value)) {
        if (model != null) {
          model.remove("api_key");
          if (model.isEmpty()) {
            fields.remove("model_config");
          }
        }
      } else {
        if (model == null) {
          model = fields.putObject("model_config");
        }
        model.put("api_key", value);
      }
      return this;
    }

    public Builder runtimeBudget(Duration budget) {
      long seconds = PlatformHttp.wholeSeconds(budget, "runtimeBudget");
      if (seconds < 300 || seconds > 604_800) {
        throw new IllegalArgumentException("runtimeBudget must be between 300 and 604800 seconds");
      }
      fields.put("runtime_budget_seconds", seconds);
      return this;
    }

    public LaunchRequest build() {
      if (fields.has("sandbox_id")
          && (fields.has("template_id")
              || fields.has("image_name")
              || fields.has("image_url")
              || fields.has("template_name")
              || fields.has("compute"))) {
        throw new IllegalArgumentException(
            "sandboxId cannot be combined with templateId, imageName, imageUrl, templateName or"
                + " compute");
      }
      if (fields.has("template_id")
          && (fields.has("image_name")
              || fields.has("image_url")
              || fields.has("template_name")
              || fields.has("compute"))) {
        throw new IllegalArgumentException(
            "templateId cannot be combined with imageName, imageUrl, templateName or compute");
      }
      return new LaunchRequest(this);
    }
  }
}
