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