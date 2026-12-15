// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.images;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.oss.OssMediaUpload;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.images.ImageGenerateParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/**
 * {@code images} resource (design §3): {@code generate} is the blocking sugar — legacy models
 * submit an async task and wait; multimodal-protocol models with a sync endpoint (wan2.6 /
 * qwen-image) answer synchronously in one request; async-only models (vidu/) submit a task and
 * wait. Both return the unified {@link Job} — {@code getImageUrls()} reads the same for both output
 * shapes. qwen-mt-image-2.0 answers synchronously in one request (1.x submits an async task and
 * waits).
 */
public final class ImagesService {
  private final ImageJobsService jobs;

  public ImagesService(HttpTransport transport) {
    this.jobs = new ImageJobsService(transport);
  }

  /** The async-job handle: create/fetch/wait/cancel/list. */
  public ImageJobsService jobs() {
    return jobs;
  }

  /**
   * Blocks until a terminal state; equivalent to jobs().create + jobs().wait. Multimodal-protocol
   * models with a sync endpoint (wan2.6 / qwen-image) answer in one synchronous request; async-only
   * models (vidu/) submit a task and wait. qwen-mt-image-2.0 answers synchronously in one request
   * (1.x submits an async task and waits).
   *
   * @see #generate(ImageGenerateParams, RequestOptions)
   */
  public Job generate(ImageGenerateParams params) {
    return generate(params, RequestOptions.NONE);
  }

  /**
   * Blocks until a terminal state; equivalent to jobs().create + jobs().wait. Multimodal-protocol
   * models with a sync endpoint (wan2.6 / qwen-image) answer in one synchronous request; async-only
   * models (vidu/) submit a task and wait. qwen-mt-image-2.0 answers synchronously in one request
   * (1.x submits an async task and waits).
   */
  public Job generate(ImageGenerateParams params, RequestOptions options) {
    if (ImageGenerateParams.usesImage2ImageRoute(params.getModel())
        && ImageGenerateParams.isMtImageSync(params.getModel())) {
      return mtImageSync(params, options);
    }
    if (!ImageGenerateParams.usesMultimodalProtocol(params.getModel())
        || ImageGenerateParams.isAsyncOnly(params.getModel())) {
      Job created = jobs.create(params, options);
      return jobs.wait(created.getTaskId(), options);
    }
    // Multimodal protocol: one-shot sync call wrapped in the unified Job contract.
    OssMediaUpload upload = new OssMediaUpload(jobs.uploader(), params.getModel(), options);
    @SuppressWarnings("unchecked")
    List<String> imageUrls =
        params.getImageUrls() == null ? null : (List<String>) upload.process(params.getImageUrls());
    @SuppressWarnings("unchecked")
    Map<String, Object> extraInput =
        params.getExtraInput() == null
            ? null
            : (Map<String, Object>) upload.process(params.getExtraInput());
    ObjectNode body = ImagesSupport.buildMultimodalBody(params, imageUrls, extraInput);
    ResponseEnvelope envelope =
        jobs.transport()
            .execute(
                ImagesSupport.MULTIMODAL_SYNC_PATH,
                body,
                ImageJobsService.resolveHeaders(upload),
                ImagesSupport.MODULE,
                options);
    return syncJob(envelope);
  }

  /** qwen-mt-image-2.0: one-shot sync translate call wrapped in the unified Job contract. */
  private Job mtImageSync(ImageGenerateParams params, RequestOptions options) {
    OssMediaUpload upload = new OssMediaUpload(jobs.uploader(), params.getModel(), options);
    String imageUrl =
        params.getImageUrl() == null ? null : (String) upload.process(params.getImageUrl());
    @SuppressWarnings("unchecked")
    Map<String, Object> extraInput =
        params.getExtraInput() == null
            ? null
            : (Map<String, Object>) upload.process(params.getExtraInput());
    ObjectNode body =
        ImagesSupport.buildImage2ImageBody(
            params, imageUrl, null, null, null, null, null, extraInput);
    ResponseEnvelope envelope =
        jobs.transport()
            .execute(
                ImagesSupport.IMAGE2IMAGE_PATH,
                body,
                ImageJobsService.resolveHeaders(upload),
                ImagesSupport.MODULE,
                options);
    return syncJob(envelope);
  }

  /** Wrap a one-shot multimodal answer as a finished Job (no task fields on the wire). */
  private static Job syncJob(ResponseEnvelope envelope) {
    JsonNode body = envelope.getBody();
    if (body != null && body.isObject() && !body.hasNonNull("code")) {
      JsonNode output = body.get("output");
      if (output != null && output.isObject() && !output.hasNonNull("task_status")) {
        ((ObjectNode) output).put("task_status", Job.SUCCEEDED);
      }
    }
    Job job = Job.fromBody(body);
    job.fillEnvelope(
        JsonSupport.requestId(body, envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(body),
        JsonSupport.errorMessage(body),
        envelope.getHeaders());
    return job;
  }
}
