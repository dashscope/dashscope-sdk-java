// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.types.tingwu.TingWuJobParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.HttpUrl;

/** Offline TingWu: {@code <https-audio-video-url> <app-id> [result.json]}. */
public final class TingWuJobsCreate {
  private static final String MODEL = "tingwu-automotive-service-inspection";

  public static void main(String[] args) {
    String code = "ExampleFailed";
    Integer statusCode = null;
    String requestId = null;
    String taskId = null;
    try {
      String key = System.getenv("DASHSCOPE_API_KEY");
      if (key == null || key.trim().isEmpty()) {
        throw new IllegalArgumentException("DASHSCOPE_API_KEY is required");
      }
      if (args.length < 2 || args.length > 3 || args[1].trim().isEmpty()) {
        throw new IllegalArgumentException(
            "usage: TingWuJobsCreate <https-url> <app-id> [result.json]");
      }
      HttpUrl url = HttpUrl.parse(args[0]);
      if (url == null
          || !url.isHttps()
          || !url.username().isEmpty()
          || !url.password().isEmpty()
          || url.fragment() != null) {
        throw new IllegalArgumentException("need HTTPS URL without userinfo or fragment");
      }
      Path output = Paths.get(args.length == 3 ? args[2] : "tingwu-result.json");
      AudioCommon.requireNewOutput(output);
      Map<String, Object> input = new LinkedHashMap<>();
      input.put("fileUrl", url.toString());
      input.put("appid", args[1]);
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        Job created =
            client
                .tingwu()
                .jobs()
                .create(TingWuJobParams.builder().model(MODEL).input(input).build());
        requestId = created.getRequestId();
        taskId = created.getTaskId();
        statusCode = created.getStatusCode();
        if (created.isError() || taskId == null || taskId.trim().isEmpty()) {
          code = created.getCode() == null ? "CreateFailed" : created.getCode();
          throw new IllegalStateException("job creation failed");
        }
        System.out.println(
            "code=Submitted statusCode="
                + statusCode
                + " requestId="
                + AudioCommon.safeDiagnostic(requestId, "null")
                + " taskId="
                + AudioCommon.safeDiagnostic(taskId, "null"));
        Job job = client.tingwu().jobs().wait(taskId, RequestOptions.NONE);
        requestId = job.getRequestId();
        statusCode = job.getStatusCode();
        if (job.isError() || !job.isSucceeded()) {
          code = job.getCode() == null ? "TaskFailed" : job.getCode();
          throw new IllegalStateException("TingWu task did not succeed");
        }
        AudioCommon.writeText(
            output,
            new ObjectMapper()
                .writerWithDefaultPrettyPrinter()
                .writeValueAsString(job.getOutput()));
        AudioCommon.writeRawStats(output, MODEL, requestId, taskId, job.getUsage());
        System.out.println(
            "code=Succeeded statusCode="
                + statusCode
                + " requestId="
                + AudioCommon.safeDiagnostic(requestId, "null")
                + " taskId="
                + AudioCommon.safeDiagnostic(taskId, "null"));
      }
    } catch (Exception error) {
      AudioCommon.logError(error, code, statusCode, requestId, taskId);
      System.exit(1);
    }
  }
}
