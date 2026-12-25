// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.JobStatus;
import com.alibaba.dashscope.types.finetunes.CompressJob;
import com.alibaba.dashscope.types.finetunes.CompressJobCreateParams;
import com.alibaba.dashscope.types.finetunes.CompressJobList;
import com.alibaba.dashscope.types.finetunes.CompressJobListParams;
import com.alibaba.dashscope.types.finetunes.JobLogs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code compress().jobs()} — compression job CRUD over {@code /fine-tunes/compress/jobs} (spec
 * §1.3): create/get/list/cancel/delete plus {@code logs}. Path ids are validated and
 * percent-encoded exactly once; {@code logs} echoes the raw id.
 */
public final class CompressJobsService {
  static final String BASE_PATH = "/fine-tunes/compress";
  static final String MODULE = "finetune";

  public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofHours(24);

  private final HttpTransport transport;
  private final long initialPollMs;
  private final long maxPollMs;

  public CompressJobsService(HttpTransport transport) {
    this(transport, 1000, 8000);
  }

  CompressJobsService(HttpTransport transport, long initialPollMs, long maxPollMs) {
    this.transport = transport;
    this.initialPollMs = initialPollMs;
    this.maxPollMs = maxPollMs;
  }

  boolean raiseOnError() {
    return transport.config().isRaiseOnError();
  }

  Duration defaultTimeout() {
    return transport.config().getTimeout();
  }

