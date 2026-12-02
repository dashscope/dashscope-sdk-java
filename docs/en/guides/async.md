# Async Client

`DashScopeAsyncClient` provides async counterparts for most resources. Supported unary calls return
`CompletableFuture<T>`; streaming calls return RxJava `Flowable<T>`. These services delegate to sync
implementations on an executor and share the retry, error, and configuration behavior.

The async `audio()` accessor only exposes batch ASR. Use the synchronous [audio API](../reference/audio.md) for duplex WebSocket sessions.

Adapted from the runnable
[ChatCompletionsCreateAsync](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java).

??? example "Full runnable example: ChatCompletionsCreateAsync.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java"
    ```

## Unary calls: CompletableFuture

```java
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import java.util.concurrent.CompletableFuture;

try (DashScopeAsyncClient client = DashScopeAsyncClient.builder().build()) {
  // The call returns immediately; compose on the future.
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

Failures complete the future exceptionally with the same typed
[DashScopeException family](errors.md) the sync client throws — unwrap
`CompletionException.getCause()` when handling.

## Streaming: Flowable

```java
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.Delta;
import io.reactivex.Flowable;

Flowable<ChatCompletionChunk> stream = client.chat().completions().createStreaming(params);
// blockingForEach consumes chunks on the calling thread; subscribe(...) for reactive pipelines.
stream.blockingForEach(chunk -> {
  Delta delta = chunk.delta();
  if (delta != null && delta.getContent() != null) {
    System.out.print(delta.getContent());
    System.out.flush();
  }
});
```

## Lifecycle & executor

- Work runs on a **daemon executor owned by the client**; try-with-resources (`close()`) shuts
  it down. Create one client and share it — do not build a client per call.
- Inject your own executor with `DashScopeAsyncClient.builder().executor(...)` to control
  threading; when injected, **you own its lifecycle** (the SDK will not shut it down). The same
  applies to `httpClient(...)`. See [Configuration](configuration.md).

## Sync vs async at a glance

| | `DashScopeClient` | `DashScopeAsyncClient` |
|---|---|---|
| Unary | `ChatCompletion create(params)` | `CompletableFuture<ChatCompletion> create(params)` |
| Streaming | `ResponseStream<ChatCompletionChunk>` (for-each, try-with-resources) | `Flowable<ChatCompletionChunk>` (blockingForEach / subscribe) |
| Per-request options | `(params, RequestOptions)` overload | same |
| Closing | try-with-resources | try-with-resources (also shuts down the owned executor) |
