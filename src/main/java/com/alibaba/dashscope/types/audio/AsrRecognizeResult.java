// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * One short-audio recognition result. The service streams cumulative text frames: each result
 * carries the transcript recognized so far, so the last result of a stream is the final text.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class AsrRecognizeResult extends ResponseBase {
  @JsonProperty("model")
  private String model;

  @JsonProperty("usage")
  private Usage usage;

  // Filled only by readOutput; @JsonIgnore keeps a top-level "text"/"finishReason" wire field
  // (should the envelope ever gain one) from silently overwriting the parsed transcript.
  @JsonIgnore private String text = "";
  @JsonIgnore private String finishReason;

  @JsonProperty("output")
  void readOutput(JsonNode output) {
    if (output == null || !output.isObject()) {
      return;
    }
    JsonNode choices = output.get("choices");
    if (choices != null && choices.isArray() && !choices.isEmpty()) {
      JsonNode choice = choices.get(0);
      JsonNode reason = choice.get("finish_reason");
      if (reason != null && reason.isTextual()) {
        finishReason = reason.asText();
      }
      JsonNode content = choice.path("message").path("content");
      if (content.isArray()) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : content) {
          JsonNode item = part.get("text");
          if (item != null && item.isTextual()) {
            sb.append(item.asText());
          }
        }
        text = sb.toString();
        return;
      }
    }
    // Legacy result_format=text shape.
    JsonNode legacy = output.get("text");
    if (legacy != null && legacy.isTextual()) {
      text = legacy.asText();
    }
  }

  public String getModel() {
    return model;
  }

  public Usage getUsage() {
    return usage;
  }

  /** Cumulative transcript of this frame; empty when the frame carries no text. */
  public String getText() {
    return text;
  }

  public String getFinishReason() {
    return finishReason;
  }
}
