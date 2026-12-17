# Batches 与 Batch Chat

OpenAI 兼容批量推理：上传 JSONL 输入文件、创建批量任务（半价折扣、24h–14d 完成窗口）、
等待终态并下载结果；另有排队式同步 `batchChat()`（单请求、非流式、折扣价）。入口为
`client.batches()` 与 `client.batchChat()`。改编自可运行示例
[BatchWorkflow](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchWorkflow.java)、
[BatchChatExample](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchChatExample.java)。

与原生 `files()`/`fineTunes()` 的区别：走兼容模式端点（`/compatible-mode/v1`，由
`/api/v1` 根自动推导）、游标分页（`after`/`has_more`）、小写状态字符串（`completed`、
`failed` 等），类型位于 `types.batches`，与原生类型互不混用。

??? example "完整可运行示例：BatchWorkflow.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchWorkflow.java"
    ```

??? example "完整可运行示例：BatchChatExample.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/batches/BatchChatExample.java"
    ```

## 快速开始：上传 → 建批 → 等待 → 下载

```java
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;

int lines = client.batches().validateInput(inputPath, "/v1/chat/completions"); // 本地校验
BatchFile file = client.batches().files().upload(
    BatchFileUploadParams.builder().filePath(inputPath).build());            // purpose 默认 batch
Batch batch = client.batches().create(
    BatchCreateParams.builder()
        .inputFileId(file.fileId())
        .endpoint("/v1/chat/completions")
        .completionWindow("24h")                                            // 默认 24h，24h..336h
        .build());
Batch done = client.batches().wait(batch.getId());                          // 阻塞至终态
FileContent output = client.batches().downloadOutput(done);                 // 缺席返回 null
if (output != null) {
  output.writeToFile(outputPath);
}
```

## 输入文件校验：validateInput

纯本地校验（不发网络请求），返回非空行数；违规抛 `IllegalArgumentException` 并带 1 起始行号：

- 每行必须是 JSON 对象，`custom_id` 非空且全文件唯一；
- `method` 必须为 `POST`；`url` 非空，传入 endpoint 参数时须逐行相等；
- `body` 为对象且 `body.model` 非空，全文件只允许一个 model；
- 非空行数 ≤ 50000，空文件报错。

## 文件子资源：files()

```java
BatchFile f = client.batches().files().upload(
    BatchFileUploadParams.builder().filePath(path).purpose("batch").build()); // 或 file-extract
FileContent content = client.batches().files().content(f.fileId());  // 原始字节，不做 JSON 解析
String text = content.text();                                        // UTF-8 解码
content.writeToFile(target);                                         // 自动建父目录
CursorPage<BatchFile> page = client.batches().files().list(null);    // limit 1..2000
BatchFile item = client.batches().files().get(f.fileId());
BatchFile.FileDeletion deleted = client.batches().files().delete(f.fileId());
```

`purpose=batch` 上传前仅校验每个非空行是合法 JSON（至少一行）；完整的批量输入规则
（`custom_id` 唯一性、`method`、`url`、`body.model`）请用 `validateInput`。游标分页：
`page.hasNextPage()` / `page.nextPage()` / `page.iterPages()` 惰性翻页。

## 任务管理：create / get / list / cancel / wait

- `create` 默认**不重试**（无幂等键，重发可能重复计费）；显式 `RequestOptions.maxRetries` 由调用方自担风险。
- `get` 查询近 30 天任务；`list` 支持 `after`/`limit`(1..100，默认 20)/`dsName`/`inputFileIds`(CSV ≤20)/`status`/`createBefore`/`createAfter` 过滤。
- `cancel` 请求取消（进入 `cancelling`，最终 `cancelled`）。
- `wait` 以 1s 起步、×2 退避、8s 封顶轮询，默认预算 24h（`DEFAULT_WAIT_TIMEOUT`），可传
  `Duration` 覆盖；单次 poll 超时受剩余预算约束。终态语义：

| 终态 | raiseOnError=true（默认） | raiseOnError=false |
| --- | --- | --- |
| `completed` | 返回 Batch | 返回 Batch |
| `failed` | 抛业务异常（消息取 body message → errors.data[0].message → `batch {id} failed`） | 返回 failed Batch |
| `cancelled` / `expired` | 抛 `DashScopeException` | 返回对应 Batch |
| 预算耗尽 | 抛 `ApiTimeoutException`（消息含 batch id） | 同左 |

`downloadOutput`/`downloadError` 接受 batch id（先 GET 再下载）或 Batch 对象（直接下载）；
`output_file_id`/`error_file_id` 缺失或空白时返回 `null`，不发内容请求。

## Batch Chat：batchChat()

```java
ChatCompletion completion = client.batchChat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("你好")))
        .build());
```

- 默认解析根（以 `/api/v1` 结尾）固定路由到 `https://batch.dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`；
  显式自定义 `baseUrl` 视为服务根（逃生门），未带 `/chat/completions` 时自动追加。
- 请求体为 OpenAI 扁平结构（无 `input`/`parameters` 包装；`parameters`/`extraInput` 透传拍平到顶层），永远非流式。
- 默认超时 3600s，自定义值限定 60..3600s（越界抛 `IllegalArgumentException`）；默认不重试。

## 异步

`DashScopeAsyncClient.batches()` / `batchChat()` 提供 CompletableFuture 孪生接口；
`wait` 通过调度器延时重 poll，不占用工作线程；翻页用 `AsyncCursorPage.nextPageAsync()`。
`validateInput` 仍是普通方法（本地计算）。

```java
try (DashScopeAsyncClient async = DashScopeAsyncClient.builder().build()) {
  Batch done = async.batches().wait(batchId, Duration.ofHours(2), RequestOptions.NONE).get();
  FileContent out = async.batches().downloadOutput(done, RequestOptions.NONE).get();
}
```

## 错误处理

默认 `raiseOnError=true` 抛类型化异常（嵌套 `error` 信封自动解析）；`raiseOnError(false)`
时错误以信封字段返回（`getCode()/getMessage()/getStatusCode()`）。`FileContent.isError()`
按 HTTP 状态（≥400）判定，失败下载不抛异常时可检查字节体中的错误 JSON。详见[错误与诊断](errors.md)。