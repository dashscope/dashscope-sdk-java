# 向量化与重排

检索管线的两块基石：`client.embeddings()` 把文本变成向量，`client.rerank()` 按与查询的相关性
对候选文档重排序。改编自可运行的
[EmbeddingsCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/embeddings/EmbeddingsCreate.java)
与
[RerankCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/rerank/RerankCreate.java)。

??? example "完整可运行示例：EmbeddingsCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/embeddings/EmbeddingsCreate.java"
    ```

??? example "完整可运行示例：RerankCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/rerank/RerankCreate.java"
    ```

## 向量化

一次批量 `create` 调用取代 2.x 的 `TextEmbedding` / `BatchTextEmbedding`：

```java
import com.alibaba.dashscope.types.embeddings.Embedding;
import com.alibaba.dashscope.types.embeddings.EmbeddingCreateParams;
import com.alibaba.dashscope.types.embeddings.EmbeddingResponse;
import java.util.Arrays;
import java.util.List;

List<String> texts = Arrays.asList("杭州是浙江省的省会", "上海是中国的直辖市");

EmbeddingResponse resp = client.embeddings().create(
    EmbeddingCreateParams.builder()
        .model("text-embedding-v4")
        .texts(texts)
        .dimension(1024)
        .build());
for (Embedding item : resp.getEmbeddings()) {
  System.out.println("index=" + item.getIndex()
      + ", embedding dim=" + item.getEmbedding().size());
}
System.out.println("usage: " + resp.getUsage().getTotalTokens() + " tokens");
```

### 文件批量向量化

大规模语料可用异步任务 facade 对整个文件向量化（每行一条文本）：

```java
Job job = client.embeddings().jobs().create(
    BatchEmbeddingCreateParams.builder()
        .model("text-embedding-v4")
        .fileUrl("https://.../texts.txt")
        .build());
Job result = client.embeddings().jobs().wait(job.getTaskId(), RequestOptions.NONE);
```

## 重排

```java
import com.alibaba.dashscope.types.rerank.RerankCreateParams;
import com.alibaba.dashscope.types.rerank.RerankResponse;
import com.alibaba.dashscope.types.rerank.RerankResult;
import java.util.Arrays;

RerankResponse resp = client.rerank().create(
    RerankCreateParams.builder()
        .model("gte-rerank-v2")
        .query("哈尔滨在哪？")
        .documents(Arrays.asList(
            "黑龙江离俄罗斯很近",
            "哈尔滨是中国黑龙江省的省会，位于中国东北"))
        .topN(5)
        .returnDocuments(true)
        .instruct("Retrieval document that can answer users query.")
        .build());
for (RerankResult result : resp.getResults()) {
  String document = result.getDocument() == null ? null : result.getDocument().getText();
  System.out.println("index=" + result.getIndex()
      + ", score=" + result.getRelevanceScore()
      + ", document=" + document);
}
```

- `topN` 限制返回结果数；`returnDocuments(true)` 回传文档文本。
- `instruct` 用于引导排序任务描述（可选）。

## 组合起来（RAG）

先对语料向量化，按向量相似度召回候选，再用 `rerank()` 精排短名单，最后交给模型。完整管线：
[RagExpertSystem](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/rag/RagExpertSystem.java)
（recipe）与
[ProductionRagHarness](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/04_real_world_scenarios/com/alibaba/dashscope/examples/scenarios/rag/ProductionRagHarness.java)
（场景 harness）。