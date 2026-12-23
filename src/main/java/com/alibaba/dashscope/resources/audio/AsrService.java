// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.jobs.JobsService;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrRecognizeResult;
import com.alibaba.dashscope.types.audio.AsrSessionParams;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * {@code audio.asr} resource: short-audio HTTP recognition ({@code recognize}), realtime {@code
 * createSession} (ws duplex), and async {@code transcribe}.
 */
public final class AsrService {
  static final String TRANSCRIBE_PATH = "/services/audio/asr/transcription";
  static final String MODULE = "audio";

  private final HttpTransport transport;
  private final JobsService jobs;
  private final AsrHttpService http;

  public AsrService(HttpTransport transport) {
    this.transport = transport;
    this.jobs = new JobsService(transport, MODULE);
    this.http = new AsrHttpService(transport);
  }

  /**
   * Short-audio recognition over HTTP SSE: consumes the whole stream and returns the final
   * cumulative transcript. The service officially batches results for audio of at least 60 seconds;
   * shorter files still work but may return in one frame.
   */
  public AsrRecognizeResult recognize(AsrRecognizeParams params) {
    return http.recognize(params);
  }

  public AsrRecognizeResult recognize(AsrRecognizeParams params, RequestOptions options) {
    return http.recognize(params, options);
  }

  /**
   * Short-audio recognition streaming cumulative transcript frames; close the stream with
   * try-with-resources.
   */
  public ResponseStream<AsrRecognizeResult> recognizeStream(AsrRecognizeParams params) {
    return http.recognizeStream(params);
  }

  public ResponseStream<AsrRecognizeResult> recognizeStream(
      AsrRecognizeParams params, RequestOptions options) {
    return http.recognizeStream(params, options);
  }

  /** Realtime recognition; the SDK acquires an exclusive connection lease at {@code start()}. */
  public RecognitionSession createSession(AsrSessionParams params) {
    return createSession(params, RequestOptions.NONE);
  }

  public RecognitionSession createSession(AsrSessionParams params, RequestOptions options) {
    return new RecognitionSession(transport, transport.config().getWsBaseUrl(), params, options);
  }

  /**
   * Blocks until a terminal state; equivalent to jobs().create + jobs().wait.
   *
   * @see #transcribe(AsrTranscribeParams, RequestOptions)
   */
  public Job transcribe(AsrTranscribeParams params) {
    return transcribe(params, RequestOptions.NONE);
  }

  /** Blocks until a terminal state; equivalent to jobs().create + jobs().wait. */
  public Job transcribe(AsrTranscribeParams params, RequestOptions options) {
    Job created = jobs.create(TRANSCRIBE_PATH, buildTranscribeBody(params), options);
    if (created.isError()) {
      return created;
    }
    return jobs.wait(created.getTaskId(), options);
  }

  /** The async-job handle for transcription: create/fetch/wait/cancel/list. */
  public JobsService jobs() {
    return jobs;
  }

  private static ObjectNode buildTranscribeBody(AsrTranscribeParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    ArrayNode urls = input.putArray("file_urls");
    params.getFileUrls().forEach(urls::add);
    if (params.getExtraInput() != null) {
      params.getExtraInput().forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    if (params.getParameters() != null && !params.getParameters().isEmpty()) {
      ObjectNode parameters = root.putObject("parameters");
      params.getParameters().forEach((k, v) -> parameters.set(k, mapper.valueToTree(v)));
    }
    if (params.getPhraseId() != null) {
      root.putArray("resources")
          .addObject()
          .put("resource_id", params.getPhraseId())
          .put("resource_type", "asr_phrase");
    }
    return root;
  }
}
