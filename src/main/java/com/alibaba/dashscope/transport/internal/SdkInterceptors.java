// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.internal;

import com.alibaba.dashscope.transport.AuthInterceptor;
import com.alibaba.dashscope.transport.RequestTags;
import com.alibaba.dashscope.transport.RetryInterceptor;
import com.alibaba.dashscope.transport.UserAgentInterceptor;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.logging.HttpLoggingInterceptor;

/** Shared SDK application interceptors, independent of gateway selection and wire policy. */
public final class SdkInterceptors {
  private SdkInterceptors() {}

  public static OkHttpClient.Builder install(
      OkHttpClient.Builder builder, String networkLoggingLevel) {
    return builder
        .addInterceptor(new AuthInterceptor())
        .addInterceptor(new UserAgentInterceptor())
        .addInterceptor(new RetryInterceptor())
        .addInterceptor(loggingInterceptor(networkLoggingLevel));
  }

  /**
   * 2.x-parity network logging (DASHSCOPE_NETWORK_LOGGING_LEVEL, default NONE). Added last so it
   * sees the final auth/UA headers and logs every retry attempt; credentials stay redacted.
   */
  private static Interceptor loggingInterceptor(String networkLoggingLevel) {
    HttpLoggingInterceptor.Level level = HttpLoggingInterceptor.Level.valueOf(networkLoggingLevel);
    HttpLoggingInterceptor full = redactingLogging(level);
    Interceptor delegate;
    if (level != HttpLoggingInterceptor.Level.BODY) {
      delegate = full;
    } else {
      // BODY buffers the whole response before releasing it, which would stall SSE streams until
      // they end (forever for open-ended job streams); log those at HEADERS instead. Caller headers
      // may override Accept, so also match the SDK's own X-DashScope-SSE marker.
      HttpLoggingInterceptor headersOnly = redactingLogging(HttpLoggingInterceptor.Level.HEADERS);
      delegate =
          chain ->
              ("text/event-stream".equalsIgnoreCase(chain.request().header("Accept"))
                          || "enable".equalsIgnoreCase(chain.request().header("X-DashScope-SSE"))
                      ? headersOnly
                      : full)
                  .intercept(chain);
    }
    // NoLogging requests (sandbox presigned/data-plane URLs) carry credentials in the query
    // string, which header redaction cannot mask — keep them out of the network log entirely.
    return chain ->
        chain.request().tag(RequestTags.NoLogging.class) != null
            ? chain.proceed(chain.request())
            : delegate.intercept(chain);
  }

  private static HttpLoggingInterceptor redactingLogging(HttpLoggingInterceptor.Level level) {
    HttpLoggingInterceptor logging = new HttpLoggingInterceptor();
    logging.setLevel(level);
    logging.redactHeader("Authorization");
    logging.redactHeader("X-DashScope-EncryptionKey");
    logging.redactHeader("Cookie");
    logging.redactHeader("Set-Cookie");
    logging.redactHeader("Proxy-Authorization");
    return logging;
  }
}
