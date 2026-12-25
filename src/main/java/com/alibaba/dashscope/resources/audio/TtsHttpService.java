// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.types.audio.TtsSynthesisResult;
import com.alibaba.dashscope.types.audio.TtsSynthesizeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.Map;

/**
 * HTTP TTS (audio design §8): POST SSE, audio frames as base64 at {@code output.audio} (string or
 * {@code .data}) or {@code output.binary}; models that answer with a single JSON body expose the
 * audio URL on the {@code synthesizeResult} result. Path routed by model name; all speech knobs live
 * inside {@code input} (2.x parity).
 */
public final class TtsHttpService {
  static final String MODULE = "audio";

  private final HttpTransport transport;

  public TtsHttpService(HttpTransport transport) {
    this.transport = transport;
  }

  /** One-shot HTTP SSE synthesis, retaining the 3.0.x byte-array method descriptors. */
  public byte[] synthesize(TtsSynthesizeParams params) {
    return synthesize(params, RequestOptions.NONE);
  }

  public byte[] synthesize(TtsSynthesizeParams params, RequestOptions options) {
    try (ResponseStream<byte[]> stream = stream(params, options)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      for (byte[] chunk : stream) {
        out.write(chunk, 0, chunk.length);
      }
      return out.toByteArray();
    }
  }

  /**
   * One-shot synthesis (2.x {@code HttpSpeechSynthesizer.call} parity). Streams internally and
   * aggregates: the result carries {@link TtsSynthesisResult#getAudioData()} for the SSE form, or
   * {@link TtsSynthesisResult#getUrl()} when the service answers with a single JSON body instead.
   * Peak memory = the whole audio; prefer {@link #stream} for long text.
   */
  public TtsSynthesisResult synthesizeResult(TtsSynthesizeParams params) {
    return synthesizeResult(params, RequestOptions.NONE);
  }

  public TtsSynthesisResult synthesizeResult(TtsSynthesizeParams params, RequestOptions options) {
    HttpTransport.AudioResponse response =
        transport.executeAudioStream(
            AudioModelRouter.httpPath(params.getModel()), buildBody(params), MODULE, options);
    Map<String, String> headers = response.headers();
    if (response.isJson()) {
      JsonNode body = response.body();
      if (JsonSupport.isErrorFrame(body)) {
        throw businessError(body, headers);
      }
      if (body == null) {
        throw Errors.fromCatalogEntry(
            PublicErrorCode.INTERNAL_ERROR, "empty TTS response", null, null, headers, null);
      }
      return parseResult(body, headers);
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ObjectNode metadata = JsonSupport.mapper().createObjectNode();
    ObjectNode output = metadata.putObject("output");
    ObjectNode audio = output.putObject("audio");
    SseStream sse = response.stream();
    try (ResponseStream<byte[]> stream =
        new ResponseStream<>(
            sse,
            frame -> {
              byte[] chunk = audioFrom(sse, frame, headers);
              // Retain only metadata, never the base64 audio alongside the decoded bytes.
              copyNonNull(frame, metadata, "request_id", "usage");
              JsonNode frameOutput = frame == null ? null : frame.get("output");
              copyNonNull(frameOutput, output, "finish_reason");
              copyNonNull(
                  frameOutput == null ? null : frameOutput.get("audio"),
                  audio,
                  "id",
                  "url",
                  "expires_at");
              return chunk;
            },
            false)) {
      for (byte[] chunk : stream) {
        out.write(chunk, 0, chunk.length);
      }
    }
    TtsSynthesisResult result = parseResult(metadata, headers);
    result.setAudioData(out.toByteArray());
    return result;
  }

  private static void copyNonNull(JsonNode source, ObjectNode target, String... fields) {
    if (source == null) {
      return;
    }
    for (String field : fields) {
      if (source.hasNonNull(field)) {
        target.set(field, source.get(field));
      }
    }
  }

  /** Streaming synthesis; frames carrying no audio (usage-only tails) are skipped. */
  public ResponseStream<byte[]> stream(TtsSynthesizeParams params) {
    return stream(params, RequestOptions.NONE);
  }

  public ResponseStream<byte[]> stream(TtsSynthesizeParams params, RequestOptions options) {
    HttpTransport.AudioResponse response =
        transport.executeAudioStream(
            AudioModelRouter.httpPath(params.getModel()), buildBody(params), MODULE, options);
    Map<String, String> headers = response.headers();
    if (response.isJson()) {
      JsonNode body = response.body();
      if (JsonSupport.isErrorFrame(body)) {
        throw businessError(body, headers);
      }
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "expected an audio SSE response but received application/json; use synthesizeResult() for the "
              + "audio-URL form",
          JsonSupport.requestId(body, headers),
          JsonSupport.toPlainValue(body),
          headers,
          null);
    }
    SseStream sse = response.stream();
    return new ResponseStream<>(sse, frame -> audioFrom(sse, frame, headers), false);
  }

