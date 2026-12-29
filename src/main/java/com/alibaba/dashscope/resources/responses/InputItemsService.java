// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.responses;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.responses.InputItem;
import com.alibaba.dashscope.types.responses.InputItemList;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code responses.inputItems} sub-resource: GET /responses/{id}/input_items (spec §2.4). */
public final class InputItemsService {
  private final HttpTransport transport;

  public InputItemsService(HttpTransport transport) {
    this.transport = transport;
  }

  public InputItemList list(String responseId) {
    return list(responseId, null, RequestOptions.NONE);
  }

  public InputItemList list(String responseId, CursorListParams params) {
    return list(responseId, params, RequestOptions.NONE);
  }

  public InputItemList list(String responseId, CursorListParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String id = ResourceIds.encodePathId(responseId, "response_id");
    CursorListParams p = params == null ? CursorListParams.builder().build() : params;
    p.validate();
    return fetchList(id, p.toQuery(), opts);
  }

  private InputItemList fetchList(
      String encodedId, Map<String, String> query, RequestOptions options) {
    ResponseEnvelope envelope = get(encodedId, query, options);
    ParsedPage parsed = parse(envelope);
    CursorPage<InputItem> page =
        new CursorPage<>(
            parsed.items,
            parsed.hasMore,
            parsed.object,
            parsed.firstId,
            parsed.lastId,
            cursor -> fetchList(encodedId, withAfter(query, cursor), options).getPage(),
            InputItem::getId);
    ResponsesService.fillEnvelope(page, envelope);
    InputItemList list =
        new InputItemList(
            page,
            parsed.parentId,
            parsed.model,
            parsed.createdAt,
            cursor -> fetchList(encodedId, withAfter(query, cursor), options));
    ResponsesService.fillEnvelope(list, envelope);
    return list;
  }

  private ResponseEnvelope get(
      String encodedId, Map<String, String> query, RequestOptions options) {
    return transport.executeGet(
        CompatibleModeSupport.endpoint(
            transport.config(), "/responses/" + encodedId + "/input_items"),
        query,
        ResponsesSupport.MODULE,
        options);
  }

  private static ParsedPage parse(ResponseEnvelope envelope) {
    JsonNode body = envelope.getBody();
    ParsedPage parsed = new ParsedPage();
    for (JsonNode node : JsonSupport.arrayElements(body == null ? null : body.get("data"))) {
      parsed.items.add(JsonSupport.mapper().convertValue(node, InputItem.class));
    }
    parsed.hasMore = body != null && body.path("has_more").asBoolean(false);
    parsed.object = body == null ? null : body.path("object").asText(null);
    parsed.firstId = body == null ? null : body.path("first_id").asText(null);
    parsed.lastId = body == null ? null : body.path("last_id").asText(null);
    parsed.parentId = body == null ? null : body.path("id").asText(null);
    parsed.model = body == null ? null : body.path("model").asText(null);
    parsed.createdAt =
        body != null && body.hasNonNull("created_at") ? body.get("created_at").asLong() : null;
    return parsed;
  }

  private static Map<String, String> withAfter(Map<String, String> query, String cursor) {
    Map<String, String> next = new LinkedHashMap<>(query);
    next.put("after", cursor); // Raw cursor; the transport owns query encoding, never pre-encode
    return next;
  }

  /** Parsed page fields shared by the {@link CursorPage} and {@link InputItemList} wrappers. */
  private static final class ParsedPage {
    final List<InputItem> items = new ArrayList<>();
    boolean hasMore;
    String object;
    String firstId;
    String lastId;
    String parentId;
    String model;
    Long createdAt;
  }
}
