// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.param;

import com.alibaba.dashscope.applications.agentstudio.base.FlattenHalfDuplexParamBase;
import com.alibaba.dashscope.applications.agentstudio.resource.AgentStudioJson;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Builder.Default;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.SuperBuilder;

/**
 * Request body for {@code POST /memory_stores/{store_id}/memories/{memory_id}}.
 *
 * <p>Mutate {@code content}, rename via {@code path}, or both (at least one is required
 * server-side). Passing the current {@code contentSha256} (from the retrieved memory) enables
 * optimistic concurrency — a mismatch returns 409 {@code memory_precondition_failed_error}.
 */
@Data
@SuperBuilder
@EqualsAndHashCode(callSuper = true)
public class MemoryUpdateParam extends FlattenHalfDuplexParamBase {
  @Default private String path = null;
  @Default private String content = null;
  @Default private String contentSha256 = null;

  @Override
  public ObjectNode getHttpBody() {
    ObjectNode body = AgentStudioJson.mapper().createObjectNode();
    if (path != null) {
      body.put("path", path);
    }
    if (content != null) {
      body.put("content", content);
    }
    if (contentSha256 != null) {
      body.put("content_sha256", contentSha256);
    }
    addExtraBody(body);
    return body;
  }
}
