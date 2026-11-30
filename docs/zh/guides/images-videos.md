# 图像与视频

`client.images()`（wanx 系列）与 `client.videos()`（wan 系列）是**异步任务** API：生成请求提交
任务，结果按 task id 轮询。两个资源都提供一步式 `generate`（提交 + 等待）与手动 `jobs()` 流程。

!!! note "计费"
    生成任务会产生费用。以下代码改编自可运行的
    [ImagesGenerate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/images/ImagesGenerate.java)
    与
    [VideosGenerate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/videos/VideosGenerate.java)
    示例。

??? example "完整可运行示例：ImagesGenerate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/images/ImagesGenerate.java"
    ```

??? example "完整可运行示例：VideosGenerate.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/videos/VideosGenerate.java"
    ```

## 图像生成

```java
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.images.ImageGenerateParams;

// 一步式 generate：提交任务并等待结果。
Job job = client.images().generate(
    ImageGenerateParams.builder()
        .model("wanx2.1-t2i-turbo")
        .prompt("一间有着精致窗户的花店，漂亮的木质门，摆放着花朵")
        .n(1)
        .size("1024*1024")
        .build());
if (job.isSucceeded()) {
  for (String url : job.getImageUrls()) {
    System.out.println("image url: " + url);
  }
} else {
  System.out.println("job failed: " + job.getOutput());
}
```

### 手动异步任务流程

先提交，再按 `task_id` 等待或查询 —— 适合持久化任务 id、由另一个进程轮询的场景：

```java
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.common.Page;

Job pending = client.images().jobs().create(params);
String taskId = pending.getTaskId();

Job finished = client.images().jobs().wait(taskId, RequestOptions.NONE);   // 阻塞直到完成
Job snapshot = client.images().jobs().fetch(taskId, RequestOptions.NONE);  // 单次状态查询

Page<Job> history = client.images().jobs().list(null, RequestOptions.NONE); // 历史任务
```

## 视频生成

形状相同，只是结果访问器不同。视频任务耗时较长 —— `wait` 请耐心等待：

```java
import com.alibaba.dashscope.types.videos.VideoGenerateParams;

Job job = client.videos().generate(
    VideoGenerateParams.builder()
        .model("wan2.7-t2v")
        .prompt("一只小猫在月光下奔跑")
        .build());
if (job.isSucceeded()) {
  System.out.println("video url: " + job.getVideoUrl());
}
```

`client.videos().jobs().create / wait / fetch / list` 与图像任务流程完全一致。

## Job 语义

- `Job.isSucceeded()` / `isFinished()` / `getTaskStatus()` 报告任务状态；失败时 `getOutput()`
  携带服务端详情。
- `generate` = 一次调用完成 `jobs().create` + `jobs().wait`。
- 2.x 的 `ImageSynthesis` / `VideoSynthesis` 入口映射到这里 —— 见[从 2.x 迁移](../migrating.md)。