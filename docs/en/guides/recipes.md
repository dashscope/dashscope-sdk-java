---
description: "Quick Java SDK calls by task: chat, multimodal, retrieval, media generation, audio, apps, and AgentStudio."
---
# Capability recipes

Use this page to find the method to call and the result to read. Snippets reuse a sync `DashScopeClient` (see [Quickstart](../quickstart.md)); `params` denotes the typed parameters built in the linked guide. The guides show full examples. For run commands, offline mocks, and complete scenarios, see the [examples hub](../examples.md).

Except for local tokenization and mocks, the calls below require an API key. Some also require a workspace, model access, or specific inputs. Generation jobs and training may incur charges.

## Chat and multimodal

```java
ChatCompletion response = client.chat().completions().create(
    ChatCompletionCreateParams.builder()
        .model("qwen-plus")
        .messages(Collections.singletonList(Message.user("Describe Hangzhou in one sentence")))
        .build());
System.out.println(response.outputText());

// The user message in multimodalParams contains ContentPart.image(url) and ContentPart.text(question).
MultimodalChatCompletion visual = client.multimodal().chat().create(multimodalParams);
System.out.println(visual.outputText());
```

Use `createStreaming()` for chat streams. The service must be able to access the image URL. See [chat and streaming](chat.md) and [multimodal](multimodal.md) for working examples.

## Embeddings, rerank, and token counting

```java
EmbeddingResponse vectors = client.embeddings().create(embeddingParams);
System.out.println(vectors.getEmbeddings().get(0).getEmbedding().size());

RerankResponse ranked = client.rerank().create(rerankParams);
System.out.println(ranked.getResults().get(0).getIndex());

TokenCount count = client.tokenization().count(tokenCountParams);
System.out.println(count.getInputTokens());
```

A rerank index refers to the order of `documents` in that request. For offline estimates, use `TokenizerFactory.qwen()` with a pre-provisioned vocabulary. See [embeddings and rerank](embeddings-rerank.md) and [tokenization](tokenization.md).

## Image and video generation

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

Use `generate()` when you only need the final result. Some image models return synchronously and their `Job` has no task ID to poll. To wait in another process, explicitly submit with `jobs().create()`, save `getTaskId()`, and query the original task instead of submitting twice. See [images and videos](images-videos.md).

## Speech and meetings

| Task | Call | What to check |
| --- | --- | --- |
| HTTP speech synthesis | `client.audio().tts().http().synthesize(ttsParams)` | The result is audio bytes; raw PCM has no WAV header. |
| Batch file recognition | `client.audio().asr().jobs()` | Submit and poll. The [batch transcription example](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/audio/AsrJobsTranscribe.java) shows HTTPS inputs and result downloads. |
| Duplex realtime audio | `client.audio().realtime().connect(realtimeParams)` | Use the sync client and handle pending events before closing the session. |
| TingWu meeting transcription | `client.tingwu().jobs().create(tingwuParams)` | Save `job.getTaskId()` and wait with `jobs().wait(...)`. |

See the [audio guide](audio.md) for full examples of HTTP, WebSocket, and audio jobs.

## Files, models, and fine-tuning

```java
FileObject uploaded = client.files().upload(fileUploadParams);
System.out.println(uploaded.getFileId());

ModelList models = client.models().list(1, 10);
FineTuneList jobs = client.fineTunes().list(1, 10);
```

For training data, set `FileUploadParams.PURPOSE_FINE_TUNE`. Save the uploaded file ID separately from the fine-tuning job ID. See [files and fine-tuning](files-finetunes.md).

## Applications and decisions

```java
AppCompletion app = client.apps().completions().create(
    AppCompletionCreateParams.builder().appId(appId).prompt("Hello").build());
System.out.println(app.getText());

DecisionResult decision = client.decision().create(decisionParams);
System.out.println(decision.getAnswers());
```

An app call needs an application ID. Question IDs in the decision request are the keys returned by `getAnswers()`. See the [application](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/apps/AppsCompletionsCreate.java) and [decision](https://github.com/dashscope/dashscope-sdk-java/blob/main/examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/decision/DecisionCreate.java) examples.

## AgentStudio and Dynamic Workflow

```java
AgentStudioClient studio = client.agentStudio();
DynamicWorkflow workflow = studio.dynamicWorkflows().create(workflowParams);
System.out.println(workflow.getId());
```

Use a workspace where you have the required permissions. Creating a Workflow publishes its definition; an Agent tool initiates execution. See the [AgentStudio guide](agentstudio.md) for management, binding, and archival.