  public CompressJob create(CompressJobCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public CompressJob create(CompressJobCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // No idempotency key on the wire: a retried create could spawn a duplicate billed job,
    // so the default is zero retries; an explicit caller maxRetries owns that risk (spec §2.2).
    if (opts.getMaxRetries() == null) {
      opts = opts.toBuilder().maxRetries(0).build();
    }
    return toJob(transport.execute(BASE_PATH + "/jobs", buildBody(params), MODULE, opts));
  }

  public CompressJob get(String jobId) {
    return get(jobId, RequestOptions.NONE);
  }

  public CompressJob get(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toJob(
        transport.executeGet(
            BASE_PATH + "/jobs/" + id, (Map<String, String>) null, MODULE, options));
  }

  public CompressJob fetch(String jobId) {
    return get(jobId);
  }

  public CompressJob fetch(String jobId, RequestOptions options) {
    return get(jobId, options);
  }

  public CompressJobList list() {
    return list(CompressJobListParams.builder().build(), RequestOptions.NONE);
  }

  public CompressJobList list(CompressJobListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CompressJobList list(CompressJobListParams params, RequestOptions options) {
    CompressJobListParams p = params == null ? CompressJobListParams.builder().build() : params;
    ResponseEnvelope envelope =
        transport.executeGet(BASE_PATH + "/jobs", listQuery(p), MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    List<CompressJob> jobs = new ArrayList<>();
    JsonNode jobsNode = flat.get("jobs");
    if (jobsNode != null && jobsNode.isArray()) {
      for (JsonNode item : jobsNode) {
        CompressJob job = JsonSupport.mapper().convertValue(item, CompressJob.class);
        // Per-job failure code/message fill the item's own envelope (parent list parity).
        job.fillEnvelope(
            CompressSupport.textOrNull(item.get("request_id")),
            envelope.getStatusCode(),
            CompressSupport.textOrNull(item.get("code")),
            CompressSupport.textOrNull(item.get("message")),
            envelope.getHeaders());
        jobs.add(job);
      }
    }
    JsonNode total = flat.get("total");
    CompressJobList result =
        new CompressJobList(
            CompressSupport.intOr(flat.get("page_no"), 1),
            CompressSupport.intOr(flat.get("page_size"), 10),
            CompressSupport.intOr(total, jobs.size()),
            jobs);
    if (total == null || !total.isNumber()) {
      result.markTotalUnknown();
    }
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result.bindPagination(
        (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), options),
        p.getPageNo(),
        p.getPageSize());
  }

  public JobStatus cancel(String jobId) {
    return cancel(jobId, RequestOptions.NONE);
  }

  public JobStatus cancel(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toStatus(
        transport.execute(BASE_PATH + "/jobs/" + id + "/cancel", null, MODULE, options));
  }

  public JobStatus delete(String jobId) {
    return delete(jobId, RequestOptions.NONE);
  }

  public JobStatus delete(String jobId, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    return toStatus(transport.executeDelete(BASE_PATH + "/jobs/" + id, MODULE, options));
  }

  public JobLogs logs(String jobId) {
    return logs(jobId, 0, 100, RequestOptions.NONE);
  }

  public JobLogs logs(String jobId, int offset, int lines) {
    return logs(jobId, offset, lines, RequestOptions.NONE);
  }

  public JobLogs logs(String jobId, int offset, int lines, RequestOptions options) {
    String id = ResourceIds.encodePathId(jobId, "job_id");
    Map<String, String> query = new LinkedHashMap<>();
    query.put("offset", String.valueOf(offset));
    // The wire parameter is singular "line".
    query.put("line", String.valueOf(lines));
    ResponseEnvelope envelope =
        transport.executeGet(BASE_PATH + "/jobs/" + id + "/logs", query, MODULE, options);
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    // Echo the RAW id, not the encoded path segment.
    JobLogs result = new JobLogs(jobId, logsText(flat.get("logs")));
    CompressSupport.fillFromFlat(result, flat, envelope);
    return result;
  }

  public CompressJob wait(String jobId, RequestOptions options) {
    return wait(jobId, DEFAULT_WAIT_TIMEOUT, options);
  }

  /** Poll {@code get} with a 1s → 8s backoff until the job reaches a terminal status. */
  public CompressJob wait(String jobId, Duration waitTimeout, RequestOptions options) {
    return waitLoop(requireRawJobId(jobId), null, waitTimeout, options);
  }

  /** Same wait, starting from an already-fetched job snapshot (saves one round trip). */
  public CompressJob wait(CompressJob job, Duration waitTimeout, RequestOptions options) {
    if (job == null) {
      throw new IllegalArgumentException("compress job required");
    }
    return waitLoop(requireRawJobId(job.getJobId()), job, waitTimeout, options);
  }

  private CompressJob waitLoop(
      String jobId, CompressJob current, Duration waitTimeout, RequestOptions options) {
    Duration budget = waitTimeout == null ? DEFAULT_WAIT_TIMEOUT : waitTimeout;
    long timeoutNanos = budget.toNanos();
    long start = System.nanoTime();
    long pollMs = initialPollMs;
    if (current == null) {
      long remainingNanos = timeoutNanos - (System.nanoTime() - start);
      if (remainingNanos <= 0) {
        throw waitTimeout(jobId, System.nanoTime() - start);
      }
      current = poll(jobId, options, timeoutNanos, start);
    }
    while (!current.isFinished()) {
      // Compat mode (raiseOnError=false): a transport-level failure comes back as an error
      // envelope with no job status, which would otherwise poll until the timeout.
      if (current.isError()) {
        return current;
      }
      long elapsedNanos = System.nanoTime() - start;
      long remainingNanos = timeoutNanos - elapsedNanos;
      if (remainingNanos <= 0) {
        throw waitTimeout(jobId, elapsedNanos);
      }
      long sleepMs = Math.min(pollMs, Duration.ofNanos(remainingNanos).toMillis());
      pollMs = Math.min(pollMs * 2, maxPollMs);
      try {
        Thread.sleep(sleepMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw Errors.connection(
            SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for compress job " + jobId, e);
      }
      remainingNanos = timeoutNanos - (System.nanoTime() - start);
      if (remainingNanos <= 0) {
        throw waitTimeout(jobId, System.nanoTime() - start);
      }
      current = poll(jobId, options, timeoutNanos, start);
    }
    return checkTerminal(current, jobId, transport.config().isRaiseOnError());
  }

  /**
   * A single poll bounded by the remaining budget. A budget-bounded poll that times out is reported
   * as a wait timeout carrying the job id (the transport-level message has no job context); a
   * caller-configured shorter per-call timeout propagates unchanged.
   */
  private CompressJob poll(String jobId, RequestOptions options, long timeoutNanos, long start) {
    long remainingNanos = timeoutNanos - (System.nanoTime() - start);
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration configured =
        opts.getTimeout() != null ? opts.getTimeout() : transport.config().getTimeout();
    // OkHttp truncates Duration timeouts to whole milliseconds, so a budget-bounded call can
    // fire a hair before the budget clock reads exhausted; classify by which timeout was
    // applied, not by re-reading the clock in the catch.
    boolean budgetBounded = Duration.ofNanos(remainingNanos).compareTo(configured) < 0;
    try {
      return get(jobId, boundedOptions(opts, remainingNanos));
    } catch (ApiTimeoutException e) {
      if (budgetBounded || timeoutNanos - (System.nanoTime() - start) <= 0) {
        throw waitTimeout(jobId, System.nanoTime() - start, e);
      }
      throw e;
    }
  }

  static RuntimeException waitTimeout(String jobId, long elapsedNanos) {
    return waitTimeout(jobId, elapsedNanos, null);
  }

  static RuntimeException waitTimeout(String jobId, long elapsedNanos, Throwable cause) {
    return Errors.timeout(
        SdkErrorCode.SDK_TIMEOUT,
        "waiting for compress job "
            + jobId
            + " after "
            + Duration.ofNanos(elapsedNanos).toMillis()
            + "ms",
        cause);
  }

  private RequestOptions boundedOptions(RequestOptions options, long remainingNanos) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration remaining = Duration.ofNanos(Math.max(1_000_000L, remainingNanos));
    Duration configured =
        opts.getTimeout() != null ? opts.getTimeout() : transport.config().getTimeout();
    Duration bounded = configured.compareTo(remaining) <= 0 ? configured : remaining;
    return opts.toBuilder().timeout(bounded).build();
  }

  static CompressJob checkTerminal(CompressJob job, String jobId, boolean raiseOnError) {
    if (!raiseOnError) {
      return job;
    }
    if (CompressJob.FAILED.equals(job.getStatus())) {
      CompressJob.Error err = job.getError();
      // Fallback chains (spec §3): envelope message → error.message → synthetic;
      // envelope code → error.code.
      String message =
          firstNonEmpty(
              job.getMessage(),
              err == null ? null : err.getMessage(),
              "compress job " + jobId + " failed");
      String code =
          job.getCode() != null && !job.getCode().isEmpty()
              ? job.getCode()
              : err == null ? null : err.getCode();
      throw Errors.fromBusinessCode(code, message, job.getRequestId(), null, job.getHeaders());
    }
    if (CompressJob.CANCELED.equals(job.getStatus())) {
      // Unlike the parent fine-tune plane, a canceled compress job raises (spec §3).
      throw new DashScopeException(
          "compress job " + jobId + " was canceled while waiting",
          null,
          null,
          job.getRequestId(),
          null,
          job.getHeaders(),
          null);
    }
    return job;
  }

  private static String firstNonEmpty(String a, String b, String fallback) {
    if (a != null && !a.isEmpty()) {
      return a;
    }
    if (b != null && !b.isEmpty()) {
      return b;
    }
    return fallback;
  }

  /**
   * Validates but keeps the RAW id: {@code get} percent-encodes per call, so encoding here would
   * double-encode on every poll. Package-private so the async wait entry shares the same gate.
   */
  static String requireRawJobId(String jobId) {
    // Same gate as get/cancel/delete/logs, applied at the wait entry: a terminal snapshot
    // never reaches get, so bad ids must be rejected here. The encoded form is discarded;
    // polling goes through get, which encodes the raw id exactly once.
    ResourceIds.encodePathId(jobId, "job_id");
    return jobId;
  }

  private static Map<String, String> listQuery(CompressJobListParams p) {
    Map<String, String> query = new LinkedHashMap<>();
    query.put("page_no", String.valueOf(p.getPageNo()));
    query.put("page_size", String.valueOf(p.getPageSize()));
    putIfNotNull(query, "status", p.getStatus());
    putIfNotNull(query, "model", p.getModel());
    putIfNotNull(query, "template_id", p.getTemplateId());
    putIfNotNull(query, "quant_spec", p.getQuantSpec());
    putIfNotNull(query, "quant_method", p.getQuantMethod());
    putIfNotNull(query, "start_time", p.getStartTime());
    putIfNotNull(query, "end_time", p.getEndTime());
    putIfNotNull(query, "job_name", p.getJobName());
    putIfNotNull(query, "job_id", p.getJobId());
    putIfNotNull(query, "search_key", p.getSearchKey());
    putIfNotNull(query, "select_key", p.getSelectKey());
    putIfNotNull(query, "sort_by", p.getSortBy());
    putIfNotNull(query, "sort_order", p.getSortOrder());
    return query;
  }

  private static void putIfNotNull(Map<String, String> query, String key, String value) {
    if (value != null) {
      query.put(key, value);
    }
  }

  private static ObjectNode buildBody(CompressJobCreateParams params) {
    ObjectNode root = JsonSupport.mapper().createObjectNode();
    root.put("model", params.getModel());
    root.put("template_id", params.getTemplateId());
    if (params.getJobName() != null) {
      root.put("job_name", params.getJobName());
    }
    if (params.getJobDescription() != null) {
      root.put("job_description", params.getJobDescription());
    }
    if (params.getHyperParameters() != null) {
      root.set("hyper_parameters", JsonSupport.mapper().valueToTree(params.getHyperParameters()));
    }
    if (params.getCustomCalibrationFileIds() != null) {
      root.putPOJO("custom_calibration_file_ids", params.getCustomCalibrationFileIds());
    }
    if (params.getOutputModelSuffix() != null) {
      root.put("output_model_suffix", params.getOutputModelSuffix());
    }
    return root;
  }

  private static CompressJob toJob(ResponseEnvelope envelope) {
    ObjectNode flat = JsonSupport.flattenEnvelope(envelope.getBody());
    CompressJob job = JsonSupport.mapper().convertValue(flat, CompressJob.class);
    CompressSupport.fillFromFlat(job, flat, envelope);
    return job;
  }

  private static JobStatus toStatus(ResponseEnvelope envelope) {
    ObjectNode flat = JsonSupport.flattenEnvelope(normalizeStatusReceipt(envelope.getBody()));
    JobStatus status = JsonSupport.mapper().convertValue(flat, JobStatus.class);
    CompressSupport.fillFromFlat(status, flat, envelope);
    return status;
  }

  /**
   * cancel/delete may answer with a bare-string receipt ({@code "output": "success"}) instead of
   * the documented {@code {"status": ...}} object; wrap it so both wire shapes parse.
   */
  private static JsonNode normalizeStatusReceipt(JsonNode body) {
    JsonNode output = body == null ? null : body.get("output");
    if (output == null || !output.isTextual()) {
      return body;
    }
    ObjectNode copy = ((ObjectNode) body).deepCopy();
    copy.putObject("output").put("status", output.textValue());
    return copy;
  }

  private static String logsText(JsonNode logs) {
    if (logs == null || logs.isNull()) {
      return "";
    }
    if (logs.isArray()) {
      StringBuilder sb = new StringBuilder();
      for (JsonNode line : logs) {
        if (sb.length() > 0) {
          sb.append('\n');
        }
        sb.append(line == null || line.isNull() ? "" : line.asText());
      }
      return sb.toString();
    }
    return logs.asText();
  }
}
