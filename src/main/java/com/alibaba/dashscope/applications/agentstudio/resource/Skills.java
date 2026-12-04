// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import com.alibaba.dashscope.applications.agentstudio.model.AgentStudioDeletionStatus;
import com.alibaba.dashscope.applications.agentstudio.model.Skill;
import com.alibaba.dashscope.applications.agentstudio.model.SkillVersion;
import com.alibaba.dashscope.applications.agentstudio.pagination.CursorPage;
import com.alibaba.dashscope.applications.agentstudio.param.SkillCreateParam;
import com.alibaba.dashscope.applications.agentstudio.param.SkillListParam;
import com.alibaba.dashscope.applications.agentstudio.protocol.ConnectionOptions;
import com.alibaba.dashscope.transport.HttpTransport;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.io.Closeable;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class Skills implements Closeable {
  private final HttpTransport transport;
  private final Files files;

  public Skills(String baseUrl, ConnectionOptions connectionOptions, String apiKey, Files files) {
    this(AgentStudioTransports.forResource(baseUrl, apiKey, connectionOptions), files);
  }

  // Internal: mounted mode (AgentStudioClient wiring); not part of the stable surface.
  public Skills(HttpTransport transport, Files files) {
    this.transport = transport;
    this.files = files;
  }

  private CompletableFuture<String> resolveFileId(SkillCreateParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    if (param.getFileId() != null) {
      return CompletableFuture.completedFuture(param.getFileId());
    }
    if (param.getFile() != null) {
      if (files == null) {
        return AsyncHelper.failedFuture(
            new IllegalArgumentException(
                "File upload requires a configured Skills instance (use AgentStudioClient)"));
      }
      return files.uploadAsync(param.getFile(), param.getMimeType()).thenApply(f -> f.getId());
    }
    return AsyncHelper.failedFuture(
        new IllegalArgumentException("Either fileId or file must be provided"));
  }

  public Skill create(SkillCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createAsync(param));
  }

  public Skill retrieve(String skillId) {
    return retrieve(skillId, null, null);
  }

  public Skill retrieve(String skillId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(retrieveAsync(skillId, apiKey, headers));
  }

  public CursorPage<Skill> list(SkillListParam param) {
    return AsyncHelper.joinAndUnwrap(listAsync(param));
  }

  public AgentStudioDeletionStatus delete(String skillId) {
    return delete(skillId, null, null);
  }

  public AgentStudioDeletionStatus delete(
      String skillId, String apiKey, Map<String, String> headers) {
    return AsyncHelper.joinAndUnwrap(deleteAsync(skillId, apiKey, headers));
  }

  public SkillVersion createVersion(String skillId, SkillCreateParam param) {
    return AsyncHelper.joinAndUnwrap(createVersionAsync(skillId, param));
  }

  public CursorPage<SkillVersion> listVersions(String skillId, SkillListParam param) {
    return AsyncHelper.joinAndUnwrap(listVersionsAsync(skillId, param));
  }

  public SkillVersion retrieveVersion(String skillId, String version) {
    return AsyncHelper.joinAndUnwrap(retrieveVersionAsync(skillId, version));
  }

  public JsonObject downloadVersion(String skillId, String version) {
    return AsyncHelper.joinAndUnwrap(downloadVersionAsync(skillId, version));
  }

  public CompletableFuture<Skill> createAsync(SkillCreateParam param) {
    return resolveFileId(param)
        .thenCompose(
            fileId -> {
              param.setFileId(fileId);
              return AsyncHelper.supplyAsync(
                  () -> AgentStudioHttp.post(transport, "skills", param));
            })
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Skill.class));
  }

  public CompletableFuture<Skill> retrieveAsync(String skillId) {
    return retrieveAsync(skillId, null, null);
  }

  public CompletableFuture<Skill> retrieveAsync(
      String skillId, String apiKey, Map<String, String> headers) {
    if (skillId == null || skillId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("skillId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, String.format("skills/%s", skillId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, Skill.class));
  }

  public CompletableFuture<CursorPage<Skill>> listAsync(SkillListParam param) {
    if (param == null) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("param is required!"));
    }
    String query = param.toQueryString();
    String path = query.isEmpty() ? "skills" : "skills?" + query;
    return AsyncHelper.supplyAsync(() -> AgentStudioHttp.get(transport, path, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<Skill>>() {}.getType();
              CursorPage<Skill> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listAsync(
                          SkillListParam.builder()
                              .source(param.getSource())
                              .limit(param.getLimit())
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(String skillId) {
    return deleteAsync(skillId, null, null);
  }

  public CompletableFuture<AgentStudioDeletionStatus> deleteAsync(
      String skillId, String apiKey, Map<String, String> headers) {
    if (skillId == null || skillId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("skillId is required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.delete(
                    transport, String.format("skills/%s", skillId), apiKey, headers))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, AgentStudioDeletionStatus.class));
  }

  public CompletableFuture<SkillVersion> createVersionAsync(
      String skillId, SkillCreateParam param) {
    if (skillId == null || skillId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("skillId is required!"));
    }
    return resolveFileId(param)
        .thenCompose(
            fileId -> {
              param.setFileId(fileId);
              return AsyncHelper.supplyAsync(
                  () ->
                      AgentStudioHttp.post(
                          transport, String.format("skills/%s/versions", skillId), param));
            })
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, SkillVersion.class));
  }

  public CompletableFuture<CursorPage<SkillVersion>> listVersionsAsync(
      String skillId, SkillListParam param) {
    if (skillId == null || skillId.isEmpty()) {
      return AsyncHelper.failedFuture(new IllegalArgumentException("skillId is required!"));
    }
    String query = param != null ? param.toQueryString() : "";
    String path = String.format("skills/%s/versions", skillId);
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport, query.isEmpty() ? path : path + "?" + query, null, null))
        .thenApply(
            env -> {
              Type type = new TypeToken<CursorPage<SkillVersion>>() {}.getType();
              CursorPage<SkillVersion> page = AgentStudioJson.fromEnvelope(env, type);
              page.setFetchNext(
                  cursor ->
                      listVersionsAsync(
                          skillId,
                          SkillListParam.builder()
                              .source(param != null ? param.getSource() : null)
                              .limit(param != null ? param.getLimit() : null)
                              .page(cursor)
                              .build()));
              return page;
            });
  }

  public CompletableFuture<SkillVersion> retrieveVersionAsync(String skillId, String version) {
    if (skillId == null || skillId.isEmpty() || version == null || version.isEmpty()) {
      return AsyncHelper.failedFuture(
          new IllegalArgumentException("skillId and version are required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport,
                    String.format("skills/%s/versions/%s", skillId, version),
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, SkillVersion.class));
  }

  public CompletableFuture<JsonObject> downloadVersionAsync(String skillId, String version) {
    if (skillId == null || skillId.isEmpty() || version == null || version.isEmpty()) {
      return AsyncHelper.failedFuture(
          new IllegalArgumentException("skillId and version are required!"));
    }
    return AsyncHelper.supplyAsync(
            () ->
                AgentStudioHttp.get(
                    transport,
                    String.format("skills/%s/versions/%s/content", skillId, version),
                    null,
                    null))
        .thenApply(env -> AgentStudioJson.fromEnvelope(env, JsonObject.class));
  }

  @Override
  public void close() {
    if (files != null) {
      files.close();
    }
  }
}
