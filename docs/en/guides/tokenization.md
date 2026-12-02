# Tokenization

Two ways to count tokens: server-side counting via `client.tokenization().count(...)`, and a
fully offline local BPE tokenizer via `TokenizerFactory.qwen()`. Adapted from
[TokenizationCount](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationCount.java)
and
[TokenizationLocalCount](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationLocalCount.java).

??? example "Full runnable example: TokenizationCount.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationCount.java"
    ```

??? example "Full runnable example: TokenizationLocalCount.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/chat/TokenizationLocalCount.java"
    ```

## Server-side counting

Count a plain prompt or a full chat message list:

```java
import com.alibaba.dashscope.types.tokenization.TokenCount;
import com.alibaba.dashscope.types.tokenization.TokenizationCountParams;

TokenCount resp = client.tokenization().count(
    TokenizationCountParams.builder()
        .model("qwen-plus")
        .prompt("Introduce Hangzhou in one sentence")
        .build());
System.out.println("input_tokens: " + resp.getInputTokens());
System.out.println("token_ids: " + resp.getTokenIds());

// Or over messages:
resp = client.tokenization().count(
    TokenizationCountParams.builder()
        .model("qwen-plus")
        .messages(Arrays.asList(
            Message.system("You are a helpful assistant."),
            Message.user("Introduce Hangzhou in one sentence")))
        .build());
```

## Local BPE tokenizer (offline)

`TokenizerFactory.qwen()` needs **no Model Studio API key**. Tokenization runs offline with a local vocabulary; first use may download the vocabulary if it is missing. To stay offline, provision it in advance and set `DASHSCOPE_QWEN_VOCAB`:

```java
import com.alibaba.dashscope.tokenization.Tokenizer;
import com.alibaba.dashscope.tokenization.TokenizerFactory;
import java.util.List;

Tokenizer tokenizer = TokenizerFactory.qwen();

// Ordinary encoding: special tokens in the text are treated as plain text.
List<Integer> ids = tokenizer.encodeOrdinary("你好，杭州！");
System.out.println("token count: " + ids.size());
System.out.println("decoded: " + tokenizer.decode(ids));

// Special-token-aware encoding: "all" recognizes <|im_start|> / <|im_end|> as single tokens.
List<Integer> chatIds = tokenizer.encode("<|im_start|>user\n你好<|im_end|>", "all");
```

`encode(text, mode)` accepts `"all"`, `"none"` (forbid special tokens), and `"none_raise"`
(throws `NoSpecialTokenException` when the input contains no special token).

### Vocabulary resolution

The `qwen.tiktoken` vocabulary is resolved in order from:

1. `DASHSCOPE_QWEN_VOCAB` (path to a vocab file — useful for hermetic tests),
2. the classpath,
3. a verified local cache,
4. a one-time ModelScope download.

!!! note "Approximation"
    Local results are approximate: they are not guaranteed to match the model's own
    tokenization exactly. Use server-side counting when exact billing-relevant counts matter.
