// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.applications.agentstudio.AgentStudioClient;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.resources.apps.AppsAsyncService;
import com.alibaba.dashscope.resources.apps.AppsService;
import com.alibaba.dashscope.resources.audio.AudioAsyncService;
import com.alibaba.dashscope.resources.audio.AudioService;
import com.alibaba.dashscope.resources.batchchat.BatchChatAsyncService;
import com.alibaba.dashscope.resources.batchchat.BatchChatService;
import com.alibaba.dashscope.resources.batches.BatchesAsyncService;
import com.alibaba.dashscope.resources.batches.BatchesService;
import com.alibaba.dashscope.resources.chat.ChatAsyncService;
import com.alibaba.dashscope.resources.chat.ChatService;
import com.alibaba.dashscope.resources.conversations.ConversationsAsyncService;
import com.alibaba.dashscope.resources.conversations.ConversationsService;
import com.alibaba.dashscope.resources.decision.DecisionAsyncService;
import com.alibaba.dashscope.resources.decision.DecisionService;
import com.alibaba.dashscope.resources.deployments.DeploymentsAsyncService;
import com.alibaba.dashscope.resources.deployments.DeploymentsService;
import com.alibaba.dashscope.resources.embeddings.EmbeddingAsyncService;
import com.alibaba.dashscope.resources.embeddings.EmbeddingService;
import com.alibaba.dashscope.resources.files.FilesAsyncService;
import com.alibaba.dashscope.resources.files.FilesService;
import com.alibaba.dashscope.resources.finetunes.FineTunesAsyncService;
import com.alibaba.dashscope.resources.finetunes.FineTunesService;
import com.alibaba.dashscope.resources.happyoyster.HappyOysterAsyncService;
import com.alibaba.dashscope.resources.images.ImagesAsyncService;
import com.alibaba.dashscope.resources.images.ImagesService;
import com.alibaba.dashscope.resources.jobs.JobsAsyncService;
import com.alibaba.dashscope.resources.jobs.JobsQueryAsyncService;
import com.alibaba.dashscope.resources.jobs.JobsService;
import com.alibaba.dashscope.resources.messages.MessagesAsyncService;
import com.alibaba.dashscope.resources.messages.MessagesService;
import com.alibaba.dashscope.resources.models.ModelsAsyncService;
import com.alibaba.dashscope.resources.models.ModelsService;
import com.alibaba.dashscope.resources.multimodal.MultimodalAsyncService;
import com.alibaba.dashscope.resources.multimodal.MultimodalService;
import com.alibaba.dashscope.resources.openai.OpenAiAsyncService;
import com.alibaba.dashscope.resources.openai.OpenAiService;
import com.alibaba.dashscope.resources.oss.OssAsyncService;
import com.alibaba.dashscope.resources.oss.OssService;
import com.alibaba.dashscope.resources.rerank.RerankAsyncService;
import com.alibaba.dashscope.resources.rerank.RerankService;
import com.alibaba.dashscope.resources.responses.ResponsesAsyncService;
import com.alibaba.dashscope.resources.responses.ResponsesService;
import com.alibaba.dashscope.resources.tingwu.TingWuAsyncService;
import com.alibaba.dashscope.resources.tingwu.TingWuService;
import com.alibaba.dashscope.resources.tokenization.TokenizationAsyncService;
import com.alibaba.dashscope.resources.tokenization.TokenizationService;
import com.alibaba.dashscope.resources.videos.VideosAsyncService;
import com.alibaba.dashscope.resources.videos.VideosService;
import com.alibaba.dashscope.transport.HttpTransport;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;

/**
 * DashScope 3.0 asynchronous client (design §2.3): same resource tree as {@link DashScopeClient},
 * returning {@link java.util.concurrent.CompletableFuture}; streaming surfaces as RxJava {@link
 * io.reactivex.Flowable} (2.x parity). Work runs on a daemon executor owned by the client ({@link
 * #close()} shuts it down); derived clients share the parent's executor and pool.
 */
public final class DashScopeAsyncClient implements AutoCloseable {

  /** Idle threads of the default bounded pool are reclaimed after this keep-alive. */
  private static final long KEEP_ALIVE_MS = 60_000L;

  private final ClientOptions options;
  private final HttpTransport transport;
  private final Executor executor;
  private final boolean ownsExecutor;
  private final ChatAsyncService chat;
  private final EmbeddingAsyncService embeddings;
  private final RerankAsyncService rerank;
  private final MultimodalAsyncService multimodal;
  private final AudioAsyncService audio;
  private final AppsAsyncService apps;
  private final DecisionAsyncService decision;
  private final ImagesAsyncService images;
  private final VideosAsyncService videos;
  private final FilesAsyncService files;
  private final ModelsAsyncService models;
  private final JobsQueryAsyncService jobs;
  private final FineTunesAsyncService fineTunes;
  private final DeploymentsAsyncService deployments;
  private final TingWuAsyncService tingwu;
  private final TokenizationAsyncService tokenization;
  private final BatchesAsyncService batches;
  private final BatchChatAsyncService batchChat;
  private final ResponsesAsyncService responses;
  private final ConversationsAsyncService conversations;
  private final MessagesAsyncService messages;
  private final OpenAiAsyncService openai;
  private final OssAsyncService oss;
  private final HappyOysterAsyncService happyOyster;
  private final ScheduledExecutorService batchWaitScheduler;
  private final boolean ownsScheduler;
  private volatile AgentStudioClient agentStudio;

