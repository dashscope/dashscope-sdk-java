# 关于

## 项目

`dashscope-sdk-java` 是 [DashScope](https://dashscope.aliyuncs.com) / 阿里云百炼
（Model Studio）的官方 Java 客户端。运行期要求 **Java 8+**，以 JDK 8 工具链构建（在现代 JDK 上
以 `release 8` 交叉校验）。

- 源码：[github.com/dashscope/dashscope-sdk-java](https://github.com/dashscope/dashscope-sdk-java)
- 制品：Maven Central 上的 [`com.alibaba:dashscope-sdk-java`](https://central.sonatype.com/artifact/com.alibaba/dashscope-sdk-java)
- API 文档：[API 参考](reference.md)页链接 `/api/` 下自动生成的 Javadoc。

## 许可证

Apache License 2.0 —— 见
[LICENSE](https://github.com/dashscope/dashscope-sdk-java/blob/main/LICENSE) 与
[NOTICE](https://github.com/dashscope/dashscope-sdk-java/blob/main/NOTICE)。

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
| `org.slf4j:slf4j-api` | 2.0.7 | 日志门面（自带绑定） |
| `com.github.victools:jsonschema-generator` | 4.31.1 | 工具/函数调用 JSON schema 生成 |
| `org.projectlombok:lombok` | 1.18.42 | **仅编译期**（`provided`）—— builder，非运行期依赖 |

## 参与贡献

- 通过 [GitHub Issues](https://github.com/dashscope/dashscope-sdk-java/issues) 报告缺陷、提出需求。
- 欢迎 Pull Request；CI 门禁为 `build-and-test`（JDK 8）、linter（google-java-format）与离线
  示例套件（`mvn -f examples/pom.xml clean test`）。
- 可运行的起点位于
  [`examples/`](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples) —— 原子能力、
  工程配方、智能体配方与真实场景。
- 文档位于 `docs/`（本站）；维护指南（双语布局、本地构建、CI 发布）见仓库的 `docs/README.md`。