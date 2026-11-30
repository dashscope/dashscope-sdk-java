# Errors and Diagnosis

3.0 throws **unchecked** exceptions rooted at
[DashScopeException](https://dashscope.github.io/dashscope-sdk-java/api/com/alibaba/dashscope/errors/DashScopeException.html)
(a `RuntimeException`) — no more checked `ApiException` / `NoApiKeyException` /
`InputRequiredException`. Every exception carries `code`, `statusCode`, `requestId`, `body`,
and the response `headers`.

## Exception family

```text
DashScopeException (RuntimeException)
├── ApiStatusException            — HTTP status errors
│   ├── BadRequestException           (400)
│   │   └── ContentFilterException    (business code: content filtering)
│   ├── AuthenticationException       (401)
│   ├── PermissionDeniedException     (403)
│   ├── NotFoundException             (404)
│   ├── RequestTooLargeException      (413)
│   ├── RateLimitException            (429)
│   ├── InternalServerException       (500)
│   ├── GatewayTimeoutException
│   └── ServiceUnavailableException
├── ApiConnectionException        — transport / IO failures
│   └── ApiTimeoutException           — request timed out
└── SdkException                  — SDK-side misuse
```

Business error codes (e.g. content filtering) are mapped to typed subclasses by `Errors`;
anything unmapped surfaces as the generic `DashScopeException` / `ApiStatusException` with the
raw `code` intact. SDK-side misuse may also throw plain `IllegalArgumentException`.

## Catching and diagnosing

```java
import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.RateLimitException;

try {
  ChatCompletion resp = client.chat().completions().create(params);
} catch (RateLimitException e) {
  // back off and retry later (the SDK already retried maxRetries times)
} catch (AuthenticationException e) {
  // check DASHSCOPE_API_KEY / workspace
} catch (DashScopeException e) {
  System.err.println("code=" + e.getCode()
      + " status=" + e.getStatusCode()
      + " requestId=" + e.getRequestId());
}
```

When reporting an issue, always include the **`requestId`** — it identifies the exact server-side
request.

| Symptom | Likely cause | What to do |
|---|---|---|
| `AuthenticationException` (401) | Missing / invalid API key | Check `DASHSCOPE_API_KEY`; see [Configuration](configuration.md) |
| `PermissionDeniedException` (403) | Key lacks access to the model / workspace | Check model authorization and `workspace` |
| `RateLimitException` (429) | QPS / quota exceeded | Back off; the SDK already retries with jitter |
| `ContentFilterException` | Input or output hit content filtering | Adjust the prompt / input |
| `ApiTimeoutException` | Request exceeded `timeout` | Raise `timeout` or use streaming |
| `ApiConnectionException` | Network / DNS / proxy failure | Check connectivity; enable wire logging (below) |
| `SdkException` / `IllegalArgumentException` | Missing required param, client misuse | Fix the call site |

## Automatic retries

The transport retries **retryable failures** before an exception reaches you:

- Retryable HTTP statuses: **408, 409, 429, 500, 502, 503, 504**, plus connection-level IO
  failures.
- Honors `Retry-After` / `Retry-After-ms` / `X-Should-Retry` response headers.
- Exponential backoff **500 ms → 8 s** with ±25% jitter; default `maxRetries = 2`
  (client-wide via `maxRetries(...)`, per call via `RequestOptions.maxRetries(...)`).
- **Streams are never retried** (SSE / WebSocket): a failed stream cannot be safely replayed
  (double billing / duplicated results). In-stream error frames surface as a final
  error-carrying chunk.

For application-level policies (circuit breaking, retry budgets) see the engineering example
[CircuitBreakerRetry](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/resilience/CircuitBreakerRetry.java).

??? example "Full runnable example: CircuitBreakerRetry.java (auto-synced)"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/resilience/CircuitBreakerRetry.java"
    ```

## Result-style errors (`raiseOnError(false)`)

Prefer the 2.x style of inspecting errors on the result? Build the client with
`raiseOnError(false)`:

```java
try (DashScopeClient client = DashScopeClient.builder()
    .raiseOnError(false)
    .build()) {
  ChatCompletion resp = client.chat().completions().create(params);
  if (resp.isError()) {
    System.err.println(resp.getCode() + ": " + resp.getMessage());
  }
}
```

Calls then return normally and `isError()` (plus `getCode()` / `getMessage()`) reports business
failures; in-stream error frames arrive as a final error-carrying chunk instead of throwing.

## Wire logging

Set `DASHSCOPE_NETWORK_LOGGING_LEVEL` to `BASIC`, `HEADERS`, or `BODY` (default `NONE`) to log
HTTP traffic through SLF4J. Credential headers are always redacted.

To reproduce failures offline with zero tokens and no API key, point `baseUrl` at a local mock
server — see the
[LocalMockDebugging example](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java).