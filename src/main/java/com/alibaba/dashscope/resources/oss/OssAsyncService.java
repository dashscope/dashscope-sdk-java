// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.oss;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.AsyncFutures;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Async twin of {@link OssService}; every method rides the client executor. */
public final class OssAsyncService {
  private final OssService sync;
  private final Executor executor;

  public OssAsyncService(OssService sync, Executor executor) {
    this.sync = sync;
    this.executor = executor;
  }

  public CompletableFuture<OssUploader.Certificate> certificate(String model) {
    return certificate(model, RequestOptions.NONE);
  }

  public CompletableFuture<OssUploader.Certificate> certificate(
      String model, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.certificate(model, options), executor);
  }

  public CompletableFuture<String> upload(String model, Path file) {
    return upload(model, file, RequestOptions.NONE);
  }

  public CompletableFuture<String> upload(String model, Path file, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.upload(model, file, options), executor);
  }

  public CompletableFuture<String> upload(String model, String file) {
    return upload(model, file, RequestOptions.NONE);
  }

  public CompletableFuture<String> upload(String model, String file, RequestOptions options) {
    return AsyncFutures.supplyAsync(() -> sync.upload(model, file, options), executor);
  }

  public CompletableFuture<String> uploadWithCertificate(OssUploader.Certificate cert, Path file) {
    return AsyncFutures.supplyAsync(() -> sync.uploadWithCertificate(cert, file), executor);
  }

  public CompletableFuture<String> uploadWithCertificate(
      OssUploader.Certificate cert, String file) {
    return AsyncFutures.supplyAsync(() -> sync.uploadWithCertificate(cert, file), executor);
  }
}
