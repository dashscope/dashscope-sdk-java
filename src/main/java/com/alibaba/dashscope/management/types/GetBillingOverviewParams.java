// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Filters for {@code billing().overview} (GetBillingOverview); objects ride the wire as JSON. */
public final class GetBillingOverviewParams {
  private final String billMonth;
  private final List<String> groupBy;
  private final Map<String, Object> filter;
  private final Integer topNum;
  private final Boolean zeroFilter;
  private final String regionId;
  private final String locale;
  private final String granularity;
  private final Map<String, Object> timePeriod;

  private GetBillingOverviewParams(Builder builder) {
    this.billMonth = builder.billMonth;
    this.groupBy = builder.groupBy;
    this.filter = builder.filter;
    this.topNum = builder.topNum;
    this.zeroFilter = builder.zeroFilter;
    this.regionId = builder.regionId;
    this.locale = builder.locale;
    this.granularity = builder.granularity;
    this.timePeriod = builder.timePeriod;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .billMonth(billMonth)
        .groupBy(groupBy)
        .filter(filter)
        .topNum(topNum)
        .zeroFilter(zeroFilter)
        .regionId(regionId)
        .locale(locale)
        .granularity(granularity)
        .timePeriod(timePeriod);
  }

  public String getBillMonth() {
    return billMonth;
  }

  public List<String> getGroupBy() {
    return groupBy;
  }

  public Map<String, Object> getFilter() {
    return filter;
  }

  public Integer getTopNum() {
    return topNum;
  }

  public Boolean getZeroFilter() {
    return zeroFilter;
  }

  public String getRegionId() {
    return regionId;
  }

  public String getLocale() {
    return locale;
  }

  public String getGranularity() {
    return granularity;
  }

  public Map<String, Object> getTimePeriod() {
    return timePeriod;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("billMonth", billMonth);
    values.put("groupBy", groupBy);
    values.put("filter", filter);
    values.put("topNum", topNum);
    values.put("zeroFilter", zeroFilter);
    values.put("regionId", regionId);
    values.put("locale", locale);
    values.put("granularity", granularity);
    values.put("timePeriod", timePeriod);
    return values;
  }

  public static final class Builder {
    private String billMonth;
    private List<String> groupBy;
    private Map<String, Object> filter;
    private Integer topNum;
    private Boolean zeroFilter;
    private String regionId;
    private String locale;
    private String granularity;
    private Map<String, Object> timePeriod;

    public Builder billMonth(String billMonth) {
      this.billMonth = billMonth;
      return this;
    }

    public Builder groupBy(List<String> groupBy) {
      this.groupBy = groupBy;
      return this;
    }

    public Builder filter(Map<String, Object> filter) {
      this.filter = filter;
      return this;
    }

    public Builder topNum(Integer topNum) {
      this.topNum = topNum;
      return this;
    }

    public Builder zeroFilter(Boolean zeroFilter) {
      this.zeroFilter = zeroFilter;
      return this;
    }

    public Builder regionId(String regionId) {
      this.regionId = regionId;
      return this;
    }

    public Builder locale(String locale) {
      this.locale = locale;
      return this;
    }

    public Builder granularity(String granularity) {
      this.granularity = granularity;
      return this;
    }

    public Builder timePeriod(Map<String, Object> timePeriod) {
      this.timePeriod = timePeriod;
      return this;
    }

    public GetBillingOverviewParams build() {
      return new GetBillingOverviewParams(this);
    }
  }
}
