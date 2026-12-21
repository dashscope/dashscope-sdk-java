// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.audio;

import com.alibaba.dashscope.types.common.Usage;

/**
 * Typed snapshot of the last task-protocol text frame a recognition or synthesis session received
 * (audio design §6): the header fields plus the latest billing counters seen for the task. It is
 * also what {@code RequestOptions.onTaskFinished} receives.
 */
public final class LastResponse {
  private final String event;
  private final String taskId;
  private final String requestId;
  private final String errorCode;
  private final String errorMessage;
  private final Usage usage;

  private LastResponse(
      String event,
      String taskId,
      String requestId,
      String errorCode,
      String errorMessage,
      Usage usage) {
    this.event = event;
    this.taskId = taskId;
    this.requestId = requestId;
    this.errorCode = errorCode;
    this.errorMessage = errorMessage;
    this.usage = usage;
  }

  /** Snapshot of one text frame's header; null fields mean the frame did not carry them. */
  public static LastResponse of(
      String event, String taskId, String requestId, String errorCode, String errorMessage) {
    return new LastResponse(event, taskId, requestId, errorCode, errorMessage, null);
  }

  /** Snapshot of one text frame plus the task's latest usage counters. */
  public static LastResponse of(
      String event,
      String taskId,
      String requestId,
      String errorCode,
      String errorMessage,
      Usage usage) {
    return new LastResponse(event, taskId, requestId, errorCode, errorMessage, usage);
  }

  /** {@code header.event}: task-started / result-generated / task-finished / task-failed. */
  public String getEvent() {
    return event;
  }

  /** {@code header.task_id}. */
  public String getTaskId() {
    return taskId;
  }

  /** {@code header.request_id}. */
  public String getRequestId() {
    return requestId;
  }

  /** {@code header.error_code}; set on task-failed. */
  public String getErrorCode() {
    return errorCode;
  }

  /** {@code header.error_message}; set on task-failed. */
  public String getErrorMessage() {
    return errorMessage;
  }

  /** Latest non-empty task usage, without accumulation; null if the service supplied none. */
  public Usage getUsage() {
    return usage;
  }
}
