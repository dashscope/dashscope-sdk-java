// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.AsyncCursorPage;
import com.alibaba.dashscope.types.common.CursorListParams;
import com.alibaba.dashscope.types.common.CursorPage;
import com.alibaba.dashscope.types.conversations.AsyncConversationItemList;
import com.alibaba.dashscope.types.conversations.ConversationItem;
import com.alibaba.dashscope.types.conversations.ConversationItemDeleted;
import com.alibaba.dashscope.types.conversations.ConversationItemList;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;

/** {@code conversations.items} sub-resource: create / list / get / delete (spec §3.3). */
public final class ConversationItemsService {
  private final HttpTransport transport;

  public ConversationItemsService(HttpTransport transport) {
    this.transport = transport;
  }

  public ConversationItemList create(String conversationId, List<Object> items) {
    return create(conversationId, items, RequestOptions.NONE);
  }

  public ConversationItemList create(
      String conversationId, List<Object> items, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    JsonNode body = ConversationValidation.buildItemsBody(items);
    return fetchPage(cid, null, body, opts);
  }

  public ConversationItemList list(String conversationId) {
    return list(conversationId, null, RequestOptions.NONE);
  }

  public ConversationItemList list(String conversationId, CursorListParams params) {
    return list(conversationId, params, RequestOptions.NONE);
  }

  public ConversationItemList list(
      String conversationId, CursorListParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    CursorListParams p = params == null ? CursorListParams.builder().build() : params;
    p.validate();
    return fetchPage(cid, p.toQuery(), null, opts);
  }

  public ConversationItem get(String conversationId, String itemId) {
    return get(conversationId, itemId, RequestOptions.NONE);
  }

