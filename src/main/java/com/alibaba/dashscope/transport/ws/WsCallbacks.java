// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.transport.ws;

import com.alibaba.dashscope.RequestOptions;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Consumer;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WsCallbacks {
  private static final Logger LOG = LoggerFactory.getLogger(WsCallbacks.class);
  private Consumer<WsConnectionInfo> onConnected;
  private Consumer<WsSessionInfo> onSessionCreated;
  private final Consumer<WsCloseInfo> onClose;
  private final long connectStarted = System.nanoTime();
  private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
  private WsConnectionInfo connectionInfo;
  private boolean sessionCreated;
  private boolean terminated;
  private Integer closeCode;
  private String closeReason;

  public WsCallbacks(RequestOptions options) {
    this(options, null);
  }

  public WsCallbacks(RequestOptions options, Consumer<WsCloseInfo> onClose) {
    RequestOptions opts = options == null ? RequestOptions.NONE : options;
    this.onConnected = opts.getOnConnected();
    this.onSessionCreated = opts.getOnSessionCreated();
    this.onClose = onClose;
  }

  /** Existing physical handshake snapshot; null until connected, with no callback dispatch. */
  public synchronized WsConnectionInfo getConnectionInfo() {
    return connectionInfo;
  }

  public synchronized void connected(Response response) {
    if (connectionInfo != null) return;
    connectionInfo =
        new WsConnectionInfo(response, Duration.ofNanos(System.nanoTime() - connectStarted));
    Consumer<WsConnectionInfo> callback = onConnected;
    onConnected = null;
    if (callback != null) {
      WsConnectionInfo info = connectionInfo;
      dispatch(() -> callback.accept(info));
    }
  }

  /** Close-frame metadata only: onClosing is not physical termination. */
  public synchronized void closing(int code, String reason) {
    closeCode = code;
    closeReason = reason;
  }

  public synchronized void closed(int code, String reason) {
    closing(code, reason);
    terminate(null, true);
  }

  public synchronized void failed(Throwable failure) {
    terminate(failure, false);
  }

  private void terminate(Throwable failure, boolean clean) {
    onConnected = null;
    onSessionCreated = null;
    if (terminated || connectionInfo == null) return;
    terminated = true;
    if (onClose != null) {
      WsCloseInfo info = new WsCloseInfo(connectionInfo, closeCode, closeReason, failure, clean);
      dispatch(() -> onClose.accept(info));
    }
  }

  public synchronized void taskStarted(TaskEvent event, Consumer<WsTaskInfo> callback) {
    if (callback != null) {
      WsTaskInfo info = new WsTaskInfo(connectionInfo.getConnectionId(), event);
      dispatch(() -> callback.accept(info));
    }
  }

  public synchronized void sessionCreated(String sessionId) {
    if (sessionCreated) return;
    sessionCreated = true;
    Consumer<WsSessionInfo> callback = onSessionCreated;
    onSessionCreated = null;
    if (callback != null) {
      WsSessionInfo info = new WsSessionInfo(connectionInfo.getConnectionId(), sessionId);
      dispatch(() -> callback.accept(info));
    }
  }

  /** Deliver a session-defined lifecycle notification through the same serial callback queue. */
  public synchronized <T> void notifyLifecycle(T info, Consumer<T> callback) {
    if (callback != null) dispatch(() -> callback.accept(info));
  }

  private void dispatch(Runnable callback) {
    tail =
        tail.handleAsync(
            (ignored, failure) -> {
              try {
                callback.run();
              } catch (Throwable e) {
                // Application exceptions can contain credentials or payloads. Never log them.
                LOG.warn("WebSocket lifecycle callback failed");
              }
              return null;
            },
            ForkJoinPool.commonPool());
  }
}
