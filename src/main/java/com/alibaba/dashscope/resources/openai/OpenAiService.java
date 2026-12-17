// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.openai;

import com.alibaba.dashscope.resources.batches.BatchFilesService;
import com.alibaba.dashscope.transport.HttpTransport;

/**
 * OpenAI-compatible protocol namespace ({@code client.openai()}): chat completions, embeddings,
 * image generation and the compatible-mode file resource, all under {@code /compatible-mode/v1}.
 * Explicit protocol choice — independent of the native resources and their prefix routing.
 */
public final class OpenAiService {
  private final HttpTransport transport;
  private final OpenAiChatService chat;
  private final OpenAiEmbeddingsService embeddings;
  private final OpenAiImagesService images;
  private final BatchFilesService files;

  public OpenAiService(HttpTransport transport) {
    this.transport = transport;
    this.chat = new OpenAiChatService(transport);
    this.embeddings = new OpenAiEmbeddingsService(transport);
    this.images = new OpenAiImagesService(transport);
    this.files = new BatchFilesService(transport);
  }

  public OpenAiChatService chat() {
    return chat;
  }

  public OpenAiEmbeddingsService embeddings() {
    return embeddings;
  }

  public OpenAiImagesService images() {
    return images;
  }

  /**
   * Compatible-mode files: same contract as {@code batches().files()}
   * (upload/content/list/get/delete).
   */
  public BatchFilesService files() {
    return files;
  }

  HttpTransport transport() {
    return transport;
  }
}
