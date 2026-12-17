// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.util.concurrent.Executor;

/** Async variant of {@link TokenPlanService}: the same sub-resource tree. */
public final class TokenPlanAsyncService {
  private final TokenPlanAccountAsyncService account;
  private final OrgMembersAsyncService members;
  private final SeatsAsyncService seats;
  private final SubscriptionAsyncService subscription;
  private final SharedPackagesAsyncService sharedPackages;

  public TokenPlanAsyncService(TokenPlanService sync, Executor executor) {
    this.account = new TokenPlanAccountAsyncService(sync.account(), executor);
    this.members = new OrgMembersAsyncService(sync.members(), executor);
    this.seats = new SeatsAsyncService(sync.seats(), executor);
    this.subscription = new SubscriptionAsyncService(sync.subscription(), executor);
    this.sharedPackages = new SharedPackagesAsyncService(sync.sharedPackages(), executor);
  }

  public TokenPlanAccountAsyncService account() {
    return account;
  }

  public OrgMembersAsyncService members() {
    return members;
  }

  public SeatsAsyncService seats() {
    return seats;
  }

  public SubscriptionAsyncService subscription() {
    return subscription;
  }

  public SharedPackagesAsyncService sharedPackages() {
    return sharedPackages;
  }
}
