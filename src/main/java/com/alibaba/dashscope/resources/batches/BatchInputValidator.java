// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Local batch-input JSONL validation (spec §4.5): no network. Every non-blank line must be a JSON
 * object with a unique non-empty custom_id, method POST, a non-empty url matching the optional
 * endpoint, and a body object carrying one file-wide non-empty model. Returns the non-blank line
 * count; violations carry the 1-based line number.
 */
final class BatchInputValidator {
  private static final int MAX_LINES = 50000;

  private BatchInputValidator() {}

  static int validate(Path filePath, String endpoint) {
    if (!Files.isRegularFile(filePath)) {
      throw new IllegalArgumentException("file not found: " + filePath);
    }
    List<String> lines;
    try {
      lines = Files.readAllLines(filePath, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw Errors.io(SdkErrorCode.SDK_IO_ERROR, "read input file " + filePath, e);
    }
    Set<String> customIds = new HashSet<>();
    String model = null;
    int count = 0;
    for (int i = 0; i < lines.size(); i++) {
      String line = lines.get(i).trim();
      if (line.isEmpty()) {
        continue;
      }
      int lineNo = i + 1;
      count++;
      if (count > MAX_LINES) {
        throw new IllegalArgumentException(
            "input file exceeds " + MAX_LINES + " lines: " + filePath);
      }
      JsonNode node;
      try {
        node = JsonSupport.mapper().readTree(line);
      } catch (IOException e) {
        throw new IllegalArgumentException("line " + lineNo + ": not valid JSON");
      }
      if (!node.isObject()) {
        throw new IllegalArgumentException("line " + lineNo + ": must be a JSON object");
      }
      JsonNode customIdNode = node.get("custom_id");
      if (customIdNode == null || !customIdNode.isTextual() || customIdNode.asText().isEmpty()) {
        throw new IllegalArgumentException(
            "line " + lineNo + ": custom_id must be a non-empty string");
      }
      String customId = customIdNode.asText();
      if (!customIds.add(customId)) {
        throw new IllegalArgumentException("line " + lineNo + ": duplicate custom_id " + customId);
      }
      if (!"POST".equals(node.path("method").asText(null))) {
        throw new IllegalArgumentException("line " + lineNo + ": method must be POST");
      }
      String url = node.path("url").asText(null);
      if (url == null || url.isEmpty()) {
        throw new IllegalArgumentException("line " + lineNo + ": url must be non-empty");
      }
      if (endpoint != null && !endpoint.equals(url)) {
        throw new IllegalArgumentException(
            "line " + lineNo + ": url " + url + " does not match endpoint " + endpoint);
      }
      JsonNode body = node.get("body");
      if (body == null || !body.isObject()) {
        throw new IllegalArgumentException("line " + lineNo + ": body must be a JSON object");
      }
      String lineModel = body.path("model").asText(null);
      if (lineModel == null || lineModel.isEmpty()) {
        throw new IllegalArgumentException("line " + lineNo + ": body.model must be non-empty");
      }
      if (model == null) {
        model = lineModel;
      } else if (!model.equals(lineModel)) {
        throw new IllegalArgumentException(
            "line " + lineNo + ": model " + lineModel + " differs from " + model);
      }
    }
    if (count == 0) {
      throw new IllegalArgumentException("input file is empty: " + filePath);
    }
    return count;
  }
}