  public ConversationItem get(String conversationId, String itemId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    String iid = ResourceIds.encodePathId(itemId, "item_id");
    ResponseEnvelope envelope =
        transport.executeGet(
            endpoint(itemsPath(cid) + "/" + iid),
            (Map<String, String>) null,
            ConversationsService.MODULE,
            opts);
    ConversationItem item =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ConversationItem.class);
    ConversationsService.fillEnvelope(item, envelope);
    return item;
  }

  public ConversationItemDeleted delete(String conversationId, String itemId) {
    return delete(conversationId, itemId, RequestOptions.NONE);
  }

  public ConversationItemDeleted delete(
      String conversationId, String itemId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    String iid = ResourceIds.encodePathId(itemId, "item_id");
    ResponseEnvelope envelope =
        transport.executeDelete(
            endpoint(itemsPath(cid) + "/" + iid), ConversationsService.MODULE, opts);
    ConversationItemDeleted deleted =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ConversationItemDeleted.class);
    ConversationsService.fillEnvelope(deleted, envelope);
    return deleted;
  }

  /** items.create wrapped as an async page; cross-page fetches follow the list (GET) contract. */
  public AsyncConversationItemList createAsync(
      String conversationId, List<Object> items, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    JsonNode body = ConversationValidation.buildItemsBody(items);
    return fetchPageAsync(cid, null, body, opts);
  }

  public AsyncConversationItemList listAsync(String conversationId) {
    return listAsync(conversationId, null, RequestOptions.NONE);
  }

  public AsyncConversationItemList listAsync(String conversationId, CursorListParams params) {
    return listAsync(conversationId, params, RequestOptions.NONE);
  }

  /**
   * Same fetch/parse as {@link #list}, wrapped as an {@link AsyncCursorPage}. The initial fetch
   * runs on the calling thread (the async resource tree offloads it onto the client executor);
   * recursive cross-page fetches run on the common pool so nextPageAsync never blocks its caller.
   */
  public AsyncConversationItemList listAsync(
      String conversationId, CursorListParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    CursorListParams p = params == null ? CursorListParams.builder().build() : params;
    p.validate();
    return fetchPageAsync(cid, p.toQuery(), null, opts);
  }

  private ConversationItemList fetchPage(
      String encodedCid, Map<String, String> query, JsonNode body, RequestOptions options) {
    ResponseEnvelope envelope = exchange(encodedCid, query, body, options);
    ParsedPage parsed = parse(envelope);
    Map<String, String> baseQuery = query == null ? new LinkedHashMap<>() : query;
    CursorPage<ConversationItem> page =
        new CursorPage<>(
            parsed.items,
            parsed.hasMore,
            parsed.object,
            parsed.firstId,
            parsed.lastId,
            cursor -> fetchPage(encodedCid, withAfter(baseQuery, cursor), null, options).getPage(),
            ConversationItem::getId);
    ConversationsService.fillEnvelope(page, envelope);
    ConversationItemList list =
        new ConversationItemList(
            page, cursor -> fetchPage(encodedCid, withAfter(baseQuery, cursor), null, options));
    ConversationsService.fillEnvelope(list, envelope);
    return list;
  }

  private AsyncConversationItemList fetchPageAsync(
      String encodedCid, Map<String, String> query, JsonNode body, RequestOptions options) {
    ResponseEnvelope envelope = exchange(encodedCid, query, body, options);
    ParsedPage parsed = parse(envelope);
    Map<String, String> baseQuery = query == null ? new LinkedHashMap<>() : query;
    AsyncCursorPage<ConversationItem> page =
        new AsyncCursorPage<>(
            parsed.items,
            parsed.hasMore,
            parsed.object,
            parsed.firstId,
            parsed.lastId,
            cursor ->
                AsyncFutures.supplyAsync(
                    () ->
                        fetchPageAsync(encodedCid, withAfter(baseQuery, cursor), null, options)
                            .getPage(),
                    ForkJoinPool.commonPool()),
            ConversationItem::getId);
    ConversationsService.fillEnvelope(page, envelope);
    AsyncConversationItemList list =
        new AsyncConversationItemList(
            page,
            cursor ->
                AsyncFutures.supplyAsync(
                    () -> fetchPageAsync(encodedCid, withAfter(baseQuery, cursor), null, options),
                    ForkJoinPool.commonPool()));
    ConversationsService.fillEnvelope(list, envelope);
    return list;
  }

  private ResponseEnvelope exchange(
      String encodedCid, Map<String, String> query, JsonNode body, RequestOptions options) {
    String path = endpoint(itemsPath(encodedCid));
    if (body != null) {
      return transport.execute(path, body, ConversationsService.MODULE, options);
    }
    return transport.executeGet(path, query, ConversationsService.MODULE, options);
  }

  private String endpoint(String path) {
    return CompatibleModeSupport.endpoint(transport.config(), path);
  }

  private static String itemsPath(String encodedCid) {
    return ConversationsService.PATH + "/" + encodedCid + "/items";
  }

  private static ParsedPage parse(ResponseEnvelope envelope) {
    JsonNode body = envelope.getBody();
    ParsedPage parsed = new ParsedPage();
    for (JsonNode node : JsonSupport.arrayElements(body == null ? null : body.get("data"))) {
      parsed.items.add(JsonSupport.mapper().convertValue(node, ConversationItem.class));
    }
    parsed.hasMore = body != null && body.path("has_more").asBoolean(false);
    // items.create 响应可能缺 object → 补 "list"（asText 默认值仅对 missing 生效，先判 hasNonNull）
    parsed.object =
        body != null && body.hasNonNull("object") ? body.get("object").asText() : "list";
    parsed.firstId = body == null ? null : body.path("first_id").asText(null);
    parsed.lastId = body == null ? null : body.path("last_id").asText(null);
    return parsed;
  }

  private static Map<String, String> withAfter(Map<String, String> query, String cursor) {
    Map<String, String> next = new LinkedHashMap<>(query);
    next.put("after", cursor); // 原始游标；query 编码由传输层完成，绝不预编码
    return next;
  }

  /** Shared parse result for the sync/async wrappers. */
  private static final class ParsedPage {
    final List<ConversationItem> items = new ArrayList<>();
    boolean hasMore;
    String object;
    String firstId;
    String lastId;
  }
}
