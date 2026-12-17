// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.conversations;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.conversations.Conversation;
import com.alibaba.dashscope.types.conversations.ConversationCreateParams;
import com.alibaba.dashscope.types.conversations.ConversationItem;
import com.alibaba.dashscope.types.conversations.ConversationItemList;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.StoredResponse;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Conversation + Responses linkage: items live in the conversation, replies chain onto it. */
public final class ConversationContext {
  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("role", "user");
      item.put("content", "Remember: my favorite city is Hangzhou.");
      Conversation conversation =
          client
              .conversations()
              .create(
                  ConversationCreateParams.builder()
                      .metadata(Collections.singletonMap("topic", "weather"))
                      .items(Collections.singletonList(item))
                      .build());
      System.out.println("conversation: " + conversation.getId());
      StoredResponse response =
          client
              .responses()
              .create(
                  ResponseCreateParams.builder()
                      .model("qwen-plus")
                      .input("Which city do I like?")
                      .conversation(conversation.getId())
                      .build());
      System.out.println("reply: " + response.outputText());
      ConversationItemList listed = client.conversations().items().list(conversation.getId());
      for (ConversationItem conversationItem : listed) {
        System.out.println("item: " + conversationItem.getId() + " " + conversationItem.text());
      }
      Conversation updated =
          client
              .conversations()
              .update(conversation.getId(), Collections.singletonMap("topic", "cities"));
      System.out.println("updated topic: " + updated.getMetadata().get("topic"));
      System.out.println(
          "deleted: " + client.conversations().delete(conversation.getId()).isDeleted());
    }
  }
}
