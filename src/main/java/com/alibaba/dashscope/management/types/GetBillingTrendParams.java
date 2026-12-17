// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management.types;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Filters for {@code billing().trend} (GetBillingTrend); objects ride the wire as JSON. */
public final class GetBillingTrendParams {
  private final String granularity;
  private final Map<String, Object> timePeriod;
  private final List<String> groupBy;
  private final Map<String, Object> filter;
  private final Integer topNum;
  private final Boolean zeroFilter;
  private final Boolean includeHistoryPeriod;
  private final String regionId;
  private final String locale;

  private GetBillingTrendParams(Builder builder) {
    this.granularity = builder.granularity;
    this.timePeriod = builder.timePeriod;
    this.groupBy = builder.groupBy;
    this.filter = builder.filter;
    this.topNum = builder.topNum;
    this.zeroFilter = builder.zeroFilter;
    this.includeHistoryPeriod = builder.includeHistoryPeriod;
    this.regionId = builder.regionId;
    this.locale = builder.locale;
  }

  public static Builder builder() {
    return new Builder();
  }

  public Builder toBuilder() {
    return builder()
        .granularity(granularity)
        .timePeriod(timePeriod)
        .groupBy(groupBy)
        .filter(filter)
        .topNum(topNum)
        .zeroFilter(zeroFilter)
        .includeHistoryPeriod(includeHistoryPeriod)
        .regionId(regionId)
        .locale(locale);
  }

  public String getGranularity() {
    return granularity;
  }

  public Map<String, Object> getTimePeriod() {
    return timePeriod;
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

  public Boolean getIncludeHistoryPeriod() {
    return includeHistoryPeriod;
  }

  public String getRegionId() {
    return regionId;
  }

  public String getLocale() {
    return locale;
  }

  /** Java-name call values for the op registry; nulls are omitted there. SDK-internal. */
  public Map<String, Object> toParamMap() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("granularity", granularity);
    values.put("timePeriod", timePeriod);
    values.put("groupBy", groupBy);
    values.put("filter", filter);
    values.put("topNum", topNum);
    values.put("zeroFilter", zeroFilter);
    values.put("includeHistoryPeriod", includeHistoryPeriod);
    values.put("regionId", regionId);
    values.put("locale", locale);
    return values;
  }

  public static final class Builder {
    private String granularity;
    private Map<String, Object> timePeriod;
    private List<String> groupBy;
    private Map<String, Object> filter;
    private Integer topNum;
    private Boolean zeroFilter;
    private Boolean includeHistoryPeriod;
    private String regionId;
    private String locale;

    public Builder granularity(String granularity) {
      this.granularity = granularity;
      return this;
    }

    public Builder timePeriod(Map<String, Object> timePeriod) {
      this.timePeriod = timePeriod;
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

    public Builder includeHistoryPeriod(Boolean includeHistoryPeriod) {
      this.includeHistoryPeriod = includeHistoryPeriod;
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

    public GetBillingTrendParams build() {
      return new GetBillingTrendParams(this);
    }
  }
}
