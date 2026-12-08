// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.transport.JsonSupport;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Atomic read-op registry for the management surface (design §4.1). Only the 14 read ops needed by
 * the workspaces / apiKeys / billing / tokenPlan resources are coded here. The other 24 ops of
 * ModelStudio/2026-02-10 — 21 writes plus 3 out-of-scope reads — are deliberately absent and
 * catalogued as high-risk / deferred in the milestone doc.
 *
 * <p>Each {@link OpSpec} records the wire contract: HTTP method, ROA path template, and every
 * parameter's Java name, wire name, serialization kind and location. Array parameters carry the
 * metadata's style — {@link Kind#JSON} (a compact JSON string) for providers / capabilities /
 * features / groupBy and the billing objects, {@link Kind#FLAT} ({@code .N} expansion) for
 * StatusList and the model-permission filter object.
 */
public final class ManagementOps {
  private ManagementOps() {}

  /** Parameter serialization style. */
  public enum Kind {
    SCALAR,
    BOOL,
    JSON,
    FLAT
  }

  /** Parameter location. */
  public enum Location {
    QUERY,
    PATH
  }

  /** Response pagination style. */
  public enum Pagination {
    NONE,
    TOKEN,
    PAGE
  }

  /** One operation parameter's Java-name → wire mapping. */
  public static final class Param {
    private final String name;
    private final String wire;
    private final Kind kind;
    private final Location location;
    private final boolean required;

    Param(String name, String wire, Kind kind, Location location, boolean required) {
      this.name = name;
      this.wire = wire;
      this.kind = kind;
      this.location = location;
      this.required = required;
    }

    public String getName() {
      return name;
    }

    public String getWire() {
      return wire;
    }

    public Kind getKind() {
      return kind;
    }

    public Location getLocation() {
      return location;
    }

    public boolean isRequired() {
      return required;
    }
  }

  /** A read op's wire contract and response payload location. */
  public static final class OpSpec {
    private final String action;
    private final String method;
    private final String path;
    private final List<Param> params;
    private final String dataField;
    private final Pagination pagination;

    OpSpec(
        String action,
        String method,
        String path,
        List<Param> params,
        String dataField,
        Pagination pagination) {
      this.action = action;
      this.method = method;
      this.path = path;
      this.params = Collections.unmodifiableList(new ArrayList<>(params));
      this.dataField = dataField;
      this.pagination = pagination;
    }

    public String getAction() {
      return action;
    }

    public String getMethod() {
      return method;
    }

    public String getPath() {
      return path;
    }

    public List<Param> getParams() {
      return params;
    }

    /** Response key holding the payload; null means the whole body. */
    public String getDataField() {
      return dataField;
    }

    public Pagination getPagination() {
      return pagination;
    }
  }

  /** A built wire request: method, substituted path and serialized query. */
  public static final class OpRequest {
    private final String method;
    private final String path;
    private final Map<String, Object> query;

    OpRequest(String method, String path, Map<String, Object> query) {
      this.method = method;
      this.path = path;
      this.query = query;
    }

    public String getMethod() {
      return method;
    }

    public String getPath() {
      return path;
    }

    public Map<String, Object> getQuery() {
      return query;
    }
  }

  private static Param p(String name, String wire) {
    return new Param(name, wire, Kind.SCALAR, Location.QUERY, false);
  }

  private static Param p(String name, String wire, Kind kind) {
    return new Param(name, wire, kind, Location.QUERY, false);
  }

  private static final Param NEXT_TOKEN = p("nextToken", "nextToken");
  private static final Param MAX_RESULTS = p("maxResults", "maxResults");
  private static final Param WORKSPACE_ID = p("workspaceId", "workspaceId");

  private static final Map<String, OpSpec> READ_OPS = new LinkedHashMap<>();

  private static void register(OpSpec spec) {
    READ_OPS.put(spec.getAction(), spec);
  }

  static {
    register(
        new OpSpec(
            "ListWorkspaces",
            "GET",
            "/modelstudio/workspaces",
            Arrays.asList(
                NEXT_TOKEN, MAX_RESULTS, p("workspaceName", "workspaceName"), WORKSPACE_ID),
            "workspaces",
            Pagination.TOKEN));
    register(
        new OpSpec(
            "ListModels",
            "GET",
            "/modelstudio/models",
            Arrays.asList(
                p("providers", "providers", Kind.JSON),
                p("capabilities", "capabilities", Kind.JSON),
                p("features", "features", Kind.JSON),
                p("language", "language"),
                p("contextWindow", "contextWindow"),
                p("name", "name"),
                p("model", "model"),
                NEXT_TOKEN,
                MAX_RESULTS),
            "models",
            Pagination.TOKEN));
    register(
        new OpSpec(
            "ListModelLimits",
            "GET",
            "/modelstudio/models/limits",
            Arrays.asList(
                NEXT_TOKEN, MAX_RESULTS, WORKSPACE_ID, p("name", "name"), p("model", "model")),
            "limits",
            Pagination.TOKEN));
    register(
        new OpSpec(
            "ListModelPermissions",
            "GET",
            "/modelstudio/models/permissions",
            Arrays.asList(
                new Param("workspaceId", "workspaceId", Kind.SCALAR, Location.QUERY, true),
                MAX_RESULTS,
                NEXT_TOKEN,
                p("authorizationScope", "authorizationScope"),
                p("modelAction", "modelAction"),
                p("filter", "filter", Kind.FLAT)),
            "list",
            Pagination.TOKEN));
    register(
        new OpSpec(
            "ListApiKeys",
            "GET",
            "/modelstudio/apikeys",
            Arrays.asList(
                NEXT_TOKEN,
                MAX_RESULTS,
                WORKSPACE_ID,
                p("apiKeyId", "apiKeyId"),
                p("description", "description"),
                p("orderBy", "orderBy"),
                p("order", "order")),
            "apiKeys",
            Pagination.TOKEN));
    register(
        new OpSpec(
            "GetApiKey",
            "GET",
            "/modelstudio/apikeys/{apiKeyId}",
            Collections.singletonList(
                new Param("apiKeyId", "apiKeyId", Kind.SCALAR, Location.PATH, true)),
            "apiKey",
            Pagination.NONE));
    register(
        new OpSpec(
            "GetBillingOverview",
            "GET",
            "/modelstudio/billing/overview",
            Arrays.asList(
                p("billMonth", "billMonth"),
                p("groupBy", "groupBy", Kind.JSON),
                p("filter", "filter", Kind.JSON),
                p("topNum", "topNum"),
                p("zeroFilter", "zeroFilter", Kind.BOOL),
                p("regionId", "regionId"),
                p("locale", "locale"),
                p("granularity", "granularity"),
                p("timePeriod", "timePeriod", Kind.JSON)),
            "data",
            Pagination.NONE));
    register(
        new OpSpec(
            "GetBillingTrend",
            "GET",
            "/modelstudio/billing/trend",
            Arrays.asList(
                p("granularity", "granularity"),
                p("timePeriod", "timePeriod", Kind.JSON),
                p("groupBy", "groupBy", Kind.JSON),
                p("filter", "filter", Kind.JSON),
                p("topNum", "topNum"),
                p("zeroFilter", "zeroFilter", Kind.BOOL),
                p("includeHistoryPeriod", "includeHistoryPeriod", Kind.BOOL),
                p("regionId", "regionId"),
                p("locale", "locale")),
            "data",
            Pagination.NONE));
    register(
        new OpSpec(
            "GetTokenPlanAccountDetail",
            "GET",
            "/tokenplan/account",
            Collections.emptyList(),
            "Data",
            Pagination.NONE));
    register(
        new OpSpec(
            "ListOrganizationMembers",
            "GET",
            "/tokenplan/organization/members",
            Arrays.asList(
                p("name", "Name"),
                p("status", "Status"),
                p("hasSeat", "HasSeat", Kind.BOOL),
                p("pageNum", "PageNum"),
                p("pageSize", "PageSize")),
            "Data",
            Pagination.PAGE));
    register(
        new OpSpec(
            "GetSubscriptionSeatDetails",
            "GET",
            "/tokenplan/subscription/seat-detail",
            Arrays.asList(
                p("pageNo", "PageNo"),
                p("pageSize", "PageSize"),
                p("statusList", "StatusList", Kind.FLAT),
                p("seatId", "SeatId"),
                p("seatType", "SeatType"),
                p("queryAssigned", "QueryAssigned", Kind.BOOL)),
            "Data",
            Pagination.PAGE));
    register(
        new OpSpec(
            "GetOrganizationMemberSeatStats",
            "GET",
            "/tokenplan/organization/member-seat-stats",
            Collections.emptyList(),
            null,
            Pagination.NONE));
    register(
        new OpSpec(
            "GetSubscriptionStats",
            "GET",
            "/tokenplan/subscription/stats",
            Collections.emptyList(),
            "Data",
            Pagination.NONE));
    register(
        new OpSpec(
            "ListSubscriptionSharedPackages",
            "GET",
            "/tokenplan/subscription/shared-packages",
            Arrays.asList(
                p("pageNo", "PageNo"),
                p("pageSize", "PageSize"),
                p("statusList", "StatusList", Kind.FLAT)),
            "Data",
            Pagination.PAGE));
  }

  /** The registered read ops, keyed by action name. */
  public static Map<String, OpSpec> readOps() {
    return Collections.unmodifiableMap(READ_OPS);
  }

  public static OpSpec spec(String action) {
    OpSpec spec = READ_OPS.get(action);
    if (spec == null) {
      throw new IllegalArgumentException("unknown management action: " + action);
    }
    return spec;
  }

  /**
   * Map Java-name call values to a wire {@code (method, path, query)}. Path parameters are
   * substituted raw (the signer encodes the whole path exactly once); a path value containing
   * {@code '/'} is rejected pre-flight because path encoding keeps slashes and would let the id
   * rewrite the route. Null values are omitted; a missing required parameter or an unknown name
   * raises {@link IllegalArgumentException} so a typo fails loudly rather than silently dropping a
   * filter.
   */
  public static OpRequest build(String action, Map<String, ?> values) {
    OpSpec spec = spec(action);
    Map<String, Object> safeValues =
        values == null ? Collections.emptyMap() : new LinkedHashMap<>(values);
    TreeSet<String> known = new TreeSet<>();
    for (Param param : spec.getParams()) {
      known.add(param.getName());
    }
    TreeSet<String> unknown = new TreeSet<>(safeValues.keySet());
    unknown.removeAll(known);
    if (!unknown.isEmpty()) {
      throw new IllegalArgumentException("unexpected parameter(s) for " + action + ": " + unknown);
    }
    String path = spec.getPath();
    Map<String, Object> query = new LinkedHashMap<>();
    for (Param param : spec.getParams()) {
      Object value = safeValues.get(param.getName());
      if (value == null) {
        if (param.isRequired()) {
          throw new IllegalArgumentException(action + " requires '" + param.getName() + "'");
        }
        continue;
      }
      if (param.getLocation() == Location.PATH) {
        path = path.replace("{" + param.getWire() + "}", validatePathValue(action, param, value));
      } else {
        query.put(param.getWire(), serialize(value, param.getKind()));
      }
    }
    return new OpRequest(spec.getMethod(), path, query);
  }

  private static String validatePathValue(String action, Param param, Object value) {
    String text = String.valueOf(value);
    if (text.trim().isEmpty()) {
      throw new IllegalArgumentException(
          action + " requires a non-blank '" + param.getName() + "'");
    }
    if (text.indexOf('/') >= 0) {
      // encodePath keeps '/' safe, so a slash-bearing id would escape its path segment.
      throw new IllegalArgumentException(
          "invalid " + param.getName() + " for " + action + ": '/' is not allowed in a path id");
    }
    return text;
  }

  private static Object serialize(Object value, Kind kind) {
    if (kind == Kind.BOOL) {
      return Boolean.TRUE.equals(value) ? "true" : "false";
    }
    if (kind == Kind.JSON) {
      try {
        // Jackson writes compact JSON and keeps non-ASCII verbatim (ensure_ascii=False parity).
        return JsonSupport.mapper().writeValueAsString(value);
      } catch (JsonProcessingException e) {
        throw new IllegalArgumentException(
            "parameter is not JSON-serializable: " + e.getMessage(), e);
      }
    }
    return value;
  }
}
