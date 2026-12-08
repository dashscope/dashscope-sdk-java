// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.PublicErrorCode;
import com.alibaba.dashscope.management.types.OffsetPage;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Response parsing for the management read surface (design §4.4). Centralizes the success gate
 * so no resource can accidentally feed a healthy {@code code: "200"} into {@link ResponseBase}
 * and have it flagged as an error: on success the envelope's code/message are never filled; on a
 * non-raising failure the crosswalked (redacted) code/message/requestId are folded in so {@code
 * isError()} trips.
 */
public final class ManagementParse {
  private ManagementParse() {}

  /** Parse a single-object response; {@code dataField} null means the whole body. */
  public static <M extends ResponseBase> M parseOne(
      Class<M> cls, ResponseEnvelope response, String dataField) {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(response.getBody(), response.getStatusCode());
    DashScopeException error = null;
    JsonNode data = JsonSupport.mapper().createObjectNode();
    if (!envelope.isSuccess()) {
      error = ManagementErrors.toException(envelope, response.getHeaders());
    } else {
      JsonNode body = response.getBody();
      JsonNode payload = dataField == null || body == null ? body : body.get(dataField);
      if (payload != null && payload.isObject()) {
        data = payload;
      }
    }
    M model = read(cls, data, response);
    attach(model, envelope, response.getHeaders(), error);
    return model;
  }

  /** Parse a {@code nextToken} list response into an unbound {@link TokenPage}. */
  public static <T> TokenPage<T> parseTokenPage(
      Class<T> itemClass, ResponseEnvelope response, String dataField) {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(response.getBody(), response.getStatusCode());
    DashScopeException error = null;
    ObjectNode flat = JsonSupport.mapper().createObjectNode();
    if (!envelope.isSuccess()) {
      error = ManagementErrors.toException(envelope, response.getHeaders());
    } else {
      JsonNode body = response.getBody();
      JsonNode payload = body == null ? null : body.get(dataField);
      flat.set("items", payload != null && payload.isArray() ? payload : flat.putArray("items"));
      copyIfPresent(body, flat, "nextToken");
      copyIfPresent(body, flat, "maxResults");
      copyIfPresent(body, flat, "totalCount");
    }
    TokenPage<T> page;
    try {
      page =
          JsonSupport.mapper()
              .readerFor(
                  JsonSupport.mapper()
                      .getTypeFactory()
                      .constructParametricType(TokenPage.class, itemClass))
              .readValue(flat);
    } catch (java.io.IOException e) {
      throw parseFailure(e, response);
    }
    attach(page, envelope, response.getHeaders(), error);
    return page;
  }

  /**
   * Parse an offset list into a concrete page. The resource extracts the items and pagination
   * integers first (the tokenplan ops disagree on whether they sit at the root or under {@code
   * Data}) and hands them here normalized.
   */
  public static <P extends OffsetPage<?, P>> P parseOffsetPage(
      Class<P> pageClass,
      ResponseEnvelope response,
      String itemsField,
      JsonNode items,
      int pageNo,
      int pageSize,
      int totalCount) {
    ManagementErrors.Envelope envelope =
        ManagementErrors.readEnvelope(response.getBody(), response.getStatusCode());
    DashScopeException error = null;
    ObjectNode flat = JsonSupport.mapper().createObjectNode();
    if (!envelope.isSuccess()) {
      error = ManagementErrors.toException(envelope, response.getHeaders());
    } else {
      flat.set(
          itemsField,
          items != null && items.isArray() ? items : flat.putArray(itemsField));
      flat.put("pageNo", pageNo);
      flat.put("pageSize", pageSize);
      flat.put("totalCount", totalCount);
    }
    P page = read(pageClass, flat, response);
    attach(page, envelope, response.getHeaders(), error);
    return page;
  }

  /** Items + pagination integers of one tokenplan page, normalized. */
  public static final class PageSlice {
    public final JsonNode items;
    public final int pageNo;
    public final int pageSize;
    public final int totalCount;

    PageSlice(JsonNode items, int pageNo, int pageSize, int totalCount) {
      this.items = items;
      this.pageNo = pageNo;
      this.pageSize = pageSize;
      this.totalCount = totalCount;
    }
  }

