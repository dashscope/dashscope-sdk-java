// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.message;

import com.alibaba.dashscope.applications.agentstudio.model.Session;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentBridge;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;

@Data
public class Message {
  @JsonProperty("object")
  private String object;

  @JsonProperty("status")
  private String status;

  @JsonProperty("id")
  private String id;

  @JsonProperty("type")
  private String type;

  @JsonProperty("role")
  private String role;

  @JsonProperty("content")
  private List<ContentBlock> content;

  @JsonProperty("metadata")
  private Map<String, Object> metadata;

  @JsonProperty("is_error")
  private Boolean isError;

  @JsonProperty("created_at")
  private String createdAt;

  @JsonProperty("sequence_number")
  private Long sequenceNumber;

  @JsonProperty("session_thread_id")
  private String sessionThreadId;

  /** Thread this event belongs to; server sends it on all {@code thread_*} events. */
  @JsonProperty("thread_id")
  private String threadId;

  @JsonProperty("code")
  private String code;

  @JsonProperty("message")
  private String message;

  // ── delta-protocol frame fields (opt-in via event_deltas) ──
  @JsonProperty("error")
  private JsonObject errorPayload;

  @JsonProperty("event")
  private JsonObject eventPayload;

  @JsonProperty("event_id")
  private String deltaEventId;

  // Held as a JsonElement because a frame whose `delta` is not an object would otherwise fail
  // deserialization, and one failed frame ends the whole stream.
  @JsonProperty("delta")
  private JsonElement deltaPayload;

  /**
   * Extract stop_reason from a session_status event's data block.
   *
   * <p>The SSE session_status idle event carries stop_reason in its data: {@code
   * {"stop_reason":{"type":"end_turn"},"session_status":"idle"}}. This helper parses it out so
   * callers don't need to manually dig through DataContent blocks.
   *
   * @return stop_reason (has type, pendingBatchId, pendingCallIds), or null if not a session_status
   *     event or absent
   */
  public Session.StopReason getStopReason() {
    if (!"session_status".equals(type) || content == null) return null;
    for (ContentBlock block : content) {
      if (block instanceof ContentBlock.DataContent) {
        JsonObject data = ((ContentBlock.DataContent) block).getData();
        if (data != null && data.has("stop_reason") && !data.get("stop_reason").isJsonNull()) {
          JsonNode stopReason = AgentBridge.toJsonNode(data.get("stop_reason"));
          return AgentStudioJson.mapper().convertValue(stopReason, Session.StopReason.class);
        }
      }
    }
    return null;
  }

  // typed data accessors

  /** The first content block's {@code data} payload, for events that carry one. */
  public JsonObject getData() {
    if (content == null) return null;
    for (ContentBlock block : content) {
      if (block instanceof ContentBlock.DataContent) {
        return ((ContentBlock.DataContent) block).getData();
      }
    }
    return null;
  }

  /** {@code tool_approval_request} payload: batch_id/call_id/name/arguments/tool_type. */
  public JsonObject getToolApprovalRequest() {
    if (!"tool_approval_request".equals(type)) return null;
    return getData();
  }

  /** {@code {code, message}} from {@code type=error} events. */
  public JsonObject getError() {
    if (!"error".equals(type)) return null;
    return errorPayload;
  }

  /** Suspend signal {@code {batch_id, call_ids}} from metadata while the approval barrier is up. */
  @SuppressWarnings("unchecked")
  public Map<String, Object> getPendingToolApprovals() {
    if (metadata == null) return null;
    Object pending = metadata.get("pending_tool_approvals");
    return pending instanceof Map ? (Map<String, Object>) pending : null;
  }

  /** {@code model_request_end} usage payload. */
  public JsonObject getModelRequestEnd() {
    if (!"model_request_end".equals(type)) return null;
    return getData();
  }

  /** {@code outcome_evaluation} payload (outcome_id/iteration/phase/result). */
  public JsonObject getOutcomeEvaluation() {
    if (!"outcome_evaluation".equals(type)) return null;
    return getData();
  }

  /** {@code thread_status} payload (session_thread_id/agent_name/thread_status/stop_reason). */
  public JsonObject getThreadStatus() {
    if (!"thread_status".equals(type)) return null;
    return getData();
  }

  /** {@code thread_created} payload (session_thread_id/agent_name). */
  public JsonObject getThreadCreated() {
    if (!"thread_created".equals(type)) return null;
    return getData();
  }

  /** {@code session_updated} payload (title/session_metadata/agent). */
  public JsonObject getSessionUpdated() {
    if (!"session_updated".equals(type)) return null;
    return getData();
  }

  /** Sub-agent routing from {@code thread_message_sent}/{@code received} metadata. */
  public Map<String, Object> getThreadMessageRouting() {
    if (!"thread_message_sent".equals(type) && !"thread_message_received".equals(type)) {
      return null;
    }
    if (metadata == null) return null;
    Map<String, Object> routing = new HashMap<>();
    for (String key :
        new String[] {
          "to_session_thread_id", "to_agent_name",
          "from_session_thread_id", "from_agent_name",
          "advisor_call_id", "result_event_id"
        }) {
      if (metadata.containsKey(key)) routing.put(key, metadata.get(key));
    }
    return routing.isEmpty() ? null : routing;
  }

  // ── delta-protocol frames (opt-in via event_deltas) ──

  /** {@code {id, type}} from {@code event_start} frames (preview, no content). */
  public JsonObject getEventStart() {
    if (!"event_start".equals(type)) return null;
    return eventPayload;
  }

  /** The {@code delta} payload object, or null when the frame carries anything else. */
  public JsonObject getDeltaPayload() {
    return deltaPayload != null && deltaPayload.isJsonObject()
        ? deltaPayload.getAsJsonObject()
        : null;
  }

  public void setDeltaPayload(JsonObject payload) {
    this.deltaPayload = payload;
  }

  /** Delta payload from {@code event_delta} frames. */
  public JsonObject getEventDelta() {
    return "event_delta".equals(type) ? getDeltaPayload() : null;
  }

  /** Incremental text from an {@code event_delta}'s {@code content_delta}. */
  public String getDeltaText() {
    JsonObject delta = getEventDelta();
    if (delta != null && delta.has("content") && delta.get("content").isJsonObject()) {
      JsonObject c = delta.getAsJsonObject("content");
      if (c.has("text")) return c.get("text").getAsString();
    }
    return null;
  }
}
