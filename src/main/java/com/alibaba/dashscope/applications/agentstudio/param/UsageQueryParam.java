// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NonNull;
import lombok.experimental.SuperBuilder;

/** Body fields shared by usage summary and trend; dimension-specific validation is server-side. */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class UsageQueryParam extends FlattenHalfDuplexParamBase {
  @NonNull private String dimension;
  private String agentId;
  private String agentVersion;
  private String sessionId;
  private TimeRange timeRange;
  private String granularity;
  private Integer pageSize;
  private String pageToken;

  @Data
  @Builder
  public static class TimeRange {
    @NonNull private String startTime;
    @NonNull private String endTime;
  }

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    body.put("dimension", dimension);
    if (agentId != null) body.put("agent_id", agentId);
    if (agentVersion != null) body.put("agent_version", agentVersion);
    if (sessionId != null) body.put("session_id", sessionId);
    if (granularity != null) body.put("granularity", granularity);
    if (pageSize != null) body.put("page_size", pageSize);
    if (pageToken != null) body.put("page_token", pageToken);
    if (timeRange != null) {
      ObjectNode range = AgentStudioJson.mapper().createObjectNode();
      range.put("start_time", timeRange.getStartTime());
      range.put("end_time", timeRange.getEndTime());
      body.set("time_range", range);
    }
    addExtraBody(body);
    return body;
  }
}
