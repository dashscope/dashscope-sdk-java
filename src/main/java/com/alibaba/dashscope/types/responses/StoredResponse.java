// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.responses.ResponseOutputItem.ResponseContentPart;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A stored response (create/get result and terminal stream payload). Timestamps are Unix seconds.
 *
 * <p>{@code frequencyPenalty}, {@code presencePenalty} and {@code topLogprobs} are GET echoes only
 * — they are not accepted in the create request body.
 */
public final class StoredResponse extends ResponseBase {
  private String id;
  private String object;

  @JsonProperty("created_at")
  private Long createdAt;

  @JsonProperty("completed_at")
  private Long completedAt;

  private String status;
  private String model;
  private List<ResponseOutputItem> output = new ArrayList<>();
  private ResponseUsage usage;

  @JsonProperty("tool_usage")
  private ToolUsage toolUsage;

  private Error error;

  @JsonProperty("incomplete_details")
  private Map<String, Object> incompleteDetails;

  @JsonProperty("previous_response_id")
  private String previousResponseId;

  private Object conversation;
  private Boolean store;
  private Map<String, Object> metadata;
  private String instructions;
  private List<Map<String, Object>> tools;

  @JsonProperty("tool_choice")
  private Object toolChoice;

  @JsonProperty("parallel_tool_calls")
  private Boolean parallelToolCalls;

  private Double temperature;

  @JsonProperty("top_p")
  private Double topP;

  @JsonProperty("max_output_tokens")
  private Integer maxOutputTokens;

  @JsonProperty("frequency_penalty")
  private Double frequencyPenalty;

  @JsonProperty("presence_penalty")
  private Double presencePenalty;

  @JsonProperty("top_logprobs")
  private Integer topLogprobs;

  @JsonProperty("service_tier")
  private String serviceTier;

  private Boolean background;
  private Reasoning reasoning;

  @JsonProperty("prompt_cache_options")
  private PromptCacheOptions promptCacheOptions;

  private Map<String, Object> text;

  @JsonProperty("ocr_result")
  private Object ocrResult;

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getId() {
    return id;
  }

  public String getObject() {
    return object;
  }

  /** Unix seconds. */
  public Long getCreatedAt() {
    return createdAt;
  }

  /** Unix seconds. */
  public Long getCompletedAt() {
    return completedAt;
  }

  public String getStatus() {
    return status;
  }

  public String getModel() {
    return model;
  }

  public List<ResponseOutputItem> getOutput() {
    return output;
  }

  public ResponseUsage getUsage() {
    return usage;
  }

  public ToolUsage getToolUsage() {
    return toolUsage;
  }

  public Error getError() {
    return error;
  }

  public Map<String, Object> getIncompleteDetails() {
    return incompleteDetails;
  }

  public String getPreviousResponseId() {
    return previousResponseId;
  }

  public Object getConversation() {
    return conversation;
  }

  public Boolean getStore() {
    return store;
  }

  public Map<String, Object> getMetadata() {
    return metadata;
  }

  public String getInstructions() {
    return instructions;
  }

  public List<Map<String, Object>> getTools() {
    return tools;
  }

  public Object getToolChoice() {
    return toolChoice;
  }

  public Boolean getParallelToolCalls() {
    return parallelToolCalls;
  }

  public Double getTemperature() {
    return temperature;
  }

  public Double getTopP() {
    return topP;
  }

  public Integer getMaxOutputTokens() {
    return maxOutputTokens;
  }

  /** GET echo only; not accepted in the create request body. */
  public Double getFrequencyPenalty() {
    return frequencyPenalty;
  }

  /** GET echo only; not accepted in the create request body. */
  public Double getPresencePenalty() {
    return presencePenalty;
  }

  /** GET echo only; not accepted in the create request body. */
  public Integer getTopLogprobs() {
    return topLogprobs;
  }

  public String getServiceTier() {
    return serviceTier;
  }

  public Boolean getBackground() {
    return background;
  }

  public Reasoning getReasoning() {
    return reasoning;
  }

  public PromptCacheOptions getPromptCacheOptions() {
    return promptCacheOptions;
  }

  public Map<String, Object> getText() {
    return text;
  }

  public Object getOcrResult() {
    return ocrResult;
  }

  /** Concatenated text of every message item's output_text blocks (spec §2.2). */
  public String outputText() {
    StringBuilder sb = new StringBuilder();
    for (ResponseOutputItem item : output) {
      if (!"message".equals(item.getType())) {
        continue;
      }
      for (ResponseContentPart part : item.getContent()) {
        if ("output_text".equals(part.getType()) && part.getText() != null) {
          sb.append(part.getText());
        }
      }
    }
    return sb.toString();
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }

  /** Business error carried on a stored response (status failed/incomplete). */
  public static final class Error {
    private String code;
    private String message;
    private String type;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public String getCode() {
      return code;
    }

    public String getMessage() {
      return message;
    }

    public String getType() {
      return type;
    }

    @JsonIgnore
    public Map<String, Object> getExtra() {
      return Collections.unmodifiableMap(extra);
    }

    @JsonAnySetter
    public void putExtra(String key, Object value) {
      extra.put(key, value);
    }
  }
}
