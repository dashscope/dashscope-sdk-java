// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BatchParamsTest {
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
    assertEquals(Integer.valueOf(20), p.getLimit());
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
}
