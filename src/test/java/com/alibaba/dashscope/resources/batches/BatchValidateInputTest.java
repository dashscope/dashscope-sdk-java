// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.config.ConfigResolver;
import com.alibaba.dashscope.transport.HttpTransport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "/nonexistent/dashscope-config.toml")
class BatchValidateInputTest {
  @TempDir Path tempDir;
  private HttpTransport transport;
  private BatchesService batches;

  @BeforeEach
  void setUp() {
    transport =
        new HttpTransport(
            ConfigResolver.resolve(
                ClientOptions.builder().apiKey("test-key").baseUrl("http://localhost:1").build()));
    batches = new BatchesService(transport);
  }

  @AfterEach
  void tearDown() {
    transport.close();
  }

  private Path file(String content) throws IOException {
    Path path = tempDir.resolve("input.jsonl");
    Files.write(path, content.getBytes(StandardCharsets.UTF_8));
    return path;
  }

  private static String line(String customId, String model) {
    return "{\"custom_id\":\""
        + customId
        + "\",\"method\":\"POST\","
        + "\"url\":\"/v1/chat/completions\",\"body\":{\"model\":\""
        + model
        + "\"}}";
  }

  @Test
  void validFileReturnsLineCountSkippingBlanks() throws Exception {
    Path path = file(line("a", "qwen-plus") + "\n\n" + line("b", "qwen-plus") + "\n");
    assertEquals(2, batches.validateInput(path));
    assertEquals(2, batches.validateInput(path, "/v1/chat/completions"));
  }

  @Test
  void badJsonReportsLineNumber() throws Exception {
    Path path = file(line("a", "m") + "\n{broken\n");
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
    assertTrue(e.getMessage().contains("2"));
  }

  @Test
  void duplicateCustomIdRejected() throws Exception {
    Path path = file(line("a", "m") + "\n" + line("a", "m") + "\n");
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
    assertTrue(e.getMessage().contains("custom_id"));
    assertTrue(e.getMessage().contains("2"));
  }

  @Test
  void missingCustomIdRejected() throws Exception {
    Path path = file("{\"method\":\"POST\",\"url\":\"/u\",\"body\":{\"model\":\"m\"}}\n");
    assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
  }

  @Test
  void wrongMethodRejected() throws Exception {
    Path path =
        file(
            "{\"custom_id\":\"a\",\"method\":\"GET\",\"url\":\"/u\",\"body\":{\"model\":\"m\"}}\n");
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
    assertTrue(e.getMessage().contains("method"));
  }

  @Test
  void urlMismatchAgainstEndpointRejected() throws Exception {
    Path path = file(line("a", "m") + "\n");
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class, () -> batches.validateInput(path, "/v1/embeddings"));
    assertTrue(e.getMessage().contains("url"));
  }

  @Test
  void missingBodyOrModelRejected() throws Exception {
    Path noBody = file("{\"custom_id\":\"a\",\"method\":\"POST\",\"url\":\"/u\"}\n");
    assertThrows(IllegalArgumentException.class, () -> batches.validateInput(noBody));
    Path noModel = file("{\"custom_id\":\"a\",\"method\":\"POST\",\"url\":\"/u\",\"body\":{}}\n");
    assertThrows(IllegalArgumentException.class, () -> batches.validateInput(noModel));
  }

  @Test
  void mixedModelsRejected() throws Exception {
    Path path = file(line("a", "m1") + "\n" + line("b", "m2") + "\n");
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
    assertTrue(e.getMessage().contains("model"));
    assertTrue(e.getMessage().contains("2"));
  }

  @Test
  void allBlankFileRejected() throws Exception {
    Path path = file("  \n\n\t\n");
    assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
  }

  @Test
  void overFiftyThousandLinesRejected() throws Exception {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i <= 50000; i++) {
      sb.append(line("id-" + i, "m")).append('\n');
    }
    Path path = file(sb.toString());
    IllegalArgumentException e =
        assertThrows(IllegalArgumentException.class, () -> batches.validateInput(path));
    assertTrue(e.getMessage().contains("50000"));
  }

  @Test
  void missingFileRejected() {
    assertThrows(
        IllegalArgumentException.class,
        () -> batches.validateInput(tempDir.resolve("absent.jsonl")));
  }
}
