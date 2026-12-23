// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Iterator;
import java.util.Map;

/**
 * Realtime protocol dialects, routed by model name prefix (audio design §8). The dialect selects
 * the {@code session.update} field mapping and session-lifecycle capabilities.
 */
enum RealtimeDialect {
  OMNI,
  OMNI_V38,
  QWEN_AUDIO,
  LIVETRANSLATE,
  LIVETRANSLATE_V38;

  ObjectNode mapSession(ObjectNode session) {
    if (this != OMNI_V38 && this != LIVETRANSLATE_V38) {
      return session;
    }
    if (this == LIVETRANSLATE_V38) {
      JsonNode transcription = session.get("input_audio_transcription");
      if (transcription != null
          && (transcription.isNull() || transcription.path("model").isNull())) {
        throw new IllegalArgumentException("Livetranslate 3.8 ASR cannot be disabled");
      }
      if (session.has("modalities")) {
        JsonNode modalities = session.remove("modalities");
        if (!session.has("output_modalities")) {
          session.set("output_modalities", modalities);
        }
      }
    }
    ObjectNode audio = session.objectNode();
    if (session.has("input_audio_format") || session.has("sample_rate")) {
      ObjectNode format = audio.putObject("input").putObject("format");
      if (session.has("input_audio_format")) {
        format.set("type", session.remove("input_audio_format"));
      }
      if (session.has("sample_rate")) {
        format.set("sample_rate", session.remove("sample_rate"));
      }
    }
    if (session.has("output_audio_format") || session.has("voice")) {
      ObjectNode output = audio.putObject("output");
      if (session.has("output_audio_format")) {
        output.putObject("format").set("type", session.remove("output_audio_format"));
      }
      if (session.has("voice")) {
        output.set("voice", session.remove("voice"));
      }
    }
    if (this == LIVETRANSLATE_V38 && session.has("turn_detection")) {
      ObjectNode input =
          audio.has("input") ? (ObjectNode) audio.get("input") : audio.putObject("input");
      input.set("turn_detection", session.remove("turn_detection"));
    }
    JsonNode rawAudio = session.remove("audio");
    if (rawAudio != null && !rawAudio.isObject()) {
      session.set("audio", rawAudio);
      return session;
    }
    if (rawAudio != null) {
      Iterator<Map.Entry<String, JsonNode>> directions = rawAudio.fields();
      while (directions.hasNext()) {
        Map.Entry<String, JsonNode> entry = directions.next();
        JsonNode raw = entry.getValue();
        JsonNode mapped = audio.get(entry.getKey());
        if (raw.isObject() && mapped != null && mapped.isObject()) {
          ObjectNode merged = (ObjectNode) mapped;
          JsonNode format = merged.get("format");
          merged.setAll((ObjectNode) raw);
          if (format != null && format.isObject() && raw.path("format").isObject()) {
            ((ObjectNode) format).setAll((ObjectNode) raw.get("format"));
            merged.set("format", format);
          }
        } else {
          audio.set(entry.getKey(), raw);
        }
      }
    }
    if (rawAudio != null || !audio.isEmpty()) {
      session.set("audio", audio);
    }
    return session;
  }

  static RealtimeDialect fromModel(String model) {
    if (model == null) {
      return OMNI;
    }
    if (model.startsWith("qwen3.8-omni-")) {
      return OMNI_V38;
    }
    if (model.startsWith("qwen-audio-")) {
      return QWEN_AUDIO;
    }
    if (model.startsWith("qwen3.8-livetranslate-")) {
      return LIVETRANSLATE_V38;
    }
    if (model.startsWith("qwen3-livetranslate-") || model.startsWith("qwen3.5-livetranslate-")) {
      return LIVETRANSLATE;
    }
    return OMNI;
  }
}
