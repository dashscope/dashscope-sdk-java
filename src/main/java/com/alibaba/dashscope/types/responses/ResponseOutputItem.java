// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One output item of a stored response. Ten item types share this lenient shape (spec §6.4):
 * message, reasoning, function_call, web_search_call, code_interpreter_call, web_extractor_call,
 * web_search_image_call, image_search_call, mcp_call, file_search_call. Only the fields relevant to
 * the item's type are populated; the rest stay null/empty.
 *
 * <p>Note: {@code output} here is a String (extractor/image tool output text) — unlike {@code
 * StoredResponse.output}, which is the list of output items.
 */
public final class ResponseOutputItem {
  private String type;
  private String id;
  private String role;
  private String status;
  private String name;
  private String arguments;

  @JsonProperty("call_id")
  private String callId;

  private List<ResponseContentPart> content = new ArrayList<>();
  private List<SummaryText> summary = new ArrayList<>();

  @JsonProperty("encrypted_content")
  private String encryptedContent;

  private Map<String, Object> action;
  private String code;
  private List<Map<String, Object>> outputs = new ArrayList<>();

  @JsonProperty("container_id")
  private String containerId;

  private String goal;
  private String output;
  private List<String> urls = new ArrayList<>();

  @JsonProperty("server_label")
  private String serverLabel;

  private List<String> queries = new ArrayList<>();
  private List<Map<String, Object>> results = new ArrayList<>();

  @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

  public String getType() {
    return type;
  }

  public String getId() {
    return id;
  }

  public String getRole() {
    return role;
  }

  public String getStatus() {
    return status;
  }

  public String getName() {
    return name;
  }

  public String getArguments() {
    return arguments;
  }

  public String getCallId() {
    return callId;
  }

  public List<ResponseContentPart> getContent() {
    return content;
  }

  public List<SummaryText> getSummary() {
    return summary;
  }

  public String getEncryptedContent() {
    return encryptedContent;
  }

  public Map<String, Object> getAction() {
    return action;
  }

  public String getCode() {
    return code;
  }

  public List<Map<String, Object>> getOutputs() {
    return outputs;
  }

  public String getContainerId() {
    return containerId;
  }

  public String getGoal() {
    return goal;
  }

  /** Extractor/image tool output text; not the response-level output item list. */
  public String getOutput() {
    return output;
  }

  public List<String> getUrls() {
    return urls;
  }

  public String getServerLabel() {
    return serverLabel;
  }

  public List<String> getQueries() {
    return queries;
  }

  public List<Map<String, Object>> getResults() {
    return results;
  }

  @JsonIgnore
  public Map<String, Object> getExtra() {
    return Collections.unmodifiableMap(extra);
  }

  @JsonAnySetter
  public void putExtra(String key, Object value) {
    extra.put(key, value);
  }

  /**
   * A Responses content block: output_text (model) / input_text (user); logprobs currently null.
   */
  public static final class ResponseContentPart {
    private String type;
    private String text;
    private List<Map<String, Object>> annotations = new ArrayList<>();
    private Object logprobs;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public String getType() {
      return type;
    }

    public String getText() {
      return text;
    }

    public List<Map<String, Object>> getAnnotations() {
      return annotations;
    }

    public Object getLogprobs() {
      return logprobs;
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

  /** A reasoning summary block; type defaults to "summary_text". */
  public static final class SummaryText {
    private String type = "summary_text";
    private String text;

    @JsonIgnore private final Map<String, Object> extra = new LinkedHashMap<>();

    public String getType() {
      return type;
    }

    public String getText() {
      return text;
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
