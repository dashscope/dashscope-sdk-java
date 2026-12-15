// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.resources.batches.BatchFilesAsyncService;
import com.alibaba.dashscope.resources.batches.BatchFilesService;
import java.util.concurrent.Executor;

/** Async variant of {@link OpenAiService}; all work runs on the client executor. */
public final class OpenAiAsyncService {
  private final OpenAiChatAsyncService chat;
  private final OpenAiEmbeddingsAsyncService embeddings;
  private final OpenAiImagesAsyncService images;
  private final BatchFilesAsyncService files;

  public OpenAiAsyncService(OpenAiService sync, Executor executor) {
    this.chat = new OpenAiChatAsyncService(sync.chat(), executor);
    this.embeddings = new OpenAiEmbeddingsAsyncService(sync.embeddings(), executor);
    this.images = new OpenAiImagesAsyncService(sync.images(), executor);
    this.files = new BatchFilesAsyncService(new BatchFilesService(sync.transport()), executor);
  }

  public OpenAiChatAsyncService chat() {
    return chat;
  }

  public OpenAiEmbeddingsAsyncService embeddings() {
    return embeddings;
  }

  public OpenAiImagesAsyncService images() {
    return images;
  }

  public BatchFilesAsyncService files() {
    return files;
  }
}
