// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.batches.Batch.RequestCounts;
import com.alibaba.dashscope.types.batches.BatchFile.FileDeletion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BatchesTypesTest {
  @TempDir Path tempDir;

  @Test
  void batchFileMapsSnakeCaseAndFileIdAlias() {
    BatchFile f =
        JsonSupport.mapper()
            .convertValue(
                JsonSupport.readTree(
                    "{\"file_id\":\"file-abc\",\"object\":\"file\",\"bytes\":120,"
                        + "\"created_at\":1710000000,\"filename\":\"a.jsonl\","
                        + "\"purpose\":\"batch\",\"status\":\"processed\","
                        + "\"status_details\":{\"note\":\"ok\"}}"),
                BatchFile.class);
    assertEquals("file-abc", f.getId());
    assertEquals("file-abc", f.fileId());
    assertEquals(120, f.getBytes());
    assertEquals(1710000000L, f.getCreatedAt());
    assertEquals("processed", f.getStatus());
    assertEquals("ok", f.getStatusDetails().get("note").asText());
  }

  @Test
  void batchMapsFullShape() {
    Batch b =
        JsonSupport.mapper()
            .convertValue(
                JsonSupport.readTree(
                    "{\"id\":\"batch_1\",\"object\":\"batch\",\"endpoint\":\"/v1/chat/completions\","
                        + "\"input_file_id\":\"file-abc\",\"completion_window\":\"24h\","
                        + "\"status\":\"completed\",\"output_file_id\":\"file-out\","
                        + "\"error_file_id\":\"file-err\",\"created_at\":1710000000,"
                        + "\"in_progress_at\":1710000001,\"expires_at\":1710086400,"
                        + "\"finalizing_at\":1710000002,\"completed_at\":1710000003,"
                        + "\"failed_at\":0,\"expired_at\":0,\"cancelling_at\":0,\"cancelled_at\":0,"
                        + "\"request_counts\":{\"total\":10,\"completed\":9,\"failed\":1},"
                        + "\"metadata\":{\"job\":\"nightly\"},"
                        + "\"errors\":{\"object\":\"list\",\"data\":[{\"code\":\"bad\",\"message\":\"line"
                        + " bad\",\"param\":\"x\",\"line\":3}]}}"),
                Batch.class);
    assertEquals("batch_1", b.getId());
    assertEquals("file-abc", b.getInputFileId());
    assertEquals("24h", b.getCompletionWindow());
    assertEquals("file-out", b.getOutputFileId());
    assertEquals(1710000003L, b.getCompletedAt());
    assertEquals(10, b.getRequestCounts().getTotal());
    assertEquals(1, b.getRequestCounts().getFailed());
    assertEquals("nightly", b.getMetadata().get("job"));
    assertEquals("line bad", b.getErrors().getData().get(0).getMessage());
    assertEquals(Integer.valueOf(3), b.getErrors().getData().get(0).getLine());
    assertTrue(b.isFinished());
    assertTrue(b.isSucceeded());
  }

  @Test
  void finishedStatusMatrix() {
    for (String s : new String[] {"completed", "failed", "expired", "cancelled"}) {
      Batch b =
          JsonSupport.mapper()
              .convertValue(JsonSupport.readTree("{\"status\":\"" + s + "\"}"), Batch.class);
      assertTrue(b.isFinished(), s);
    }
    for (String s : new String[] {"validating", "in_progress", "finalizing", "cancelling"}) {
      Batch b =
          JsonSupport.mapper()
              .convertValue(JsonSupport.readTree("{\"status\":\"" + s + "\"}"), Batch.class);
      assertFalse(b.isFinished(), s);
      assertFalse(b.isSucceeded(), s);
    }
  }

  @Test
  void requestCountsDefaultsZeroAndDeletionMaps() {
    RequestCounts counts =
        JsonSupport.mapper().convertValue(JsonSupport.readTree("{}"), RequestCounts.class);
    assertEquals(0, counts.getTotal());
    FileDeletion d =
        JsonSupport.mapper()
            .convertValue(
                JsonSupport.readTree("{\"id\":\"file-abc\",\"object\":\"file\",\"deleted\":true}"),
                FileDeletion.class);
    assertTrue(d.getDeleted());
    assertEquals("file-abc", d.getId());
  }

  @Test
  void completionWindowBoundaries() {
    for (String ok : new String[] {"24h", "336h", "14d", "48h"}) {
      BatchValidation.validateCompletionWindow(ok);
    }
    for (String bad : new String[] {"23h", "337h", "24", "1w", "15d", "", "h", "0h"}) {
      assertThrows(
          IllegalArgumentException.class, () -> BatchValidation.validateCompletionWindow(bad), bad);
    }
  }

  @Test
  void limitBoundsDifferPerResource() {
    BatchValidation.validateLimit(2000, 2000, "files.list limit");
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchValidation.validateLimit(2001, 2000, "files.list limit"));
    BatchValidation.validateLimit(100, 100, "batches.list limit");
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchValidation.validateLimit(101, 100, "batches.list limit"));
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchValidation.validateLimit(0, 100, "batches.list limit"));
    BatchValidation.validateLimit(null, 100, "batches.list limit");
  }

  @Test
  void inputFileIdsCapAtTwenty() {
    List<String> twenty = new ArrayList<>();
    for (int i = 0; i < 20; i++) {
      twenty.add("file-" + i);
    }
    assertEquals(String.join(",", twenty), BatchValidation.joinCsv(twenty, 20, "input_file_ids"));
    twenty.add("file-20");
    assertThrows(
        IllegalArgumentException.class,
        () -> BatchValidation.joinCsv(twenty, 20, "input_file_ids"));
  }

  @Test
  void uploadParamsDefaultsAndRequired() {
    BatchFileUploadParams p =
        BatchFileUploadParams.builder().filePath(Paths.get("a.jsonl")).build();
    assertEquals("batch", p.getPurpose());
    assertThrows(IllegalArgumentException.class, () -> BatchFileUploadParams.builder().build());
  }

  @Test
  void createParamsDefaultsAndRequired() {
    BatchCreateParams p =
        BatchCreateParams.builder().inputFileId("file-1").endpoint("/v1/chat/completions").build();
    assertEquals("24h", p.getCompletionWindow());
    assertThrows(
        IllegalArgumentException.class, () -> BatchCreateParams.builder().endpoint("/x").build());
    assertThrows(
        IllegalArgumentException.class, () -> BatchCreateParams.builder().inputFileId("f").build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            BatchCreateParams.builder()
                .inputFileId("f")
                .endpoint("/x")
                .completionWindow("1w")
                .build());
  }

  @Test
  void listParamsCsvFormsAndDefaults() {
    BatchListParams p = BatchListParams.builder().build();
    assertNull(p.getLimit(), "unset limit stays null so the server default applies");
    BatchListParams csv =
        BatchListParams.builder().inputFileIds("file-1,file-2").status("completed,failed").build();
    assertEquals("file-1,file-2", csv.getInputFileIds());
    assertEquals("completed,failed", csv.getStatus());
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < 21; i++) {
      ids.add("file-" + i);
    }
    assertThrows(
        IllegalArgumentException.class, () -> BatchListParams.builder().inputFileIds(ids).build());
    assertThrows(
        IllegalArgumentException.class, () -> BatchListParams.builder().limit(101).build());
    assertThrows(
        IllegalArgumentException.class, () -> BatchFileListParams.builder().limit(2001).build());
  }

  @Test
  void requireIdRejectsBlank() {
    assertThrows(IllegalArgumentException.class, () -> BatchValidation.requireId(null, "file_id"));
    assertThrows(IllegalArgumentException.class, () -> BatchValidation.requireId("  ", "batch_id"));
    assertEquals("ok", BatchValidation.requireId("ok", "file_id"));
  }

  @Test
  void textDecodesUtf8() {
    FileContent content = new FileContent("你好\n".getBytes(StandardCharsets.UTF_8));
    assertEquals("你好\n", content.text());
    content.fillEnvelope("req", 200, null, null, null);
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
    // Redirects are disabled at the transport: an un-followed 3xx is a failed download, not a file.
    FileContent redirect = new FileContent(new byte[0]);
    redirect.fillEnvelope("req", 302, "HTTP_302", "HTTP 302", null);
    assertTrue(redirect.isError());
  }

  @Test
  void writeToFileCreatesParentDirs() throws Exception {
    byte[] bytes = "{\"a\":1}\n".getBytes(StandardCharsets.UTF_8);
    Path target = tempDir.resolve("nested/dir/out.jsonl");
    new FileContent(bytes).writeToFile(target);
    assertArrayEquals(bytes, Files.readAllBytes(target));
  }
}
