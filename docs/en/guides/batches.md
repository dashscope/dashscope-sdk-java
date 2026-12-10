# Batches and Batch Chat

OpenAI-compatible batch inference: upload a JSONL input file, create a batch job (half-price
discount, 24h–14d completion window), wait for the terminal state, and download the results.
Also available: queued synchronous `batchChat()` (single request, non-streaming, discounted).
Accessors: `client.batches()` and `client.batchChat()`. Adapted from the runnable examples
[BatchWorkflow](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchWorkflow.java) and
[BatchChatExample](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchChatExample.java).

Differences from the native `files()`/`fineTunes()`: compatible-mode endpoints
(`/compatible-mode/v1`, derived from the `/api/v1` root), cursor pagination (`after`/`has_more`),
lowercase status strings (`completed`, `failed`, ...). Types live in `types.batches` and are never
mixed with the native types.

??? example "Full runnable example: BatchWorkflow.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchWorkflow.java"
    ```

??? example "Full runnable example: BatchChatExample.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchChatExample.java"
    ```

## Quick start: upload → create → wait → download

```java
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;

int lines = client.batches().validateInput(inputPath, "/v1/chat/completions"); // local validation
BatchFile file = client.batches().files().upload(
    BatchFileUploadParams.builder().filePath(inputPath).build());            // purpose defaults to batch
Batch batch = client.batches().create(
    BatchCreateParams.builder()
        .inputFileId(file.fileId())
        .endpoint("/v1/chat/completions")
        .completionWindow("24h")                                            // default 24h, 24h..336h
        .build());
Batch done = client.batches().wait(batch.getId());                          // blocks until terminal
FileContent output = client.batches().downloadOutput(done);                 // null when absent
if (output != null) {
  output.writeToFile(outputPath);
}
```

## Input validation: validateInput

Pure local validation (no network); returns the non-blank line count. Violations throw
`IllegalArgumentException` with the 1-based line number:

- every line must be a JSON object with a non-empty, file-wide unique `custom_id`;
- `method` must be `POST`; `url` non-empty and, when the endpoint argument is given, equal per line;
- `body` must be an object with a non-empty `body.model`; only one model per file;
- at most 50000 non-blank lines; an empty file is rejected.

## File sub-resource: files()

```java
BatchFile f = client.batches().files().upload(
    BatchFileUploadParams.builder().filePath(path).purpose("batch").build()); // or file-extract
FileContent content = client.batches().files().content(f.fileId());  // raw bytes, no JSON parsing
String text = content.text();                                        // UTF-8 decode
content.writeToFile(target);                                         // creates parent directories
CursorPage<BatchFile> page = client.batches().files().list(null);    // limit 1..2000
BatchFile item = client.batches().files().get(f.fileId());
BatchFile.FileDeletion deleted = client.batches().files().delete(f.fileId());
```

`purpose=batch` uploads verify every non-blank line is valid JSON (at least one required) before
sending; run `validateInput` for the full batch-input rules (`custom_id` uniqueness, `method`,
`url`, `body.model`). Cursor pagination: `page.hasNextPage()` / `page.nextPage()` /
`page.iterPages()` fetch lazily.

## Job management: create / get / list / cancel / wait

- `create` defaults to **zero retries** (no idempotency key; a resend may double-bill). An explicit
  `RequestOptions.maxRetries` is the caller's own risk.
- `get` covers jobs from the last 30 days; `list` filters by `after`/`limit` (1..100, default 20)/
  `dsName`/`inputFileIds` (CSV ≤20)/`status`/`createBefore`/`createAfter`.
- `cancel` requests cancellation (`cancelling`, eventually `cancelled`).
- `wait` polls with 1s initial delay, ×2 backoff, 8s cap, and a 24h default budget
  (`DEFAULT_WAIT_TIMEOUT`), overridable with a `Duration`; each poll's timeout is bounded by the
  remaining budget. Terminal semantics:

| Terminal state | raiseOnError=true (default) | raiseOnError=false |
| --- | --- | --- |
| `completed` | returns the Batch | returns the Batch |
| `failed` | throws a business exception (message: body message → errors.data[0].message → `batch {id} failed`) | returns the failed Batch |
| `cancelled` / `expired` | throws `DashScopeException` | returns the Batch |
| budget exhausted | throws `ApiTimeoutException` (message contains the batch id) | same |

`downloadOutput`/`downloadError` accept a batch id (GET first, then download) or a Batch object
(download directly); a missing or blank `output_file_id`/`error_file_id` returns `null` without a
content request.

## Batch Chat: batchChat()

```java
ChatCompletion completion = client.batchChat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("Hello")))
        .build());
```

- Default-resolution roots (ending `/api/v1`) pin
  `https://batch.dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`; an explicit custom
  `baseUrl` is treated as the service root (escape hatch), with `/chat/completions` appended when
  absent.
- The wire body is the OpenAI flat shape (no `input`/`parameters` wrappers; `parameters`/
  `extraInput` passthrough is flattened to the top level). Never streaming.
- Default timeout 3600s; custom values must be within 60..3600s (out-of-range throws
  `IllegalArgumentException`). Zero retries by default.

## Async

`DashScopeAsyncClient.batches()` / `batchChat()` expose CompletableFuture twins; `wait` re-polls
through a scheduler without occupying a worker thread; paginate with
`AsyncCursorPage.nextPageAsync()`. `validateInput` stays a plain method (local computation).

```java
try (DashScopeAsyncClient async = DashScopeAsyncClient.builder().build()) {
  Batch done = async.batches().wait(batchId, Duration.ofHours(2), RequestOptions.NONE).get();
  FileContent out = async.batches().downloadOutput(done, RequestOptions.NONE).get();
}
```

## Error handling

With the default `raiseOnError=true`, typed exceptions are thrown (nested `error` envelopes are
parsed automatically); with `raiseOnError(false)` errors surface as envelope fields
(`getCode()/getMessage()/getStatusCode()`). `FileContent.isError()` checks the HTTP status (≥400),
so a failed download can be inspected as error JSON in the byte body. See
[Errors and diagnosis](errors.md).