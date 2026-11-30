# 从 2.x 迁移

3.0 是一次有意的 **FQCN、源码与二进制兼容性断裂**。除 AgentStudio 外的旧版 2.x API 移入
`com.alibaba.dashscope.legacy_2x.*`，带有类型级 `@Deprecated`（`-Xlint:deprecation` 可查看详情），
并将在 **4.0 中移除**。AgentStudio（`com.alibaba.dashscope.applications.agentstudio.*`）与
`shared` 不在废弃之列。

两条迁移路径：

1. **先保持可编译** —— 给 2.x import 加上 `legacy_2x` 前缀（见[旧版 2.x](legacy.md)）。
2. **迁移到 3.0 客户端** —— 使用下方对照表；新代码应始终使用 3.0。

## 入口对照表

| 2.x 类（`com.alibaba.dashscope.*`） | 3.0 等价物（`client.*`） |
|---|---|
| `aigc.generation.Generation` | `chat().completions().create / createStreaming` |
| `aigc.multimodalconversation.MultiModalConversation` | `multimodal().chat().create / createStreaming` |
| `embeddings.TextEmbedding` / `BatchTextEmbedding` | `embeddings().create` |
| `rerank.TextReRank` | `rerank().create` |
| `aigc.imagesynthesis.ImageSynthesis` | `images().generate` + `jobs().create / wait / fetch` |
| `aigc.videosynthesis.VideoSynthesis` | `videos().generate` + `jobs().*` |
| `app.Application` | `apps().completions().create / createStreaming` |
| `decision.DecisionModel` | `decision().create` |
| `audio.asr.*` / `audio.tts.*` / `audio.qwen_tts_realtime.*` | `audio().asr() / tts() / realtime()` |
| `multimodal.tingwu.TingWu` | `tingwu().jobs().create / wait` |
| `tokenizers.*` | `tokenization().count` / `TokenizerFactory` |
| `assistants.*` / `threads.*` | 暂无 3.0 等价物 —— 保留 `legacy_2x` import |

## 前后对比

=== "2.x"

    ```java
    import com.alibaba.dashscope.aigc.generation.Generation;
    import com.alibaba.dashscope.aigc.generation.GenerationParam;
    import com.alibaba.dashscope.aigc.generation.GenerationResult;
    import com.alibaba.dashscope.common.Message;
    import com.alibaba.dashscope.common.Role;

    Generation generation = new Generation();
    GenerationParam param = GenerationParam.builder()
        .apiKey(System.getenv("DASHSCOPE_API_KEY"))
        .model("qwen-plus")
        .messages(Arrays.asList(
            Message.builder().role(Role.USER.getValue()).content("Tell me a joke").build()))
        .build();
    GenerationResult result = generation.call(param); // 抛出 checked ApiException
    ```

=== "3.0"

    ```java
    import com.alibaba.dashscope.DashScopeClient;
    import com.alibaba.dashscope.types.completions.ChatCompletion;
    import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
    import com.alibaba.dashscope.types.messages.Message;

    // 从配置链读取 DASHSCOPE_API_KEY；一个客户端，共享连接池。
    try (DashScopeClient client = DashScopeClient.builder().build()) {
      ChatCompletion resp = client.chat().completions().create(
          ChatCompletionCreateParams.builder()
              .model("qwen-plus")
              .messages(Collections.singletonList(Message.user("Tell me a joke")))
              .build());
      System.out.println(resp.outputText());
    }
    ```

## 关键行为变化

- **异常** —— checked 的 `ApiException` / `NoApiKeyException` / `InputRequiredException` →
  unchecked 的 [DashScopeException 族](guides/errors.md)。用 `raiseOnError(false)` 构建客户端
  可恢复 2.x 风格的结果检查（`result.isError()`）。
- **流式** —— 同步 `streamCall` 返回 `Flowable` → `createStreaming` 返回类型化的
  `ResponseStream`（for-each、try-with-resources）。异步客户端仍暴露 `Flowable`。
- **客户端生命周期** —— 按能力 `new Generation()` 的对象 → 一个置于 try-with-resources 中的
  `DashScopeClient`（或 `DashScopeAsyncClient`），共享连接池与配置。
- **配置** —— 逐参数 `apiKey(...)` 与全局常量 → [配置链](guides/configuration.md)：
  builder > 系统属性 > 环境变量 > `~/.dashscope/config.toml` > 默认值。只需导出
  `DASHSCOPE_API_KEY`，`DashScopeClient.builder().build()` 即可工作。
- **AgentStudio** —— 业务包不变，新 FQCN 为
  `com.alibaba.dashscope.applications.agentstudio.*`；也可通过 `client.agentStudio()` 访问。
  3.0 的 `baseUrl` **不**作用于 AgentStudio；用 `DASHSCOPE_AGENTSTUDIO_URL` 覆盖其端点。

## 下一步

- [旧版 2.x](legacy.md) —— 让既有代码在 3.0 artifact 上继续编译。
- [错误与诊断](guides/errors.md) —— 新异常族与重试行为。
- [配置](guides/configuration.md) —— 配置链与逐请求覆盖。
- 归档的可运行 2.x 示例：
  [examples/legacy_2x/](https://github.com/dashscope/dashscope-sdk-java/tree/main/examples/legacy_2x)。