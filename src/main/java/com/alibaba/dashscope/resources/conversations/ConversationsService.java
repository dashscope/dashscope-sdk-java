// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.conversations;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.shared.CompatibleModeSupport;
import com.alibaba.dashscope.shared.ResourceIds;
import com.alibaba.dashscope.transport.HttpTransport;
import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import com.alibaba.dashscope.types.common.ResponseBase;
import com.alibaba.dashscope.types.conversations.Conversation;
import com.alibaba.dashscope.types.conversations.ConversationCreateParams;
import com.alibaba.dashscope.types.conversations.ConversationDeleted;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/** Conversations resource (spec C2): create / get / update / delete (+ items sub-resource). */
public final class ConversationsService {
  static final String MODULE = "conversations2";
  static final String PATH = "/conversations";

  private final HttpTransport transport;
  private final ConversationItemsService items;

  public ConversationsService(HttpTransport transport) {
    this.transport = transport;
    this.items = new ConversationItemsService(transport);
  }

  /** Conversation items sub-resource: create / list / get / delete (spec §3.3). */
  public ConversationItemsService items() {
    return items;
  }

  private String endpoint(String path) {
    return CompatibleModeSupport.endpoint(transport.config(), path);
  }

  public Conversation create(ConversationCreateParams params) {
    return create(params, RequestOptions.NONE);
  }

  public Conversation create(ConversationCreateParams params, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    ConversationCreateParams p =
        params == null ? ConversationCreateParams.builder().build() : params;
    ObjectNode body = ConversationValidation.buildCreateBody(p.getMetadata(), p.getItems());
    return toConversation(transport.execute(endpoint(PATH), body, MODULE, opts));
  }

  public Conversation get(String conversationId) {
    return get(conversationId, RequestOptions.NONE);
  }

  public Conversation get(String conversationId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    return toConversation(
        transport.executeGet(endpoint(PATH + "/" + cid), (Map<String, String>) null, MODULE, opts));
  }

  public Conversation update(String conversationId, Map<String, String> metadata) {
    return update(conversationId, metadata, RequestOptions.NONE);
  }

  /** Full-replacement semantics: the given metadata replaces the stored map entirely. */
  public Conversation update(
      String conversationId, Map<String, String> metadata, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    Map<String, String> normalized = ConversationValidation.validateMetadata(metadata);
    if (normalized == null) {
      throw new IllegalArgumentException("metadata is required for update");
    }
    ObjectNode body = JsonSupport.mapper().createObjectNode();
    body.set("metadata", JsonSupport.mapper().valueToTree(normalized));
    return toConversation(transport.execute(endpoint(PATH + "/" + cid), body, MODULE, opts));
  }

  public ConversationDeleted delete(String conversationId) {
    return delete(conversationId, RequestOptions.NONE);
  }

  public ConversationDeleted delete(String conversationId, RequestOptions options) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    String cid = ResourceIds.encodePathId(conversationId, "conversation_id");
    ResponseEnvelope envelope = transport.executeDelete(endpoint(PATH + "/" + cid), MODULE, opts);
    ConversationDeleted deleted =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                ConversationDeleted.class);
    fillEnvelope(deleted, envelope);
    return deleted;
  }

  private Conversation toConversation(ResponseEnvelope envelope) {
    Conversation conversation =
        JsonSupport.mapper()
            .convertValue(
                envelope.getBody() == null ? JsonSupport.missingNode() : envelope.getBody(),
                Conversation.class);
    fillEnvelope(conversation, envelope);
    return conversation;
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
