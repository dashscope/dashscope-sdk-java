// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import java.util.Collections;
import java.util.List;

/**
 * One page of {@code /models/limits}; {@link #getTotalCount()} is the filtered total. Traversal
 * ({@code hasNextPage}/{@code nextPage}/{@code iterPages}) comes from {@link CatalogPage}.
 */
public final class QuotaList extends CatalogPage<ModelQuota, QuotaList> {
  private final List<ModelQuota> quotas;

  public QuotaList(int pageNo, int pageSize, int totalCount, List<ModelQuota> quotas) {
    super(pageNo, pageSize, totalCount);
    this.quotas = quotas == null ? Collections.emptyList() : Collections.unmodifiableList(quotas);
  }

  public List<ModelQuota> getQuotas() {
    return quotas;
  }

  @Override
  public List<ModelQuota> getItems() {
    return quotas;
  }
}
