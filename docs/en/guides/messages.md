# Anthropic Messages

The Anthropic-compatible Messages API (`client.messages()`). The default endpoint derives the
`/apps/anthropic` root from `/api/v1` and posts to `/v1/messages`; an explicit `baseUrl` is used
as-is. Every create carries `anthropic-version: 2023-06-01`.

## Create

```java
Map<String, Object> message = new LinkedHashMap<>();
message.put("role", "user");
message.put("content", "Hello");
AnthropicMessage reply = client.messages().create(
    MessageCreateParams.builder().model("qwen-plus").maxTokens(1024)
        .messages(Collections.singletonList(message)).build());
System.out.println(reply.text());
```

- `maxTokens` is required and positive. Its semantics differ per model: qwen4-max / qwen3.8 /
  deepseek-v4 / glm-5.3 cap **reply + thinking combined**; other models cap the reply only.
- `temperature` must be in **[0, 2)** on the Bailian Messages API (the official Anthropic
  [0, 1] range does not apply).
- `toolChoice("auto")` becomes `{"type": "auto"}` on the wire; Anthropic-shaped maps pass
  through.
- `thinking.budgetTokens` is deprecated (warn-once) — use `outputConfig.effort`.
  `thinking.display=summarized` returns a summary plus signature; the signature may be an
  empty string when no thinking was produced or encryption failed.

## Web search billing marker

Declaring a server `web_search` tool (name `web_search` + date-suffixed `web_search_*` type)
auto-injects `x-anthropic-billing-header: cc_entrypoint=cli;` into `system` (null → marker-only
block list; string → text block + marker; list → appended). A caller-provided marker wins.

## Streaming and aggregation

```java
try (MessagesStream stream = client.messages().createStreaming(params)) {
  for (String delta : stream.textStream()) System.out.print(delta);
}
try (MessagesStream stream = client.messages().createStreaming(params)) {
  AnthropicMessage full = stream.getFinalMessage(); // MessageBuilder aggregation
}
```

Anthropic streams have no terminal full-message event: `MessageBuilder` (standalone,
unit-testable) reassembles `message_start` / `content_block_*` / `message_delta` /
`message_stop`, buffering `input_json_delta` fragments into tool input and merging usage by
field presence (input/cache counters are never zeroed). A stream without `message_stop` throws
`DashScopeException`. `thinkingStream()` exposes thinking deltas. Async twin:
`asyncClient.messages()` (`Flowable<AnthropicStreamEvent>`).

## Usage and caching notes

- `usage.promptTokensDetails.cachedTokens` equals `cacheReadInputTokens` — do **not** add them.
- Explicit cache (`cacheControl`, type `ephemeral`) requires a minimum cacheable length of
  **1024 tokens**.
- Structured output: strict mode on qwen3.8/3.7/deepseek/glm series; other models use plain
  JSON mode and the prompt **must contain the keyword "json"** or the server errors.