// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.util.Map;

/**
 * Shared plumbing for the management read resources: every call routes through the atomic op
 * registry, so a typo in a filter name fails loudly instead of
 * silently dropping the filter.
 */
abstract class ManagementResource {
  protected final ManagementTransport transport;

  ManagementResource(ManagementTransport transport) {
    this.transport = transport;
  }

  protected ResponseEnvelope request(
      String action, Map<String, ?> values, RequestOptions options) {
    ManagementOps.OpRequest built = ManagementOps.build(action, values);
    return transport.execute(action, built.getMethod(), built.getPath(), built.getQuery(), options);
  }

  /** Execute a token-paginated list op and parse its (still unbound) page. */
  protected <T> TokenPage<T> tokenPage(
      String action, Map<String, ?> values, Class<T> itemClass, RequestOptions options) {
    ResponseEnvelope envelope = request(action, values, options);
    return ManagementParse.parseTokenPage(
        itemClass, envelope, ManagementOps.spec(action).getDataField());
  }
}