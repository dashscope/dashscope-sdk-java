// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.agentstudio.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.agentstudio.exception.NoApiKeyException;
import com.alibaba.dashscope.errors.ApiConnectionException;
import com.alibaba.dashscope.errors.ApiTimeoutException;
import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.errors.SdkException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/**
 * Tests for the slimmed {@link AgentStudioErrors#translate}: HTTP-layer failures are raised by the
 * shared transport, so the boundary only maps SDK-side conditions (validation, missing key, raw-SSE
 * IO) and wraps everything else.
 */
class AgentStudioErrorsTest {

  @Test
  void dashScopeExceptionsPassThrough() {
    SdkException original = new SdkException("sdk", "code", null, false, null);
    DashScopeException ex =
        assertThrows(
            DashScopeException.class,
            () -> {
              throw AgentStudioErrors.translate(original);
            });
    assertSame(original, ex);
  }

  @Test
  void validationErrorsPassThroughUnwrapped() {
    IllegalArgumentException validation = new IllegalArgumentException("agentId is required!");
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> {
              throw AgentStudioErrors.translate(validation);
            });
    assertSame(validation, ex);
  }

  @Test
  void noApiKeyMapsToCatalogSdkError() {
    SdkException ex =
        assertThrows(
            SdkException.class,
            () -> {
              throw AgentStudioErrors.translate(new NoApiKeyException());
            });
    assertEquals(SdkErrorCode.SDK_INVALID_API_KEY.getCode(), ex.getCode());
    assertTrue(ex.getMessage().contains("api-key"), ex.getMessage());
    assertTrue(ex.getSolution() != null && !ex.getSolution().isEmpty(), ex.toString());
  }

  @Test
  void socketTimeoutMapsToTimeout() {
    ApiTimeoutException ex =
        assertThrows(
            ApiTimeoutException.class,
            () -> {
              throw AgentStudioErrors.translate(new SocketTimeoutException("read timed out"));
            });
    assertEquals(SdkErrorCode.SDK_AGENTSTUDIO_API_TIMEOUT_ERROR.getCode(), ex.getCode());
    assertTrue(ex.getMessage().contains("read timed out"));
  }

  @Test
  void otherIoErrorsMapToConnection() {
    ApiConnectionException ex =
        assertThrows(
            ApiConnectionException.class,
            () -> {
              throw AgentStudioErrors.translate(new ConnectException("refused"));
            });
    assertEquals(SdkErrorCode.SDK_AGENTSTUDIO_API_CONNECTION_ERROR.getCode(), ex.getCode());
    assertTrue(ex.getMessage().contains("refused"));
  }

  @Test
  void ioWithoutMessageFallsBackToClassName() {
    ApiConnectionException ex =
        assertThrows(
            ApiConnectionException.class,
            () -> {
              throw AgentStudioErrors.translate(new IOException());
            });
    assertEquals(SdkErrorCode.SDK_AGENTSTUDIO_API_CONNECTION_ERROR.getCode(), ex.getCode());
    assertTrue(ex.getMessage().contains(IOException.class.getSimpleName()));
  }

  @Test
  void genericThrowablesAreWrappedInSdkException() {
    IllegalStateException boom = new IllegalStateException("boom");
    SdkException ex =
        assertThrows(
            SdkException.class,
            () -> {
              throw AgentStudioErrors.translate(boom);
            });
    assertEquals("boom", ex.getMessage());
    assertEquals(IllegalStateException.class.getName(), ex.getCode());
    assertSame(boom, ex.getCause());
  }

  @Test
  void syncAndAsyncPathsShareTheSameFamily() {
    CompletableFuture<Object> future =
        AsyncHelper.failedFuture(new IllegalArgumentException("agentId is required!"));
    assertThrows(IllegalArgumentException.class, () -> AsyncHelper.joinAndUnwrap(future));
    CompletionException completion = assertThrows(CompletionException.class, future::join);
    assertTrue(completion.getCause() instanceof IllegalArgumentException);
  }
}
