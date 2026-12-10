// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/**
 * OpenAI-compatible batch job (spec §3.2). Status values are lowercase strings — distinct from the
 * native job uppercase states, so no shared enum. Timestamps are Unix seconds; 0 means absent.
 */
public final class Batch extends ResponseBase {
  public static final String STATUS_VALIDATING = "validating";
  public static final String STATUS_IN_PROGRESS = "in_progress";
  public static final String STATUS_FINALIZING = "finalizing";
  public static final String STATUS_COMPLETED = "completed";
  public static final String STATUS_FAILED = "failed";
  public static final String STATUS_EXPIRED = "expired";
  public static final String STATUS_CANCELLING = "cancelling";
  public static final String STATUS_CANCELLED = "cancelled";

  private String id;
  private String object;
  private String endpoint;
  private BatchErrors errors;

  @JsonProperty("input_file_id")
  private String inputFileId;

  @JsonProperty("completion_window")
  private String completionWindow;

  private String status;

  @JsonProperty("output_file_id")
  private String outputFileId;

  @JsonProperty("error_file_id")
  private String errorFileId;

  @JsonProperty("created_at")
  private long createdAt;

  @JsonProperty("in_progress_at")
  private long inProgressAt;

  @JsonProperty("expires_at")
  private long expiresAt;

  @JsonProperty("finalizing_at")
  private long finalizingAt;

  @JsonProperty("completed_at")
  private long completedAt;

  @JsonProperty("failed_at")
  private long failedAt;

  @JsonProperty("expired_at")
  private long expiredAt;

  @JsonProperty("cancelling_at")
  private long cancellingAt;

  @JsonProperty("cancelled_at")
  private long cancelledAt;

  @JsonProperty("request_counts")
  private RequestCounts requestCounts;

  private Map<String, String> metadata;

  /** Terminal states: completed / failed / expired / cancelled. */
  public boolean isFinished() {
    return STATUS_COMPLETED.equals(status)
        || STATUS_FAILED.equals(status)
        || STATUS_EXPIRED.equals(status)
        || STATUS_CANCELLED.equals(status);
  }

  public boolean isSucceeded() {
    return STATUS_COMPLETED.equals(status);
  }

  public String getId() {
    return id;
  }

  public String getObject() {
    return object;
  }

  public String getEndpoint() {
    return endpoint;
  }

  public BatchErrors getErrors() {
    return errors;
  }

  public String getInputFileId() {
    return inputFileId;
  }

  public String getCompletionWindow() {
    return completionWindow;
  }

  public String getStatus() {
    return status;
  }

  public String getOutputFileId() {
    return outputFileId;
  }

  public String getErrorFileId() {
    return errorFileId;
  }

  public long getCreatedAt() {
    return createdAt;
  }

  public long getInProgressAt() {
    return inProgressAt;
  }

  public long getExpiresAt() {
    return expiresAt;
  }

  public long getFinalizingAt() {
    return finalizingAt;
  }

  public long getCompletedAt() {
    return completedAt;
  }

  public long getFailedAt() {
    return failedAt;
  }

  public long getExpiredAt() {
    return expiredAt;
  }

  public long getCancellingAt() {
    return cancellingAt;
  }

  public long getCancelledAt() {
    return cancelledAt;
  }

  public RequestCounts getRequestCounts() {
    return requestCounts;
  }

  public Map<String, String> getMetadata() {
    return metadata;
  }

  /** Batch error envelope {@code {object, data[]}} (spec §3.3). */
  public static final class BatchErrors {
    private String object;
    private List<BatchErrorItem> data;

    public String getObject() {
      return object;
    }

    public List<BatchErrorItem> getData() {
      return data;
    }
  }

  /** One failed input line inside {@link BatchErrors} (spec §3.3). */
  public static final class BatchErrorItem {
    private String code;
    private String message;
    private String param;
    private Integer line;

    public String getCode() {
      return code;
    }

    public String getMessage() {
      return message;
    }

    public String getParam() {
      return param;
    }

    public Integer getLine() {
      return line;
    }
  }

  /** Per-batch request tally (spec §3.3); absent fields default to 0. */
  public static final class RequestCounts {
    private int total;
    private int completed;
    private int failed;

    public int getTotal() {
      return total;
    }

    public int getCompleted() {
      return completed;
    }

    public int getFailed() {
      return failed;
    }
  }
}
