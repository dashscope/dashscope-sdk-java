package com.alibaba.dashscope.applications.agentstudio.sandbox.internal;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.transport.RequestTags;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Headers;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.RequestBody;
import okio.BufferedSink;

/** HTTP transport shared by the platform client and native Web UI bootstrap. */
public final class HttpTransport implements AutoCloseable {
  // Wire-config carrier only: the 3.0 core transport derives its call client from this instance
  // (shared pool + interceptor chain). execute() applies the deadline. Open SSE streams have no
  // read timeout.
  private final OkHttpClient wireClient =
      new OkHttpClient.Builder()
          .protocols(Collections.singletonList(Protocol.HTTP_1_1))
          .retryOnConnectionFailure(false)
          .followRedirects(false)
          .followSslRedirects(false)
          .connectTimeout(0, TimeUnit.MILLISECONDS)
          .readTimeout(0, TimeUnit.MILLISECONDS)
          .writeTimeout(0, TimeUnit.MILLISECONDS)
          .addNetworkInterceptor(HttpTransport::handleNetworkResponse)
          .build();

  // timeout ZERO / maxRetries 0 are explicit pins (ConfigResolver honors explicit values over
  // env/file): the FutureTask deadline below is the only timeout enforcement, and every raw
  // request carries NoRetry. baseUrl/wsBaseUrl/apiKey are placeholders — raw requests use
  // absolute URLs and set their own Authorization; no Auth tag is ever attached. wsBaseUrl is
  // pinned so this HTTP-only flow never triggers the resolver's legacy WebSocket gateway warning.
  private final com.alibaba.dashscope.transport.HttpTransport core =
      new com.alibaba.dashscope.transport.HttpTransport(
          ConfigResolver.resolve(
              ClientOptions.builder()
                  .httpClient(wireClient)
                  .timeout(Duration.ZERO)
                  .maxRetries(0)
                  .baseUrl("https://dashscope.aliyuncs.com/api/v1")
                  .wsBaseUrl("wss://dashscope.aliyuncs.com/api-ws/v1/inference")
                  .apiKey("sandbox-raw")
                  .build()));
  private final Set<Call<?>> calls = new HashSet<>();
  private boolean closed;

  private static okhttp3.Response handleNetworkResponse(Interceptor.Chain chain)
      throws IOException {
    okhttp3.Response response = chain.proceed(chain.request());
    if (response.code() == 204) {
      // Some upstreams close after sending 204 without a Connection header.
      // Close this HTTP/1.1 socket before it can return to the pool.
      chain.connection().socket().close();
    }
    if (response.code() == 503 && response.header("Retry-After") != null) {
      // OkHttp can resend a 503 even with retryOnConnectionFailure disabled.
      // Keep the original headers for the caller and suppress the internal follow-up.
      chain.request().tag(OriginalHeaders.class).headers = response.headers();
      return response.newBuilder().removeHeader("Retry-After").build();
    }
    return response;
  }

  private static final class OriginalHeaders {
    private Headers headers;
  }

  public static final class Request {
    private final URI uri;
    private final Duration timeout;
    private final Headers.Builder headers = new Headers.Builder();
    private String method = "GET";
    private Body body;

    public Request(URI uri, Duration timeout) {
      this.uri = uri;
      this.timeout = timeout;
    }

    public Request header(String name, String value) {
      try {
        headers.add(name, value);
      } catch (IllegalArgumentException invalid) {
        // Header values can contain Sandbox access tokens.
        throw new IllegalArgumentException("Invalid HTTP header " + name);
      }
      return this;
    }

    public String header(String name) {
      return firstHeader(headers.build(), name);
    }

    public Request method(String value, Body content) {
      method = value;
      body = content;
      return this;
    }

    public String method() {
      return method;
    }

    public URI uri() {
      return uri;
    }

