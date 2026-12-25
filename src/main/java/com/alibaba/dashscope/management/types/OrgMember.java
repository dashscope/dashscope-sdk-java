// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * One organization member. {@code MaskedApiKey} is already masked server-side and stays a plain
 * string (unlike {@link ApiKey#getApiKeyValue()}).
 */
public final class OrgMember {
  @JsonProperty("AccountId")
  private String accountId;

  @JsonProperty("AccountName")
  private String accountName;

  @JsonProperty("AccountBizId")
  private String accountBizId;

  @JsonProperty("Email")
  private String email;

  @JsonProperty("OrgId")
  private String orgId;

  @JsonProperty("Status")
  private String status;

  @JsonProperty("Roles")
  private List<String> roles = new ArrayList<>();

  @JsonProperty("GmtCreate")
  private Object gmtCreate;

  @JsonProperty("SeatId")
  private String seatId;

  @JsonProperty("SpecType")
  private String specType;

  @JsonProperty("ApiKeyId")
  private Object apiKeyId;

  @JsonProperty("MaskedApiKey")
  private String maskedApiKey;

  @JsonProperty("PackLimitInfo")
  private Object packLimitInfo;

  @JsonProperty("SubscriptionInfo")
  private Object subscriptionInfo;

  private OrgMember() {}

  public String getAccountId() {
    return accountId;
  }

  public String getAccountName() {
    return accountName;
  }

  public String getAccountBizId() {
    return accountBizId;
  }

  public String getEmail() {
    return email;
  }

  public String getOrgId() {
    return orgId;
  }

  public String getStatus() {
    return status;
  }

  public List<String> getRoles() {
    return roles;
  }

  public Object getGmtCreate() {
    return gmtCreate;
  }

  public String getSeatId() {
    return seatId;
  }

  public String getSpecType() {
    return specType;
  }

  public Object getApiKeyId() {
    return apiKeyId;
  }

  public String getMaskedApiKey() {
    return maskedApiKey;
  }

  public Object getPackLimitInfo() {
    return packLimitInfo;
  }

  public Object getSubscriptionInfo() {
    return subscriptionInfo;
  }
}
