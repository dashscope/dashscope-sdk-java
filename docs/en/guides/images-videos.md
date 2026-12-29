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

### Qwen-Image and Vidu models

`qwen-image-*` models answer on the multimodal messages protocol: `generate()` is a one-shot
sync call, `jobs().create()` submits an async task. `vidu/*` models are async-only —
`generate()` submits and waits. Reference images passed via `imageUrls(...)` are kept in the
request body on both families:

```java
Job job = client.images().generate(ImageGenerateParams.builder()
    .model("qwen-image-3.0-pro")
    .prompt("把背景换成雪山")
    .imageUrls(Collections.singletonList("https://example.com/ref.png"))
    .responseFormat("url")        // url | b64_json (b64_json is sync-only)
    .promptExtendMode("direct")   // direct | agent (agent is text-to-image only)
    .enableThinking(true)
    .build());
```

Vidu-specific knobs (`resolution`, `aspect_ratio`, `quality`, `background`, `output_format`,
`mask`) go through `parameters(...)`, e.g.
`.parameters(Collections.singletonMap("resolution", "2K"))` for
`vidu/viduq3.1-fast_reference2image`.

### Image editing and translation (image2image)

`qwen-mt-image*`, `wan2.5-i2i*`, `wanx2.1-imageedit` and `image-erase-completion` ride the
image2image task endpoint. Typed knobs per family; model-specific extras go through
`parameters(...)` / `extraInput(...)`:

```java
// Image translation: no prompt — the languages drive the edit.
Job translated = client.images().generate(ImageGenerateParams.builder()
    .model("qwen-mt-image-2.0")           // 2.0 answers synchronously in generate()
    .imageUrl("https://example.com/poster.webp")
    .sourceLang("zh")
    .targetLang("en")
    .build());

// wan2.5-i2i: prompt + up to 3 reference images; n defaults to 4 on the wire (mind the cost).
Job edited = client.images().generate(ImageGenerateParams.builder()
    .model("wan2.5-i2i-preview")
    .prompt("Merge the two references into one poster")
    .imageUrls(Arrays.asList("https://example.com/a.png", "https://example.com/b.png"))
    .n(1)
    .size("1024*1024")
    .build());

// wanx2.1-imageedit: function picks the edit; description_edit_with_mask also needs maskImageUrl.
Job retouched = client.images().generate(ImageGenerateParams.builder()
    .model("wanx2.1-imageedit")
    .prompt("Change her hair to red")
    .function("description_edit")
    .baseImageUrl("https://example.com/portrait.png")
    .n(1)
    .build());

// Erase-and-complete: image-erase-completion is free-trial-only (no paid quota).
Job erased = client.images().generate(ImageGenerateParams.builder()
    .model("image-erase-completion")
    .imageUrl("https://example.com/photo.png")
    .maskUrl("https://example.com/mask.png")
    .build());
```

`getImageUrls()` reads all three result shapes (results array, top-level `image_url`, top-level
`output_image_url`). `qwen-mt-image` 1.x is async-only; `jobs().create()` is always async,
including 2.0. Result URLs expire after 24 hours — download promptly.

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

HappyHorse i2v (`happyhorse-1.1-i2v` / `happyhorse-1.0-i2v`) takes exactly one first-frame
image: `imageUrl(...)` is the shorthand and lands as `input.media=[{type:first_frame,...}]`.
`ratio` is not supported on i2v — the aspect follows the first frame. HappyHorse t2v/r2v and
video-edit keep the shared submit path; see the `HappyHorseTextToVideo` example.

### Digital humans, animate and retalk (image2video)

`wan2.2-animate-*`, `wan2.2-s2v` and `videoretalk` ride the image2video task endpoint (async
submit + wait). `getVideoUrl()` reads both the nested `output.results.video_url` (animate / s2v)
and the top-level `output.video_url` (videoretalk):

```java
// Motion transfer: person image + reference video; mode is required (wan-std | wan-pro).
Job moved = client.videos().generate(VideoGenerateParams.builder()
    .model("wan2.2-animate-move")
    .imageUrl("https://example.com/person.jpeg")
    .videoUrl("https://example.com/dance.mp4")
    .mode("wan-std")
    .build());

// Digital human lip-sync: portrait + driving audio (Beijing region only).
Job spoken = client.videos().generate(VideoGenerateParams.builder()
    .model("wan2.2-s2v")
    .imageUrl("https://example.com/portrait.jpg")
    .audioUrl("https://example.com/speech.wav")
    .resolution("480P")                   // 480P | 720P
    .build());

// Retalk: replace the lip motion of an existing video.
Job retalked = client.videos().generate(VideoGenerateParams.builder()
    .model("videoretalk")
    .videoUrl("https://example.com/talk.mp4")
    .audioUrl("https://example.com/new-speech.wav")
    .build());
```

Check a portrait before submitting an s2v job with the synchronous `faceDetect` (no task is
created; Beijing region only):

```java
import com.alibaba.dashscope.types.videos.FaceDetectResult;

FaceDetectResult check = client.videos().faceDetect("https://example.com/portrait.jpg");
if (Boolean.TRUE.equals(check.getCheckPass())) {
  // safe to submit the s2v job
}
```

Model-specific knobs (`check_image`, `video_extension`, `query_face_threshold`) go through
`parameters(...)`. Result URLs expire after 24 hours — download promptly.

## Job semantics

- `Job.isSucceeded()` / `isFinished()` / `getTaskStatus()` report task state; on failure
  `getOutput()` carries the server-side detail.
- After submitting a job explicitly, save `getTaskId()` immediately. A synchronous image result has no ID for `fetch` or `wait`; read its output directly.
- The 2.x `ImageSynthesis` / `VideoSynthesis` entry points map here — see
  [Migrating from 2.x](../migrating.md).
