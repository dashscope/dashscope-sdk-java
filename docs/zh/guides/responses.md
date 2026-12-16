# Responses

OpenAI 兼容 Responses API（`client.responses()`），会话状态保存在服务端。请求走 compatible-mode
端点（`/compatible-mode/v1/responses`）；显式 `baseUrl` 原样使用。

## 创建与多轮

```java
try (DashScopeClient client = DashScopeClient.builder().build()) {
  StoredResponse first = client.responses().create(
      ResponseCreateParams.builder().model("qwen-plus").input("我叫 Kevin。").build());
  StoredResponse second = client.responses().create(
      ResponseCreateParams.builder().model("qwen-plus")
          .input("我叫什么名字？").previousResponseId(first.getId()).build());
  System.out.println(second.outputText());
}
```

`previousResponseId` 与 `conversation` 互斥（本地校验）。使用 `previousResponseId` 时上一轮
`instructions` **不继承**；input 数组会追加在已存历史**之后**。

## 流式（单消费）

```java
try (ResponsesStream stream = client.responses().createStreaming(params)) {
  for (String delta : stream.textStream()) System.out.print(delta);
}
// 或在新流上：
try (ResponsesStream stream = client.responses().createStreaming(params)) {
  StoredResponse full = stream.getFinalResponse(); // 终态 completed/failed/incomplete
}
```

一个流只消费一种方式：迭代事件、读 `textStream()`/`reasoningStream()`、或调
`getFinalResponse()`。后者对 completed/failed/incomplete 均返回终态 `StoredResponse`，与
`raiseOnError` 无关；调用方应检查返回响应的终态和错误详情。流无终态事件结束时抛
`DashScopeException`；流中错误帧仍按 `raiseOnError` 处理。

## 工具与函数调用回传

typed builder（`FunctionTool`、`FileSearchTool`、`McpTool`，及无参标记 `ResponseTools.WebSearchTool`、
`ResponseTools.WebExtractorTool`——须与 `web_search` 同时声明、`ResponseTools.CodeInterpreterTool`、
`ResponseTools.WebSearchImageTool`、`ResponseTools.ImageSearchTool`），
也接受裸 `Map`/`JsonNode` 透传。回传工具结果时，input 数组中每个 `function_call_output` 必须
**紧跟**同 `call_id` 的 `function_call`（本地校验）。

## 输入项线上契约

input 为字符串或 item 列表，原样透传。role：`user`/`assistant`/`system`/`developer`。内容块含
`input_text`、`input_image`（URL 或 Data URI）、`input_file`（PDF URL，≤100MB；页数上限
`ocrOptions.task=document_parsing` 时 50 页、否则 10 页）、`input_audio`/`input_video`（仅 omni
模型）、`output_text`（assistant）、`reasoning`（密文须原样回传）、`function_call`、
`function_call_output`（output 可多模态）、`prompt_cache_breakpoint` 标记（仅 qwen4-max）。
未知字段保留不丢弃。

## 分页、会话缓存与异步

`client.responses().inputItems().list(id, CursorListParams.builder().limit(20).build())` 返回
`InputItemList`（`nextPage()`/`iterPages()` 游标分页；`after` 传原始游标）。注意
`InputItemList.getCreatedAt()` 为 Unix **毫秒**，而 `StoredResponse.getCreatedAt()` 为 Unix
**秒**。`sessionCache(true/false)` 发送 `x-dashscope-session-cache: enable/disable` 头。
异步孪生：`asyncClient.responses()`（`CompletableFuture` + `Flowable<ResponseStreamEvent>`）。

## 服务端语义须知

- response id 可查询有效期 **7 天**。
- 最大输入上下文约为模型窗口 **80%**（为内置工具与推理预留空间），超出**静默截断**不报错。
- `parallelToolCalls` 默认 true；kimi-k3 不保证串行语义。
- 非直供文本模型仅基础兼容。
- `enableThinking` 已废弃（进程内警告一次）；请用 `reasoning.effort`
  （`none`/`minimal`/`low`/`medium`/`high`/`xhigh`/`max`；各模型默认不同——qwen4-max 默认 high、
  qwen3.8 系列默认 xhigh、deepseek/glm/kimi 各异）。