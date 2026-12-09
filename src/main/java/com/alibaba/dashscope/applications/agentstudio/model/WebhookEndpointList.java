// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.model;

import com.alibaba.dashscope.applications.agentstudio.common.FlattenResultBase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** Non-paginated list of webhook endpoints in the current workspace. */
@Data
@EqualsAndHashCode(callSuper = true)
public class WebhookEndpointList extends FlattenResultBase {
  @JsonProperty("data")
  private List<WebhookEndpoint> data;
}
