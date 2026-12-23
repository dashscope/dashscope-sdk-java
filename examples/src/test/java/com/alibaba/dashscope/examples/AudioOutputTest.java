// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.examples.atomic.audio.AudioCommon;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AudioOutputTest {
  @TempDir Path directory;

  @Test
  void wavContainerMustNotBeWrappedAsRawPcm() {
    byte[] container = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'A', 'V', 'E'};
    Path output = directory.resolve("double.wav");
    assertThrows(
        IllegalArgumentException.class, () -> AudioCommon.writeWav(output, container, 24000));
    assertFalse(Files.exists(output));
  }

  @Test
  void sharedErrorLogKeepsSdkIdentifiersWithoutMessages() throws Exception {
    DashScopeException error =
        new DashScopeException(
            "private message", "InvalidParameter", 400, "request-1", null, null, null);
    assertEquals(
        "code=InvalidParameter statusCode=400 requestId=request-1 taskId=task-1\n",
        errorLog(error, "ExampleFailed", null, "old-request", "task-1"));
  }

  @Test
  void sharedErrorLogRedactsKeyShapedAndMalformedDiagnostics() throws Exception {
    DashScopeException error =
        new DashScopeException(
            "private body", "sk-test-secret", 400, "https://private.invalid", null, null, null);
    assertEquals(
        "code=unavailable statusCode=400 requestId=unavailable taskId=unavailable\n",
        errorLog(error, "ExampleFailed", null, null, "sk-task-secret"));
  }

  @Test
  void sharedErrorLogKeepsLastRequestWhenSdkExceptionHasNoIdentifier() throws Exception {
    DashScopeException error =
        new DashScopeException("private message", "Timeout", 408, null, null, null, null);
    assertEquals(
        "code=Timeout statusCode=408 requestId=last-request taskId=task-1\n",
        errorLog(error, "ExampleFailed", null, "last-request", "task-1"));
  }

  @Test
  void sharedErrorLogDoesNotPrintGenericExceptionContent() throws Exception {
    assertEquals(
        "code=ExampleFailed statusCode=null requestId=null taskId=null\n",
        errorLog(
            new IllegalStateException("sk-secret https://private.invalid"),
            "ExampleFailed",
            null,
            null,
            null));
  }

  @Test
  void sharedErrorLogPreservesCodedExampleFailures() throws Exception {
    Class<?> type =
        assertDoesNotThrow(() -> Class.forName(AudioCommon.class.getName() + "$ExampleFailure"));
    java.lang.reflect.Constructor<?> constructor = type.getDeclaredConstructor(String.class);
    constructor.setAccessible(true);
    Exception error = (Exception) constructor.newInstance("MissingResponseDone");
    assertEquals(
        "code=MissingResponseDone statusCode=null requestId=request-1 taskId=null\n",
        errorLog(error, "ExampleFailed", null, "request-1", null));
  }

  @Test
  void sharedErrorLogKeepsFallbackWhenSdkCodeIsMissing() throws Exception {
    DashScopeException error =
        new DashScopeException("private message", null, 500, null, null, null, null);
    assertEquals(
        "code=TaskFailed statusCode=500 requestId=last-request taskId=null\n",
        errorLog(error, "TaskFailed", null, "last-request", null));
  }

  @Test
  void sharedErrorLogRestoresInterruptedFlag() throws Exception {
    try {
      errorLog(new InterruptedException("private content"), "ExampleFailed", null, null, null);
      assertTrue(Thread.currentThread().isInterrupted());
    } finally {
      Thread.interrupted();
    }
  }

  private static String errorLog(
      Exception error, String code, Integer statusCode, String requestId, String taskId)
      throws Exception {
    Method log =
        assertDoesNotThrow(
            () ->
                AudioCommon.class.getDeclaredMethod(
                    "logError",
                    Exception.class,
                    String.class,
                    Integer.class,
                    String.class,
                    String.class));
    log.setAccessible(true);
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    PrintStream previous = System.err;
    try (PrintStream capture = new PrintStream(output, true, "UTF-8")) {
      System.setErr(capture);
      log.invoke(null, error, code, statusCode, requestId, taskId);
    } finally {
      System.setErr(previous);
    }
    return output.toString("UTF-8");
  }

  @Test
  void emptyPcmMustNotProduceASuccessfulWavArtifact() {
    Path output = directory.resolve("empty.wav");
    assertThrows(
        IllegalArgumentException.class, () -> AudioCommon.writeWav(output, new byte[0], 24000));
    assertFalse(Files.exists(output));
  }

  @Test
  void synthesizedAudioMustKeepReturnedUsageOutsideLogs() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.setDispatcher(new DryRunDispatcher(server));
      server.start();
      ProcessBuilder builder =
          new ProcessBuilder(
              Arrays.asList(
                  Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                  "-cp",
                  System.getProperty("java.class.path"),
                  "-Ddashscope.base.url=" + server.url("/"),
                  "com.alibaba.dashscope.examples.atomic.audio.TtsHttpSynthesize",
                  "fixture text",
                  "reply.wav",
                  "--no-play"));
      builder.directory(directory.toFile());
      Map<String, String> env = builder.environment();
      env.keySet().removeIf(key -> key.startsWith("DASHSCOPE_"));
      env.put("DASHSCOPE_API_KEY", "dry-run");
      env.put("DASHSCOPE_CONFIG", "/nonexistent/dashscope-config.toml");
      builder.redirectErrorStream(true);
      builder.redirectOutput(directory.resolve("process.log").toFile());
      Process process = builder.start();
      try {
        assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue());
      } finally {
        if (process.isAlive()) {
          process.destroyForcibly();
          process.waitFor(5, TimeUnit.SECONDS);
        }
      }
      Path statsFile = directory.resolve("reply.wav.usage.json");
      assertTrue(Files.isRegularFile(statsFile), "Successful audio must retain the returned usage");
      JsonNode stats = new ObjectMapper().readTree(statsFile.toFile());
      assertTrue(stats.path("usage_available").asBoolean());
      assertEquals(2, stats.path("usage").path("input_tokens").asInt());
    }
  }

  @Test
  void incompleteSampleMustNotBeSilentlyTruncated() {
    Path output = directory.resolve("odd.wav");
    assertThrows(
        IllegalArgumentException.class,
        () -> AudioCommon.writeWav(output, new byte[] {1, 2, 3}, 24000));
    assertFalse(Files.exists(output));
  }
}
