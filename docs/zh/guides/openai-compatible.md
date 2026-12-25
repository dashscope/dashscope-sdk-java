# OpenAI 兼容协议

`openai()` 命名空间走百炼 OpenAI 兼容协议族（`/compatible-mode/v1`，由 `/api/v1` root 推导）：
对话补全、向量化、图像生成与文件。入口：`client.openai()` 与 `asyncClient.openai()`。
需要 OpenAI 形状 wire 契约（扁平请求体、OpenAI 错误信封）时选它；原生资源
（`chat()`、`embeddings()`、`images()`）保留 DashScope 信封与仅原生具备的扩展能力。

??? example "完整可运行示例：OpenAiChatCompletion.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiChatCompletion.java"
    ```

??? example "完整可运行示例：OpenAiEmbedding.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiEmbedding.java"
    ```

??? example "完整可运行示例：OpenAiImageGenerate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/openai/OpenAiImageGenerate.java"
    ```

## 对话补全

`create` 发扁平体（`model`、`messages`、`temperature` 等直接在顶层——无 `input`/`parameters`
信封），复用原生 chat 类型。扩展键（`enable_thinking`、`top_k`、`enable_search` 等）同样在顶层；
其余键经 `extraInput`/`parameters` 透传。

```java
ChatCompletion resp = client.openai().chat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("你好")))
        .build());
```

强类型多模态输入使用 `Message.userParts(...)` 和现有的
`com.alibaba.dashscope.types.multimodal.ContentPart` 工厂：

```java
ChatCompletionCreateParams params = ChatCompletionCreateParams.builder()
    .model("qwen-vl")
    .messages(Collections.singletonList(Message.userParts(Arrays.asList(
        ContentPart.image("https://example.com/image.png")
            .withValue("detail", "high")
            .withValue("min_pixels", 65536),
        ContentPart.text("描述这张图片")))))
    .build();
```

图像 part 转换为 `image_url`；`detail` 位于 `image_url` 内，`min_pixels` / `max_pixels` 和
`cache_control` 保持在 part 顶层。音频 part 转换为 `input_audio`：URL 使用
`ContentPart.audio(url)`，内联数据使用 `ContentPart.audioData(base64, format)`。
`ContentPart.video(url)` 转换为 `video_url`，`ContentPart.video(frameUrls)` 转换为 `video`
帧列表。视频提示参数（`fps`、`min_pixels`、`max_pixels`、`total_pixels`）通过
`withValue(...)` 设置。原生协议专属的图像 `enable_rotate` 选项会在发送前明确拒绝，不会静默丢弃。

纯文本消息仍使用 `Message.getContent()` 和原有 String 工厂。parts 消息的 `getContent()`
返回 null，应使用 `getContentParts()` 读取强类型 parts。其他角色可使用 `ofParts`、
`systemParts` 和 `assistantParts`；独立命名避免 `null` 调用产生重载二义性。

流式为 SSE，以 `data: [DONE]` 终止。`stream` 标志归方法所有：`create` 会移除透传注入的
`stream` 键，`createStreaming` 强制 `stream=true`。`stream_options` 经 `parameters` 传入：

```java
try (ResponseStream<ChatCompletionChunk> stream =
    client.openai().chat().completions().createStreaming(
        ChatCompletionCreateParams.builder()
            .model("qwen-plus")
            .messages(Collections.singletonList(Message.user("你好")))
            .parameters(Collections.singletonMap("stream_options",
                Collections.singletonMap("include_usage", true)))
            .build())) {
  for (ChatCompletionChunk chunk : stream) {
    if (chunk.delta() != null && chunk.delta().getContent() != null) {
      System.out.print(chunk.delta().getContent());
    }
  }
}
```

原生专属 `incrementalOutput` 旋钮在此路由忽略。

## 向量化

扁平 `input`（字符串或字符串数组）+ 可选 `dimensions` / `encodingFormat`。仅文本向量模型
（`text-embedding-v1`..`v4`、`qwen3.7-text-embedding*`）；兼容接口不支持多模态 Embedding 与
sparse 输出——那些请用原生 `embeddings()`。

```java
OpenAiEmbeddingResponse resp = client.openai().embeddings().create(
    OpenAiEmbeddingCreateParams.builder()
        .model("text-embedding-v4")
        .input("杭州是浙江省的省会")
        .dimensions(1024)
        .build());
```

非法参数（空白 model、null/空白/空 input、非正 dimensions、`encodingFormat` 非 `float` / `base64`）
在 `build()` 内拦截，不发请求。

`encodingFormat("base64")` 时向量以 base64 字符串返回：请用 `Item.getEmbeddingBase64()` 读取
（此时 `getEmbedding()` 为 null）；默认 `float` 应答仍用 `getEmbedding()`。

## 图像生成

`generate` 仅同步——兼容接口无异步任务、流式或 `/images/edits` 变体（那些请用原生 `images()`）。
模型：`qwen-image-3.0-pro`、`qwen-image-3.0`、`qwen-image-2.1-pro`、`qwen-image-2.1-turbo`。

```java
OpenAiImageResponse resp = client.openai().images().generate(
    OpenAiImageGenerateParams.builder()
        .model("qwen-image-2.1-turbo")
        .prompt("一间有着精致窗户的花店")
        .size("1024x1024")
        .n(1)
        .build());
for (String url : resp.getImageUrls()) {
  System.out.println(url);
}
```

- `size` 用字母 `x`；`*` 分隔符自动归一为 `x`。
- 参考图：`image(String)` 或 `image(List<String>)`——`qwen-image-3.0*` 至多 3 张，
  `qwen-image-2.1*` 至多 10 张。`promptExtendMode("agent")` 仅限文生图。
- 扩展旋钮：`negativePrompt` 仅 `qwen-image-3.0*` 支持，其他模型在 `build()` 内拦截；`build()`
  同时校验 `n` / `seed` 取值范围、上述各模型族参考图上限与 `promptExtendMode("agent")`；
  `promptExtend`、`enableThinking`、`watermark` 原样发送。未知键经 `extraBody` 透传（具名键优先）。
- `responseFormat("b64_json")` 返回不带 `data:` 前缀的 base64（`Item.getB64Json()`）。
- 结果 URL 24 小时有效。生成可能耗时数分钟——请调大客户端超时（官方建议 ≥600s）：

```java
DashScopeClient slow = client.withOptions(
    ClientOptions.builder().timeout(Duration.ofSeconds(600)).build());
```

## 文件

`openai().files()` 与 `batches().files()` 委托同一兼容模式服务
（`/compatible-mode/v1/files` 的 upload/content/list/get/delete）——类型与契约完全一致；
参见 [Batches 与 Batch Chat](batches.md)。

## 异步孪生

`asyncClient.openai()` 全量镜像，挂客户端 executor：一元调用 `CompletableFuture`，流式 `Flowable`。

```java
CompletableFuture<ChatCompletion> future =
    asyncClient.openai().chat().completions().create(params);
asyncClient.openai().chat().completions().createStreaming(params)
    .subscribe(chunk -> {
      if (chunk.delta() != null && chunk.delta().getContent() != null) {
        System.out.print(chunk.delta().getContent());
      }
    });
```

## 错误与 request ID

OpenAI 错误信封（`{"error":{"message","type","param","code"}}`）映射到 SDK 统一的类型化异常
（`AuthenticationException`、`BadRequestException` 等）。兼容端点的 request ID 在
`x-request-id` 响应头；`getRequestId()` 自动读取。