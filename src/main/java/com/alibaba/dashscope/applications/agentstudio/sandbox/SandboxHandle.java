package com.alibaba.dashscope.applications.agentstudio.sandbox;

/**
 * Operation handle for a regular instance; release must be called explicitly, and closing the
 * shared client does not release the instance.
 */
public final class SandboxHandle {
  private final SandboxesClient client;
  private final String id;
  private final String templateId;
  private volatile SandboxConnection connection;

  SandboxHandle(SandboxesClient client, SandboxInfo info) {
    this.client = client;
    id = info.id();
    templateId = info.templateId();
    connection = info.connection();
  }

  public String id() {
    return id;
  }

  String templateId() {
    return templateId;
  }

  public SandboxConnection connection() {
    return connection;
  }

  public SandboxInfo get() {
    SandboxInfo info = client.get(id);
    connection = info.connection();
    return info;
  }

  public void pause() {
    client.pause(id);
  }

  public SandboxHandle resume() {
    return resume(new SandboxesClient.ConnectionOptions());
  }

  public SandboxHandle resume(SandboxesClient.ConnectionOptions options) {
    connection = client.resume(id, options).connection();
    return this;
  }

  public void release() {
    client.release(id);
  }

  @Override
  public String toString() {
    return "SandboxHandle[id=" + id + "]";
  }
}
