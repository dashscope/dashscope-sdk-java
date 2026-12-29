# Responses

The OpenAI-compatible Responses API (`client.responses()`) keeps conversation state on the
server. Requests go to the compatible-mode endpoint (`/compatible-mode/v1/responses`); an
explicit `baseUrl` is used as-is.

## Create and multi-turn

```java
try (DashScopeClient client = DashScopeClient.builder().build()) {
  StoredResponse first = client.responses().create(
      ResponseCreateParams.builder().model("qwen-plus").input("My name is Kevin.").build());
  StoredResponse second = client.responses().create(
      ResponseCreateParams.builder().model("qwen-plus")
          .input("What is my name?").previousResponseId(first.getId()).build());
  System.out.println(second.outputText());
}
```

`previousResponseId` and `conversation` are mutually exclusive (local validation). With
`previousResponseId`, the previous turn's `instructions` are **not** inherited; an input array
is appended **after** the stored history.

## Streaming (single-use)

```java
try (ResponsesStream stream = client.responses().createStreaming(params)) {
  for (String delta : stream.textStream()) System.out.print(delta);
}
// or, on a fresh stream:
try (ResponsesStream stream = client.responses().createStreaming(params)) {
  StoredResponse full = stream.getFinalResponse(); // terminal completed/failed/incomplete
}
```

Consume a stream ONE way: iterate events, read `textStream()`/`reasoningStream()`, or call
`getFinalResponse()`. The latter returns the terminal `StoredResponse` for `completed`, `failed`,
or `incomplete` regardless of `raiseOnError`; inspect the response for terminal status and error
details. A stream that ends without a terminal event throws `DashScopeException`; mid-stream error
frames still follow `raiseOnError`.

## Tools and function-call round trips

Typed builders (`FunctionTool`, `FileSearchTool`, `McpTool`, and the parameterless markers
`ResponseTools.WebSearchTool`, `ResponseTools.WebExtractorTool` — declare together with
`web_search`, `ResponseTools.CodeInterpreterTool`, `ResponseTools.WebSearchImageTool`,
`ResponseTools.ImageSearchTool`) or raw `Map`/`JsonNode` pass-through. When returning tool results, each
`function_call_output` item must **immediately follow** its matching `function_call` (same
`call_id`) in the input array — validated locally.

## Input items wire contract

Input is a string or a list of items passed through verbatim. Roles: `user`/`assistant`/
`system`/`developer`. Content blocks include `input_text`, `input_image` (URL or Data URI),
`input_file` (PDF URL, ≤100MB; page cap 50 with `ocrOptions.task=document_parsing`, else 10),
`input_audio`/`input_video` (omni models only), `output_text` (assistant), `reasoning`
(encrypted content must be replayed verbatim), `function_call`, `function_call_output`
(output may be multimodal), and `prompt_cache_breakpoint` markers (qwen4-max only).
Unknown fields are preserved, not dropped.

## Pagination, session cache, async

`client.responses().inputItems().list(id, CursorListParams.builder().limit(20).build())` returns
an `InputItemList` (cursor pagination via `nextPage()`/`iterPages()`; `after` takes the raw
cursor). Note `InputItemList.getCreatedAt()` is Unix **milliseconds** while
`StoredResponse.getCreatedAt()` is Unix **seconds**. `sessionCache(true/false)` sends the
`x-dashscope-session-cache: enable/disable` header. Async twin: `asyncClient.responses()`
(`CompletableFuture` + `Flowable<ResponseStreamEvent>`).

## Server semantics to know

- Response ids are retrievable for **7 days**.
- Max input context is about **80% of the model window** (room is reserved for built-in tools
  and reasoning); overflow is **silently truncated**, not an error.
- `parallelToolCalls` defaults to true; kimi-k3 does not guarantee serial semantics.
- Non-directly-supplied text models get basic compatibility only.
- `enableThinking` is deprecated (warn-once); use `reasoning.effort`
  (`none`/`minimal`/`low`/`medium`/`high`/`xhigh`/`max`; model defaults differ — qwen4-max
  defaults to high, qwen3.8 series to xhigh, deepseek/glm/kimi vary).