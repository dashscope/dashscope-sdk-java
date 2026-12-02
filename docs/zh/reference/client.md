# 客户端与配置

| API | 用途 |
| --- | --- |
| {{ javadoc("DashScopeClient", "DashScopeClient.html") }} | 同步资源客户端，用完后关闭。 |
| {{ javadoc("DashScopeAsyncClient", "DashScopeAsyncClient.html") }} | 异步资源客户端；支持的接口以 `CompletableFuture` 返回一元结果，以 `Flowable` 返回流。 |
| {{ javadoc("ClientOptions", "ClientOptions.html") }} | 客户端级凭据、端点、超时、重试、执行器和 HTTP 传输。 |
| {{ javadoc("RequestOptions", "RequestOptions.html") }} | 请求级覆盖，包括额外请求头与加密。 |
| {{ javadoc("ResolvedConfig", "config/ResolvedConfig.html") }} | 解析后的客户端配置。 |

配置优先级见[配置](../guides/configuration.md)，生命周期与能力范围见[异步客户端](../guides/async.md)。
