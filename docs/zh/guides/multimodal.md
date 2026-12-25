# 多模态

`client.multimodal().chat()` 处理图文理解（qwen-vl 系列）—— 2.x `MultiModalConversation` 的
3.0 替代物。改编自可运行的
[MultimodalChatCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/multimodal/MultimodalChatCreate.java)。

??? example "完整可运行示例：MultimodalChatCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/multimodal/MultimodalChatCreate.java"
    ```

## 消息：内容分片

多模态消息携带类型化内容分片列表，而非纯字符串：`ContentPart.image(url)` 与
`ContentPart.text(...)`。图片 URL 必须可公网访问。

```java
import com.alibaba.dashscope.types.multimodal.ContentPart;
import com.alibaba.dashscope.types.multimodal.MultimodalChatCreateParams;
import com.alibaba.dashscope.types.multimodal.MultimodalChatCompletion;
import com.alibaba.dashscope.types.multimodal.MultimodalMessage;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

String imageUrl =
    "https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/"
        + "zh-CN/20241022/emyrja/dog_and_girl.jpeg";
List<MultimodalMessage> messages = Collections.singletonList(
    MultimodalMessage.user(
        Arrays.asList(ContentPart.image(imageUrl), ContentPart.text("图中描绘的是什么景象?"))));

MultimodalChatCompletion resp = client.multimodal().chat().create(
    MultimodalChatCreateParams.builder()
        .model("qwen3-vl-plus")
        .messages(messages)
        .build());
System.out.println(resp.outputText());
System.out.println("usage: " + resp.getUsage().getTotalTokens()
    + " tokens, request_id: " + resp.getRequestId());
```

## 流式

与文本对话形状相同，只是使用多模态 chunk 类型 —— 文本增量位于首个 choice 的 message 上：

```java
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.multimodal.MultimodalChatChunk;
import com.alibaba.dashscope.types.multimodal.MultimodalChoice;

try (ResponseStream<MultimodalChatChunk> stream =
    client.multimodal().chat().createStreaming(
        MultimodalChatCreateParams.builder()
            .model("qwen3-vl-plus")
            .messages(messages)
            .build())) {
  for (MultimodalChatChunk chunk : stream) {
    MultimodalChoice choice = chunk.firstChoice();
    if (choice == null || choice.getMessage() == null) {
      continue;
    }
    String text = choice.getMessage().text();
    if (!text.isEmpty()) {
      System.out.print(text);
      System.out.flush();
    }
  }
}
```

## 说明

- 用 `maxCompletionTokens(...)` 限制生成 token 数；旧参数 `maxTokens(...)` 即将废弃，
  两者同时设置时以 `maxCompletionTokens` 为准。
- 异步客户端镜像此表面（`CompletableFuture` / `Flowable`）—— 见[异步客户端](async.md)。
- 实时 omni / 实时翻译对话使用基于 WebSocket 的 audio 资源；见[语音](audio.md)。
- 模型可用性与支持的模态以[百炼模型列表](https://www.alibabacloud.com/help/en/model-studio/models)为准。