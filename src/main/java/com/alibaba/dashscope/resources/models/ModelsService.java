// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.QueryParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;
import com.alibaba.dashscope.types.models.ModelsListParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * {@code models} resource: list/get over {@code /models} with server-side filtering. Array filters
 * ride the wire as repeated query keys; the singular {@code provider} is folded into {@code
 * providers} (deduplicated). Each returned model is stamped with the SDK's query context ({@code
 * served_region} / {@code workspace}); {@code service_site} keeps the wire value when present and
 * falls back to the requested filter otherwise.
 */
public final class ModelsService {
  static final String BASE_PATH = "/models";
  static final String MODULE = "models";

  // Gateway wire code for an unknown model; routes through the Errors crosswalk
  // (Model.NotExist -> RESOURCE_NOT_FOUND -> NotFoundException).
  private static final String WIRE_MODEL_NOT_EXIST = "Model.NotExist";

  private final HttpTransport transport;
  private final ModelLimitsService limits;
  private final ModelPermissionsService permissions;
  private final CatalogCache catalogCache = new CatalogCache();

  public ModelsService(HttpTransport transport) {
    this.transport = transport;
    this.limits = new ModelLimitsService(transport);
    this.permissions = new ModelPermissionsService(transport);
  }

  /** Read-only rate-limit quotas ({@code /models/limits}). */
  public ModelLimitsService limits() {
    return limits;
  }

  /** Read-only authorization flags ({@code /models/permissions}). */
  public ModelPermissionsService permissions() {
    return permissions;
  }

  public ModelList list(int pageNo, int pageSize) {
    return list(pageNo, pageSize, null, RequestOptions.NONE);
  }

  public ModelList list(int pageNo, int pageSize, String provider, RequestOptions options) {
    return list(
        ModelsListParams.builder().pageNo(pageNo).pageSize(pageSize).provider(provider).build(),
        options);
  }

  public ModelList list(ModelsListParams params) {
    return list(params, RequestOptions.NONE);
  }

  public ModelList list(ModelsListParams params, RequestOptions options) {
    return list(params, false, options);
  }

  public ModelList list(ModelsListParams params, boolean refresh, RequestOptions options) {
    ModelsListParams p = params != null ? params : ModelsListParams.builder().build();
    int pageNo = p.getPageNo() == null ? 1 : p.getPageNo();
    int pageSize = p.getPageSize() == null ? 10 : p.getPageSize();
    ResponseEnvelope envelope = catalogGet(buildListQuery(p, pageNo, pageSize), refresh, options);
    ModelList result =
        parseList(
            envelope.getBody(),
            transport.config().getRegion(),
            effectiveWorkspace(options),
            p.getServiceSite());
    result.bindPagination(
        (no, size) -> list(p.toBuilder().pageNo(no).pageSize(size).build(), refresh, options),
        pageNo,
        pageSize);
    fillEnvelope(result, envelope);
    return result;
  }

  public Model get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public Model get(String model, RequestOptions options) {
    return get(model, false, options);
  }

  public Model get(String model, boolean refresh, RequestOptions options) {
    requireModelId(model);
    // Server filters by model name via query params.
    ResponseEnvelope envelope = catalogGet(probeQuery(model), refresh, options);
    String region = transport.config().getRegion();
    String workspace = effectiveWorkspace(options);
    List<Model> models = parseModels(envelope.getBody(), region, workspace);
    if (models.isEmpty()) {
      if (transport.config().isRaiseOnError()) {
        throw Errors.fromBusinessCode(
            WIRE_MODEL_NOT_EXIST,
            "Model '" + model + "' not found",
            JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
            JsonSupport.toPlainValue(envelope.getBody()),
            envelope.getHeaders());
      }
      // Lenient mode still reports the query context on the empty model.
      Model empty = stampModel(JsonSupport.mapper().createObjectNode(), region, workspace, null);
      fillEnvelope(empty, envelope);
      return empty;
    }
    Model result = models.get(0);
    fillEnvelope(result, envelope);
    return result;
  }

  /** Lazy walk over every matching model; pages are fetched on demand, filters ride every page. */
  public Iterator<Model> iter(ModelsListParams params) {
    return iter(params, RequestOptions.NONE);
  }

  public Iterator<Model> iter(ModelsListParams params, RequestOptions options) {
    return iter(params, false, options);
  }

  public Iterator<Model> iter(ModelsListParams params, boolean refresh, RequestOptions options) {
    ModelsListParams p = params != null ? params : ModelsListParams.builder().build();
    ModelList first =
        list(
            p.toBuilder()
                .pageNo(1)
                .pageSize(p.getPageSize() == null ? 100 : p.getPageSize())
                .build(),
            refresh,
            options);
    return new Iterator<Model>() {
      private ModelList page = first;
      private Iterator<Model> current = first.getModels().iterator();

      @Override
      public boolean hasNext() {
        while (!current.hasNext()) {
          if (page == null) {
            return false;
          }
          page = page.nextPage();
          if (page == null) {
            return false;
          }
          current = page.getModels().iterator();
        }
        return true;
      }

      @Override
      public Model next() {
        if (!hasNext()) {
          throw new NoSuchElementException();
        }
        return current.next();
      }
    };
  }

