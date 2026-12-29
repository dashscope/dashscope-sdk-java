// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/** One page of subscription shared packages ({@code ListSubscriptionSharedPackages}). */
public final class SharedPackagePage extends OffsetPage<SharedPackage, SharedPackagePage> {
  @JsonProperty("packages")
  private List<SharedPackage> packages = new ArrayList<>();

  private SharedPackagePage() {}

  public List<SharedPackage> getPackages() {
    return packages;
  }

  @Override
  public List<SharedPackage> getItems() {
    return packages;
  }
}