  private DashScopeAsyncClient(
      ClientOptions options,
      HttpTransport transport,
      Executor executor,
      boolean ownsExecutor,
      ScheduledExecutorService batchWaitScheduler,
      boolean ownsScheduler) {
    this.options = options;
    this.transport = transport;
    this.executor = executor;
    this.ownsExecutor = ownsExecutor;
    this.batchWaitScheduler = batchWaitScheduler;
    this.ownsScheduler = ownsScheduler;
    this.chat = new ChatAsyncService(new ChatService(transport), executor);
    this.embeddings = new EmbeddingAsyncService(new EmbeddingService(transport), executor);
    this.rerank = new RerankAsyncService(new RerankService(transport), executor);
    this.multimodal = new MultimodalAsyncService(new MultimodalService(transport), executor);
    this.audio = new AudioAsyncService(new AudioService(transport), executor);
    this.apps = new AppsAsyncService(new AppsService(transport), executor);
    this.decision = new DecisionAsyncService(new DecisionService(transport), executor);
    this.images = new ImagesAsyncService(new ImagesService(transport), executor);
    this.videos = new VideosAsyncService(new VideosService(transport), executor);
    this.files = new FilesAsyncService(new FilesService(transport), executor);
    this.models = new ModelsAsyncService(new ModelsService(transport), executor);
    this.jobs =
        new JobsQueryAsyncService(
            new JobsAsyncService(new JobsService(transport, "jobs"), executor));
    this.fineTunes =
        new FineTunesAsyncService(new FineTunesService(transport), executor, batchWaitScheduler);
    this.deployments = new DeploymentsAsyncService(new DeploymentsService(transport), executor);
    this.tingwu = new TingWuAsyncService(new TingWuService(transport), executor);
    this.tokenization = new TokenizationAsyncService(new TokenizationService(transport), executor);
    this.batches =
        new BatchesAsyncService(new BatchesService(transport), executor, batchWaitScheduler);
    this.batchChat = new BatchChatAsyncService(new BatchChatService(transport), executor);
    this.responses = new ResponsesAsyncService(new ResponsesService(transport), executor);
    this.conversations =
        new ConversationsAsyncService(new ConversationsService(transport), executor);
    this.messages = new MessagesAsyncService(new MessagesService(transport), executor);
    this.openai = new OpenAiAsyncService(new OpenAiService(transport), executor);
    this.oss = new OssAsyncService(new OssService(transport), executor);
    this.happyOyster = new HappyOysterAsyncService(transport, executor, batchWaitScheduler);
  }

  public static Builder builder() {
    return new Builder();
  }

  public ChatAsyncService chat() {
    return chat;
  }

  public EmbeddingAsyncService embeddings() {
    return embeddings;
  }

  public RerankAsyncService rerank() {
    return rerank;
  }

  public MultimodalAsyncService multimodal() {
    return multimodal;
  }

  public AppsAsyncService apps() {
    return apps;
  }

  public DecisionAsyncService decision() {
    return decision;
  }

  public ImagesAsyncService images() {
    return images;
  }

  public VideosAsyncService videos() {
    return videos;
  }

  /** File management: upload/list/get/delete. */
  public FilesAsyncService files() {
    return files;
  }

  /** Model catalog: list/get. */
  public ModelsAsyncService models() {
    return models;
  }

  /** Generic task queries: fetch/list/wait only. */
  public JobsQueryAsyncService jobs() {
    return jobs;
  }

  /** The resolved configuration (config chain applied). */
  public ResolvedConfig config() {
    return transport.config();
  }

  /** Fine-tuning jobs: create/get/list/cancel/delete/logs/streamEvents/wait, plus compress(). */
  public FineTunesAsyncService fineTunes() {
    return fineTunes;
  }

  /** Model deployments: create/get/list/scale/delete/streamEvents. */
  public DeploymentsAsyncService deployments() {
    return deployments;
  }

  /** TingWu offline jobs only (realtime sessions stay sync-only, Python v2 parity). */
  public TingWuAsyncService tingwu() {
    return tingwu;
  }

  /** Server-side token counting. */
  public TokenizationAsyncService tokenization() {
    return tokenization;
  }

  /** OpenAI-compatible batches: files sub-resource + batch jobs + result downloads. */
  public BatchesAsyncService batches() {
    return batches;
  }

  /** Batch chat: queued synchronous discounted inference on the dedicated batch gateway. */
  public BatchChatAsyncService batchChat() {
    return batchChat;
  }

