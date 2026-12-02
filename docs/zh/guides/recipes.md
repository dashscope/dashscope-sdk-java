---
description: "按能力速查 Java SDK 调用写法：对话、多模态、检索、媒体生成、语音、应用和 AgentStudio。"
---
# 能力速查示例

这页用于查「调用哪个方法、结果从哪里读」。代码片段复用已创建的同步 `DashScopeClient`（见[快速开始](../quickstart.md)），`params` 表示按对应专题构造的参数。专题包含完整示例；需要运行命令、离线 Mock 或完整场景时，去[示例中心](../examples.md)。

除本地分词和 Mock 外，下文调用都需要 API Key；部分能力还要求模型权限、工作空间或特定输入。生成任务和训练可能计费。

## 对话与多模态

```java
ChatCompletion response = client.chat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("用一句话介绍杭州")))
        .build());
System.out.println(response.outputText());

// multimodalParams 的用户消息包含 ContentPart.image(url) 和 ContentPart.text(question)。
MultimodalChatCompletion visual = client.multimodal().chat().create(multimodalParams);
System.out.println(visual.outputText());
```

流式对话用 `createStreaming()`；图片 URL 必须能被服务访问。完整示例见[对话与流式](chat.md)与[多模态](multimodal.md)。

## 向量化、重排与 Token 计数

```java
EmbeddingResponse vectors = client.embeddings().create(embeddingParams);
System.out.println(vectors.getEmbeddings().get(0).getEmbedding().size());

RerankResponse ranked = client.rerank().create(rerankParams);
System.out.println(ranked.getResults().get(0).getIndex());

TokenCount count = client.tokenization().count(tokenCountParams);
System.out.println(count.getInputTokens());
```

`rerank` 结果中的索引对应本次传入的 `documents` 顺序。需要离线估算时用 `TokenizerFactory.qwen()`，预先配置词表即可避免下载。见[向量化与重排](embeddings-rerank.md)和[分词器](tokenization.md)。

## 图像与视频生成

```java
Job imageJob = client.images().generate(imageParams);
if (imageJob.isSucceeded()) {
  System.out.println(imageJob.getImageUrls());
}

Job videoJob = client.videos().generate(videoParams);
if (videoJob.isSucceeded()) {
  System.out.println(videoJob.getVideoUrl());
}
```

只需要最终结果时用 `generate()`。部分图像模型同步返回结果，包装成 `Job` 但没有可轮询的任务 ID。要在另一进程等待，显式用 `jobs().create()` 提交、记录 `getTaskId()`，之后查询原任务，不要重复提交。见[图像与视频](images-videos.md)。

## 语音与会议

| 任务 | 调用 | 运行时留意 |
| --- | --- | --- |
| HTTP 语音合成 | `client.audio().tts().http().synthesize(ttsParams)` | 结果是音频字节；原始 PCM 不带 WAV 文件头。 |
| 文件批量识别 | `client.audio().asr().jobs()` | 提交并轮询任务；[完整转写示例](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrJobsTranscribe.java)说明 HTTPS 输入和结果下载。 |
| 双工实时语音 | `client.audio().realtime().connect(realtimeParams)` | 使用同步客户端，关闭会话前妥善处理事件。 |
| 听悟会议转写 | `client.tingwu().jobs().create(tingwuParams)` | 保存 `job.getTaskId()`，再用 `jobs().wait(...)` 等待。 |

WebSocket、HTTP 和任务模式的完整代码见[语音指南](audio.md)。

## 文件、模型与微调

```java
FileObject uploaded = client.files().upload(fileUploadParams);
System.out.println(uploaded.getFileId());

ModelList models = client.models().list(1, 10);
FineTuneList jobs = client.fineTunes().list(1, 10);
```

上传训练文件时指定 `FileUploadParams.PURPOSE_FINE_TUNE`；`fileId` 和微调任务的 `jobId` 分开保存。见[文件与微调](files-finetunes.md)。

## 应用与决策

```java
AppCompletion app = client.apps().completions().create(
    AppCompletionCreateParams.builder().appId(appId).prompt("你好").build());
System.out.println(app.getText());

DecisionResult decision = client.decision().create(decisionParams);
System.out.println(decision.getAnswers());
```

应用调用需要应用 ID；决策请求中的问题 ID 与 `getAnswers()` 的键对应。源码见[应用调用](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/apps/AppsCompletionsCreate.java)和[决策模型](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/decision/DecisionCreate.java)。

## AgentStudio 与 Dynamic Workflow

```java
AgentStudioClient studio = client.agentStudio();
DynamicWorkflow workflow = studio.dynamicWorkflows().create(workflowParams);
System.out.println(workflow.getId());
```

使用有权限的工作空间。创建 Workflow 会发布定义，实际执行由 Agent 工具发起；管理、绑定和归档见[AgentStudio 指南](agentstudio.md)。
