// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Base64;

/**
 * One inbound event of a Qwen Live session ({@code audio().live()}), mapped from the wire {@code
 * type} onto {@link Type} with typed accessors for the common fields.
 *
 * <p>Lazy like {@link RealtimeEvent}: the parsed {@link JsonNode} is kept and fields are read on
 * demand. Unknown types arrive as {@link Type#UNKNOWN}; {@link #getRaw()} is the escape hatch.
 */
public final class QwenLiveEvent {
  /** Event kinds mapped onto typed accessors; anything else is {@link #UNKNOWN}. */
  public enum Type {
    SESSION_CREATED,
    SESSION_UPDATED,
    INPUT_AUDIO_MUTED,
    INPUT_AUDIO_UNMUTED,
    OUTPUT_AUDIO_DELTA,
    INPUT_TRANSCRIPT_DELTA,
    OUTPUT_TRANSCRIPT_DELTA,
    USAGE_UPDATED,
    SESSION_EVENT,
    RESPONSE_EVENT,
    DELEGATION_CREATED,
    THINKING_APPENDED,
    INSTRUCTIONS_APPENDED,
    COMMENTARY_APPENDED,
    SESSION_CLOSED,
    ERROR,
    UNKNOWN
  }

  private final JsonNode raw;
  private final Type type;
  private byte[] audio;
  private boolean audioDecoded;
  private Usage usage;
  private boolean usageConverted;

  private QwenLiveEvent(JsonNode raw, Type type) {
    this.raw = raw;
    this.type = type;
  }

  /** Maps a wire event node; {@code raw} must not be null. */
  public static QwenLiveEvent from(JsonNode raw) {
    if (raw == null) {
      throw new IllegalArgumentException("raw must not be null");
    }
    return new QwenLiveEvent(raw, typeOf(raw.path("type").asText("")));
  }

  private static Type typeOf(String wireType) {
    switch (wireType) {
      case "session.created":
        return Type.SESSION_CREATED;
      case "session.updated":
        return Type.SESSION_UPDATED;
      case "session.input_audio.muted":
        return Type.INPUT_AUDIO_MUTED;
      case "session.input_audio.unmuted":
        return Type.INPUT_AUDIO_UNMUTED;
      case "session.output_audio.delta":
        return Type.OUTPUT_AUDIO_DELTA;
      case "session.input_transcript.delta":
        return Type.INPUT_TRANSCRIPT_DELTA;
      case "session.output_transcript.delta":
        return Type.OUTPUT_TRANSCRIPT_DELTA;
      case "session.usage.updated":
        return Type.USAGE_UPDATED;
      case "session.event":
        return Type.SESSION_EVENT;
      case "response.event":
        return Type.RESPONSE_EVENT;
      case "session.delegation.created":
        return Type.DELEGATION_CREATED;
      case "session.thinking.appended":
        return Type.THINKING_APPENDED;
      case "session.instructions.appended":
        return Type.INSTRUCTIONS_APPENDED;
      case "session.commentary.appended":
        return Type.COMMENTARY_APPENDED;
      case "session.closed":
        return Type.SESSION_CLOSED;
      case "error":
        return Type.ERROR;
      default:
        return Type.UNKNOWN;
    }
  }

  public Type getType() {
    return type;
  }

  /** The wire {@code type} verbatim, including types mapped to {@link Type#UNKNOWN}. */
  public String getWireType() {
    return raw.path("type").asText("");
  }

  public String getEventId() {
    return text(raw, "event_id");
  }

  /** {@code session.created}: {@code session.id}. */
  public String getSessionId() {
    return type == Type.SESSION_CREATED ? text(raw.path("session"), "id") : null;
  }

  /** {@code session.created/updated/closed}: the front-end speech model in the session snapshot. */
  public String getSessionModel() {
    return type == Type.SESSION_CREATED
            || type == Type.SESSION_UPDATED
            || type == Type.SESSION_CLOSED
        ? text(raw.path("session"), "model")
        : null;
  }

  /** {@code session.created}: whether the deployment can run model inference. */
  public Boolean getModelInference() {
    if (type != Type.SESSION_CREATED) {
      return null;
    }
    JsonNode value = raw.path("session").get("model_inference");
    return value != null && value.isBoolean() ? value.asBoolean() : null;
  }

  /** {@code session.created/updated}: the effective {@code session.turn_detection} object. */
  public JsonNode getTurnDetection() {
    if (type != Type.SESSION_CREATED && type != Type.SESSION_UPDATED) {
      return null;
    }
    return object(raw.path("session"), "turn_detection");
  }

  /** {@code session.output_audio.delta}: base64 audio from {@code audio}, else {@code delta}. */
  public byte[] getAudio() {
    if (type != Type.OUTPUT_AUDIO_DELTA) {
      return null;
    }
    if (!audioDecoded) {
      String encoded = text(raw, "audio");
      if (encoded == null) {
        encoded = text(raw, "delta");
      }
      audio = encoded == null ? null : Base64.getDecoder().decode(encoded);
      audioDecoded = true;
    }
    return audio;
  }

  /** {@code session.input_transcript.delta} / {@code session.output_transcript.delta}. */
  public String getTranscript() {
    return type == Type.INPUT_TRANSCRIPT_DELTA || type == Type.OUTPUT_TRANSCRIPT_DELTA
        ? text(raw, "delta")
        : null;
  }

