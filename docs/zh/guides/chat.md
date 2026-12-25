# 对话与流式

`client.chat().completions()` 是文本生成入口 —— 2.x `Generation` 的 3.0 替代物。以下代码均改编自
可运行的
[chat 示例](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat)。

## 创建补全

```java
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Arrays;
import java.util.List;

List<Message> messages = Arrays.asList(
    Message.system("You are a helpful assistant."),
    Message.user("请用一句话介绍杭州"));

try (DashScopeClient client = DashScopeClient.builder().build()) {
  ChatCompletion resp = client.chat().completions().create(
      ChatCompletionCreateParams.builder()
          .model("qwen-plus")
          .messages(messages)
          .build());
  System.out.println(resp.outputText());
  System.out.println("usage: " + resp.getUsage().getTotalTokens()
      + " tokens, request_id: " + resp.getRequestId());
}
```

`Message` 提供角色工厂：`Message.system(...)`、`Message.user(...)`、`Message.assistant(...)`、
`Message.tool(...)` —— 无需手写 role 字符串。

## 限制输出长度

用 `maxCompletionTokens(...)`（协议字段 `max_completion_tokens`）限制生成 token 数。
旧参数 `maxTokens(...)`（`max_tokens`）即将废弃——目前仍可用，但两者同时设置时
以 `maxCompletionTokens` 为准，不再发送 `max_tokens`。

```java
ChatCompletionCreateParams.builder()
    .model("qwen-plus")
    .messages(messages)
    .maxCompletionTokens(1024)
    .build();
```

## 多轮对话

维护一个 `List<Message>` 并逐轮追加：用户输入，然后是助手回复
（`Message.assistant(resp.outputText())`）。API 是无状态的 —— 每次请求都携带完整历史。

## 流式

`createStreaming` 返回类型化的 `ResponseStream<ChatCompletionChunk>` —— 像普通集合一样遍历，
且实现了 `AutoCloseable`。每个 chunk 的 delta 携带内容增量（流式时 SDK 默认向服务端请求增量帧）：

```java
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.Delta;

try (ResponseStream<ChatCompletionChunk> stream =
    client.chat().completions().createStreaming(
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(messages)
            .build())) {
  for (ChatCompletionChunk chunk : stream) {
    Delta delta = chunk.delta();
    if (delta != null && delta.getContent() != null) {
      System.out.print(delta.getContent());
      System.out.flush();
    }
  }
}
```

SDK 的重试策略不会自动重试或重放对话 SSE。流内错误帧默认在迭代时抛出类型化 `DashScopeException`；使用 `raiseOnError(false)` 时，对话流会返回一个最终的错误 chunk，可用 `isError()` 检查。见[错误与诊断](errors.md)。

## 工具调用（agent 循环）

用 `.tools(...)` 发送工具 schema；每当模型要求调用工具（`message.getToolCalls()`），就在本地
执行，把结果作为 `role="tool"` 消息追加，然后再次调用 —— 直到模型返回普通答案。用轮数上限保护
循环。

```java
import com.alibaba.dashscope.types.completions.ChatCompletionMessage;
import com.alibaba.dashscope.types.messages.ToolCall;

// tools：OpenAI 形状的 function schema（type=function, function={name, description, parameters}）
List<Message> history = new ArrayList<>();
history.add(Message.system("你是一个助手，可以调用工具获取实时信息。"));
history.add(Message.user("杭州现在天气怎么样？"));

for (int turn = 0; turn < MAX_TURNS; turn++) {
  ChatCompletion resp = client.chat().completions().create(
      ChatCompletionCreateParams.builder()
          .model("qwen-plus")
          .messages(history)
          .tools(tools)
          .build());
  ChatCompletionMessage message = resp.getChoices().get(0).getMessage();
  if (message.getToolCalls() == null || message.getToolCalls().isEmpty()) {
    System.out.println("final: " + message.getContent());
    break;
  }
  // 原样回传助手的工具调用轮次……
  history.add(Message.assistant(message.getContent(), message.getToolCalls()));
  // ……然后执行每个工具并追加其 JSON 结果。
  for (ToolCall call : message.getToolCalls()) {
    String result = runTool(call.getFunction().getName(), call.getFunction().getArguments());
    history.add(Message.tool(result, call.getFunction().getName(), call.getId()));
  }
}
```

完整状态机（schema 构建、JSON 参数解析、错误结果、`MAX_TURNS` 保护）见可运行 recipe
[ToolCallLoop](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java)。

??? example "完整可运行示例：ToolCallLoop.java（自动同步）"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java"
    ```

## 异步

`DashScopeAsyncClient` 以 `CompletableFuture` / `Flowable` 镜像此表面 —— 见
[异步客户端](async.md)。

## 可运行示例

| 示例 | 演示内容 |
|---|---|
| [ChatCompletionsCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreate.java) | 非流式 + 流式 |
| [ChatCompletionsCreateAsync](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java) | `CompletableFuture` + `Flowable` |
| [ChatCompletionsCreateEncrypted](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateEncrypted.java) | 加密 HTTP 通道 |
| [ToolCallLoop](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java) | 多轮工具调用 agent 循环 |

??? example "完整可运行示例：ChatCompletionsCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreate.java"
    ```
