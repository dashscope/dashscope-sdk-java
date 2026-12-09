// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.transport.sse.SseStream;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/**
 * Internal AgentStudio adapter. Shares the SDK pool, dispatcher, interceptors and error mapping.
 */
public final class AgentStudioTransport {
  private static final String MODULE = "agentstudio";
  private final HttpTransport http;

  public AgentStudioTransport(HttpTransport parent) {
    OkHttpClient.Builder client =
        parent
            .okhttp()
            .newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false);
    // OkHttp can follow a 503 + Retry-After: 0 even with connection retries off. Hide the hint
    // only from its internal follow-up logic and return the original header to callers.
    client.addInterceptor(
        chain -> {
          RetryHint hint = new RetryHint();
          Response response =
              chain.proceed(chain.request().newBuilder().tag(RetryHint.class, hint).build());
          if (hint.headers == null) return response;
          Response.Builder result = response.newBuilder();
          for (String value : hint.headers.values("Retry-After"))
            result.addHeader("Retry-After", value);
          return result.build();
        });
    client.addNetworkInterceptor(
        chain -> {
          Response response = chain.proceed(chain.request());
          if (response.code() == 503 && response.header("Retry-After") != null) {
            chain.request().tag(RetryHint.class).headers = response.headers();
            return response.newBuilder().removeHeader("Retry-After").build();
          }
          return response;
        });
    http = new HttpTransport(parent.config(), client.build());
  }

  private static final class RetryHint {
    Headers headers;
  }

  public ResolvedConfig config() {
    return http.config();
  }

  public CompletableFuture<ResponseEnvelope> json(
      String method, String path, JsonNode body, RequestOptions options) {
    Request request =
        ("GET".equals(method) || "DELETE".equals(method))
            ? http.bodyless(
                method,
                config().getBaseUrl() + path,
                null,
                MODULE,
                options,
                "application/json; charset=utf-8")
            : http.buildRequest(path, body, MODULE, options, false, method);
    // A successful deployment run may legitimately contain an `error` field; only HTTP status
    // signals an AgentStudio failure.
    return enqueue(request, false, response -> http.handleResponse(response, false));
  }

  public CompletableFuture<ResponseEnvelope> upload(
      String root, String filename, RequestBody body) {
    return enqueue(
        http.formRequest(
            root + "/files", null, "file", filename, body, MODULE, RequestOptions.NONE),
        true,
        response -> http.handleResponse(response, false));
  }

  public CompletableFuture<byte[]> download(String root, String fileId) {
    return enqueue(
        http.bodyless(
            "GET", root + "/files/" + fileId + "/content", null, MODULE, RequestOptions.NONE, null),
        true,
        HttpTransport::readBytes);
  }

  public SseStream stream(String root, String path, RequestOptions options) {
    return http.openGetStream(root + path, null, MODULE, options);
  }

  private <T> CompletableFuture<T> enqueue(
      Request request, boolean unbounded, Function<Response, T> read) {
    Request.Builder builder =
        request.newBuilder().tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE);
    if (request.body() != null) builder.method(request.method(), singleUse(request.body()));
    Call call = http.okhttp().newCall(builder.build());
    if (unbounded) call.timeout().clearTimeout();
    CompletableFuture<T> result = new CompletableFuture<>();
    call.enqueue(
        new Callback() {
          @Override
          public void onFailure(Call ignored, IOException e) {
            result.completeExceptionally(HttpTransport.toException(e));
          }

          @Override
          public void onResponse(Call ignored, Response response) {
            try (Response owned = response) {
              result.complete(read.apply(owned));
            } catch (RuntimeException e) {
              result.completeExceptionally(e);
            }
          }
        });
    return result;
  }

  // Applies to the entire multipart envelope as well: logging must not consume an input stream,
  // and authenticators or OkHttp follow-ups must not replay a write.
  private static RequestBody singleUse(RequestBody source) {
    return new RequestBody() {
      @Override
      public boolean isOneShot() {
        return true;
      }

      @Override
      public MediaType contentType() {
        return source.contentType();
      }

      @Override
      public long contentLength() throws IOException {
        return source.contentLength();
      }

      @Override
      public void writeTo(BufferedSink sink) throws IOException {
        source.writeTo(sink);
      }
    };
  }
}
