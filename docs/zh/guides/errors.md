# 错误与诊断

3.0 抛出以
{{ javadoc("DashScopeException", "errors/DashScopeException.html") }}
为根的 **unchecked** 异常（`RuntimeException`）—— 不再有 checked 的 `ApiException` /
`NoApiKeyException` / `InputRequiredException`。每个异常都携带 `code`、`statusCode`、
`requestId`、`body` 与响应 `headers`。

## 异常族

```text
DashScopeException (RuntimeException)
├── ApiStatusException            — HTTP 状态错误
│   ├── BadRequestException           (400)
│   │   └── ContentFilterException    (业务码：内容过滤)
│   ├── AuthenticationException       (401)
│   ├── PermissionDeniedException     (403)
│   ├── NotFoundException             (404)
│   ├── RequestTooLargeException      (413)
│   ├── RateLimitException            (429)
│   ├── InternalServerException       (500)
│   ├── GatewayTimeoutException
│   └── ServiceUnavailableException
├── ApiConnectionException        — 传输 / IO 失败
│   └── ApiTimeoutException           — 请求超时
└── SdkException                  — SDK 侧误用
```

业务错误码（如内容过滤）由 `Errors` 映射为类型化子类；未映射的错误以通用
`DashScopeException` / `ApiStatusException` 呈现，原始 `code` 保持不变。SDK 侧误用也可能抛出
普通的 `IllegalArgumentException`。

## 捕获与诊断

```java
import com.alibaba.dashscope.errors.AuthenticationException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.RateLimitException;

try {
  ChatCompletion resp = client.chat().completions().create(params);
} catch (RateLimitException e) {
  // SDK 可能已重试；按应用的退避和重试预算决定下一步
} catch (AuthenticationException e) {
  // 检查 DASHSCOPE_API_KEY / workspace
} catch (DashScopeException e) {
  System.err.println("code=" + e.getCode()
      + " status=" + e.getStatusCode()
      + " requestId=" + e.getRequestId());
}
```

反馈问题时请务必附上 **`requestId`** —— 它能定位到确切的服务端请求。

| 症状 | 可能原因 | 处理方式 |
|---|---|---|
| `AuthenticationException`（401） | API key 缺失 / 无效 | 检查 `DASHSCOPE_API_KEY`；见[配置](configuration.md) |
| `PermissionDeniedException`（403） | key 无权访问该模型 / 工作空间 | 检查模型授权与 `workspace` |
| `RateLimitException`（429） | 超出 QPS / 配额 | 退避；SDK 已带抖动重试 |
| `ContentFilterException` | 输入或输出触发内容过滤 | 调整 prompt / 输入 |
| `ApiTimeoutException` | 请求超过 `timeout` | 调大 `timeout` 或改用流式 |
| `ApiConnectionException` | 网络 / DNS / 代理故障 | 检查连通性；开启 wire 日志（见下） |
| `SdkException` / `IllegalArgumentException` | 缺少必填参数、客户端误用 | 修正调用处 |

## 自动重试

SDK 重试策略按请求的重试设置和失败类型判断，不检查操作是否幂等：

- 可重试 HTTP 状态：**408、409、429、500、502、503、504**，以及连接级 IO 失败。
- 遵循 `Retry-After` / `Retry-After-ms` / `X-Should-Retry` 响应头。
- 指数退避 **500 ms → 8 s**，±25% 抖动；默认 `maxRetries = 2`
  （客户端级 `maxRetries(...)`，逐请求 `RequestOptions.maxRetries(...)`）。
- **SSE 请求与 WebSocket 握手不走 SDK 的自动重试策略。** 不要自动重放已经开始输出的流。

提交生成或训练任务等有副作用的操作，不要假定 SDK 会因为请求非幂等而跳过重试。要关闭该请求的 SDK 重试，可传入 `RequestOptions.builder().maxRetries(0).build()`；已取得任务 ID 时，优先查询原任务。

应用级策略（熔断、重试预算）参见工程示例
[CircuitBreakerRetry](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/resilience/CircuitBreakerRetry.java)。

??? example "完整可运行示例：CircuitBreakerRetry.java（自动同步）"
    ```java
    --8<-- "examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/resilience/CircuitBreakerRetry.java"
    ```

## 结果式错误（`raiseOnError(false)`）

更喜欢 2.x 那样在结果上检查错误？用 `raiseOnError(false)` 构建客户端：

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

可表示为结果的非流式错误通过 `isError()`（配合 `getCode()` / `getMessage()`）读取。流内错误默认抛出异常；设为 `false` 时，对话这类能够表示错误的流返回一个最终的错误 chunk。无法用结果承载错误的流（例如原始音频字节）仍抛出异常，建流时的非成功 HTTP 响应也仍会抛出异常。

## Wire 日志 { #wire-logging }

将 `DASHSCOPE_NETWORK_LOGGING_LEVEL` 设为 `BASIC`、`HEADERS` 或 `BODY`（默认 `NONE`），即可通过
SLF4J 输出 HTTP 流量日志。内置日志屏蔽 `Authorization`、`Proxy-Authorization`、`Cookie`、`Set-Cookie` 和 `X-DashScope-EncryptionKey`，不自动屏蔽自定义凭据头。`BODY` 可能记录含敏感信息的请求和响应正文；启用前确认数据适合记录，分享日志前先检查并脱敏。

要零 token、无 API key 地离线复现失败，把 `baseUrl` 指向本地 mock 服务器 —— 参见
[LocalMockDebugging 示例](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/02_advanced_engineering/com/alibaba/dashscope/examples/engineering/testing/LocalMockDebugging.java)。
