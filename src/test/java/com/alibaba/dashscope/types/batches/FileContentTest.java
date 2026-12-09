// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileContentTest {
  @TempDir Path tempDir;

  @Test
  void textDecodesUtf8() {
    FileContent content = new FileContent("你好\n".getBytes(StandardCharsets.UTF_8));
    assertEquals("你好\n", content.text());
    assertFalse(content.isError());
  }

  @Test
  void isErrorKeysOffHttpStatus() {
    FileContent content = new FileContent(new byte[0]);
    content.fillEnvelope("req", 404, "NotFound", "gone", null);
    assertTrue(content.isError());
    FileContent ok = new FileContent(new byte[0]);
    ok.fillEnvelope("req", 200, null, null, null);
    assertFalse(ok.isError());
  }

  @Test
  void writeToFileCreatesParentDirs() throws Exception {
    byte[] bytes = "{\"a\":1}\n".getBytes(StandardCharsets.UTF_8);
    Path target = tempDir.resolve("nested/dir/out.jsonl");
    new FileContent(bytes).writeToFile(target);
    assertArrayEquals(bytes, Files.readAllBytes(target));
  }
}
