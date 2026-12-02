# 关于

## 项目

`dashscope-sdk-java` 是 [DashScope](https://dashscope.aliyuncs.com) / 阿里云百炼
（Model Studio）的官方 Java 客户端。运行期要求 **Java 8+**，以 JDK 8 工具链构建（在现代 JDK 上
以 `release 8` 交叉校验）。

- 源码：[github.com/dashscope/dashscope-sdk-java](https://github.com/dashscope/dashscope-sdk-java)
- 制品：Maven Central 上的 [`com.alibaba:dashscope-sdk-java`](https://central.sonatype.com/artifact/com.alibaba/dashscope-sdk-java)
- 服务文档：[百炼帮助中心](https://help.aliyun.com/zh/model-studio/)
- API 文档：[API 参考](reference.md)页链接 `/api/` 下自动生成的 Javadoc。

## 许可证

Apache License 2.0 —— 见
[LICENSE](https://github.com/dashscope/dashscope-sdk-java/blob/main/LICENSE) 与
[NOTICE](https://github.com/dashscope/dashscope-sdk-java/blob/main/NOTICE)。

## 兼容性与版本策略

- 3.x 是面向 Java 8+ 的资源式客户端主线。
- 在 3.x 制品使用冻结的 2.x API 时，需要改用 `com.alibaba.dashscope.legacy_2x.*` 的 import。该层已废弃，计划在 4.0 移除，见[迁移指南](migrating.md)。
- 文档对应源码版本：**{{ sdk_version }}**。已发布版本见[发行说明](release-notes.md)。

## 获取帮助

- 通过 [GitHub Issues](https://github.com/dashscope/dashscope-sdk-java/issues) 报告缺陷、提出需求。
- 先看[快速开始](quickstart.md)，去[示例中心](examples.md)找可运行代码，或按[错误与诊断](guides/errors.md)排查失败请求。
- 贡献代码或文档见[开发者指南](develop.md)。

## 运行期依赖

版本以根
[`pom.xml`](https://github.com/dashscope/dashscope-sdk-java/blob/main/pom.xml) 声明为准：

| 依赖 | 版本 | 作用 |
|---|---|---|
| `com.squareup.okhttp3:okhttp` | 4.12.0 | HTTP 传输（共享连接池） |
| `com.squareup.okhttp3:okhttp-sse` | 4.12.0 | 流式所需的 server-sent events |
| `com.squareup.okhttp3:logging-interceptor` | 4.12.0 | 可选的网络日志 |
| `com.squareup.okio:okio` | 3.6.0 | OkHttp I/O 层 |
| `org.jetbrains.kotlin:kotlin-stdlib-jdk8` | 1.8.21 | OkHttp 4.x 所需 |
| `com.fasterxml.jackson.core:jackson-databind` | 2.22.4 | 类型化请求/响应（反）序列化 |
| `com.google.code.gson:gson` | 2.8.9 | 共享工具中的 JSON 处理 |
| `io.reactivex.rxjava2:rxjava` | 2.2.21 | 异步流式（`Flowable`） |
| `org.slf4j:slf4j-api` | 2.0.7 | 日志门面；日志实现由应用自行提供 |
| `com.github.victools:jsonschema-generator` | 4.31.1 | 工具/函数调用 JSON schema 生成 |
| `org.projectlombok:lombok` | 1.18.42 | **仅编译期**（`provided`）—— builder，非运行期依赖 |
