// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.QueryParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.models.ModelQuota;
import com.alibaba.dashscope.types.models.QuotaList;

/** Read-only {@code /models/limits} sub-resource: per-model rate-limit quotas. */
public final class ModelLimitsService {
  private static final String BASE_PATH = "/models/limits";

  private final HttpTransport transport;

  public ModelLimitsService(HttpTransport transport) {
    this.transport = transport;
  }

  public QuotaList list(String name, String model, int pageNo, int pageSize) {
    return list(name, model, pageNo, pageSize, RequestOptions.NONE);
  }

  public QuotaList list(
      String name, String model, int pageNo, int pageSize, RequestOptions options) {
    QueryParams query =
        QueryParams.create()
            .add("page_no", String.valueOf(pageNo))
            .add("page_size", String.valueOf(pageSize));
    if (name != null) {
      query.add("name", name);
    }
    if (model != null) {
      query.add("model", model);
    }
    ResponseEnvelope envelope =
        transport.executeGetWithQueryParams(BASE_PATH, query, ModelsService.MODULE, options);
    MetaPages.MetaPage meta = MetaPages.lift(envelope.getBody(), "quotas");
    QuotaList result =
        new QuotaList(
            meta.pageNo,
            meta.pageSize,
            meta.total,
            MetaPages.convert(meta.items, ModelQuota.class));
    if (meta.totalUnknown) {
      result.markTotalUnknown();
    }
    if (meta.terminal) {
      result.markTerminal();
    }
    result.bindPagination((no, size) -> list(name, model, no, size, options), pageNo, pageSize);
    ModelsService.fillEnvelope(result, envelope);
    return result;
  }

  public ModelQuota get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public ModelQuota get(String model, RequestOptions options) {
    ModelsService.requireModelId(model);
    QueryParams query =
        QueryParams.create().add("model", model).add("page_no", "1").add("page_size", "1");
    ResponseEnvelope envelope =
        transport.executeGetWithQueryParams(BASE_PATH, query, ModelsService.MODULE, options);
    MetaPages.MetaPage meta = MetaPages.lift(envelope.getBody(), "quotas");
    if (meta.items.isEmpty()) {
      if (transport.config().isRaiseOnError()) {
        throw Errors.fromBusinessCode(
            "Model.NotExist",
            "Model '" + model + "' not found",
            JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
            JsonSupport.toPlainValue(envelope.getBody()),
            envelope.getHeaders());
      }
      ModelQuota empty = new ModelQuota();
      ModelsService.fillEnvelope(empty, envelope);
      return empty;
    }
    ModelQuota result = JsonSupport.mapper().convertValue(meta.items.get(0), ModelQuota.class);
    ModelsService.fillEnvelope(result, envelope);
    return result;
  }
}
