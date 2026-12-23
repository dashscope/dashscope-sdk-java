// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.resources.jobs.Job;
import com.alibaba.dashscope.resources.jobs.JobResult;
import com.alibaba.dashscope.types.audio.AsrTranscribeParams;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Recorded-file ASR: {@code <https-audio-url> [output.txt]}. */
public final class AsrJobsTranscribe {
  private static final String MODEL = AsrTranscribeParams.DEFAULT_MODEL;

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
      if (args.length < 1 || args.length > 2) {
        throw new IllegalArgumentException(
            "usage: AsrJobsTranscribe <https-audio-url> [output.txt]");
      }
      String url = httpsUrl(args[0]);
      Path output = Paths.get(args.length == 2 ? args[1] : "asr-job.txt");
      AudioCommon.requireNewOutput(output);
      try (DashScopeClient client = DashScopeClient.builder().apiKey(key).build()) {
        Job job =
            client
                .audio()
                .asr()
                .transcribe(
                    AsrTranscribeParams.builder()
                        .model(MODEL)
                        .fileUrls(Collections.singletonList(url))
                        .build());
        requestId = job.getRequestId();
        taskId = job.getTaskId();
        statusCode = job.getStatusCode();
        if (job.isError() || !job.isSucceeded()) {
          code = job.getCode() == null ? "TaskFailed" : job.getCode();
          throw new IllegalStateException("transcription did not succeed");
        }
        if (job.getResults().size() != 1)
          throw new IllegalStateException("expected one file result");
        JobResult result = job.getResults().get(0);
        if (!"SUCCEEDED".equals(result.getExtra().get("subtask_status"))) {
          throw new IllegalStateException("file transcription did not succeed");
        }
        // Signed downloads must not use the authenticated SDK transport. HTTPS redirects are OK.
        OkHttpClient downloader =
            new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .followSslRedirects(false)
                .build();
        try (Response response =
            downloader
                .newCall(
                    new Request.Builder().url(httpsUrl(result.getTranscriptionUrl())).get().build())
                .execute()) {
          if (!response.isSuccessful() || response.body() == null) {
            throw new IllegalStateException("transcript download failed");
          }
          String text = transcriptText(new ObjectMapper().readTree(response.body().byteStream()));
          if (text.trim().isEmpty()) throw new IllegalStateException("empty transcript");
          AudioCommon.writeText(output, text);
          AudioCommon.writeRawStats(output, MODEL, requestId, taskId, job.getUsage());
        }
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

  private static String transcriptText(JsonNode document) {
    JsonNode transcripts = document == null ? null : document.get("transcripts");
    if (transcripts == null || !transcripts.isArray()) {
      throw new IllegalArgumentException("transcription JSON has no transcripts list");
    }
    List<String> texts = new ArrayList<>();
    for (JsonNode transcript : transcripts) {
      if (transcript.path("text").isTextual()) {
        texts.add(transcript.path("text").asText());
      } else {
        StringBuilder sentences = new StringBuilder();
        for (JsonNode sentence : transcript.path("sentences")) {
          sentences.append(sentence.path("text").asText());
        }
        texts.add(sentences.toString());
      }
    }
    return String.join("\n", texts);
  }

  private static String httpsUrl(String value) {
    HttpUrl url = value == null ? null : HttpUrl.parse(value);
    if (url == null
        || !url.isHttps()
        || !url.username().isEmpty()
        || !url.password().isEmpty()
        || url.fragment() != null) {
      throw new IllegalArgumentException("need HTTPS URL without userinfo or fragment");
    }
    return url.toString();
  }
}
