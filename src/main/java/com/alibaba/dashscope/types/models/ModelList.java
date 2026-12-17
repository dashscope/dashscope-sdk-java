// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import java.util.Collections;
import java.util.List;

/**
 * Server-side filtered catalog page; {@link #getTotalCount()} is the filtered total. Traversal
 * ({@code hasNextPage}/{@code nextPage}/{@code iterPages}) comes from {@link CatalogPage}.
 */
public final class ModelList extends CatalogPage<Model, ModelList> {
  private final List<Model> models;

  public ModelList(int pageNo, int pageSize, int totalCount, List<Model> models) {
    super(pageNo, pageSize, totalCount);
    this.models = models == null ? Collections.emptyList() : Collections.unmodifiableList(models);
  }

  public List<Model> getModels() {
    return models;
  }

  @Override
  public List<Model> getItems() {
    return models;
  }
}
