// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.alibaba.dashscope.config.ConfigResolver;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;

/**
 * Asynchronous RAM management client (read-only): the same resource tree as {@link
 * ManagementClient}, returning {@link java.util.concurrent.CompletableFuture}. Work runs on a
 * daemon executor owned by the client ({@link #close()} shuts it down); derived clients share the
 * parent's executor and connection pool. Pages fetched here bind async-only pagination — advance
 * them with {@code nextPageAsync()} / {@code iterPagesAsync()}.
 */
public final class ManagementAsyncClient implements AutoCloseable {
  private static final long KEEP_ALIVE_MS = 60_000L;

  private final ManagementClient sync;
  private final Executor executor;
  private final boolean ownsExecutor;
  private final WorkspacesAsyncService workspaces;
  private final ApiKeysAsyncService apiKeys;
  private final BillingAsyncService billing;
  private final TokenPlanAsyncService tokenPlan;

  private ManagementAsyncClient(ManagementClient sync, Executor executor, boolean ownsExecutor) {
    this.sync = sync;
    this.executor = executor;
    this.ownsExecutor = ownsExecutor;
    this.workspaces = new WorkspacesAsyncService(sync.workspaces(), executor);
    this.apiKeys = new ApiKeysAsyncService(sync.apiKeys(), executor);
    this.billing = new BillingAsyncService(sync.billing(), executor);
    this.tokenPlan = new TokenPlanAsyncService(sync.tokenPlan(), executor);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Business spaces and the model catalog / limits / permissions sub-resources. */
  public WorkspacesAsyncService workspaces() {
    return workspaces;
  }

  /** Workspace API keys: list / get (values masked behind SecretValue). */
  public ApiKeysAsyncService apiKeys() {
    return apiKeys;
  }

  /** Cost overview and trend. */
  public BillingAsyncService billing() {
    return billing;
  }

  /** TokenPlan account, members, seats, subscription and shared packages. */
  public TokenPlanAsyncService tokenPlan() {
    return tokenPlan;
  }

  /** The effective region label (default {@code cn-beijing}). */
  public String region() {
    return sync.region();
  }

  /**
   * Derive a client with extra overrides, sharing this client's connection pool and executor (an
   * injected {@code executor} or {@code httpClient} override is honored).
   */
  public ManagementAsyncClient withOptions(ManagementOptions overrides) {
    Executor derivedExecutor =
        overrides != null && overrides.getExecutor() != null ? overrides.getExecutor() : executor;
    return new ManagementAsyncClient(sync.withOptions(overrides), derivedExecutor, false);
  }

  @Override
  public void close() {
    sync.close();
    if (ownsExecutor && executor instanceof ExecutorService) {
      ((ExecutorService) executor).shutdown();
    }
  }

  private static ExecutorService newExecutor(int maxConcurrency) {
    ThreadFactory factory =
        new ThreadFactory() {
          private final AtomicInteger seq = new AtomicInteger();

          @Override
          public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "dashscope-management-async-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
          }
        };
    int threads = Math.max(1, maxConcurrency);
    int queueCapacity = threads > Integer.MAX_VALUE / 4 ? Integer.MAX_VALUE : threads * 4;
    ThreadPoolExecutor executor =
        new ThreadPoolExecutor(
            threads,
            threads,
            KEEP_ALIVE_MS,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(Math.max(1, queueCapacity)),
            factory,
            new ThreadPoolExecutor.AbortPolicy());
    // Burst capacity otherwise stays resident: idle core threads are reclaimed after keep-alive.
    executor.allowCoreThreadTimeOut(true);
    return executor;
  }

  public static final class Builder {
    private final ManagementOptions.Builder options = ManagementOptions.builder();

    private Builder() {}

    public Builder accessKeyId(String accessKeyId) {
      options.accessKeyId(accessKeyId);
      return this;
    }

    public Builder accessKeySecret(String accessKeySecret) {
      options.accessKeySecret(accessKeySecret);
      return this;
    }

    public Builder securityToken(String securityToken) {
      options.securityToken(securityToken);
      return this;
    }

    public Builder credentialProvider(CredentialProvider credentialProvider) {
      options.credentialProvider(credentialProvider);
      return this;
    }

    public Builder region(String region) {
      options.region(region);
      return this;
    }

    public Builder endpoint(String endpoint) {
      options.endpoint(endpoint);
      return this;
    }

    public Builder timeout(Duration timeout) {
      options.timeout(timeout);
      return this;
    }

    public Builder maxRetries(Integer maxRetries) {
      options.maxRetries(maxRetries);
      return this;
    }

    public Builder raiseOnError(Boolean raiseOnError) {
      options.raiseOnError(raiseOnError);
      return this;
    }

    public Builder httpClient(OkHttpClient httpClient) {
      options.httpClient(httpClient);
      return this;
    }

    /** Inject an executor; the caller retains lifecycle ownership. */
    public Builder executor(Executor executor) {
      options.executor(executor);
      return this;
    }

    public ManagementAsyncClient build() {
      ManagementOptions built = options.build();
      Executor executor = built.getExecutor();
      boolean ownsExecutor = executor == null;
      if (executor == null) {
        executor = newExecutor(ConfigResolver.DEFAULT_MAX_REQUESTS);
      }
      return new ManagementAsyncClient(new ManagementClient(built), executor, ownsExecutor);
    }
  }
}