  /** Every matching model across all pages, walked sequentially. */
  public List<Model> listAll(ModelsListParams params) {
    return listAll(params, RequestOptions.NONE);
  }

  public List<Model> listAll(ModelsListParams params, RequestOptions options) {
    return listAll(params, false, options);
  }

  public List<Model> listAll(ModelsListParams params, boolean refresh, RequestOptions options) {
    List<Model> all = new ArrayList<>();
    Iterator<Model> it = iter(params, refresh, options);
    while (it.hasNext()) {
      all.add(it.next());
    }
    return all;
  }

  /** Whether the catalog serves this model; probe failures throw even in lenient mode. */
  public boolean isAvailable(String model) {
    return isAvailable(model, RequestOptions.NONE);
  }

  public boolean isAvailable(String model, RequestOptions options) {
    return isAvailable(model, false, options);
  }

  public boolean isAvailable(String model, boolean refresh, RequestOptions options) {
    requireModelId(model);
    ResponseEnvelope envelope = catalogGet(probeQuery(model), refresh, options);
    checkProbe(envelope);
    return !parseModels(
            envelope.getBody(), transport.config().getRegion(), effectiveWorkspace(options))
        .isEmpty();
  }

  /**
   * One catalog read for cross-region discovery: null when the catalog has no entry, the stamped
   * model otherwise; probe failures throw even in lenient mode.
   */
  public Model findCatalogModel(String model, Duration timeout, boolean refresh) {
    requireModelId(model);
    RequestOptions options =
        timeout == null ? RequestOptions.NONE : RequestOptions.builder().timeout(timeout).build();
    ResponseEnvelope envelope = catalogGet(probeQuery(model), refresh, options);
    checkProbe(envelope);
    List<Model> models =
        parseModels(
            envelope.getBody(), transport.config().getRegion(), effectiveWorkspace(options));
    if (models.isEmpty()) {
      return null;
    }
    Model result = models.get(0);
    fillEnvelope(result, envelope);
    return result;
  }

  private static QueryParams probeQuery(String model) {
    return QueryParams.create().add("model", model).add("page_no", "1").add("page_size", "1");
  }

  /** Validates a model id before it reaches the wire; returns the original value. */
  static String requireModelId(String model) {
    if (model == null || model.trim().isEmpty()) {
      throw new IllegalArgumentException("model must be a non-empty model id");
    }
    return model;
  }

  /**
   * Probe guard: a probe must throw on failure even in lenient mode. Non-2xx maps through the
   * status crosswalk; a 2xx carrying a business error code maps through the business crosswalk.
   */
  static void checkProbe(ResponseEnvelope envelope) {
    int status = envelope.getStatusCode();
    if (status < 200 || status >= 300) {
      throw Errors.fromStatus(
          status,
          JsonSupport.errorCode(envelope.getBody()),
          JsonSupport.errorMessage(envelope.getBody()),
          JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
          JsonSupport.toPlainValue(envelope.getBody()),
          envelope.getHeaders());
    }
    String code = JsonSupport.errorCode(envelope.getBody());
    if (code != null) {
      throw Errors.fromBusinessCode(
          code,
          JsonSupport.errorMessage(envelope.getBody()),
          JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
          JsonSupport.toPlainValue(envelope.getBody()),
          envelope.getHeaders());
    }
  }

  /**
   * Single seam for catalog GETs, wrapped by the short-TTL catalog cache. {@code refresh} skips the
   * lookup but still stores the fresh response. Injected HTTP clients and extra headers bypass the
   * cache entirely; only successful envelopes are stored.
   */
  ResponseEnvelope catalogGet(QueryParams query, boolean refresh, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    boolean cacheable = transport.config().getHttpClient() == null && opts.getHeaders().isEmpty();
    String effApiKey = opts.getApiKey() != null ? opts.getApiKey() : transport.config().getApiKey();
    String effWorkspace =
        opts.getWorkspace() != null ? opts.getWorkspace() : transport.config().getWorkspace();
    String key = CatalogCache.key(transport.config(), query, effApiKey, effWorkspace);
    if (cacheable && !refresh) {
      ResponseEnvelope cached = catalogCache.get(key);
      if (cached != null) {
        return cached;
      }
    }
    ResponseEnvelope envelope = transport.executeGetWithQueryParams(BASE_PATH, query, MODULE, opts);
    if (cacheable
        && envelope.getStatusCode() >= 200
        && envelope.getStatusCode() < 300
        && JsonSupport.errorCode(envelope.getBody()) == null) {
      catalogCache.put(key, envelope);
    }
    return envelope;
  }

