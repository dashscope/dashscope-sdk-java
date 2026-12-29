// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchListParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.alibaba.dashscope.types.common.CursorPage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible batch resource (spec §1.1): batch jobs plus the compatible-mode file
 * sub-resource. Endpoints derive from the compatible-mode root, independent of the native {@code
 * /api/v1} tree.
 */
public final class BatchesService {
  static final String MODULE = "batches";

  public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofHours(24);

  private final HttpTransport transport;
  private final BatchFilesService files;
  private final long initialPollMs;
  private final long maxPollMs;

  public BatchesService(HttpTransport transport) {
    this(transport, 1000, 8000);
  }

  BatchesService(HttpTransport transport, long initialPollMs, long maxPollMs) {
    this.transport = transport;
    this.files = new BatchFilesService(transport);
    this.initialPollMs = initialPollMs;
    this.maxPollMs = maxPollMs;
  }

  /** Compatible-mode file sub-resource (upload/content/list/get/delete). */
  public BatchFilesService files() {
    return files;
  }

  /** Local JSONL validation, no network (spec §4.5); returns the non-blank line count. */
  public int validateInput(Path filePath) {
    return BatchInputValidator.validate(filePath, null);
  }

  public int validateInput(Path filePath, String endpoint) {
    return BatchInputValidator.validate(filePath, endpoint);
  }

  private String endpoint(String path) {
    return CompatibleModeSupport.endpoint(transport.config(), path);
  }

  boolean raiseOnError() {
    return transport.config().isRaiseOnError();
  }

  Duration defaultTimeout() {
    return transport.config().getTimeout();
  }

