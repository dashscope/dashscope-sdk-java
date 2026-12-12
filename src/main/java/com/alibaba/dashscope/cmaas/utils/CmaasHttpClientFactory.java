// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.cmaas.utils;

import com.alibaba.dashscope.transport.internal.SdkInterceptors;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;

public final class CmaasHttpClientFactory {
  private CmaasHttpClientFactory() {}

  private static final class Holder {
    private static final OkHttpClient CLIENT = createClient();
  }

  public static OkHttpClient getOkHttpClient() {
    return Holder.CLIENT;
  }

  private static OkHttpClient createClient() {
    Dispatcher dispatcher = new Dispatcher();
    dispatcher.setMaxRequests(envInt("DASHSCOPE_MAXIMUM_ASYNC_REQUESTS", 32));
    dispatcher.setMaxRequestsPerHost(envInt("DASHSCOPE_MAXIMUM_ASYNC_REQUESTS_PER_HOST", 32));
    String loggingLevel = System.getenv("DASHSCOPE_NETWORK_LOGGING_LEVEL");
    if (!"BASIC".equals(loggingLevel)
        && !"HEADERS".equals(loggingLevel)
        && !"BODY".equals(loggingLevel)) {
      loggingLevel = "NONE";
    }
    OkHttpClient.Builder builder =
        SdkInterceptors.install(new OkHttpClient.Builder(), loggingLevel)
            .dispatcher(dispatcher)
            .connectionPool(
                new ConnectionPool(
                    envInt("DASHSCOPE_CONNECTION_POOL_SIZE", 32),
                    envInt("DASHSCOPE_CONNECTION_IDLE_TIME", 300),
                    TimeUnit.SECONDS))
            .writeTimeout(envInt("DASHSCOPE_WRITE_TIMEOUT", 60), TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .protocols(Collections.singletonList(Protocol.HTTP_1_1));
    String proxyHost = System.getenv("DASHSCOPE_PROXY_HOST");
    if (proxyHost != null) {
      String proxyPort = System.getenv("DASHSCOPE_PROXY_PORT");
      builder.proxy(
          new Proxy(
              Proxy.Type.HTTP,
              new InetSocketAddress(
                  proxyHost, proxyPort == null ? 443 : Integer.parseInt(proxyPort))));
    }
    return builder.build();
  }

  private static int envInt(String name, int defaultValue) {
    try {
      return Integer.parseInt(System.getenv(name));
    } catch (NumberFormatException e) {
      return defaultValue;
    }
  }
}
