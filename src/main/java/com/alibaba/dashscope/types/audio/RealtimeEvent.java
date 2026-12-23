// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Base64;

/**
 * One inbound event of a realtime session ({@code audio().realtime()}), mapped from the wire {@code
 * type} onto {@link Type} with typed accessors for the common fields.
 *
 * <p>The frame is bound lazily: the value object keeps the parsed {@link JsonNode} and only reads
 * (or decodes) a field when its accessor is called, so large {@code response.audio.delta} payloads
 * are not copied twice. Events whose type has no dedicated accessor still arrive as {@link
 * Type#UNKNOWN}; {@link #getRaw()} is the escape hatch for anything not typed here.
 */
public final class RealtimeEvent {
  /** Event kinds mapped onto typed accessors; anything else is {@link #UNKNOWN}. */
  public enum Type {
    SESSION_CREATED,
    SESSION_UPDATED,
    RESPONSE_CREATED,
    AUDIO_DELTA,
    AUDIO_DONE,
    TRANSCRIPT_DELTA,
    TRANSCRIPT_DONE,
    TEXT_DELTA,
    TEXT_DONE,
    INPUT_TRANSCRIPT_COMPLETED,
    RESPONSE_DONE,
    SESSION_FINISHED,
    ERROR,
    UNKNOWN
  }

  private final JsonNode raw;
  private final Type type;
  private byte[] audio;
  private boolean audioDecoded;
  private Usage usage;
  private boolean usageConverted;

  private RealtimeEvent(JsonNode raw, Type type) {
    this.raw = raw;
    this.type = type;
  }

  /** Maps a wire event node; {@code raw} must not be null. */
  public static RealtimeEvent from(JsonNode raw) {
    if (raw == null) {
      throw new IllegalArgumentException("raw must not be null");
    }
    String wireType = raw.path("type").asText("");
    // Some gateways report failures as a typeless {code, message, request_id} frame.
    if (wireType.isEmpty() && text(raw, "code") != null) {
      return new RealtimeEvent(raw, Type.ERROR);
    }
    return new RealtimeEvent(raw, typeOf(wireType));
  }

  private static Type typeOf(String wireType) {
    switch (wireType) {
      case "session.created":
        return Type.SESSION_CREATED;
      case "session.updated":
        return Type.SESSION_UPDATED;
      case "response.created":
        return Type.RESPONSE_CREATED;
      case "response.audio.delta":
        return Type.AUDIO_DELTA;
      case "response.audio.done":
        return Type.AUDIO_DONE;
      case "response.audio_transcript.delta":
        return Type.TRANSCRIPT_DELTA;
      case "response.audio_transcript.done":
        return Type.TRANSCRIPT_DONE;
      case "response.text.delta":
        return Type.TEXT_DELTA;
      case "response.text.done":
        return Type.TEXT_DONE;
      case "conversation.item.input_audio_transcription.completed":
        return Type.INPUT_TRANSCRIPT_COMPLETED;
      case "response.done":
        return Type.RESPONSE_DONE;
      case "session.finished":
        return Type.SESSION_FINISHED;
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

  /** {@code response.created} / {@code response.done}: {@code response.id}. */
  public String getResponseId() {
    if (type != Type.RESPONSE_CREATED && type != Type.RESPONSE_DONE) {
      return null;
    }
    String id = text(raw.path("response"), "id");
    return id != null ? id : text(raw, "response_id");
  }

  /** {@code response.audio.delta}: the base64 {@code delta}, decoded once. */
  public byte[] getAudio() {
    if (type != Type.AUDIO_DELTA) {
      return null;
    }
    if (!audioDecoded) {
      String delta = text(raw, "delta");
      audio = delta == null ? null : Base64.getDecoder().decode(delta);
      audioDecoded = true;
    }
    return audio;
  }

  /** Transcript text of the delta/done/completed transcription events, else null. */
  public String getTranscript() {
    switch (type) {
      case TRANSCRIPT_DELTA:
        return text(raw, "delta");
      case TRANSCRIPT_DONE:
      case INPUT_TRANSCRIPT_COMPLETED:
        return text(raw, "transcript");
      default:
        return null;
    }
  }

  /** Text of the {@code response.text.*} events, else null. */
  public String getText() {
    if (type == Type.TEXT_DELTA) {
      return text(raw, "delta");
    }
    if (type == Type.TEXT_DONE) {
      return text(raw, "text");
    }
    return null;
  }

  /** {@code response.done}: {@code response.status} (e.g. {@code completed}). */
  public String getResponseStatus() {
    return type == Type.RESPONSE_DONE ? text(raw.path("response"), "status") : null;
  }

  /** {@code response.done}: the {@code response.usage} counters, converted once. */
  public Usage getUsage() {
    if (type != Type.RESPONSE_DONE) {
      return null;
    }
    if (!usageConverted) {
      JsonNode node = raw.path("response").path("usage");
      usage = node.isObject() ? JsonSupport.mapper().convertValue(node, Usage.class) : null;
      usageConverted = true;
    }
    return usage;
  }

  /**
   * {@code error}: {@code error.code}, falling back to {@code error.type} then top-level {@code
   * code}.
   */
  public String getErrorCode() {
    if (type != Type.ERROR) {
      return null;
    }
    JsonNode error = raw.path("error");
    String code = text(error, "code");
    if (code == null) {
      code = text(error, "type");
    }
    return code != null ? code : text(raw, "code");
  }

  public String getErrorMessage() {
    if (type != Type.ERROR) {
      return null;
    }
    String message = text(raw.path("error"), "message");
    return message != null ? message : text(raw, "message");
  }

  /** Escape hatch: the original event node. */
  public JsonNode getRaw() {
    return raw;
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isTextual() ? value.asText() : null;
  }
}