  public Batch create(BatchCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public Batch create(BatchCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    // No idempotency key on the wire: a dropped create may already be scheduled/billed, so the
    // default is zero retries; an explicit caller maxRetries owns the duplication risk (spec §5.1).
    if (opts.getMaxRetries() == null) {
      opts = opts.toBuilder().maxRetries(0).build();
    }
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    body.put("input_file_id", params.getInputFileId());
    body.put("endpoint", params.getEndpoint());
    body.put("completion_window", params.getCompletionWindow());
    if (params.getMetadata() != null) {
      body.set("metadata", JsonSupport.mapper().valueToTree(params.getMetadata()));
    }
    return toBatch(transport.execute(endpoint("/batches"), body, MODULE, opts));
  }

  public Batch get(String batchId) {
    return get(batchId, RequestOptions.NONE);
  }

  public Batch get(String batchId, RequestOptions options) {
    String id = ResourceIds.encodePathId(batchId, "batch_id");
    return toBatch(
        transport.executeGet(
            endpoint("/batches/" + id), (Map<String, String>) null, MODULE, options));
  }

  public CursorPage<Batch> list(BatchListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public CursorPage<Batch> list(BatchListParams params, RequestOptions options) {
    BatchListParams p = params == null ? BatchListParams.builder().build() : params;
    Map<String, String> query = new LinkedHashMap<>();
    if (p.getAfter() != null) {
      query.put("after", p.getAfter());
    }
    if (p.getLimit() != null) {
      query.put("limit", String.valueOf(p.getLimit()));
    }
    if (p.getDsName() != null) {
      query.put("ds_name", p.getDsName());
    }
    if (p.getInputFileIds() != null) {
      query.put("input_file_ids", p.getInputFileIds());
    }
    if (p.getStatus() != null) {
      query.put("status", p.getStatus());
    }
    if (p.getCreateBefore() != null) {
      query.put("create_before", String.valueOf(p.getCreateBefore()));
    }
    if (p.getCreateAfter() != null) {
      query.put("create_after", String.valueOf(p.getCreateAfter()));
    }
    return fetchList(query, options);
  }

  private CursorPage<Batch> fetchList(Map<String, String> query, RequestOptions options) {
    ResponseEnvelope envelope = transport.executeGet(endpoint("/batches"), query, MODULE, options);
    JsonNode body = envelope.getBody();
    List<Batch> items = new ArrayList<>();
    for (JsonNode node : JsonSupport.arrayElements(body == null ? null : body.get("data"))) {
      items.add(JsonSupport.mapper().convertValue(node, Batch.class));
    }
    boolean hasMore = body != null && body.path("has_more").asBoolean(false);
    String object = body == null ? null : body.path("object").asText(null);
    String firstId = body == null ? null : body.path("first_id").asText(null);
    String lastId = body == null ? null : body.path("last_id").asText(null);
    CursorPage<Batch> page =
        new CursorPage<>(
            items,
            hasMore,
            object,
            firstId,
            lastId,
            cursor -> {
              Map<String, String> nextQuery = new LinkedHashMap<>(query);
              nextQuery.put("after", cursor);
              return fetchList(nextQuery, options);
            },
            Batch::getId);
    BatchFilesService.fillEnvelope(page, envelope);
    return page;
  }

  public Batch cancel(String batchId) {
    return cancel(batchId, RequestOptions.NONE);
  }

  public Batch cancel(String batchId, RequestOptions options) {
    String id = ResourceIds.encodePathId(batchId, "batch_id");
    return toBatch(
        transport.execute(endpoint("/batches/" + id + "/cancel"), null, MODULE, options));
  }

  private Batch toBatch(ResponseEnvelope envelope) {
    Batch batch =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                Batch.class);
    BatchFilesService.fillEnvelope(batch, envelope);
    return batch;
  }

  /** Poll until a terminal status; exponential backoff from 1s to 8s (spec §5.3). */
  public Batch wait(String batchId) {
    return wait(batchId, DEFAULT_WAIT_TIMEOUT, RequestOptions.NONE);
  }

  public Batch wait(String batchId, Duration waitTimeout) {
    return wait(batchId, waitTimeout, RequestOptions.NONE);
  }

  public Batch wait(String batchId, RequestOptions options) {
    return wait(batchId, DEFAULT_WAIT_TIMEOUT, options);
  }

  public Batch wait(String batchId, Duration waitTimeout, RequestOptions options) {
    String id = requireRawBatchId(batchId);
    Duration budget = waitTimeout == null ? DEFAULT_WAIT_TIMEOUT : waitTimeout;
    long timeoutNanos = budget.toNanos();
    long start = System.nanoTime();
    long pollMs = initialPollMs;
    while (true) {
      long remainingNanos = timeoutNanos - (System.nanoTime() - start);
      if (remainingNanos <= 0) {
        throw waitTimeout(id, System.nanoTime() - start);
      }
      Batch batch = poll(id, options, timeoutNanos, start);
      if (batch.isError()) {
        // raiseOnError(false): a failed poll surfaces as the error envelope, never thrown.
        return batch;
      }
      if (batch.isFinished()) {
        return terminal(batch, transport.config().isRaiseOnError());
      }
      remainingNanos = timeoutNanos - (System.nanoTime() - start);
      if (remainingNanos <= 0) {
        throw waitTimeout(id, System.nanoTime() - start);
      }
      long sleepMs = Math.min(pollMs, Duration.ofNanos(remainingNanos).toMillis());
      pollMs = Math.min(pollMs * 2, maxPollMs);
      try {
        Thread.sleep(sleepMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw Errors.connection(
            SdkErrorCode.SDK_CONNECTION_INTERRUPTED, "waiting for batch [" + id + "]", e);
      }
    }
  }

  public Batch wait(Batch batch) {
    return wait(batch, DEFAULT_WAIT_TIMEOUT, RequestOptions.NONE);
  }

  public Batch wait(Batch batch, Duration waitTimeout) {
    return wait(batch, waitTimeout, RequestOptions.NONE);
  }

  public Batch wait(Batch batch, RequestOptions options) {
    return wait(batch, DEFAULT_WAIT_TIMEOUT, options);
  }

  public Batch wait(Batch batch, Duration waitTimeout, RequestOptions options) {
    if (batch == null) {
      throw new IllegalArgumentException("batch must be set");
    }
    return wait(batch.getId(), waitTimeout, options);
  }

  private Batch poll(String batchId, RequestOptions options, long timeoutNanos, long start) {
    long remainingNanos = timeoutNanos - (System.nanoTime() - start);
    RequestOptions bounded = boundedOptions(options, remainingNanos);
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration configured =
        opts.getTimeout() != null ? opts.getTimeout() : transport.config().getTimeout();
    boolean boundedByWaitTimeout = configured.compareTo(bounded.getTimeout()) > 0;
    try {
      return get(batchId, bounded);
    } catch (ApiTimeoutException e) {
      if (boundedByWaitTimeout || timeoutNanos - (System.nanoTime() - start) <= 0) {
        throw waitTimeout(batchId, System.nanoTime() - start, e);
      }
      throw e;
    }
  }

  private RequestOptions boundedOptions(RequestOptions options, long remainingNanos) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    Duration remaining = Duration.ofNanos(Math.max(1_000_000L, remainingNanos));
    Duration configured =
        opts.getTimeout() != null ? opts.getTimeout() : transport.config().getTimeout();
    Duration bounded = configured.compareTo(remaining) <= 0 ? configured : remaining;
    return opts.toBuilder().timeout(bounded).build();
  }

  /**
   * Validates but keeps the RAW id: {@code get} percent-encodes per call, so encoding here would
   * double-encode on every poll. Package-private so the async wait entry shares the same gate.
   */
  static String requireRawBatchId(String batchId) {
    // Same gate as get/cancel, applied at the wait entry: a zero budget must not turn an
    // invalid id into a timeout. The encoded form is discarded; polling goes through get,
    // which encodes the raw id exactly once.
    ResourceIds.encodePathId(batchId, "batch_id");
    return batchId;
  }

  static RuntimeException waitTimeout(String batchId, long elapsedNanos) {
    return waitTimeout(batchId, elapsedNanos, null);
  }

  static RuntimeException waitTimeout(String batchId, long elapsedNanos, Throwable cause) {
    return Errors.timeout(
        SdkErrorCode.SDK_TIMEOUT,
        "waiting for batch ["
            + batchId
            + "] after "
            + Duration.ofNanos(Math.max(0L, elapsedNanos)).toMillis()
            + " ms",
        cause);
  }

  /** Terminal-state handling shared with the async wait (spec §5.3). */
  static Batch terminal(Batch batch, boolean raiseOnError) {
    if (batch.isSucceeded() || !raiseOnError) {
      return batch;
    }
    String status = batch.getStatus();
    if (Batch.STATUS_FAILED.equals(status)) {
      String message = batch.getMessage();
      if ((message == null || message.isEmpty())
          && batch.getErrors() != null
          && batch.getErrors().getData() != null
          && !batch.getErrors().getData().isEmpty()) {
        message = batch.getErrors().getData().get(0).getMessage();
      }
      if (message == null || message.isEmpty()) {
        message = "batch " + batch.getId() + " failed";
      }
      throw Errors.fromBusinessCode(
          batch.getCode(), message, batch.getRequestId(), null, batch.getHeaders());
    }
    throw new DashScopeException("batch " + batch.getId() + " was " + status + " while waiting");
  }

  public FileContent downloadOutput(String batchId) {
    return downloadOutput(batchId, RequestOptions.NONE);
  }

  public FileContent downloadOutput(String batchId, RequestOptions options) {
    return downloadOutput(get(batchId, options), options);
  }

  public FileContent downloadOutput(Batch batch) {
    return downloadOutput(batch, RequestOptions.NONE);
  }

  public FileContent downloadOutput(Batch batch, RequestOptions options) {
    return download(batch == null ? null : batch.getOutputFileId(), options);
  }

  public FileContent downloadError(String batchId) {
    return downloadError(batchId, RequestOptions.NONE);
  }

  public FileContent downloadError(String batchId, RequestOptions options) {
    return downloadError(get(batchId, options), options);
  }

  public FileContent downloadError(Batch batch) {
    return downloadError(batch, RequestOptions.NONE);
  }

  public FileContent downloadError(Batch batch, RequestOptions options) {
    return download(batch == null ? null : batch.getErrorFileId(), options);
  }

  private FileContent download(String fileId, RequestOptions options) {
    // Absent output/error files are normal (unfinished batch, no failed lines): never GET "".
    if (fileId == null || fileId.trim().isEmpty()) {
      return null;
    }
    return files.content(fileId, options);
  }
}