  // Query build order is the wire order: page_no/page_size -> providers -> scalars -> arrays.
  static QueryParams buildListQuery(ModelsListParams p, int pageNo, int pageSize) {
    QueryParams q =
        QueryParams.create()
            .add("page_no", String.valueOf(pageNo))
            .add("page_size", String.valueOf(pageSize));
    List<String> providers =
        p.getProviders() == null ? new ArrayList<>() : new ArrayList<>(p.getProviders());
    if (p.getProvider() != null
        && !p.getProvider().isEmpty()
        && !providers.contains(p.getProvider())) {
      providers.add(p.getProvider());
    }
    if (!providers.isEmpty()) {
      q.add("providers", providers);
    }
    if (p.getName() != null) {
      q.add("name", p.getName());
    }
    if (p.getModel() != null) {
      q.add("model", p.getModel());
    }
    if (p.getLanguage() != null) {
      q.add("language", p.getLanguage());
    }
    if (p.getContextWindow() != null) {
      q.add("context_window", String.valueOf(p.getContextWindow()));
    }
    if (p.getServiceSite() != null) {
      q.add("service_site", p.getServiceSite());
    }
    addIfPresent(q, "inference_providers", p.getInferenceProviders());
    addIfPresent(q, "capabilities", p.getCapabilities());
    addIfPresent(q, "features", p.getFeatures());
    addIfPresent(q, "supports", p.getSupports());
    addIfPresent(q, "deployment_methods", p.getDeploymentMethods());
    addIfPresent(q, "deployment_ptu_service_tiers", p.getDeploymentPtuServiceTiers());
    return q;
  }

  private static void addIfPresent(QueryParams q, String key, List<String> values) {
    if (values != null && !values.isEmpty()) {
      q.add(key, values);
    }
  }

  private String effectiveWorkspace(RequestOptions options) {
    // Same null tolerance as the transport: v3.0 callers may pass null options.
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    return opts.getWorkspace() != null ? opts.getWorkspace() : transport.config().getWorkspace();
  }

  // The native envelope nests its page under "output"; "data" stays accepted for gateways that
  // re-wrap the page OpenAI-style.
  private static JsonNode dataOf(JsonNode body) {
    if (body == null) {
      return null;
    }
    JsonNode output = body.get("output");
    return output != null ? output : body.get("data");
  }

  private static ModelList parseList(
      JsonNode body, String region, String workspace, String serviceSiteFilter) {
    JsonNode data = dataOf(body);
    if (data != null && data.isObject()) {
      List<Model> models = convertModels(modelArray(data), region, workspace, serviceSiteFilter);
      JsonNode total = data.get("total");
      boolean totalUnknown = total == null || !total.isNumber();
      ModelList page =
          new ModelList(
              intOr(data.get("page_no"), 1),
              intOr(data.get("page_size"), 10),
              totalUnknown ? models.size() : total.asInt(),
              models);
      if (totalUnknown) {
        page.markTotalUnknown();
      }
      return page;
    }
    if (data != null && data.isArray()) {
      // A bare array is the whole catalog in one terminal page: no continuation even when the
      // array outgrows the requested page size.
      List<Model> models = convertModels(modelArray(data), region, workspace, serviceSiteFilter);
      return new ModelList(1, Math.max(models.size(), 1), models.size(), models).markTerminal();
    }
    return new ModelList(1, 10, 0, null);
  }

  private static List<Model> parseModels(JsonNode body, String region, String workspace) {
    return convertModels(modelArray(dataOf(body)), region, workspace, null);
  }

  private static JsonNode modelArray(JsonNode data) {
    return data != null && data.isObject() ? data.get("models") : data;
  }

  private static List<Model> convertModels(
      JsonNode array, String region, String workspace, String serviceSiteFilter) {
    List<Model> models = new ArrayList<>();
    if (array != null && array.isArray()) {
      for (JsonNode item : array) {
        // Same leniency as the meta sub-resources: only object elements become models.
        if (!item.isObject()) {
          continue;
        }
        models.add(stampModel(item, region, workspace, serviceSiteFilter));
      }
    }
    return models;
  }

  // Stamps the SDK's query context onto a copy of the wire item: served_region/workspace are
  // SDK-authoritative (overwrite any echo); service_site keeps the wire value when present.
  private static Model stampModel(
      JsonNode item, String region, String workspace, String serviceSiteFilter) {
    if (!item.isObject()) {
      return JsonSupport.mapper().convertValue(item, Model.class);
    }
    ObjectNode node = ((ObjectNode) item).deepCopy();
    node.put("served_region", region);
    if (workspace != null) {
      node.put("workspace", workspace);
    } else {
      node.putNull("workspace");
    }
    if (!node.has("service_site") && serviceSiteFilter != null) {
      node.put("service_site", serviceSiteFilter);
    }
    return JsonSupport.mapper().convertValue(node, Model.class);
  }

  private static int intOr(JsonNode node, int fallback) {
    return node != null && node.isNumber() ? node.asInt() : fallback;
  }

  static void fillEnvelope(ResponseBase result, ResponseEnvelope envelope) {
    result.fillEnvelope(
        JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
        envelope.getStatusCode(),
        JsonSupport.errorCode(envelope.getBody()),
        JsonSupport.errorMessage(envelope.getBody()),
        envelope.getHeaders());
  }
}
