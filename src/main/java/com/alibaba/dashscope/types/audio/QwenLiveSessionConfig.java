// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/**
 * {@code session.update} configuration of a Qwen Live session (2.x {@code QwenLiveSessionConfig}
 * parity).
 *
 * <p>Only set fields are serialized. {@link #getParameters()} carries extra fields verbatim; keys
 * owned by typed fields are ignored there. {@link #getDelegation()} decides where replies come
 * from: {@code client} (this process answers delegations) or {@code responses} (a backend model
 * answers). Send it with the session's {@code updateSession}.
 */
public final class QwenLiveSessionConfig {
  private final String model;
  private final String instructions;
  private final String voice;
  private final String inputAudioFormat;
  private final String outputAudioFormat;
  private final List<String> modalities;
  private final List<?> tools;
  private final QwenLiveDelegation delegation;
  private final QwenLiveTurnDetection turnDetection;
  private final Map<String, Object> parameters;

  private QwenLiveSessionConfig(Builder b) {
    this.model = b.model;
    this.instructions = b.instructions;
    this.voice = b.voice;
    this.inputAudioFormat = b.inputAudioFormat;
    this.outputAudioFormat = b.outputAudioFormat;
    this.modalities = b.modalities;
    this.tools = b.tools;
    this.delegation = b.delegation;
    this.turnDetection = b.turnDetection;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Session model, e.g. {@code qwen-audio-4.0-realtime-preview}. */
  public String getModel() {
    return model;
  }

  public String getInstructions() {
    return instructions;
  }

  public String getVoice() {
    return voice;
  }

  public String getInputAudioFormat() {
    return inputAudioFormat;
  }

  public String getOutputAudioFormat() {
    return outputAudioFormat;
  }

  public List<String> getModalities() {
    return modalities;
  }

  public List<?> getTools() {
    return tools;
  }

  public QwenLiveDelegation getDelegation() {
    return delegation;
  }

  public QwenLiveTurnDetection getTurnDetection() {
    return turnDetection;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  /**
   * Serializes the {@code session} object of a {@code session.update} frame as plain Java values.
   * {@code QwenLiveSession} sends it; callers can use it to inspect the exact wire shape.
   */
  public Map<String, Object> toSessionMap() {
    return JsonSupport.mapper()
        .convertValue(toSessionNode(), new TypeReference<Map<String, Object>>() {});
  }

  private ObjectNode toSessionNode() {
    ObjectNode session = JsonSupport.mapper().createObjectNode();
    QwenLiveJson.merge(
        session,
        parameters,
        "model",
        "instructions",
        "voice",
        "input_audio_format",
        "output_audio_format",
        "modalities",
        "tools",
        "delegation",
        "turn_detection");
    session.put("model", model);
    if (instructions != null) {
      session.put("instructions", instructions);
    }
    if (voice != null) {
      session.put("voice", voice);
    }
    if (inputAudioFormat != null) {
      session.put("input_audio_format", inputAudioFormat);
    }
    if (outputAudioFormat != null) {
      session.put("output_audio_format", outputAudioFormat);
    }
    if (modalities != null) {
      ArrayNode values = session.putArray("modalities");
      for (String modality : modalities) {
        values.add(modality);
      }
    }
    if (tools != null) {
      session.set("tools", JsonSupport.mapper().valueToTree(tools));
    }
    if (turnDetection != null) {
      session.set("turn_detection", turnDetection.toJson());
    }
    session.set("delegation", delegation.toJson());
    return session;
  }

  public static final class Builder {
    private String model;
    private String instructions;
    private String voice;
    private String inputAudioFormat;
    private String outputAudioFormat;
    private List<String> modalities;
    private List<?> tools;
    private QwenLiveDelegation delegation;
    private QwenLiveTurnDetection turnDetection;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder instructions(String instructions) {
      this.instructions = instructions;
      return this;
    }

    public Builder voice(String voice) {
      this.voice = voice;
      return this;
    }

    public Builder inputAudioFormat(String inputAudioFormat) {
      this.inputAudioFormat = inputAudioFormat;
      return this;
    }

    public Builder outputAudioFormat(String outputAudioFormat) {
      this.outputAudioFormat = outputAudioFormat;
      return this;
    }

    public Builder modalities(List<String> modalities) {
      this.modalities = modalities;
      return this;
    }

    public Builder tools(List<?> tools) {
      this.tools = tools;
      return this;
    }

    public Builder delegation(QwenLiveDelegation delegation) {
      this.delegation = delegation;
      return this;
    }

    /**
     * Omitting turn_detection in an update clears the deployment default (e.g. duplex); set it
     * explicitly to keep server VAD active.
     */
    public Builder turnDetection(QwenLiveTurnDetection turnDetection) {
      this.turnDetection = turnDetection;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public QwenLiveSessionConfig build() {
      QwenLiveJson.requireText(model, "model");
      if (delegation == null) {
        throw new IllegalArgumentException("delegation is required");
      }
      return new QwenLiveSessionConfig(this);
    }
  }
}
