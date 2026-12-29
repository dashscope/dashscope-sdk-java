// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

/**
 * {@code tokenPlan()} resource: account detail, organization members, subscription seats and shared
 * packages. The tokenplan ops answer PascalCase envelopes and offset pagination, unlike the
 * modelstudio token lists.
 */
public final class TokenPlanService extends ManagementResource {
  private final TokenPlanAccountService account;
  private final OrgMembersService members;
  private final SeatsService seats;
  private final SubscriptionService subscription;
  private final SharedPackagesService sharedPackages;

  public TokenPlanService(ManagementTransport transport) {
    super(transport);
    this.account = new TokenPlanAccountService(transport);
    this.members = new OrgMembersService(transport);
    this.seats = new SeatsService(transport);
    this.subscription = new SubscriptionService(transport);
    this.sharedPackages = new SharedPackagesService(transport);
  }

  /** Account detail and org memberships (GetTokenPlanAccountDetail). */
  public TokenPlanAccountService account() {
    return account;
  }

  /** Organization members, offset-paginated (ListOrganizationMembers). */
  public OrgMembersService members() {
    return members;
  }

  /** Subscription seat details and seat statistics. */
  public SeatsService seats() {
    return seats;
  }

  /** Subscription seat totals and remaining credits (GetSubscriptionStats). */
  public SubscriptionService subscription() {
    return subscription;
  }

  /** Shared token packages, offset-paginated (ListSubscriptionSharedPackages). */
  public SharedPackagesService sharedPackages() {
    return sharedPackages;
  }
}