    private okhttp3.Request build() {
      okhttp3.Request.Builder request =
          new okhttp3.Request.Builder()
              .url(uri.toString())
              .headers(headers.build())
              .tag(OriginalHeaders.class, new OriginalHeaders())
              .tag(RequestTags.Module.class, new RequestTags.Module("sandbox"))
              // Presigned/data-plane URLs carry credentials in the query string; never log them.
              .tag(RequestTags.NoLogging.class, RequestTags.NoLogging.INSTANCE);
      if (headers.get("Accept-Encoding") == null) {
        request.header("Accept-Encoding", "identity");
      }
      Body content = body;
      if (content == null
          && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
        content = bytes(new byte[0]);
      }
      return request.method(method, content).build();
    }
  }

  public static final class Response<T> {
    private final int status;
    private final Headers headers;
    private final T body;

    private Response(okhttp3.Response response, T body) {
      this.status = response.code();
      Headers original = response.request().tag(OriginalHeaders.class).headers;
      this.headers = original == null ? response.headers() : original;
      this.body = body;
    }

    public int statusCode() {
      return status;
    }

    public String header(String name) {
      return firstHeader(headers, name);
    }

    public T body() {
      return body;
    }
  }

  private static String firstHeader(Headers headers, String name) {
    List<String> values = headers.values(name);
    return values.isEmpty() ? null : values.get(0);
  }

  @FunctionalInterface
  public interface ResponseReader<T> {
    T read(int status, InputStream input) throws IOException;
  }

  /** A single-use streamed request body. Its length may be unknown for chunked uploads. */
  public static final class Body extends RequestBody {
    private final long length;
    private final BodyWriter writer;
    private final AtomicBoolean used = new AtomicBoolean();

    private Body(long length, BodyWriter writer) {
      this.length = length;
      this.writer = writer;
    }

    @Override
    public long contentLength() {
      return length;
    }

    @Override
    public boolean isOneShot() {
      return true;
    }

    @Override
    public MediaType contentType() {
      return null;
    }

    @Override
    public void writeTo(BufferedSink sink) throws IOException {
      write(sink.outputStream());
    }

    private void write(OutputStream output) throws IOException {
      if (!used.compareAndSet(false, true)) {
        throw new IOException("Request body cannot be replayed");
      }
      writer.write(output);
    }
  }

  @FunctionalInterface
  private interface BodyWriter {
    void write(OutputStream output) throws IOException;
  }

  public static Body bytes(byte[] value) {
    return new Body(value.length, output -> output.write(value));
  }

  public static Body file(Path path) throws IOException {
    if (!Files.isRegularFile(path)) {
      throw new IOException("Not a regular upload file");
    }
    return file(path, Files.size(path));
  }

  public static Body file(Path path, long size) {
    return new Body(
        size,
        output -> {
          try (InputStream input = Files.newInputStream(path)) {
            copy(input, output, size);
          }
        });
  }

  /** The caller closes this supplied stream when the request returns. */
  public static Body stream(InputStream input, long size) {
    return new Body(size, output -> copy(input, output, size));
  }

  public static Body concat(Body... bodies) {
    long size = 0;
    for (Body body : bodies) {
      size = Math.addExact(size, body.contentLength());
    }
    return new Body(
        size,
        output -> {
          for (Body body : bodies) {
            body.write(output);
          }
        });
  }

  public static void copy(InputStream input, OutputStream output) throws IOException {
    copy(input, output, -1);
  }

  private static void copy(InputStream input, OutputStream output, long expectedSize)
      throws IOException {
    byte[] buffer = new byte[8192];
    long actualSize = 0;
    int count;
    while ((count = input.read(buffer)) != -1) {
      actualSize += count;
      if (expectedSize >= 0 && actualSize > expectedSize) {
        throw new IOException("Upload data exceeds declared length");
      }
      output.write(buffer, 0, count);
    }
    if (expectedSize >= 0 && actualSize != expectedSize) {
      throw new IOException("Upload data is shorter than declared length");
    }
  }

