# 图像与视频

`client.images()` 和 `client.videos()` 都提供一步式 `generate()` 和手动 `jobs()` 流程。只需要最终结果时用 `generate()`；需要保存 `task_id`、稍后查询或交给另一进程等待时，显式用 `jobs().create()`。

`images().generate()` 的行为取决于模型：走任务协议的模型会提交并轮询；走多模态同步协议的模型在一次 HTTP 请求里返回结果，SDK 仍包装成 `Job`，但不产生可轮询的任务 ID。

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

// 此示例模型使用任务协议：提交并等待结果。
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

### Qwen-Image 与 Vidu 模型

`qwen-image-*` 模型走 multimodal messages 协议：`generate()` 是一次性同步调用，
`jobs().create()` 提交异步任务。`vidu/*` 模型仅支持异步 —— `generate()` 会提交后等待。
两个家族通过 `imageUrls(...)` 传入的参考图都会保留在请求体中：

```java
Job job = client.images().generate(ImageGenerateParams.builder()
    .model("qwen-image-3.0-pro")
    .prompt("把背景换成雪山")
    .imageUrls(Collections.singletonList("https://example.com/ref.png"))
    .responseFormat("url")        // url | b64_json（b64_json 仅同步）
    .promptExtendMode("direct")   // direct | agent（agent 仅文生图）
    .enableThinking(true)
    .build());
```

Vidu 专属旋钮（`resolution`、`aspect_ratio`、`quality`、`background`、`output_format`、
`mask`）通过 `parameters(...)` 传入，例如 `vidu/viduq3.1-fast_reference2image` 可用
`.parameters(Collections.singletonMap("resolution", "2K"))`。

### 图像编辑与翻译（image2image）

`qwen-mt-image*`、`wan2.5-i2i*`、`wanx2.1-imageedit` 与 `image-erase-completion` 走 image2image
任务端点。按族提供类型化旋钮；模型专属细节经 `parameters(...)` / `extraInput(...)` 透传：

```java
// 图像翻译：无 prompt —— 由源/目标语言驱动。
Job translated = client.images().generate(ImageGenerateParams.builder()
    .model("qwen-mt-image-2.0")           // 2.0 在 generate() 中同步应答
    .imageUrl("https://example.com/poster.webp")
    .sourceLang("zh")
    .targetLang("en")
    .build());

// wan2.5-i2i：prompt + 至多 3 张参考图；线上 n 默认 4（注意成本）。
Job edited = client.images().generate(ImageGenerateParams.builder()
    .model("wan2.5-i2i-preview")
    .prompt("把两张参考图融合成一张海报")
    .imageUrls(Arrays.asList("https://example.com/a.png", "https://example.com/b.png"))
    .n(1)
    .size("1024*1024")
    .build());

// wanx2.1-imageedit：function 选择编辑类型；description_edit_with_mask 还需 maskImageUrl。
Job retouched = client.images().generate(ImageGenerateParams.builder()
    .model("wanx2.1-imageedit")
    .prompt("把她的头发修改为红色")
    .function("description_edit")
    .baseImageUrl("https://example.com/portrait.png")
    .n(1)
    .build());

// 擦除补全：image-erase-completion 仅免费体验（无付费额度）。
Job erased = client.images().generate(ImageGenerateParams.builder()
    .model("image-erase-completion")
    .imageUrl("https://example.com/photo.png")
    .maskUrl("https://example.com/mask.png")
    .build());
```

`getImageUrls()` 兼容三种结果形状（results 数组、顶层 `image_url`、顶层 `output_image_url`）。
`qwen-mt-image` 1.x 仅异步；`jobs().create()` 始终异步（含 2.0）。结果 URL 24 小时有效，请及时下载。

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

HappyHorse 图生视频（`happyhorse-1.1-i2v` / `happyhorse-1.0-i2v`）只接受一张首帧图：
`imageUrl(...)` 简写会写入 `input.media=[{type:first_frame,...}]`。i2v 不支持 `ratio`，
宽高比跟随首帧。HappyHorse 文生/参考生视频与视频编辑共用提交路径，参见
`HappyHorseTextToVideo` 示例。

### 数字人、动作迁移与口型替换（image2video）

`wan2.2-animate-*`、`wan2.2-s2v` 与 `videoretalk` 走 image2video 任务端点（异步提交 + 等待）。
`getVideoUrl()` 同时兼容嵌套 `output.results.video_url`（animate / s2v）与顶层
`output.video_url`（videoretalk）：

```java
// 图生动作：人物图 + 参考视频；mode 必填（wan-std | wan-pro）。
Job moved = client.videos().generate(VideoGenerateParams.builder()
    .model("wan2.2-animate-move")
    .imageUrl("https://example.com/person.jpeg")
    .videoUrl("https://example.com/dance.mp4")
    .mode("wan-std")
    .build());

// 数字人对口型：人像 + 驱动音频（仅北京地域）。
Job spoken = client.videos().generate(VideoGenerateParams.builder()
    .model("wan2.2-s2v")
    .imageUrl("https://example.com/portrait.jpg")
    .audioUrl("https://example.com/speech.wav")
    .resolution("480P")                   // 480P | 720P
    .build());

// 口型替换：替换已有视频的口型。
Job retalked = client.videos().generate(VideoGenerateParams.builder()
    .model("videoretalk")
    .videoUrl("https://example.com/talk.mp4")
    .audioUrl("https://example.com/new-speech.wav")
    .build());
```

提交 s2v 任务前，可用同步 `faceDetect` 先检测人像（不创建任务；仅北京地域）：

```java
import com.alibaba.dashscope.types.videos.FaceDetectResult;

FaceDetectResult check = client.videos().faceDetect("https://example.com/portrait.jpg");
if (Boolean.TRUE.equals(check.getCheckPass())) {
  // 可以提交 s2v 任务
}
```

模型专属旋钮（`check_image`、`video_extension`、`query_face_threshold`）经 `parameters(...)`
透传。结果 URL 24 小时有效，请及时下载。

## Job 语义

- `Job.isSucceeded()` / `isFinished()` / `getTaskStatus()` 报告任务状态；失败时 `getOutput()`
  携带服务端详情。
- 手动提交任务后，立即保存 `getTaskId()`。同步返回的图像 `Job` 没有可用于 `fetch` 或 `wait` 的 ID，请直接读取结果。
- 2.x 的 `ImageSynthesis` / `VideoSynthesis` 入口映射到这里 —— 见[从 2.x 迁移](../migrating.md)。
