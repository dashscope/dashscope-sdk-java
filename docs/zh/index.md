# DashScope Java SDK

<p class="hero-badges" markdown>
[**v{{ sdk_version }}**](release-notes.md){ .hero-badge }
[**JDK 8+**](#requirements){ .hero-badge }
[**Apache-2.0**](https://github.com/dashscope/dashscope-sdk-java/blob/main/LICENSE){ .hero-badge }
</p>

DashScope Java SDK 是**阿里云百炼（Model Studio）**的官方 Java 客户端：对话补全、多模态理解、
文本向量化、重排序、图像与视频生成、语音合成与识别、实时语音、微调，以及托管智能体与应用。

<div class="hero-cta" markdown>
[快速开始](quickstart.md){ .md-button .md-button--primary }
[获取 API Key](https://bailian.console.aliyun.com/){ .md-button }
</div>

SDK 采用类型化、资源风格的客户端 —— `DashScopeClient.builder().build()` —— 对标 OpenAI SDK 的
使用体验：一个客户端持有共享连接池，每项能力以类型化资源的形式挂载其上，响应是类型化对象，
失败默认抛出类型化异常。

需要迁移既有 2.x 代码？参见[从 2.x 迁移](migrating.md)。

## 特性

<div class="grid cards" markdown>

-   :material-package-variant:{ .lg .middle } **类型化资源**

    ---

    `client.chat()`、`client.images()`、`client.audio()`……每项能力都以
    类型化资源的形式挂载在同一个客户端上。

-   :material-sync:{ .lg .middle } **同步与异步**

    ---

    `DashScopeAsyncClient` 完整镜像同步表面：一元调用返回
    `CompletableFuture`，流式调用返回 RxJava `Flowable`。

-   :material-waveform:{ .lg .middle } **类文本流式**

    ---

    像遍历普通集合一样遍历 `ResponseStream<ChatCompletionChunk>`，
    每个 chunk 的 delta 携带内容增量。

-   :material-stethoscope:{ .lg .middle } **类型化错误与诊断**

    ---

    异常携带 `code` 与 `request_id`；可选重试与本地 mock 让失败可以
    离线调试。

-   :material-lock-outline:{ .lg .middle } **加密通道**

    ---

    可选的 RSA 信封加密，端到端保护敏感载荷。

-   :material-archive-outline:{ .lg .middle } **冻结的 2.x facade**

    ---

    完整 2.x 表面仍可从 `com.alibaba.dashscope.legacy_2x` 使用。

</div>

完整列表：[特性](features.md)。

## 环境要求 { #requirements }

- JDK 8 及以上。
- 百炼 API Key —— 在[百炼控制台](https://bailian.console.aliyun.com/)
  创建，然后导出环境变量：

```bash
export DASHSCOPE_API_KEY="sk-..."
```

## 安装

=== "Maven"

    ```xml
    <dependency>
        <groupId>com.alibaba</groupId>
        <artifactId>dashscope-sdk-java</artifactId>
        <version>{{ sdk_version }}</version>
    </dependency>
    ```

=== "Gradle"

    ```groovy
    implementation 'com.alibaba:dashscope-sdk-java:{{ sdk_version }}'
    ```

## 示例

### 创建客户端

```java
import com.alibaba.dashscope.DashScopeClient;

// 从配置链读取 DASHSCOPE_API_KEY（环境变量 / -Ddashscope.api.key / 配置文件）。
try (DashScopeClient client = DashScopeClient.builder().build()) {
  // 所有能力都挂载在 client 上
}
```

### 调用

=== "同步"

    ```java
    List<Message> messages = Arrays.asList(
        Message.system("You are a helpful assistant."),
        Message.user("Tell me a joke"));

    ChatCompletion resp = client.chat().completions().create(
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(messages)
            .build());

    System.out.println(resp.outputText());
    System.out.println(resp.getUsage().getTotalTokens());
    ```

=== "异步"

    ```java
    try (DashScopeAsyncClient client = DashScopeAsyncClient.builder().build()) {
      CompletableFuture<ChatCompletion> future = client.chat().completions().create(params);
      future.thenAccept(resp -> System.out.println(resp.outputText())).join();
    }
    ```

### 流式

调用 `createStreaming` 获得 `ResponseStream`。每个 chunk 的 delta 携带内容增量；流实现了
`AutoCloseable`，遍历结束后自动关闭：

```java
try (ResponseStream<ChatCompletionChunk> stream =
    client.chat().completions().createStreaming(
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(messages)
            .build())) {
  for (ChatCompletionChunk chunk : stream) {
    Delta delta = chunk.delta();
    if (delta != null && delta.getContent() != null) {
      System.out.print(delta.getContent());
    }
  }
}
```

完整流程见[快速开始](quickstart.md)，能力全景见[特性](features.md)。

## 错误与诊断

失败抛出类型化的 `DashScopeException` 子类，携带 `code`、`request_id` 与响应体；客户端默认对
幂等的传输失败做退避重试。参见[错误与诊断](guides/errors.md)与[配置](guides/configuration.md)。

## 旧版 2.x

完整 2.x 表面仍以冻结 facade 的形式保留在 `com.alibaba.dashscope.legacy_2x` 历史包路径下。
参见[旧版 2.x](legacy.md)。

## 依赖

SDK 基于 OkHttp（+ SSE）、Jackson、Gson、RxJava 2、SLF4J 与 victools jsonschema-generator 构建；
Lombok 仅编译期使用。完整列表见[关于](about.md)。

## 许可证

本项目采用 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0) 许可。