  public static byte[] readBytes(InputStream input, int limit) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] chunk = new byte[Math.min(limit, 8192)];
    int remaining = limit;
    while (remaining > 0) {
      int count = input.read(chunk, 0, Math.min(remaining, chunk.length));
      if (count < 0) {
        break;
      }
      output.write(chunk, 0, count);
      remaining -= count;
    }
    return output.toByteArray();
  }

  public <T> Response<T> send(Request request, ResponseReader<T> reader)
      throws IOException, InterruptedException {
    return execute(
        request,
        false,
        call -> {
          try (okhttp3.Response response = call.request.execute();
              InputStream input = response.body().byteStream()) {
            try {
              return new Response<>(response, reader.read(response.code(), input));
            } catch (IOException | RuntimeException failure) {
              call.request.cancel();
              throw failure;
            }
          } finally {
            forget(call);
          }
        });
  }

  public Response<InputStream> sendStream(Request request)
      throws IOException, InterruptedException {
    return execute(
        request,
        true,
        call -> {
          okhttp3.Response response = null;
          try {
            response = call.request.execute();
            okhttp3.Response opened = response;
            InputStream body =
                new FilterInputStream(opened.body().byteStream()) {
                  private final AtomicBoolean released = new AtomicBoolean();

                  @Override
                  public void close() throws IOException {
                    if (released.compareAndSet(false, true)) {
                      // Cancel before closing so the client does not drain an open-ended SSE
                      // stream.
                      abort(call);
                      opened.close();
                    }
                  }
                };
            return new Response<>(opened, body);
          } catch (IOException | RuntimeException failure) {
            abort(call);
            if (response != null) {
              response.close();
            }
            throw failure;
          }
        });
  }

  @FunctionalInterface
  private interface Operation<T> {
    Response<T> run(Call<T> call) throws IOException;
  }

  private static final class Call<T> {
    private final okhttp3.Call request;
    private final FutureTask<Response<T>> task;

    private Call(okhttp3.Call request, Operation<T> operation) {
      this.request = request;
      this.task = new FutureTask<>(() -> operation.run(this));
    }
  }

  public static final class ClosedException extends IOException {
    private static final long serialVersionUID = 1L;

    private final boolean beforeSend;

    private ClosedException(boolean beforeSend) {
      super("HTTP transport is closed");
      this.beforeSend = beforeSend;
    }

    boolean beforeSend() {
      return beforeSend;
    }
  }

  private <T> Response<T> execute(Request request, boolean stream, Operation<T> operation)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + request.timeout.toNanos();
    Call<T> call = new Call<>(core.newRawCall(request.build(), stream), operation);
    synchronized (calls) {
      if (closed) {
        throw new ClosedException(true);
      }
      calls.add(call);
      SdkThreads.startDaemon("sandbox-http", call.task);
    }
    try {
      return call.task.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException interrupted) {
      abort(call);
      throw interrupted;
    } catch (TimeoutException expired) {
      abort(call);
      throw new SocketTimeoutException("HTTP request timed out");
    } catch (CancellationException cancelled) {
      throw new ClosedException(false);
    } catch (ExecutionException failure) {
      Throwable cause = failure.getCause();
      if (cause instanceof IOException) {
        throw (IOException) cause;
      }
      throw new IOException("HTTP exchange failed", cause);
    }
  }

  private void forget(Call<?> call) {
    synchronized (calls) {
      calls.remove(call);
    }
  }

  private void abort(Call<?> call) {
    forget(call);
    call.task.cancel(true);
    call.request.cancel();
  }

  @Override
  public void close() {
    List<Call<?>> active;
    synchronized (calls) {
      if (closed) {
        return;
      }
      closed = true;
      active = new ArrayList<>(calls);
      calls.clear();
    }
    active.forEach(this::abort);
    core.close(); // no-op while the injected client is caller-owned; kept for contract clarity
    wireClient.connectionPool().evictAll();
  }
}
