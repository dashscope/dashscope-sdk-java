# 分词器

两种 token 计数方式：`client.tokenization().count(...)` 服务端计数，以及
`TokenizerFactory.qwen()` 完全离线的本地 BPE 分词器。改编自
[TokenizationCount](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationCount.java)
与
[TokenizationLocalCount](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationLocalCount.java)。

??? example "完整可运行示例：TokenizationCount.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationCount.java"
    ```

??? example "完整可运行示例：TokenizationLocalCount.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationLocalCount.java"
    ```

## 服务端计数

对纯 prompt 或完整 chat 消息列表计数：

```java
import com.alibaba.dashscope.types.tokenization.TokenCount;
import com.alibaba.dashscope.types.tokenization.TokenizationCountParams;

TokenCount resp = client.tokenization().count(
    TokenizationCountParams.builder()
        .model("qwen-plus")
        .prompt("请用一句话介绍杭州")
        .build());
System.out.println("input_tokens: " + resp.getInputTokens());
System.out.println("token_ids: " + resp.getTokenIds());

// 或对 messages 计数：
resp = client.tokenization().count(
    TokenizationCountParams.builder()
        .model("qwen-plus")
        .messages(Arrays.asList(
            Message.system("You are a helpful assistant."),
            Message.user("请用一句话介绍杭州")))
        .build());
```

## 本地 BPE 分词器（离线）

`TokenizerFactory.qwen()` **不需要百炼 API Key**。本地已有词表时可离线分词；找不到词表时，首次使用可能下载。要全程离线，请预先准备词表并设置 `DASHSCOPE_QWEN_VOCAB`：

```java
import com.alibaba.dashscope.tokenization.Tokenizer;
import com.alibaba.dashscope.tokenization.TokenizerFactory;
import java.util.List;

Tokenizer tokenizer = TokenizerFactory.qwen();

// 普通编码：文本中的特殊 token 按普通文本处理。
List<Integer> ids = tokenizer.encodeOrdinary("你好，杭州！");
System.out.println("token count: " + ids.size());
System.out.println("decoded: " + tokenizer.decode(ids));

// 特殊 token 感知编码："all" 把 <|im_start|> / <|im_end|> 识别为单个 token。
List<Integer> chatIds = tokenizer.encode("<|im_start|>user\n你好<|im_end|>", "all");
```

`encode(text, mode)` 接受 `"all"`、`"none"`（禁止特殊 token）与 `"none_raise"`（输入不含特殊
token 时抛 `NoSpecialTokenException`）。

### 词表解析

`qwen.tiktoken` 词表按以下顺序解析：

1. `DASHSCOPE_QWEN_VOCAB`（词表文件路径 —— 适合封闭测试），
2. classpath，
3. 校验过的本地缓存，
4. 一次性 ModelScope 下载。

!!! note "近似值"
    本地结果是近似的：不保证与模型自身的分词完全一致。涉及计费的精确计数请用服务端计数。
