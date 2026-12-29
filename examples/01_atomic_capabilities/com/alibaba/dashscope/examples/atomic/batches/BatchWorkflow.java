// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.batches;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchFile;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Full compatible-mode batch workflow: validate a JSONL input locally, upload it, create a batch,
 * wait for the terminal state, then download the output (and error file when present).
 *
 * <p>Run: set DASHSCOPE_API_KEY, then execute this class from the examples module.
 */
public final class BatchWorkflow {
  private BatchWorkflow() {}

  public static void main(String[] args) throws Exception {
    Path input = Files.createTempFile("batch-input", ".jsonl");
    StringBuilder lines = new StringBuilder();
    for (int i = 0; i < 3; i++) {
      lines
          .append("{\"custom_id\":\"req-")
          .append(i)
          .append("\",\"method\":\"POST\",\"url\":\"/v1/chat/completions\",")
          .append("\"body\":{\"model\":\"qwen-plus\",\"messages\":[{\"role\":\"user\",")
          .append("\"content\":\"Say hello in one word (#")
          .append(i)
          .append(")\"}]}}\n");
    }
    Files.write(input, lines.toString().getBytes(StandardCharsets.UTF_8));

    try (DashScopeClient client = ExampleSupport.client()) {
      int lineCount = client.batches().validateInput(input, "/v1/chat/completions");
      System.out.println("validated input lines: " + lineCount);

      BatchFile file =
          client.batches().files().upload(BatchFileUploadParams.builder().filePath(input).build());
      System.out.println("uploaded file: " + file.fileId());

      Batch batch =
          client
              .batches()
              .create(
                  BatchCreateParams.builder()
                      .inputFileId(file.fileId())
                      .endpoint("/v1/chat/completions")
                      .build());
      System.out.println("created batch: " + batch.getId() + " (" + batch.getStatus() + ")");

      Batch done = client.batches().wait(batch.getId());
      System.out.println("batch finished: " + done.getStatus());

      FileContent output = client.batches().downloadOutput(done);
      if (output != null) {
        Path out = Files.createTempFile("batch-output", ".jsonl");
        output.writeToFile(out);
        System.out.println("output written to: " + out);
      }
      FileContent errors = client.batches().downloadError(done);
      if (errors != null) {
        System.out.println("error file:\n" + errors.text());
      }
    } finally {
      Files.deleteIfExists(input);
    }
  }
}
