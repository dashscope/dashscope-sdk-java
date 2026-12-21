// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.resources.multimodal.MultimodalPreprocessor;
import com.alibaba.dashscope.resources.oss.OssUploader;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Short-audio recognition over HTTP SSE ({@code audio.asr().recognize}). Posts one complete audio
 * file to the multimodal-generation endpoint and yields cumulative transcript frames; local files
 * are uploaded through the shared multimodal preprocessing.
 */
final class AsrHttpService {
  static final String PATH = "/services/aigc/multimodal-generation/generation";

  private final HttpTransport transport;
  private final OssUploader uploader;

  AsrHttpService(HttpTransport transport) {
    this.transport = transport;
    this.uploader = new OssUploader(transport);
  }

  AsrRecognizeResult recognize(AsrRecognizeParams params) {
    return recognize(params, RequestOptions.NONE);
  }

  /** Consumes SSE, retaining the latest output and usage independently. */
  AsrRecognizeResult recognize(AsrRecognizeParams params, RequestOptions options) {
    AsrRecognizeResult last = null;
    ObjectNode cumulative = JsonSupport.mapper().createObjectNode();
    try (ResponseStream<AsrRecognizeResult> stream = recognizeStream(params, options, cumulative)) {
      for (AsrRecognizeResult result : stream) {
        last = result;
      }
    }
    return last == null ? new AsrRecognizeResult() : last;
  }

  ResponseStream<AsrRecognizeResult> recognizeStream(AsrRecognizeParams params) {
    return recognizeStream(params, RequestOptions.NONE);
  }

  ResponseStream<AsrRecognizeResult> recognizeStream(
      AsrRecognizeParams params, RequestOptions options) {
    return recognizeStream(params, options, null);
  }

  private ResponseStream<AsrRecognizeResult> recognizeStream(
      AsrRecognizeParams params, RequestOptions options, ObjectNode cumulative) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    MultimodalPreprocessor.ResolvedAudio audio =
        MultimodalPreprocessor.resolveAudio(params.getModel(), params.getAudio(), uploader, opts);
    SseStream sse;
    try {
      sse =
          transport.executeStream(
              PATH,
              buildBody(params, audio.getValue()),
              AsrService.MODULE,
              withOssResolve(opts, audio.isOssResolve()));
    } catch (ApiStatusException error) {
      if (transport.config().isRaiseOnError() || error.getStatusCode() == null) {
        throw error;
      }
      String code = error.getCode();
      if (code == null || code.isEmpty()) {
        code =
            error.getStatusCode() == 200
                ? PublicErrorCode.INTERNAL_ERROR.getErrorCode()
                : "HTTP_" + error.getStatusCode();
      }
      AsrRecognizeResult result = new AsrRecognizeResult();
      result.fillEnvelope(
          error.getRequestId(),
          error.getStatusCode(),
          code,
          error.getMessage(),
          error.getHeaders());
      return ResponseStream.fromResult(result);
    }
    Map<String, String> headers = headersOf(sse);
    return new ResponseStream<>(
        sse,
        frame -> {
          if (cumulative == null) {
            return mapFrame(frame, headers);
          }
          if (frame != null && frame.isObject()) {
            frame
                .fields()
                .forEachRemaining(
                    field -> {
                      if (!field.getValue().isNull()) {
                        cumulative.set(field.getKey(), field.getValue());
                      }
                    });
          }
          return mapFrame(cumulative, headers);
        },
        transport.config().isRaiseOnError());
  }

  private static AsrRecognizeResult mapFrame(JsonNode frame, Map<String, String> headers) {
    boolean error = JsonSupport.isErrorFrame(frame);
    if ((frame == null || (!frame.hasNonNull("output") && !frame.hasNonNull("usage"))) && !error) {
      return null;
    }
    String code = JsonSupport.errorCode(frame);
    if (error && (code == null || code.isEmpty())) {
      // ResponseBase.isError() needs a code; use the SDK catalog fallback, not a guessed wire code.
      code = PublicErrorCode.INTERNAL_ERROR.getErrorCode();
    }
    AsrRecognizeResult result;
    try {
      result = JsonSupport.mapper().convertValue(frame, AsrRecognizeResult.class);
    } catch (IllegalArgumentException e) {
      throw Errors.fromCatalogEntry(
          PublicErrorCode.INTERNAL_ERROR,
          "failed to parse ASR response: " + e.getMessage(),
          JsonSupport.requestId(frame, headers),
          JsonSupport.toPlainValue(frame),
          headers,
          e);
    }
    result.fillEnvelope(
        JsonSupport.requestId(frame, headers), 200, code, JsonSupport.errorMessage(frame), headers);
    return result;
  }

  static ObjectNode buildBody(AsrRecognizeParams params, String audioRef) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    ObjectNode message = input.putArray("messages").addObject();
    message.put("role", "user");
    message.putArray("content").addObject().put("audio", audioRef);
    if (params.getExtraInput() != null) {
      params.getExtraInput().forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    ObjectNode parameters = root.putObject("parameters");
    parameters.put("result_format", "message");
    if (params.getFormat() != null) {
      parameters.put("format", params.getFormat());
    }
    if (params.getSampleRate() != null) {
      parameters.put("sample_rate", params.getSampleRate());
    }
    if (params.getAsrOptions() != null) {
      parameters.set("asr_options", mapper.valueToTree(params.getAsrOptions()));
    }
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> parameters.set(k, mapper.valueToTree(v)));
    }
    return root;
  }

  private static RequestOptions withOssResolve(RequestOptions options, boolean ossResolve) {
    if (!ossResolve) {
      return options;
    }
    Map<String, String> headers = new LinkedHashMap<>(options.getHeaders());
    headers.put(MultimodalPreprocessor.OSS_RESOLVE_HEADER, "enable");
    return options.toBuilder().headers(headers).build();
  }

  private static Map<String, String> headersOf(SseStream sse) {
    Map<String, String> headers = new LinkedHashMap<>();
    for (String name : sse.responseHeaders().names()) {
      headers.put(name, sse.responseHeaders().get(name));
    }
    return headers;
  }
}
