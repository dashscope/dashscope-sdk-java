# 文件与微调

训练管线：上传训练文件（`files()`）、创建微调任务（`fineTunes()`）、部署微调模型
（`deployments()`）。`models()` 浏览模型目录。改编自可运行示例
[FilesManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/files/FilesManage.java)、
[FineTunesCreate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/FineTunesCreate.java)、
[DeploymentsManage](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/deployments/DeploymentsManage.java)、
[ModelsList](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/models/ModelsList.java)。

??? example "完整可运行示例：FilesManage.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/files/FilesManage.java"
    ```

??? example "完整可运行示例：FineTunesCreate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/finetunes/FineTunesCreate.java"
    ```

## 文件：上传 / 列表 / 查询 / 删除

```java
import com.alibaba.dashscope.types.files.DeletionStatus;
import com.alibaba.dashscope.types.files.FileList;
import com.alibaba.dashscope.types.files.FileObject;
import com.alibaba.dashscope.types.files.FileUploadParams;

FileObject uploaded = client.files().upload(
    FileUploadParams.builder()
        .file(filePath)                              // 指向 JSONL 文件的 java.nio.file.Path
        .purpose(FileUploadParams.PURPOSE_FINE_TUNE)
        .description("training data")
        .build());

FileList files = client.files().list(1, 10);         // 分页
FileObject item = client.files().get(uploaded.getFileId());
DeletionStatus deleted = client.files().delete(uploaded.getFileId());
```

## 微调

只读查询可直接运行；**创建会计费** —— 示例中 create → wait → delete 生命周期以注释展示：

```java
import com.alibaba.dashscope.types.finetunes.FineTune;
import com.alibaba.dashscope.types.finetunes.FineTuneList;

FineTuneList page = client.fineTunes().list(1, 10);
FineTune job = client.fineTunes().get(page.getJobs().get(0).getJobId());

// 计费生命周期 —— 上传训练文件后取消注释：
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

## 模型压缩

`client.fineTunes().compress()` 提供模型压缩（量化）任务面：`templates()` 查询量化模板目录，
`jobs()` 管理压缩任务（create/get/list/cancel/delete/logs/wait），异步客户端提供相同接口。
业务约束（服务端裁决，SDK 不做本地预判）：当前仅支持量化、仅北京地域；base model 必须是
全参微调产物（LoRA / 已量化模型不支持）。

```java
// 1. 查模板目录（不分页；model/lang 可选过滤）
CompressTemplateList catalog = client.fineTunes().compress().templates().list();
for (CompressTemplate t : catalog.getTemplates()) {
  System.out.println(t.getTemplateId() + " " + t.getDescription());
}

// 2. 建压缩任务（create 默认不重试：线上无幂等键，避免重复计费任务）
CompressJob job = client.fineTunes().compress().jobs().create(
    CompressJobCreateParams.builder()
        .model("your-finetuned-model")
        .templateId("template-id")
        .outputModelSuffix("int8")          // 可选，[a-z0-9]{1,8}
        .build());

// 3. 轮询到终态（1s 起步 ×2 退避封顶 8s，默认预算 24h）
CompressJob done = client.fineTunes().compress().jobs()
    .wait(job, Duration.ofHours(24), RequestOptions.NONE);

// 4. 产出模型交给部署
System.out.println(done.getQuantizedOutput());
```

要点：

- `jobs().list(CompressJobListParams)` 为 offset 分页（`pageNo`/`pageSize` + status/model 等过滤），
  支持 `iterPages()` 跨页遍历；`logs(jobId)` 的线上参数为 `offset`/`line`，返回的 `jobId` 是原始 id。
- `wait` 终态语义：SUCCEEDED 返回任务；FAILED 按业务码抛错（message 依次取信封 message →
  `job.getError().getMessage()` → 兜底文案）；CANCELED 抛 `DashScopeException`。
  `raiseOnError(false)` 时以错误信封返回。异步 `wait` 走调度器延时重 poll，不占用线程池睡眠。
- 任务 id 在路径中恰好一次百分号编码；`wait` 接受任务对象或原始 id。

## 部署

把微调模型部署到独享容量。**容量计费直到部署删除**；示例中 create → scale → delete 生命周期
以注释展示：

```java
import com.alibaba.dashscope.types.deployments.Deployment;
import com.alibaba.dashscope.types.deployments.DeploymentList;

DeploymentList page = client.deployments().list(1, 10);
Deployment deployment = client.deployments().get(page.getDeployments().get(0).getDeployedModel());

// 计费生命周期：
// Deployment created = client.deployments().create(
//     DeploymentCreateParams.builder().model("my-finetuned-model").capacity(1).build());
// Deployment scaled = client.deployments().scale(created.getDeployedModel(), 2);
// client.deployments().delete(created.getDeployedModel());
```

这是模型部署服务 —— 不是 `client.agentStudio().deployments()` 下的 AgentStudio 定时部署服务。

## 模型

```java
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelList;

ModelList page = client.models().list(1, 10);                          // 分页目录
page = client.models().list(1, 10, "Bailian", RequestOptions.NONE);    // 按提供方过滤
Model item = client.models().get("qwen-plus");                         // 按名称查询
```