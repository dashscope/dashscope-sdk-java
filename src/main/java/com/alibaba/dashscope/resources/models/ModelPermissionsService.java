// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.QueryParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.models.ModelPermission;
import com.alibaba.dashscope.types.models.PermissionList;

/** Read-only {@code /models/permissions} sub-resource: per-model authorization flags. */
public final class ModelPermissionsService {
  private static final String BASE_PATH = "/models/permissions";

  private final HttpTransport transport;

  public ModelPermissionsService(HttpTransport transport) {
    this.transport = transport;
  }

  public PermissionList list(
      String name,
      String model,
      String authorizationScope,
      String action,
      int pageNo,
      int pageSize) {
    return list(name, model, authorizationScope, action, pageNo, pageSize, RequestOptions.NONE);
  }

  public PermissionList list(
      String name,
      String model,
      String authorizationScope,
      String action,
      int pageNo,
      int pageSize,
      RequestOptions options) {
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
    if (authorizationScope != null) {
      query.add("authorization_scope", authorizationScope);
    }
    if (action != null) {
      query.add("action", action);
    }
    ResponseEnvelope envelope =
        transport.executeGetWithQueryParams(BASE_PATH, query, ModelsService.MODULE, options);
    MetaPages.MetaPage meta = MetaPages.lift(envelope.getBody(), "permissions");
    PermissionList result =
        new PermissionList(
            meta.pageNo,
            meta.pageSize,
            meta.total,
            MetaPages.convert(meta.items, ModelPermission.class));
    if (meta.totalUnknown) {
      result.markTotalUnknown();
    }
    if (meta.terminal) {
      result.markTerminal();
    }
    result.bindPagination(
        (no, size) -> list(name, model, authorizationScope, action, no, size, options),
        pageNo,
        pageSize);
    ModelsService.fillEnvelope(result, envelope);
    return result;
  }

  public ModelPermission get(String model) {
    return get(model, RequestOptions.NONE);
  }

  public ModelPermission get(String model, RequestOptions options) {
    ModelsService.requireModelId(model);
    QueryParams query =
        QueryParams.create().add("model", model).add("page_no", "1").add("page_size", "1");
    ResponseEnvelope envelope =
        transport.executeGetWithQueryParams(BASE_PATH, query, ModelsService.MODULE, options);
    MetaPages.MetaPage meta = MetaPages.lift(envelope.getBody(), "permissions");
    if (meta.items.isEmpty()) {
      if (transport.config().isRaiseOnError()) {
        throw Errors.fromBusinessCode(
            "Model.NotExist",
            "Model '" + model + "' not found",
            JsonSupport.requestId(envelope.getBody(), envelope.getHeaders()),
            JsonSupport.toPlainValue(envelope.getBody()),
            envelope.getHeaders());
      }
      ModelPermission empty = new ModelPermission();
      ModelsService.fillEnvelope(empty, envelope);
      return empty;
    }
    ModelPermission result =
        JsonSupport.mapper().convertValue(meta.items.get(0), ModelPermission.class);
    ModelsService.fillEnvelope(result, envelope);
    return result;
  }
}
