// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioFile;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.FileListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.reflect.TypeToken;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Files implements Closeable {
  private final HttpTransport transport;

  public Files(String baseUrl, ConnectionOptions connectionOptions, String apiKey) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions));
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Files(HttpTransport transport) {
    this.transport = transport;
  }

  public AgentStudioFile upload(String filePath, String mimeType) {
    return AsyncHelper.joinAndUnwrap(uploadAsync(filePath, mimeType));
  }

  public AgentStudioFile upload(String filename, InputStream inputStream, String mimeType) {
    return AsyncHelper.joinAndUnwrap(uploadAsync(filename, inputStream, mimeType));
  }

  public AgentStudioFile retrieve(String fileId) {
    return retrieve(fileId, null, null);
  }

  public AgentStudioFile retrieve(String fileId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(fileId, apiKey, headers));
  }

  public CursorPage<AgentStudioFile> list(FileListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public AgentStudioDeletionStatus delete(String fileId) {
    return delete(fileId, null, null);
  }

  public AgentStudioDeletionStatus delete(
      String fileId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(fileId, apiKey, headers));
  }

  /**
   * Download a file's binary content.
   *
   * <p>Only files whose {@code downloadable} flag is true can be fetched; the service answers 403
   * otherwise. Use {@link FileContent#writeToFile(String)} to persist the bytes to disk.
   */
  public FileContent download(String fileId) {
    return AsyncHelper.joinAndUnwrap(downloadAsync(fileId));
  }

  public CompletableFuture<FileContent> downloadAsync(String fileId) {
    if (fileId == null || fileId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("fileId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.getBytes(transport, String.format("files/%s/content", fileId)))
        .thenApply(FileContent::new);
  }

  public CompletableFuture<AgentStudioFile> uploadAsync(String filePath, String mimeType) {
    if (filePath == null || filePath.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("filePath is required!"));
    }
    File file = new File(filePath);
    if (!file.exists() || !file.isFile()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("file not found: " + filePath));
    }
    String mt = mimeType != null ? mimeType : guessContentType(filePath);
    // Read off the caller thread so uploadAsync stays non-blocking (the fork streamed the file).
    return AsyncHelper.supplyAsync(
            () -> {
              try {
                return java.nio.file.Files.readAllBytes(file.toPath());
              } catch (IOException e) {
                throw AgentStudioErrors.translate(e);
              }
            })
        .thenCompose(content -> uploadRequestAsync(file.getName(), content, mt));
  }

  public CompletableFuture<AgentStudioFile> uploadAsync(
      String filename, InputStream inputStream, String mimeType) {
    if (filename == null || filename.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("filename is required!"));
    }
    if (inputStream == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("inputStream is required!"));
    }
    String mt = mimeType != null ? mimeType : "application/octet-stream";
    // Read off the caller thread so uploadAsync stays non-blocking (the fork streamed the body).
    return AsyncHelper.supplyAsync(
            () -> {
              try {
                return readAllBytes(inputStream);
              } catch (IOException e) {
                throw AgentStudioErrors.translate(e);
              }
            })
        .thenCompose(content -> uploadRequestAsync(filename, content, mt));
  }

  public CompletableFuture<AgentStudioFile> retrieveAsync(String fileId) {
    return retrieveAsync(fileId, null, null);
  }

  public CompletableFuture<AgentStudioFile> retrieveAsync(
      String fileId, String apiKey, Map<String, String> headers) {
    if (fileId == null || fileId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("fileId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(transport, String.format("files/%s", fileId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioFile.class));
  }

  public CompletableFuture<CursorPage<AgentStudioFile>> listAsync(FileListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "files" : "files?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<AgentStudioFile>>() {}.getType();
              CursorPage<AgentStudioFile> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          FileListParam.builder()
                              .limit(param.getLimit())
                              .scopeId(param.getScopeId())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(String fileId) {
    return deleteAsync(fileId, null, null);
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(
      String fileId, String apiKey, Map<String, String> headers) {
    if (fileId == null || fileId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("fileId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.delete(
                    transport, String.format("files/%s", fileId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioDeletionStatus.class));
  }

  private CompletableFuture<AgentStudioFile> uploadRequestAsync(
      String filename, byte[] content, String mimeType) {
    return AsyncHelper.supplyAsync(
            () -> AgentStudioHttp.postForm(transport, "files", filename, content, mimeType))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioFile.class));
  }

  /**
   * No-op: the transport is derived from the process-wide shared pool and its lifecycle is governed
   * by the owning client.
   */
  @Override
  public void close() {}

  private static String guessContentType(String filePath) {
    String lower = filePath.toLowerCase();
    if (lower.endsWith(".zip")) return "application/zip";
    if (lower.endsWith(".pdf")) return "application/pdf";
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".txt")) return "text/plain";
    if (lower.endsWith(".json")) return "application/json";
    return "application/octet-stream";
  }

  private static byte[] readAllBytes(InputStream inputStream) throws IOException {
    try (InputStream is = inputStream) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int n;
      while ((n = is.read(buffer)) != -1) {
        out.write(buffer, 0, n);
      }
      return out.toByteArray();
    }
  }
}
