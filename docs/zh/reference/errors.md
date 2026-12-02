# 错误（Errors）

{{ javadoc("DashScopeException", "errors/DashScopeException.html") }} 是 3.x 客户端的非受检异常基类。鉴权、限流、超时、传输和 SDK 异常类见 {{ javadoc("errors 包", "errors/package-summary.html") }}。

`CompletableFuture` 调用中，查看 `CompletionException` 的 cause。排查和恢复流程见[错误与诊断](../guides/errors.md)。
