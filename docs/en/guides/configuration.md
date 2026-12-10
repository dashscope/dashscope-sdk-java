# Configuration

Every setting resolves through a config chain:

**builder > JVM system property > environment variable > `~/.dashscope/config.toml` > default**

`wsBaseUrl` has no config-file key; `raiseOnError`, `httpClient` and `executor` are builder-only.
The API key additionally falls back to the 1.x key file (`DASHSCOPE_API_KEY_FILE_PATH` or
`~/.dashscope/api_key`), so `DashScopeClient.builder().build()` works with just
`DASHSCOPE_API_KEY` exported.

## Client options

Client-level options (`DashScopeClient.builder()` / `DashScopeAsyncClient.builder()`):

| Builder method | Environment variable | Default | Description |
|---|---|---|---|
| `apiKey(...)` | `DASHSCOPE_API_KEY` | — | API key (config chain above) |
| `baseUrl(...)` | `DASHSCOPE_BASE_URL` / `DASHSCOPE_HTTP_BASE_URL` | region endpoint | HTTP base URL |
| `wsBaseUrl(...)` | `DASHSCOPE_WEBSOCKET_BASE_URL` | region endpoint | WebSocket base URL |
| `workspace(...)` | `DASHSCOPE_WORKSPACE` | — | Workspace id (required by some APIs, e.g. decision) |
| `region(...)` | `DASHSCOPE_REGION` | `cn-beijing` | MaaS gateway region |
| `timeout(...)` | `DASHSCOPE_TIMEOUT` | 5 minutes | Single-request timeout (`Duration`) |
| `maxRetries(...)` | `DASHSCOPE_MAX_RETRIES` | 2 | Automatic retries on retryable failures |
| `raiseOnError(...)` | — | `true` | `false` switches to 2.x-style `isError()` returns |
| `wsPingInterval(...)` | `DASHSCOPE_WS_PING_INTERVAL` | 0 (off) | WebSocket keepalive ping; 20–30 s behind NAT/proxies |
| `httpClient(...)` | — | SDK-owned | Inject your own `OkHttpClient` (you own its lifecycle) |
| `executor(...)` | — | SDK-owned | Inject the async executor (you own its lifecycle) |

```java
try (DashScopeClient client = DashScopeClient.builder()
    .apiKey(System.getenv("DASHSCOPE_API_KEY"))
    .workspace("llm-xxxx")
    .timeout(Duration.ofSeconds(60))
    .maxRetries(3)
    .build()) {
  // ...
}
```

Each setting also has a JVM system property (e.g. `-Ddashscope.api.key=sk-...`,
`-Ddashscope.base.url=http://127.0.0.1:8000/api/v1`, `-Ddashscope.timeout=60`), which sits between the
builder and the environment variable in the chain.

## Config file

The config file is a flat `key = value` TOML subset; duration values are in **seconds**.
Its path defaults to `~/.dashscope/config.toml` and can be overridden with `DASHSCOPE_CONFIG`:

```toml
# ~/.dashscope/config.toml
api_key = "sk-..."
workspace = "llm-xxxx"
region = "cn-beijing"
timeout = 300          # seconds
max_retries = 2
ws_ping_interval = 0   # seconds, 0 = off
```

Without `base_url`, the SDK resolves the endpoint from the region and workspace. To override the native HTTP endpoint, provide the full API root (for example, `https://dashscope.aliyuncs.com/api/v1`); the SDK does not append `/api/v1` to an explicit URL.

### Region policy

`region` and `workspace` must be lowercase DNS labels (`^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$`).
With a workspace configured, any safe region label is accepted — new regions work without an SDK
upgrade; an unknown region logs a warning asking you to verify the workspace/API key belong to it.
Without a workspace (legacy shared gateway), the region must have a known shared-gateway mapping;
otherwise resolution fails with a hint to configure a workspace or an explicit `baseUrl`.
An explicit `baseUrl`/`wsBaseUrl` bypasses the endpoint mapping for that branch (the DNS-label
check still applies).

## Per-request overrides

Every resource method has a `(params, RequestOptions)` overload. Null fields inherit the client
config.

```java
import com.alibaba.dashscope.RequestOptions;
import java.time.Duration;

RequestOptions options = RequestOptions.builder()
    .timeout(Duration.ofSeconds(30))
    .maxRetries(0)
    .header("X-Custom-Header", "value")
    .enableEncryption(true)   // DashScope encrypted HTTP channel for this call
    .build();
client.chat().completions().create(params, options);
```

`RequestOptions` supports `timeout`, `maxRetries`, `apiKey`, `workspace`, extra `headers`,
`enableEncryption`, and `wsQueueCapacity` (bounded WebSocket event buffering).

## Encrypted channel

`enableEncryption(true)` turns on the DashScope encrypted HTTP channel (RSA envelope
encryption) for that call — useful for sensitive payloads. End-to-end example:
[ChatCompletionsCreateEncrypted](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateEncrypted.java).

??? example "Full runnable example: ChatCompletionsCreateEncrypted.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateEncrypted.java"
    ```

## Custom HTTP client & executor

Inject your own `OkHttpClient` to control proxies, connection pools, or interceptors — when you
inject it, **you own its lifecycle** (the SDK will not shut it down on `close()`). The same
applies to `executor(...)` on the async client.

```java
OkHttpClient http = new OkHttpClient.Builder()
    .proxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress("proxy.corp", 8080)))
    .build();
try (DashScopeClient client = DashScopeClient.builder().httpClient(http).build()) {
  // ...
}
```

## Logging & telemetry

- **Wire logging** (environment variable only): `DASHSCOPE_NETWORK_LOGGING_LEVEL` = `BASIC`,
  `HEADERS`, or `BODY` (default `NONE`). The built-in logger masks only predefined headers, not custom credential headers. `BODY` can log request and response content. See [Errors and Diagnosis](errors.md#wire-logging).
- **Telemetry opt-out**: `DASHSCOPE_DISABLE_SDK_HEADERS=1` (or `true`) drops the
  `x-dashscope-sdk-client` / `x-dashscope-sdk-session-id` tracking headers; `User-Agent` and
  caller-set headers are unaffected.

## AgentStudio endpoint

The 3.0 `baseUrl` does **not** apply to AgentStudio. Its endpoint is overridden separately with
`DASHSCOPE_AGENTSTUDIO_URL`.