  /** {@code session.usage.updated} / {@code session.closed}: the {@code usage} object. */
  public Usage getUsage() {
    if (type != Type.USAGE_UPDATED && type != Type.SESSION_CLOSED) {
      return null;
    }
    if (!usageConverted) {
      JsonNode node = raw.path("usage");
      usage = node.isObject() ? JsonSupport.mapper().convertValue(node, Usage.class) : null;
      usageConverted = true;
    }
    return usage;
  }

  /** Cumulative billed session seconds ({@code usage.seconds}); final value on session.closed. */
  public Double getUsageSeconds() {
    return type == Type.USAGE_UPDATED || type == Type.SESSION_CLOSED
        ? number(raw.path("usage"), "seconds")
        : null;
  }

  /** {@code session.usage.updated}: {@code context_window.usage_ratio}, may lag. */
  public Double getContextWindowUsageRatio() {
    return type == Type.USAGE_UPDATED ? number(raw.path("context_window"), "usage_ratio") : null;
  }

  /** Session-timeline start in ms on deltas and appended receipts. */
  public Long getStartMs() {
    return hasTimeline() ? wholeNumber(raw, "start_ms") : null;
  }

  /** Session-timeline end in ms on deltas and appended receipts. */
  public Long getEndMs() {
    return hasTimeline() ? wholeNumber(raw, "end_ms") : null;
  }

  private boolean hasTimeline() {
    switch (type) {
      case OUTPUT_AUDIO_DELTA:
      case INPUT_TRANSCRIPT_DELTA:
      case OUTPUT_TRANSCRIPT_DELTA:
      case THINKING_APPENDED:
      case INSTRUCTIONS_APPENDED:
      case COMMENTARY_APPENDED:
        return true;
      default:
        return false;
    }
  }

  /** The client {@code event_id} this event acknowledges, when the server echoes one. */
  public String getClientEventId() {
    switch (type) {
      case INPUT_AUDIO_MUTED:
      case INPUT_AUDIO_UNMUTED:
      case SESSION_EVENT:
      case RESPONSE_EVENT:
      case THINKING_APPENDED:
      case INSTRUCTIONS_APPENDED:
      case COMMENTARY_APPENDED:
        return text(raw, "client_event_id");
      default:
        return null;
    }
  }

  /** {@code session.closed}: the server's close reason. */
  public String getCloseReason() {
    return type == Type.SESSION_CLOSED ? text(raw, "reason") : null;
  }

  /** {@code session.delegation.created} / {@code response.event}: {@code delegation_id}. */
  public String getDelegationId() {
    return type == Type.DELEGATION_CREATED || type == Type.RESPONSE_EVENT
        ? text(raw, "delegation_id")
        : null;
  }

  /** {@code session.delegation.created}: dispatch offset on the session timeline, in ms. */
  public Long getOffsetMs() {
    return type == Type.DELEGATION_CREATED ? wholeNumber(raw, "offset_ms") : null;
  }

  /** {@code session.delegation.created}: optional task id; reply with {@code delegation_id}. */
  public String getTaskId() {
    return type == Type.DELEGATION_CREATED ? text(raw, "task_id") : null;
  }

  /** {@code session.delegation.created}: task summary. */
  public String getSummary() {
    return type == Type.DELEGATION_CREATED ? text(raw, "summary") : null;
  }

  /**
   * {@code session.delegation.created}: context snapshot (summary/messages/incomplete/truncated).
   */
  public JsonNode getContext() {
    return type == Type.DELEGATION_CREATED ? object(raw, "context") : null;
  }

  /** {@code session.delegation.created}: supplementary items accepted with this dispatch. */
  public JsonNode getSupplements() {
    if (type != Type.DELEGATION_CREATED) {
      return null;
    }
    JsonNode value = raw.get("supplements");
    return value != null && value.isArray() ? value : null;
  }

  /** {@code session.delegation.created}: compatibility JSON string, may contain {@code summary}. */
  public String getArguments() {
    return type == Type.DELEGATION_CREATED ? text(raw, "arguments") : null;
  }

  /** {@code session.event} / {@code response.event}: the inner front-end/back-end event object. */
  public JsonNode getEvent() {
    return type == Type.SESSION_EVENT || type == Type.RESPONSE_EVENT ? object(raw, "event") : null;
  }

  /** {@code error}: {@code error.code}, falling back to {@code error.type}. */
  public String getErrorCode() {
    if (type != Type.ERROR) {
      return null;
    }
    JsonNode error = raw.path("error");
    String code = text(error, "code");
    return code != null ? code : text(error, "type");
  }

  public String getErrorMessage() {
    return type == Type.ERROR ? text(raw.path("error"), "message") : null;
  }

  /** {@code error}: the client {@code event_id} the error correlates to, when present. */
  public String getErrorEventId() {
    return type == Type.ERROR ? text(raw.path("error"), "event_id") : null;
  }

  /** Escape hatch: the original event node. */
  public JsonNode getRaw() {
    return raw;
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isTextual() ? value.asText() : null;
  }

  private static Double number(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isNumber() ? value.asDouble() : null;
  }

  private static Long wholeNumber(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isNumber() ? value.asLong() : null;
  }

  private static JsonNode object(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isObject() ? value : null;
  }
}
