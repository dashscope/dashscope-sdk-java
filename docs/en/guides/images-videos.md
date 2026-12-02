# Images and Videos

`client.images()` and `client.videos()` offer both `generate()` and a manual `jobs()` flow. Use `generate()` when you only need the final result. Explicitly call `jobs().create()` when you need a `task_id` to query later or hand to another process.

`images().generate()` depends on the model: task-protocol models submit and poll, while models using the synchronous multimodal protocol return in one HTTP request. The SDK wraps either result as a `Job`, but the synchronous result has no task ID to poll.

!!! note "Billing"
    Generation tasks incur charges. The snippets below are adapted from the runnable
    [ImagesGenerate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/images/ImagesGenerate.java)
    and
    [VideosGenerate](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/videos/VideosGenerate.java)
    examples.

??? example "Full runnable example: ImagesGenerate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/images/ImagesGenerate.java"
    ```

??? example "Full runnable example: VideosGenerate.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/videos/VideosGenerate.java"
    ```

## Image generation

```java
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.images.ImageGenerateParams;

// This example model uses the task protocol: submit and wait.
Job job = client.images().generate(
    ImageGenerateParams.builder()
        .model("wanx2.1-t2i-turbo")
        .prompt("A flower shop with elegant windows and a wooden door")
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

### Manual async-task flow

Submit first, then wait or fetch by `task_id` — useful when you want to persist the task id and
poll from another process:

```java
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.common.Page;

Job pending = client.images().jobs().create(params);
String taskId = pending.getTaskId();

Job finished = client.images().jobs().wait(taskId, RequestOptions.NONE);   // blocks until done
Job snapshot = client.images().jobs().fetch(taskId, RequestOptions.NONE);  // one status poll

Page<Job> history = client.images().jobs().list(null, RequestOptions.NONE); // historical tasks
```

## Video generation

Same shape, different result accessor. Video tasks take a while — be patient with `wait`:

```java
import com.alibaba.dashscope.types.videos.VideoGenerateParams;

Job job = client.videos().generate(
    VideoGenerateParams.builder()
        .model("wan2.7-t2v")
        .prompt("A kitten running under the moonlight")
        .build());
if (job.isSucceeded()) {
  System.out.println("video url: " + job.getVideoUrl());
}
```

`client.videos().jobs().create / wait / fetch / list` mirror the image task flow exactly.

## Job semantics

- `Job.isSucceeded()` / `isFinished()` / `getTaskStatus()` report task state; on failure
  `getOutput()` carries the server-side detail.
- After submitting a job explicitly, save `getTaskId()` immediately. A synchronous image result has no ID for `fetch` or `wait`; read its output directly.
- The 2.x `ImageSynthesis` / `VideoSynthesis` entry points map here — see
  [Migrating from 2.x](../migrating.md).
