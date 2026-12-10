# Files and Fine-tuning

The training pipeline: upload a training file (`files()`), create a fine-tune job
(`fineTunes()`), then deploy the tuned model (`deployments()`). `models()` browses the model
catalog. Adapted from the runnable examples
[FilesManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/files/FilesManage.java),
[FineTunesCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/FineTunesCreate.java),
[DeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/deployments/DeploymentsManage.java),
[ModelsList](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/models/ModelsList.java).

??? example "Full runnable example: FilesManage.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/files/FilesManage.java"
    ```

??? example "Full runnable example: FineTunesCreate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/FineTunesCreate.java"
    ```

## Files: upload / list / get / delete

```java
import com.alibaba.dashscope.types.files.DeletionStatus;
import com.alibaba.dashscope.types.files.FileList;
import com.alibaba.dashscope.types.files.FileObject;
import com.alibaba.dashscope.types.files.FileUploadParams;

FileObject uploaded = client.files().upload(
    FileUploadParams.builder()
        .file(filePath)                              // java.nio.file.Path to a JSONL file
        .purpose(FileUploadParams.PURPOSE_FINE_TUNE)
        .description("training data")
        .build());

FileList files = client.files().list(1, 10);         // paged
FileObject item = client.files().get(uploaded.getFileId());
DeletionStatus deleted = client.files().delete(uploaded.getFileId());
```

## Fine-tunes

Read-only inspection runs as-is; **creation is billed** — the examples show the
create → wait → delete lifecycle commented out:

```java
import com.alibaba.dashscope.types.finetunes.FineTune;
import com.alibaba.dashscope.types.finetunes.FineTuneList;

FineTuneList page = client.fineTunes().list(1, 10);
FineTune job = client.fineTunes().get(page.getJobs().get(0).getJobId());

// Billed lifecycle — uncomment after uploading a training file:
// FineTune created = client.fineTunes().create(
//     FineTuneCreateParams.builder()
//         .model("qwen-turbo")
//         .trainingFileIds(Collections.singletonList(trainingFileId))
//         .mode("sft")
//         .hyperParameters(Collections.singletonMap("n_epochs", 2))
//         .finetunedModel("my-finetuned-model")
//         .build());
// FineTune finalJob = client.fineTunes().wait(created.getJobId(), RequestOptions.NONE);
// client.fineTunes().delete(created.getJobId());
```

## Model compression

`client.fineTunes().compress()` exposes the model-compression (quantization) job plane:
`templates()` browses the quantization template catalog, `jobs()` manages compression jobs
(create/get/list/cancel/delete/logs/wait); the async client offers the same surface.
Server-side constraints (the server decides; the SDK does not pre-validate locally):
quantization only, Beijing region only; the base model must be a full-parameter fine-tune
(LoRA / already-quantized models are rejected).

```java
// 1. Browse the template catalog (unpaged; optional model/lang filters)
CompressTemplateList catalog = client.fineTunes().compress().templates().list();
for (CompressTemplate t : catalog.getTemplates()) {
  System.out.println(t.getTemplateId() + " " + t.getDescription());
}

// 2. Create a compression job (create does not retry by default: no idempotency key online,
//    so a retry could bill duplicate jobs)
CompressJob job = client.fineTunes().compress().jobs().create(
    CompressJobCreateParams.builder()
        .model("your-finetuned-model")
        .templateId("template-id")
        .outputModelSuffix("int8")          // optional, [a-z0-9]{1,8}
        .build());

// 3. Poll to a terminal state (1s start ×2 backoff capped at 8s, 24h default budget)
CompressJob done = client.fineTunes().compress().jobs()
    .wait(job, Duration.ofHours(24), RequestOptions.NONE);

// 4. Hand the output model to deployments
System.out.println(done.getQuantizedOutput());
```

Key points:

- `jobs().list(CompressJobListParams)` uses offset pagination (`pageNo`/`pageSize` plus
  status/model and other filters) and supports `iterPages()` for cross-page traversal;
  `logs(jobId)` sends the online parameters `offset`/`line` and returns the raw job id.
- `wait` terminal semantics: SUCCEEDED returns the job; FAILED throws by business code
  (message falls back from the envelope message → `job.getError().getMessage()` → a default
  text); CANCELED throws `DashScopeException`. With `raiseOnError(false)` the error envelope
  is returned instead. Async `wait` re-polls through scheduler delays — no pool thread sleeps.
- Job ids are percent-encoded exactly once in the path; `wait` accepts a job object or a raw id.

## Deployments

Deploy a fine-tuned model to dedicated capacity. **Capacity is billed until the deployment is
deleted**; the create → scale → delete lifecycle is shown commented out in the example:

```java
import com.alibaba.dashscope.types.deployments.Deployment;
import com.alibaba.dashscope.types.deployments.DeploymentList;

DeploymentList page = client.deployments().list(1, 10);
Deployment deployment = client.deployments().get(page.getDeployments().get(0).getDeployedModel());

// Billed lifecycle:
// Deployment created = client.deployments().create(
//     DeploymentCreateParams.builder().model("my-finetuned-model").capacity(1).build());
// Deployment scaled = client.deployments().scale(created.getDeployedModel(), 2);
// client.deployments().delete(created.getDeployedModel());
```

This is the model-deployment service — not the AgentStudio scheduled-deployment service under
`client.agentStudio().deployments()`.

## Models

```java
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;

ModelList page = client.models().list(1, 10);                          // paged catalog
page = client.models().list(1, 10, "Bailian", RequestOptions.NONE);    // provider filter
Model item = client.models().get("qwen-plus");                         // get by name
```