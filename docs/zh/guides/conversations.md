# Conversations

服务端会话容器（`client.conversations()`），通过 `ResponseCreateParams.conversation(id)` 与
Responses API 联动。

## CRUD

```java
Conversation conversation = client.conversations().create(
    ConversationCreateParams.builder()
        .metadata(Collections.singletonMap("topic", "weather"))
        .items(items) // 可选，单次最多 20 条
        .build());
Conversation fetched = client.conversations().get(conversation.getId());
Conversation updated = client.conversations().update(
    conversation.getId(), Collections.singletonMap("topic", "cities"));
ConversationDeleted deleted = client.conversations().delete(conversation.getId());
```

- `metadata`：最多 **16 对**，key ≤ **64 字符**，value ≤ **512 字符**（本地校验）。
  `update` **必须**传 metadata，且为**全量替换**。
- `createdAt` 为 Unix **毫秒**。
- 保留策略：最近 **7 天内最新 100 条** items；删除 conversation **不**删除其 items。

## items 子资源

```java
ConversationItemList created = client.conversations().items().create(cid, items); // ≤20 条
ConversationItemList page = client.conversations().items().list(
    cid, CursorListParams.builder().limit(20).order("asc").build());
ConversationItem item = client.conversations().items().get(cid, itemId);
ConversationItemDeleted gone = client.conversations().items().delete(cid, itemId);
```

`ConversationItem.getContent()` 为字符串或内容块列表；`text()` 拼接文本块。游标分页与
`InputItemList` 同形（`nextPage()`/`iterPages()`，`after` 原始游标）。
异步孪生：`asyncClient.conversations()`（含 `items()`）。