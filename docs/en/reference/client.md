# Client & configuration

| API | Role |
| --- | --- |
| {{ javadoc("DashScopeClient", "DashScopeClient.html") }} | Synchronous resource client; reuse and close it when done. |
| {{ javadoc("DashScopeAsyncClient", "DashScopeAsyncClient.html") }} | Async resource client; unary calls use `CompletableFuture` and streaming calls use `Flowable` where supported. |
| {{ javadoc("ClientOptions", "ClientOptions.html") }} | Client-wide credentials, endpoints, timeout, retries, executor and HTTP transport. |
| {{ javadoc("RequestOptions", "RequestOptions.html") }} | Per-request options including headers and encryption. |
| {{ javadoc("ResolvedConfig", "config/ResolvedConfig.html") }} | Resolved client settings. |

See [configuration](../guides/configuration.md) for precedence and [async client](../guides/async.md) for lifecycle and capabilities.
