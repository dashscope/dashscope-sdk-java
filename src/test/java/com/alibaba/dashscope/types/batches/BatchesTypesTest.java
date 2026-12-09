// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.transport.JsonSupport;
import org.junit.jupiter.api.Test;

class BatchesTypesTest {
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
}
