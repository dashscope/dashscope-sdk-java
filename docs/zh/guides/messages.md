# Anthropic Messages

Anthropic 兼容 Messages API（`client.messages()`）。默认端点由 `/api/v1` 推导 `/apps/anthropic`
根并 POST `/v1/messages`；显式 `baseUrl` 原样使用。每次 create 都带
`anthropic-version: 2023-06-01` 头。

## 创建

```java
Map<String, Object> message = new LinkedHashMap<>();
message.put("role", "user");
message.put("content", "你好");
AnthropicMessage reply = client.messages().create(
    MessageCreateParams.builder().model("qwen-plus").maxTokens(1024)
        .messages(Collections.singletonList(message)).build());
System.out.println(reply.text());
```

- `maxTokens` 必填正数。语义因模型而异：qwen4-max / qwen3.8 / deepseek-v4 / glm-5.3 限制
  **回复 + 思考总和**；其他模型仅限制回复。
- `temperature` 须在百炼 Messages API 的 **[0, 2)** 区间（官方 Anthropic [0, 1] 不适用）。
- `toolChoice("auto")` 上线为 `{"type": "auto"}`；Anthropic 形状的 Map 原样透传。
- `thinking.budgetTokens` 已废弃（进程内警告一次）——请用 `outputConfig.effort`。
  `thinking.display=summarized` 返回摘要 + signature；未产生思考或加密失败时 signature 可能为空串。

## web_search 计费标识

声明服务端 `web_search` 工具（name 为 `web_search` 且 type 为日期后缀的 `web_search_*`）时，
自动向 `system` 注入 `x-anthropic-billing-header: cc_entrypoint=cli;`（null → 仅标识块列表；
字符串 → 原文块 + 标识块；列表 → 追加）。调用方已带标识时不重复注入。

## 流式与聚合

```java
try (MessagesStream stream = client.messages().createStreaming(params)) {
  for (String delta : stream.textStream()) System.out.print(delta);
}
try (MessagesStream stream = client.messages().createStreaming(params)) {
  AnthropicMessage full = stream.getFinalMessage(); // MessageBuilder 聚合
}
```

Anthropic 流没有终态全量事件：`MessageBuilder`（独立类、可单测）重组
`message_start` / `content_block_*` / `message_delta` / `message_stop`，把 `input_json_delta`
分片缓冲成工具 input，usage 按字段在场性合并（绝不清零 input/cache 计数）。缺 `message_stop`
抛 `DashScopeException`。`thinkingStream()` 暴露思考增量。
异步孪生：`asyncClient.messages()`（`Flowable<AnthropicStreamEvent>`）。

## usage 与缓存须知

- `usage.promptTokensDetails.cachedTokens` 与 `cacheReadInputTokens` 相同，**不可重复相加**。
- 显式缓存（`cacheControl`，type `ephemeral`）最小可缓存长度 **1024 Token**。
- 结构化输出：qwen3.8/3.7/deepseek/glm 系列为严格模式；其余模型为普通 JSON 模式，提示词
  **必须含 "json" 关键词**否则服务端报错。