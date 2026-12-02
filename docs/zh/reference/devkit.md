# 开发工具

Java 通过配置与传输注入支持开发调试，并没有独立的 `devkit` 包。可通过 builder 指向测试端点，或用 {{ javadoc("ClientOptions", "ClientOptions.html") }} 注入自己的 OkHttp client；请求级选项见 {{ javadoc("RequestOptions", "RequestOptions.html") }}。

回环 Mock 见[本地 Mock 调试](../guides/local-mock.md)，Maven 干跑见[示例中心](../examples.md)。错误字段与日志见[错误与诊断](../guides/errors.md)。
