// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.engineering.batches;

import com.alibaba.dashscope.DashScopeAsyncClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.batches.Batch;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Resume two existing batches concurrently with a single SDK request worker. */
public final class AsyncBatchWait {
  private static final Duration WAIT_BUDGET = Duration.ofSeconds(15);
  private static final String FIRST = "batch-demo-a";
  private static final String SECOND = "batch-demo-b";

  private AsyncBatchWait() {}

  public static void main(String[] args) throws Exception {
    if (args.length != 0 && (args.length != 3 || !"--live".equals(args[0]))) {
      throw new IllegalArgumentException("Usage: AsyncBatchWait [--live <batch-id> <batch-id>]");
    }
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      DashScopeAsyncClient.Builder builder =
          DashScopeAsyncClient.builder().executor(worker).raiseOnError(false).maxRetries(0);
      if (args.length != 0) {
        ExampleSupport.requireApiKey();
        try (DashScopeAsyncClient client = builder.build()) {
          watch(client, args[1], args[2]);
        }
        return;
      }

      HttpServer gateway = startMockGateway();
      try (DashScopeAsyncClient client =
          builder
              .apiKey("offline-demo")
              .baseUrl("http://127.0.0.1:" + gateway.getAddress().getPort())
              .build()) {
        watch(client, FIRST, SECOND);
      } finally {
        gateway.stop(0);
      }
    } finally {
      // The caller owns the executor it supplied to the SDK.
      worker.shutdownNow();
    }
  }

  private static void watch(DashScopeAsyncClient client, String firstId, String secondId)
      throws Exception {
    RequestOptions pollOptions = RequestOptions.builder().timeout(Duration.ofSeconds(3)).build();
    CompletableFuture<Batch> first = client.batches().wait(firstId, WAIT_BUDGET, pollOptions);
    CompletableFuture<Batch> second = client.batches().wait(secondId, WAIT_BUDGET, pollOptions);
    try {
      // Only the application thread waits here. The SDK schedules the gaps between GETs without
      // occupying the sole worker, which remains available to poll the other job.
      CompletableFuture.allOf(first, second)
          .get(WAIT_BUDGET.plusSeconds(2).toMillis(), TimeUnit.MILLISECONDS);
      report(firstId, first.join());
      report(secondId, second.join());
    } finally {
      // Cancel local polling only. Re-run with the same IDs to keep watching the remote jobs.
      first.cancel(true);
      second.cancel(true);
    }
  }

  private static void report(String id, Batch batch) {
    if (batch.isError()) {
      throw new IllegalStateException("Could not poll " + id + ": " + batch.getCode());
    }
    // raiseOnError(false) keeps non-success terminal statuses inspectable.
    System.out.println(id + ": " + batch.getStatus());
  }

  private static HttpServer startMockGateway() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    Map<String, Integer> polls = new ConcurrentHashMap<>();
    server.createContext(
        "/batches/",
        exchange -> {
          String id = exchange.getRequestURI().getPath().substring("/batches/".length());
          boolean known =
              "GET".equals(exchange.getRequestMethod()) && (FIRST.equals(id) || SECOND.equals(id));
          String body = "{\"error\":{\"code\":\"not_found\",\"message\":\"Unknown demo batch\"}}";
          if (known) {
            int count = polls.merge(id, 1, Integer::sum);
            String status =
                count == 1 ? "in_progress" : FIRST.equals(id) ? "completed" : "cancelled";
            body = "{\"id\":\"" + id + "\",\"object\":\"batch\",\"status\":\"" + status + "\"}";
          }
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(known ? 200 : 404, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          } finally {
            exchange.close();
          }
        });
    server.start();
    return server;
  }
}
