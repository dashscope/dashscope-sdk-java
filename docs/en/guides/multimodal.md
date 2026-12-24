# Multimodal

`client.multimodal().chat()` handles image + text understanding (qwen-vl family) — the 3.0
replacement for 2.x `MultiModalConversation`. Adapted from the runnable
[MultimodalChatCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/multimodal/MultimodalChatCreate.java).

??? example "Full runnable example: MultimodalChatCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/multimodal/MultimodalChatCreate.java"
    ```

## Messages: content parts

Multimodal messages carry a list of typed content parts instead of a plain string:
`ContentPart.image(url)` and `ContentPart.text(...)`. The image URL must be publicly accessible.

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
        Arrays.asList(ContentPart.image(imageUrl), ContentPart.text("What is in this picture?"))));

MultimodalChatCompletion resp = client.multimodal().chat().create(
    MultimodalChatCreateParams.builder()
        .model("qwen3-vl-plus")
        .messages(messages)
        .build());
System.out.println(resp.outputText());
System.out.println("usage: " + resp.getUsage().getTotalTokens()
    + " tokens, request_id: " + resp.getRequestId());
```

## Streaming

Same shape as text chat, with multimodal chunk types — the text increment lives on the first
choice's message:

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

## Notes

- Cap generated tokens with `maxCompletionTokens(...)`; the older `maxTokens(...)` is deprecated
  and slated for removal — when both are set, `maxCompletionTokens` wins.
- The async client mirrors this surface (`CompletableFuture` / `Flowable`) — see
  [Async Client](async.md).
- Realtime omni / live-translate conversations use the WebSocket-based audio resources instead;
  see [Audio](audio.md).
- Model availability and supported modalities follow the
  [Model Studio model list](https://www.alibabacloud.com/help/en/model-studio/models).