  /** {@code members} shape: the item array sits directly under Data, pagination at the root. */
  public static PageSlice rootArrayPage(JsonNode body) {
    JsonNode items = body == null ? null : body.get("Data");
    if (items == null || !items.isArray()) {
      items = JsonSupport.mapper().createArrayNode();
    }
    return new PageSlice(
        items, intOr(body, "PageNo", 1), intOr(body, "PageSize", 10), intOr(body, "Total", items.size()));
  }

  /** {@code seats}/{@code sharedPackages} shape: both nest under Data.Items / Data.{...}. */
  public static PageSlice nestedPage(JsonNode body) {
    JsonNode data = body == null ? null : body.get("Data");
    if (data == null || !data.isObject()) {
      data = JsonSupport.mapper().createObjectNode();
    }
    JsonNode items = data.get("Items");
    if (items == null || !items.isArray()) {
      items = JsonSupport.mapper().createArrayNode();
    }
    return new PageSlice(
        items, intOr(data, "PageNo", 1), intOr(data, "PageSize", 10), intOr(data, "Total", items.size()));
  }

  private static int intOr(JsonNode node, String field, int fallback) {
    JsonNode value = node == null ? null : node.get(field);
    return value != null && value.isNumber() ? value.asInt() : fallback;
  }

  private static void copyIfPresent(JsonNode body, ObjectNode flat, String field) {
    if (body != null && body.has(field)) {
      flat.set(field, body.get(field));
    }
  }

  private static <M> M read(Class<M> cls, JsonNode data, ResponseEnvelope response) {
    try {
      return JsonSupport.mapper().convertValue(data, cls);
    } catch (IllegalArgumentException e) {
      throw parseFailure(e, response);
    }
  }

  /** Keep the parse diagnostic but never expose credentials in it (design §3.3). */
  private static RuntimeException parseFailure(Exception cause, ResponseEnvelope response) {
    RuntimeException sanitized = sanitizeCause(cause);
    return Errors.fromCatalogEntry(
        PublicErrorCode.INTERNAL_ERROR,
        "failed to parse management response: " + sanitized.getMessage(),
        JsonSupport.findRequestId(response.getHeaders()),
        Redaction.redactBody(JsonSupport.toPlainValue(response.getBody())),
        redactedHeaders(response.getHeaders()),
        sanitized);
  }

  /**
   * Jackson messages echo raw input values (a mis-typed {@code apiKeyValue} surfaces the
   * plaintext key), so the original cause never rides along: keep only a sanitized
   * {@code (field path, error type)} diagnostic.
   */
  private static RuntimeException sanitizeCause(Exception cause) {
    Throwable jackson = cause instanceof JsonMappingException ? cause : cause.getCause();
    if (jackson instanceof JsonMappingException) {
      JsonMappingException mapping = (JsonMappingException) jackson;
      return new IllegalArgumentException(
          "validation error at "
              + mapping.getPathReference()
              + " ("
              + mapping.getClass().getSimpleName()
              + ")");
    }
    return new IllegalArgumentException("parse error (" + cause.getClass().getSimpleName() + ")");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, String> redactedHeaders(Map<String, String> headers) {
    return (Map<String, String>) Redaction.redactBody(new LinkedHashMap<>(headers));
  }

  private static void attach(
      ResponseBase model,
      ManagementErrors.Envelope envelope,
      Map<String, String> headers,
      DashScopeException error) {
    if (error != null) {
      String requestId =
          error.getRequestId() != null
              ? error.getRequestId()
              : JsonSupport.findRequestId(headers);
      // The message only surfaces when the wire envelope carried one.
      String message = envelope.getMessage() != null ? error.getMessage() : null;
      model.fillEnvelope(
          requestId, envelope.getStatusCode(), error.getCode(), message, error.getHeaders());
      return;
    }
    // Success: never fill code/message — a healthy modelstudio "200" would trip isError().
    model.fillEnvelope(envelope.getRequestId(), envelope.getStatusCode(), null, null, headers);
  }
}