  /** OpenAI-compatible Responses (async): create/get/delete + inputItems + SSE Flowable. */
  public ResponsesAsyncService responses() {
    return responses;
  }

  /** Conversations (async): CRUD + items sub-resource. */
  public ConversationsAsyncService conversations() {
    return conversations;
  }

  /** Anthropic-compatible Messages (async): create + SSE Flowable. */
  public MessagesAsyncService messages() {
    return messages;
  }

  /** OpenAI-compatible namespace (async): chat completions / embeddings / images / files. */
  public OpenAiAsyncService openai() {
    return openai;
  }

  /** Public OSS upload helper (async): certificate / upload / uploadWithCertificate. */
  public OssAsyncService oss() {
    return oss;
  }

  /** HappyOyster world-model Open API (async): adventure/directing/acting mode facades. */
  public HappyOysterAsyncService happyoyster() {
    return happyOyster;
  }

  /**
   * AgentStudio management plane under {@code applications.agentstudio}: the same client type as on
   * {@link DashScopeClient#agentStudio()}, with native async variants and 3.0 unchecked errors.
   * Created lazily; the 3.0 {@code baseUrl} does not apply here.
   */
  public AgentStudioClient agentStudio() {
    AgentStudioClient c = agentStudio;
    if (c == null) {
      synchronized (this) {
        c = agentStudio;
        if (c == null) {
          ResolvedConfig config = transport.config();
          c =
              new AgentStudioClient(
                  config.getApiKey(), null, config.getWorkspace(), config.getRegion(), null);
          agentStudio = c;
        }
      }
    }
    return c;
  }

  /** Audio: asr / tts-next generation / realtime SDP exchange (ws duplex stays sync-only). */
  public AudioAsyncService audio() {
    return audio;
  }

  /**
   * Derive a client with extra overrides, sharing this client's pool and executor. An override that
   * injects a different {@code httpClient} is honored: the transport derives from it, sharing its
   * pool and ensuring the auth/UA/retry interceptors apply.
   */
  public DashScopeAsyncClient withOptions(ClientOptions overrides) {
    ClientOptions merged = DashScopeClient.merge(options, overrides);
    Executor derivedExecutor = overrides.getExecutor() != null ? overrides.getExecutor() : executor;
    return new DashScopeAsyncClient(
        merged,
        transport.derive(ConfigResolver.resolve(merged)),
        derivedExecutor,
        false,
        batchWaitScheduler,
        false);
  }

  @Override
  public void close() {
    AgentStudioClient c = agentStudio;
    if (c != null) {
      c.close();
    }
    batches.close();
    fineTunes.close();
    happyOyster.close();
    transport.close();
    if (ownsExecutor && executor instanceof ExecutorService) {
      ((ExecutorService) executor).shutdown();
    }
    if (ownsScheduler) {
      batchWaitScheduler.shutdownNow();
    }
  }

  static ScheduledExecutorService newBatchWaitScheduler() {
    return Executors.newSingleThreadScheduledExecutor(
        r -> {
          Thread t = new Thread(r, "dashscope-batch-wait-1");
          t.setDaemon(true);
          return t;
        });
  }

  static ExecutorService newExecutor(int maxConcurrency) {
    ThreadFactory factory =
        new ThreadFactory() {
          private final AtomicInteger seq = new AtomicInteger();

          @Override
          public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "dashscope-async-" + seq.incrementAndGet());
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
    // Burst capacity otherwise stays resident: idle core threads are reclaimed after the
    // keep-alive.
    executor.allowCoreThreadTimeOut(true);
    return executor;
  }

  public static final class Builder {
    private final ClientOptions.Builder options = ClientOptions.builder();

    private Builder() {}

    public Builder apiKey(String apiKey) {
      options.apiKey(apiKey);
      return this;
    }

    public Builder baseUrl(String baseUrl) {
      options.baseUrl(baseUrl);
      return this;
    }

    public Builder wsBaseUrl(String wsBaseUrl) {
      options.wsBaseUrl(wsBaseUrl);
      return this;
    }

    public Builder workspace(String workspace) {
      options.workspace(workspace);
      return this;
    }

    public Builder region(String region) {
      options.region(region);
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

    /** WebSocket ping interval; default 0 = off (audio design §12#1). NAT/proxy: 20–30 s. */
    public Builder wsPingInterval(Duration wsPingInterval) {
      options.wsPingInterval(wsPingInterval);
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

    public DashScopeAsyncClient build() {
      ClientOptions built = options.build();
      ResolvedConfig resolved = ConfigResolver.resolve(built);
      Executor executor = built.getExecutor();
      boolean ownsExecutor = executor == null;
      if (executor == null) {
        executor = newExecutor(resolved.getMaxRequests());
      }
      return new DashScopeAsyncClient(
          built,
          new HttpTransport(resolved),
          executor,
          ownsExecutor,
          newBatchWaitScheduler(),
          true);
    }
  }
}
