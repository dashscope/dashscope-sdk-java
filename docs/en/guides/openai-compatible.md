# OpenAI Compatible

The `openai()` namespace speaks the OpenAI-compatible protocol family on Bailian
(`/compatible-mode/v1`, derived from the `/api/v1` root): chat completions, embeddings, image
generation, and files. Accessors: `client.openai()` and `asyncClient.openai()`. Choose it when you
want OpenAI-shaped wire contracts (flat request bodies, OpenAI error envelopes); the native
resources (`chat()`, `embeddings()`, `images()`) keep the DashScope envelope and the extra
capabilities that only exist there.

??? example "Full runnable example: OpenAiChatCompletion.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiChatCompletion.java"
    ```

??? example "Full runnable example: OpenAiEmbedding.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiEmbedding.java"
    ```

??? example "Full runnable example: OpenAiImageGenerate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiImageGenerate.java"
    ```

## Chat completions

`create` sends a flat body (`model`, `messages`, `temperature`, ... at top level — no
`input`/`parameters` envelope) and reuses the native chat types. Extension keys
(`enable_thinking`, `top_k`, `enable_search`, ...) sit at top level too; anything else goes through
`extraInput`/`parameters` passthrough.

```java
ChatCompletion resp = client.openai().chat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("hello")))
        .build());
```

Streaming is SSE terminated by `data: [DONE]`. The `stream` flag is method-owned: `create` strips
any passthrough-injected `stream` key, `createStreaming` forces `stream=true`. Pass
`stream_options` via `parameters`:

```java
try (ResponseStream<ChatCompletionChunk> stream =
    client.openai().chat().completions().createStreaming(
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(Collections.singletonList(Message.user("hello")))
            .parameters(Collections.singletonMap("stream_options",
                Collections.singletonMap("include_usage", true)))
            .build())) {
  for (ChatCompletionChunk chunk : stream) {
    if (chunk.delta() != null && chunk.delta().getContent() != null) {
      System.out.print(chunk.delta().getContent());
    }
  }
}
```

The native-only `incrementalOutput` knob is ignored on this route.

## Embeddings

Flat `input` (a string or a string array) plus optional `dimensions` / `encodingFormat`. Text
embedding models only (`text-embedding-v1`..`v4`, `qwen3.7-text-embedding*`); the compatible
endpoint supports neither multimodal embeddings nor sparse output — use the native
`embeddings()` for those.

```java
OpenAiEmbeddingResponse resp = client.openai().embeddings().create(
    OpenAiEmbeddingCreateParams.builder()
        .model("text-embedding-v4")
        .input("杭州是浙江省的省会")
        .dimensions(1024)
        .build());
```

Invalid params (blank model, null/blank/empty input, non-positive dimensions, an
`encodingFormat` other than `float` / `base64`) fail in `build()` before any request.

`encodingFormat("base64")` returns the vector as a base64 string: read it with
`Item.getEmbeddingBase64()` (`getEmbedding()` is null in that case); the default `float` answer
keeps `getEmbedding()`.

## Images

`generate` is synchronous only — the compatible endpoint has no async task, streaming, or
`/images/edits` variant (use the native `images()` for those). Models: `qwen-image-3.0-pro`,
`qwen-image-3.0`, `qwen-image-2.1-pro`, `qwen-image-2.1-turbo`.

```java
OpenAiImageResponse resp = client.openai().images().generate(
    OpenAiImageGenerateParams.builder()
        .model("qwen-image-2.1-turbo")
        .prompt("一间有着精致窗户的花店")
        .size("1024x1024")
        .n(1)
        .build());
for (String url : resp.getImageUrls()) {
  System.out.println(url);
}
```

- `size` uses letter `x`; a `*` separator is normalized to `x` automatically.
- Reference images: `image(String)` or `image(List<String>)` — at most 3 for `qwen-image-3.0*`,
  at most 10 for `qwen-image-2.1*`. `promptExtendMode("agent")` is text-to-image only.
- Extension knobs: `negativePrompt` is `qwen-image-3.0*` only and is rejected in `build()` for
  other models. `build()` also checks the `n` / `seed` ranges, the per-family image limits above
  and `promptExtendMode("agent")`; `promptExtend`, `enableThinking` and `watermark` are sent as-is.
  Unknown keys go through `extraBody` (named keys win).
- `responseFormat("b64_json")` returns base64 without a `data:` prefix (`Item.getB64Json()`).
- Result URLs expire after 24 hours. Generation can take minutes — raise the client timeout
  (official guidance: at least 600s):

```java
DashScopeClient slow = client.withOptions(
    ClientOptions.builder().timeout(Duration.ofSeconds(600)).build());
```

## Files

`openai().files()` delegates to the same compatible-mode service as `batches().files()`
(upload/content/list/get/delete on `/compatible-mode/v1/files`) — identical types and contract;
see [Batches and Batch Chat](batches.md).

## Async twins

`asyncClient.openai()` mirrors everything on the client executor: `CompletableFuture` for unary
calls, `Flowable` for streaming.

```java
CompletableFuture<ChatCompletion> future =
    asyncClient.openai().chat().completions().create(params);
asyncClient.openai().chat().completions().createStreaming(params)
    .subscribe(chunk -> {
      if (chunk.delta() != null && chunk.delta().getContent() != null) {
        System.out.print(chunk.delta().getContent());
      }
    });
```

## Errors and request IDs

OpenAI error envelopes (`{"error":{"message","type","param","code"}}`) map to the same typed
exceptions as the rest of the SDK (`AuthenticationException`, `BadRequestException`, ...). The
compatible endpoints carry the request ID in the `x-request-id` response header;
`getRequestId()` reads it automatically.