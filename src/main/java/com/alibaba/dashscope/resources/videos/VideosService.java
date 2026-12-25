// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.videos;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.oss.OssMediaUpload;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.videos.FaceDetectResult;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collections;
import java.util.Map;

/**
 * {@code videos} resource (design §3): {@code generate} is the blocking sugar — submit the task and
 * wait for its terminal state; the finished {@link Job}'s {@code getVideoUrl()} reads the same for
 * both input protocols. {@code faceDetect} is a separate synchronous check (no task is created).
 */
public final class VideosService {
  private final VideoJobsService jobs;
  private final HttpTransport transport;

  public VideosService(HttpTransport transport) {
    this.jobs = new VideoJobsService(transport);
    this.transport = transport;
  }

  /** The async-job handle: create/fetch/wait/cancel/list. */
  public VideoJobsService jobs() {
    return jobs;
  }

  /**
   * Blocks until a terminal state; equivalent to jobs().create + jobs().wait.
   *
   * @see #generate(VideoGenerateParams, RequestOptions)
   */
  public Job generate(VideoGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  /** Blocks until a terminal state; equivalent to jobs().create + jobs().wait. */
  public Job generate(VideoGenerateParams params, RequestOptions options) {
    Job created = jobs.create(params, options);
    return jobs.wait(created.getTaskId(), options);
  }

  /**
   * Synchronous wan2.2-s2v input-image check ({@code wan2.2-s2v-detect}); no task is created.
   *
   * @see #faceDetect(String, RequestOptions)
   */
  public FaceDetectResult faceDetect(String imageUrl) {
    return faceDetect(imageUrl, RequestOptions.NONE);
  }

  /** Synchronous wan2.2-s2v input-image check; local paths are uploaded before the call. */
  public FaceDetectResult faceDetect(String imageUrl, RequestOptions options) {
    if (imageUrl == null || imageUrl.isEmpty()) {
      throw new IllegalArgumentException("imageUrl is required");
    }
    OssMediaUpload upload = new OssMediaUpload(jobs.uploader(), "wan2.2-s2v-detect", options);
    String url = (String) upload.process(imageUrl);
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    body.put("model", "wan2.2-s2v-detect");
    body.putObject("input").put("image_url", url);
    Map<String, String> headers =
        upload.isOssResolve()
            ? Collections.singletonMap(OssMediaUpload.RESOLVE_HEADER, OssMediaUpload.RESOLVE_ENABLE)
            : null;
    ResponseEnvelope envelope =
        transport.execute(
            VideosSupport.FACE_DETECT_PATH, body, headers, VideosSupport.MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    FaceDetectResult result = JsonSupport.mapper().convertValue(flat, FaceDetectResult.class);
    result.fillEnvelope(
        JsonSupport.requestId(flat, envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(flat),
        JsonSupport.errorMessage(flat),
        envelope.getHeaders());
    return result;
  }
}
