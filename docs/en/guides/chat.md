# Chat and Streaming

`client.chat().completions()` is the text-generation entry point — the 3.0 replacement for
2.x `Generation`. Every snippet below is adapted from the runnable
[chat examples](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat).

## Create a completion

```java
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Arrays;
import java.util.List;

List<Message> messages = Arrays.asList(
    Message.system("You are a helpful assistant."),
    Message.user("Introduce Hangzhou in one sentence"));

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

`Message` has role factories: `Message.system(...)`, `Message.user(...)`,
`Message.assistant(...)`, `Message.tool(...)` — no role-string plumbing.

## Limiting output length

Cap generated tokens with `maxCompletionTokens(...)` (wire `max_completion_tokens`). The older
`maxTokens(...)` (`max_tokens`) is deprecated and slated for removal — it still works, but when
both are set `maxCompletionTokens` wins and `max_tokens` is not sent.

```java
ChatCompletionCreateParams.builder()
    .model("qwen-plus")
    .messages(messages)
    .maxCompletionTokens(1024)
    .build();
```

## Multi-turn conversations

Keep a `List<Message>` and append each turn: the user input, then the assistant reply
(`Message.assistant(resp.outputText())`). The API is stateless — the full history travels with
every request.

## Streaming

`createStreaming` returns a typed `ResponseStream<ChatCompletionChunk>` — iterable like a plain
collection and `AutoCloseable`. Each chunk's delta carries a content increment (the SDK asks the
server for incremental frames by default when streaming):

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

The SDK retry policy does not automatically retry or replay chat SSE requests. An in-stream error frame raises a typed `DashScopeException` during iteration by default. With `raiseOnError(false)`, a chat stream returns a final error chunk; check it with `isError()`. See [Errors and Diagnosis](errors.md).

## Tool calling (agent loop)

Send a tool schema with `.tools(...)`; whenever the model asks to call a tool
(`message.getToolCalls()`), execute it locally, append the result as a `role="tool"` message,
and call again — until the model returns a plain answer. Guard the loop with a turn limit.

```java
import com.alibaba.dashscope.types.completions.ChatCompletionMessage;
import com.alibaba.dashscope.types.messages.ToolCall;

// tools: OpenAI-shaped function schemas (type=function, function={name, description, parameters})
List<Message> history = new ArrayList<>();
history.add(Message.system("You are an assistant that can call tools."));
history.add(Message.user("What's the weather in Hangzhou?"));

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
  // Echo the assistant tool-call turn back verbatim ...
  history.add(Message.assistant(message.getContent(), message.getToolCalls()));
  // ... then run each tool and append its JSON result.
  for (ToolCall call : message.getToolCalls()) {
    String result = runTool(call.getFunction().getName(), call.getFunction().getArguments());
    history.add(Message.tool(result, call.getFunction().getName(), call.getId()));
  }
}
```

The complete state machine (schema builder, JSON argument parsing, error results, `MAX_TURNS`
guard) is the runnable recipe
[ToolCallLoop](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java).

??? example "Full runnable example: ToolCallLoop.java (auto-synced)"
    ```java
    --8<-- "examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java"
    ```

## Async

`DashScopeAsyncClient` mirrors this surface with `CompletableFuture` / `Flowable` — see
[Async Client](async.md).

## Runnable examples

| Example | Shows |
|---|---|
| [ChatCompletionsCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreate.java) | Non-streaming + streaming |
| [ChatCompletionsCreateAsync](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java) | `CompletableFuture` + `Flowable` |
| [ChatCompletionsCreateEncrypted](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateEncrypted.java) | Encrypted HTTP channel |
| [ToolCallLoop](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/chat/ToolCallLoop.java) | Multi-turn tool-call agent loop |

??? example "Full runnable example: ChatCompletionsCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreate.java"
    ```
