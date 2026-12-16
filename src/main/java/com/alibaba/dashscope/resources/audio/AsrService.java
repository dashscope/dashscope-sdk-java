// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.jobs.JobsService;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ws.WsConnection;
import com.alibaba.dashscope.types.audio.AsrRecognizeParams;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * {@code audio.asr} resource: realtime {@code recognize} (ws duplex) and async {@code transcribe}.
 */
public final class AsrService {
  static final String TRANSCRIBE_PATH = "/services/audio/asr/transcription";
  static final String MODULE = "audio";

  private final HttpTransport transport;
  private final JobsService jobs;

  public AsrService(HttpTransport transport) {
    this.transport = transport;
    this.jobs = new JobsService(transport, MODULE);
  }

  /** Realtime recognition on a dedicated socket; lazy — nothing connects until {@code start()}. */
  public RecognitionSession recognize(AsrRecognizeParams params) {
    return recognize(params, RequestOptions.NONE);
  }

  public RecognitionSession recognize(AsrRecognizeParams params, RequestOptions options) {
    return new RecognitionSession(
        transport, transport.config().getWsBaseUrl(), params, null, options);
  }

  /**
   * Realtime recognition multiplexed on a shared connection (audio design §7). {@code close()} on
   * the returned session detaches the task only; the socket stays open.
   */
  public RecognitionSession recognize(AsrRecognizeParams params, WsConnection connection) {
    return recognize(params, connection, RequestOptions.NONE);
  }

  public RecognitionSession recognize(
      AsrRecognizeParams params, WsConnection connection, RequestOptions options) {
    return new RecognitionSession(
        transport, transport.config().getWsBaseUrl(), params, connection, options);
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
    if ("qwen3-asr-flash-filetrans".equals(params.getModel())) {
      input.put("file_url", params.getFileUrls().get(0));
    } else {
      ArrayNode urls = input.putArray("file_urls");
      params.getFileUrls().forEach(urls::add);
    }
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
