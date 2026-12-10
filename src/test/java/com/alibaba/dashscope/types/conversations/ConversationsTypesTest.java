// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.conversations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.resources.conversations.ConversationValidation;
import com.alibaba.dashscope.transport.JsonSupport;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConversationsTypesTest {
  @Test
  void conversationParsesWithMillisecondCreatedAt() throws Exception {
    Conversation c =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"conv_1\",\"object\":\"conversation\",\"created_at\":1760000000000,"
                    + "\"metadata\":{\"topic\":\"billing\"},\"future_field\":1}",
                Conversation.class);
    assertEquals("conv_1", c.getId());
    assertEquals("conversation", c.getObject());
    assertEquals(Long.valueOf(1760000000000L), c.getCreatedAt());
    assertEquals("billing", c.getMetadata().get("topic"));
    assertNotNull(c.getExtra().get("future_field"));
  }

  @Test
  void deletedObjectsCarryWireDefaults() throws Exception {
    ConversationDeleted d =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"conv_1\",\"deleted\":true,\"object\":\"conversation.deleted\"}",
                ConversationDeleted.class);
    assertTrue(d.isDeleted());
    assertEquals("conversation.deleted", d.getObject());
    ConversationItemDeleted id =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"msg_1\",\"deleted\":true,\"object\":\"conversation.item.deleted\"}",
                ConversationItemDeleted.class);
    assertEquals("conversation.item.deleted", id.getObject());
  }

  @Test
  void itemContentStringOrBlocks() throws Exception {
    ConversationItem stringItem =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"msg_1\",\"role\":\"user\",\"content\":\"plain hi\"}",
                ConversationItem.class);
    assertEquals("plain hi", stringItem.text());
    ConversationItem blockItem =
        JsonSupport.mapper()
            .readValue(
                "{\"id\":\"msg_2\",\"role\":\"assistant\",\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"},{\"type\":\"output_text\",\"text\":\""
                    + " world\"}]}",
                ConversationItem.class);
    assertEquals("Hello world", blockItem.text());
    assertEquals("message", blockItem.getType());
  }

  @Test
  void metadataBoundaries() {
    Map<String, String> ok = new LinkedHashMap<>();
    for (int i = 0; i < 16; i++) {
      ok.put("k" + i, "v");
    }
    assertNotNull(ConversationValidation.validateMetadata(ok));
    assertNull(ConversationValidation.validateMetadata(null));
    Map<String, String> tooMany = new LinkedHashMap<>(ok);
    tooMany.put("k16", "v");
    assertThrows(
        IllegalArgumentException.class, () -> ConversationValidation.validateMetadata(tooMany));
    StringBuilder longKey = new StringBuilder();
    for (int i = 0; i < 65; i++) {
      longKey.append('k');
    }
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ConversationValidation.validateMetadata(
                Collections.singletonMap(longKey.toString(), "v")));
    StringBuilder longValue = new StringBuilder();
    for (int i = 0; i < 513; i++) {
      longValue.append('v');
    }
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ConversationValidation.validateMetadata(
                Collections.singletonMap("k", longValue.toString())));
    assertThrows(
        IllegalArgumentException.class,
        () -> ConversationValidation.validateMetadata(Collections.singletonMap("k", null)));
    // 边界通过：key 64、value 512
    StringBuilder key64 = new StringBuilder();
    for (int i = 0; i < 64; i++) {
      key64.append('k');
    }
    StringBuilder value512 = new StringBuilder();
    for (int i = 0; i < 512; i++) {
      value512.append('v');
    }
    assertNotNull(
        ConversationValidation.validateMetadata(
            Collections.singletonMap(key64.toString(), value512.toString())));
  }

  @Test
  void itemsLimitAndBodyRules() {
    List<Object> twenty = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      twenty.add(Collections.singletonMap("type", "message"));
    }
    assertEquals(20, ConversationValidation.normalizeItems(twenty).size());
    List<Object> twentyOne = new ArrayList<>(twenty);
    twentyOne.add(Collections.singletonMap("type", "message"));
    assertThrows(
        IllegalArgumentException.class, () -> ConversationValidation.normalizeItems(twentyOne));
    assertThrows(IllegalArgumentException.class, () -> ConversationValidation.buildItemsBody(null));
    assertThrows(
        IllegalArgumentException.class,
        () -> ConversationValidation.buildItemsBody(Collections.emptyList()));
    assertEquals(
        "message",
        ConversationValidation.buildItemsBody(twenty).path("items").get(0).path("type").asText());
    // create body：空 items 不上线；metadata/items 均可选
    assertFalse(ConversationValidation.buildCreateBody(null, Collections.emptyList()).has("items"));
    assertFalse(ConversationValidation.buildCreateBody(null, null).has("metadata"));
    assertTrue(
        ConversationValidation.buildCreateBody(Collections.singletonMap("k", "v"), null)
            .has("metadata"));
    // 非对象 item 拒绝
    assertThrows(
        IllegalArgumentException.class,
        () -> ConversationValidation.normalizeItems(Arrays.asList("not a mapping")));
  }
}
