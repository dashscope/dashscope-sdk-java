# Conversations

Server-side conversation containers (`client.conversations()`) that chain with the Responses
API via `ResponseCreateParams.conversation(id)`.

## CRUD

```java
Conversation conversation = client.conversations().create(
    ConversationCreateParams.builder()
        .metadata(Collections.singletonMap("topic", "weather"))
        .items(items) // optional, at most 20 per call
        .build());
Conversation fetched = client.conversations().get(conversation.getId());
Conversation updated = client.conversations().update(
    conversation.getId(), Collections.singletonMap("topic", "cities"));
ConversationDeleted deleted = client.conversations().delete(conversation.getId());
```

- `metadata`: at most **16 pairs**, keys ≤ **64 chars**, values ≤ **512 chars** (local
  validation). `update` **requires** metadata and **fully replaces** it.
- `createdAt` is Unix **milliseconds**.
- Retention: the latest **100 items within 7 days**; deleting a conversation does **not**
  delete its items.

## Items sub-resource

```java
ConversationItemList created = client.conversations().items().create(cid, items); // ≤20 items
ConversationItemList page = client.conversations().items().list(
    cid, CursorListParams.builder().limit(20).order("asc").build());
ConversationItem item = client.conversations().items().get(cid, itemId);
ConversationItemDeleted gone = client.conversations().items().delete(cid, itemId);
```

`ConversationItem.getContent()` is a string or a block list; `text()` flattens text blocks.
Cursor pagination mirrors `InputItemList` (`nextPage()`/`iterPages()`, raw `after` cursor).
Async twin: `asyncClient.conversations()` incl. `items()`.