  private static RuntimeException businessError(JsonNode frame, Map<String, String> headers) {
    return Errors.fromBusinessCode(
        JsonSupport.errorCode(frame),
        JsonSupport.errorMessage(frame),
        JsonSupport.requestId(frame, headers),
        JsonSupport.toPlainValue(frame),
        headers);
  }

  // Audio bytes cannot carry an error envelope, even with raiseOnError(false).
  private static byte[] audioFrom(SseStream sse, JsonNode frame, Map<String, String> headers) {
    try {
      if (JsonSupport.isErrorFrame(frame)) {
        throw businessError(frame, headers);
      }
      return extractAudio(frame);
    } catch (IllegalArgumentException e) {
      sse.close();
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "failed to decode TTS audio: " + e.getMessage(),
          JsonSupport.requestId(frame, headers),
          JsonSupport.toPlainValue(frame),
          headers,
          e);
    } catch (RuntimeException e) {
      sse.close();
      throw e;
    }
  }

  private static TtsSynthesisResult parseResult(JsonNode body, Map<String, String> headers) {
    if (body == null) {
      TtsSynthesisResult empty = new TtsSynthesisResult();
      empty.setRequestId(JsonSupport.requestId(null, headers));
      return empty;
    }
    TtsSynthesisResult result;
    try {
      result = JsonSupport.mapper().treeToValue(body, TtsSynthesisResult.class);
    } catch (JsonProcessingException e) {
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "failed to parse TTS response: " + e.getMessage(),
          JsonSupport.requestId(body, headers),
          JsonSupport.toPlainValue(body),
          headers,
          e);
    }
    result.setRequestId(JsonSupport.requestId(body, headers));
    return result;
  }

  static ObjectNode buildBody(TtsSynthesizeParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    input.put("text", params.getText());
    if (params.getVoice() != null) {
      input.put("voice", params.getVoice());
    }
    if (params.getFormat() != null) {
      input.put("format", params.getFormat());
    }
    if (params.getSampleRate() != null) {
      input.put("sample_rate", params.getSampleRate());
    }
    if (params.getVolume() != null) {
      input.put("volume", params.getVolume());
    }
    if (params.getRate() != null) {
      input.put("rate", params.getRate());
    }
    if (params.getPitch() != null) {
      input.put("pitch", params.getPitch());
    }
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    return root;
  }

  /** Base64 audio at output.audio (string or object.data) or output.binary; null when absent. */
  static byte[] extractAudio(JsonNode frame) {
    JsonNode output = frame == null ? null : frame.get("output");
    if (output == null || !output.isObject()) {
      return null;
    }
    JsonNode audio = output.get("audio");
    if (audio != null) {
      if (audio.isTextual()) {
        return decode(audio.asText());
      }
      if (audio.isObject()) {
        JsonNode data = audio.get("data");
        if (data != null && data.isTextual() && !data.asText().isEmpty()) {
          return decode(data.asText());
        }
      }
    }
    JsonNode binary = output.get("binary");
    if (binary != null && binary.isTextual() && !binary.asText().isEmpty()) {
      return decode(binary.asText());
    }
    return null;
  }

  private static byte[] decode(String base64) {
    return Base64.getDecoder().decode(base64);
  }
}
