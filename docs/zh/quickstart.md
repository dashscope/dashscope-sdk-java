# 快速开始

几分钟内从零跑通一个流式对话响应。

## 1. 环境要求

- JDK 8 及以上（`java -version`）。
- Maven 3.6+ 或 Gradle 6+。
- 百炼 API Key —— 在[百炼控制台](https://www.alibabacloud.com/help/en/model-studio/get-api-key)创建。

## 2. 安装

=== "Maven"

    ```xml
    <dependency>
        <groupId>com.alibaba</groupId>
        <artifactId>dashscope-sdk-java</artifactId>
        <version>{{ sdk_version }}</version>
    </dependency>
    ```

=== "Gradle (Groovy)"

    ```groovy
    implementation 'com.alibaba:dashscope-sdk-java:{{ sdk_version }}'
    ```

=== "Gradle (Kotlin)"

    ```kotlin
    implementation("com.alibaba:dashscope-sdk-java:{{ sdk_version }}")
    ```

## 3. 配置 API Key

客户端按配置链解析凭据：系统属性 `-Ddashscope.api.key=sk-...` → 环境变量 `DASHSCOPE_API_KEY` →
SDK 配置文件。最简单的做法：

```bash
export DASHSCOPE_API_KEY="sk-..."
```

也可以显式传入：`DashScopeClient.builder().apiKey("sk-...").build()`。
完整配置链（base URL、region、workspace、超时、代理）见「配置」指南。

## 4. 第一次调用（同步）

```java
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Arrays;
import java.util.List;

public class QuickStart {
  public static void main(String[] args) {
    List<Message> messages = Arrays.asList(
        Message.system("You are a helpful assistant."),
        Message.user("请用一句话介绍杭州"));

    try (DashScopeClient client = DashScopeClient.builder().build()) {
      ChatCompletion resp = client.chat().completions().create(
          ChatCompletionCreateParams.builder()
              .model("qwen-plus")
              .messages(messages)
              .build());
      System.out.println(resp.outputText());
      System.out.println("usage: " + resp.getUsage().getTotalTokens()
          + " tokens, request_id: " + resp.getRequestId());
    }
  }
}
```

客户端实现了 `AutoCloseable`：try-with-resources 会释放共享连接池。请创建一个客户端并复用 ——
所有能力都以类型化资源的形式挂载其上。

## 5. 流式

`createStreaming` 返回 `ResponseStream<ChatCompletionChunk>` —— 可遍历且 `AutoCloseable`。
SDK 默认向服务端请求增量帧，因此每个 chunk 的 delta 就是内容增量。将以下完整示例保存为 `QuickStartStreaming.java`：

```java
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.completions.Delta;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Collections;

public class QuickStartStreaming {
  public static void main(String[] args) {
    ChatCompletionCreateParams params = ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("请用一句话介绍杭州")))
        .build();

    try (DashScopeClient client = DashScopeClient.builder().build();
        ResponseStream<ChatCompletionChunk> stream =
            client.chat().completions().createStreaming(params)) {
      for (ChatCompletionChunk chunk : stream) {
        Delta delta = chunk.delta();
        if (delta != null && delta.getContent() != null) {
          System.out.print(delta.getContent());
          System.out.flush();
        }
      }
      System.out.println();
    }
  }
}
```

## 6. 异步

`DashScopeAsyncClient` 的一元接口返回 `CompletableFuture`，流式接口返回 RxJava `Flowable`。
支持的资源范围和语音限制见[异步客户端](guides/async.md)。将以下完整示例保存为 `QuickStartAsync.java`：

```java
import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.types.completions.ChatCompletion;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.completions.Delta;
import com.alibaba.dashscope.types.messages.Message;
import io.reactivex.Flowable;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;

public class QuickStartAsync {
  public static void main(String[] args) {
    ChatCompletionCreateParams params = ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("请用一句话介绍杭州")))
        .build();

    try (DashScopeAsyncClient client = DashScopeAsyncClient.builder().build()) {
      CompletableFuture<ChatCompletion> future = client.chat().completions().create(params);
      future.thenAccept(resp -> System.out.println(resp.outputText())).join();

      Flowable<ChatCompletionChunk> stream = client.chat().completions().createStreaming(params);
      stream.blockingForEach(chunk -> {
        Delta delta = chunk.delta();
        if (delta != null && delta.getContent() != null) {
          System.out.print(delta.getContent());
        }
      });
      System.out.println();
    }
  }
}
```

??? example "完整可运行示例：ChatCompletionsCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreate.java"
    ```

??? example "完整可运行示例：ChatCompletionsCreateAsync.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/ChatCompletionsCreateAsync.java"
    ```

## 错误处理

请求失败默认抛出 `DashScopeException` 的类型化子类。异步一元调用可从 `CompletionException` 获取 cause。排查时记录请求 ID 和错误码；加重试前先看[错误与诊断](guides/errors.md)。

## 下一步

- [特性](features.md) —— 能力全景。
- [能力速查示例](guides/recipes.md) —— 按能力找最小调用和可运行类。
- 「指南」分区 —— 对话与工具调用、多模态、向量化、语音、图像/视频、文件与微调、AgentStudio、
  分词器、配置、错误、本地 Mock 调试。
- [API 总览](reference.md) —— 按能力查找生成的 Javadoc。
- [迁移指南](migrating.md) —— 将 2.x 代码迁移到 3.0。
- [示例中心](examples.md) —— 按能力找代码，先跑离线 Mock，再试真实调用或完整应用。
