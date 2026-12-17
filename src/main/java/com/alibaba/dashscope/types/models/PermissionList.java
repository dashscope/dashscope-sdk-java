// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.models;

import java.util.Collections;
import java.util.List;

/**
 * One page of {@code /models/permissions}; {@link #getTotalCount()} is the filtered total.
 * Traversal ({@code hasNextPage}/{@code nextPage}/{@code iterPages}) comes from {@link
 * CatalogPage}.
 */
public final class PermissionList extends CatalogPage<ModelPermission, PermissionList> {
  private final List<ModelPermission> permissions;

  public PermissionList(
      int pageNo, int pageSize, int totalCount, List<ModelPermission> permissions) {
    super(pageNo, pageSize, totalCount);
    this.permissions =
        permissions == null ? Collections.emptyList() : Collections.unmodifiableList(permissions);
  }

  public List<ModelPermission> getPermissions() {
    return permissions;
  }

  @Override
  public List<ModelPermission> getItems() {
    return permissions;
  }
}
