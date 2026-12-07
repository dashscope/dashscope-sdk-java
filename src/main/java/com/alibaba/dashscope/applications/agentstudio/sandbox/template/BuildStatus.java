package com.alibaba.dashscope.applications.agentstudio.sandbox.template;

import com.alibaba.dashscope.applications.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Raw status, logs, and failure reason of a specific build; READY and build-request-accepted are
 * two distinct stages.
 */
public final class BuildStatus {
  private final String templateId;
  private final String buildId;
  private final String status;
  private final List<String> logs;
  private final List<JsonNode> logEntries;
  private final JsonNode reason;

  BuildStatus(JsonNode data) {
    templateId = PlatformHttp.string(data, "templateID");
    buildId = PlatformHttp.string(data, "buildID");
    status = PlatformHttp.string(data, "status");
    List<String> lines = new ArrayList<>();
    for (JsonNode line : data.path("logs")) {
      lines.add(line.asText());
    }
    logs = Collections.unmodifiableList(lines);
    List<JsonNode> entries = new ArrayList<>();
    for (JsonNode entry : data.path("logEntries")) {
      entries.add(entry.deepCopy());
    }
    logEntries = Collections.unmodifiableList(entries);
    reason = data.path("reason").deepCopy();
  }

  public String templateId() {
    return templateId;
  }

  public String buildId() {
    return buildId;
  }

  public String status() {
    return status;
  }

  public List<String> logs() {
    return logs;
  }

  public List<JsonNode> logEntries() {
    List<JsonNode> copy = new ArrayList<>(logEntries.size());
    for (JsonNode entry : logEntries) {
      copy.add(entry.deepCopy());
    }
    return Collections.unmodifiableList(copy);
  }

  public JsonNode reason() {
    return reason.deepCopy();
  }

  public boolean ready() {
    return "ready".equalsIgnoreCase(status);
  }

  public boolean failed() {
    switch (status.toLowerCase(Locale.ROOT)) {
      case "error":
      case "failed":
      case "cancelled":
      case "canceled":
        return true;
      default:
        return false;
    }
  }

  @Override
  public String toString() {
    return "BuildStatus[templateId="
        + templateId
        + ", buildId="
        + buildId
        + ", status="
        + status
        + "]";
  }
}
