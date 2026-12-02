# 异步客户端

`DashScopeAsyncClient` 为大部分资源提供异步接口。受支持的一元调用返回 `CompletableFuture<T>`，
流式调用返回 RxJava `Flowable<T>`。异步服务在 executor 上委托同步实现，共用重试、错误和配置行为。

异步 `audio()` 只提供批量 ASR；双工 WebSocket 会话使用同步[语音 API](../reference/audio.md)。

改编自可运行的
[ChatCompletionsCreateAsync](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java)。

??? example "完整可运行示例：ChatCompletionsCreateAsync.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java"
    ```

## 一元调用：CompletableFuture

```java
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import java.util.concurrent.CompletableFuture;

try (DashScopeAsyncClient client = DashScopeAsyncClient.builder().build()) {
  // 调用立即返回；在 future 上组合后续逻辑。
  CompletableFuture<ChatCompletion> future = client.chat().completions().create(params);
  CompletableFuture<String> answer = future.thenApply(resp -> {
    System.out.println(resp.outputText());
    System.out.println("usage: " + resp.getUsage().getTotalTokens()
        + " tokens, request_id: " + resp.getRequestId());
    return resp.outputText();
  });
  answer.join();
}
```

失败会以同步客户端抛出的同一套类型化
[DashScopeException 族](errors.md)异常完成 future —— 处理时解包
`CompletionException.getCause()`。

## 流式：Flowable

```java
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.Delta;
import io.reactivex.Flowable;

Flowable<ChatCompletionChunk> stream = client.chat().completions().createStreaming(params);
// blockingForEach 在当前线程消费 chunk；响应式管线可用 subscribe(...)。
stream.blockingForEach(chunk -> {
  Delta delta = chunk.delta();
  if (delta != null && delta.getContent() != null) {
    System.out.print(delta.getContent());
    System.out.flush();
  }
});
```

## 生命周期与 executor

- 工作运行在**客户端自有的 daemon executor** 上；try-with-resources（`close()`）会将其关闭。
  创建一个客户端并共享 —— 不要每次调用都新建客户端。
- 用 `DashScopeAsyncClient.builder().executor(...)` 注入自己的 executor 以控制线程；注入后
  **生命周期由你负责**（SDK 不会将其关闭）。`httpClient(...)` 同理。见[配置](configuration.md)。

## 同步 vs 异步一览

| | `DashScopeClient` | `DashScopeAsyncClient` |
|---|---|---|
| 一元 | `ChatCompletion create(params)` | `CompletableFuture<ChatCompletion> create(params)` |
| 流式 | `ResponseStream<ChatCompletionChunk>`（for-each、try-with-resources） | `Flowable<ChatCompletionChunk>`（blockingForEach / subscribe） |
| 逐请求选项 | `(params, RequestOptions)` 重载 | 相同 |
| 关闭 | try-with-resources | try-with-resources（同时关闭自有 executor） |
