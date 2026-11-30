# Embeddings and Rerank

Two building blocks for retrieval pipelines: `client.embeddings()` turns text into vectors,
`client.rerank()` reorders candidate documents by relevance to a query. Adapted from the runnable
[EmbeddingsCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/embeddings/EmbeddingsCreate.java)
and
[RerankCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/rerank/RerankCreate.java).

??? example "Full runnable example: EmbeddingsCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/embeddings/EmbeddingsCreate.java"
    ```

??? example "Full runnable example: RerankCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/rerank/RerankCreate.java"
    ```

## Embeddings

One batch `create` call replaces 2.x `TextEmbedding` / `BatchTextEmbedding`:

```java
import com.alibaba.dashscope.types.embeddings.Embedding;
import com.alibaba.dashscope.types.embeddings.EmbeddingCreateParams;
import com.alibaba.dashscope.types.embeddings.EmbeddingResponse;
import java.util.Arrays;
import java.util.List;

List<String> texts = Arrays.asList(
    "Hangzhou is the capital of Zhejiang",
    "Shanghai is a municipality of China");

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

### Batch embedding over a file

For large corpora, an async-task facade embeds a file (one text per line):

```java
Job job = client.embeddings().jobs().create(
    BatchEmbeddingCreateParams.builder()
        .model("text-embedding-v4")
        .fileUrl("https://.../texts.txt")
        .build());
Job result = client.embeddings().jobs().wait(job.getTaskId(), RequestOptions.NONE);
```

## Rerank

```java
import com.alibaba.dashscope.types.rerank.RerankCreateParams;
import com.alibaba.dashscope.types.rerank.RerankResponse;
import com.alibaba.dashscope.types.rerank.RerankResult;
import java.util.Arrays;

RerankResponse resp = client.rerank().create(
    RerankCreateParams.builder()
        .model("gte-rerank-v2")
        .query("Where is Harbin?")
        .documents(Arrays.asList(
            "Heilongjiang borders Russia",
            "Harbin is the capital of Heilongjiang, in northeast China"))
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

- `topN` caps how many results come back; `returnDocuments(true)` echoes the document text.
- `instruct` steers the ranking task description (optional).

## Putting it together (RAG)

Embed the corpus, retrieve candidates by vector similarity, then rerank the shortlist with
`rerank()` before handing it to the model. Complete pipelines:
[RagExpertSystem](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/03_agent_recipes/com/alibaba/dashscope/examples/recipes/rag/RagExpertSystem.java)
(recipe) and
[ProductionRagHarness](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/04_real_world_scenarios/com/alibaba/dashscope/examples/scenarios/rag/ProductionRagHarness.java)
(scenario harness).