/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Verifies the privacy-by-default report behavior: plaintext prompts are not persisted unless
 * explicitly opted in, while remote attestation materials (evidence/transparency/public-key) are
 * still written as files for auditing.
 */
public class TransparencyReportTest {

  @Test
  public void defaultWritesAttestationMaterialButNoRequestLog() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Path reportDir = Files.createTempDirectory("cmaas-report-");
    try {
      Client client =
          Client.create(
              new Options()
                  .setEndpoint(server.endpoint())
                  .setApiKey("test-api-key")
                  .setModel("test-model")
                  .setTransparencyReportDir(reportDir.toString()));
      // Do NOT call setNoPromptInTransparencyReport: the default (true)
      // means prompts must not be recorded.
      client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      try {
        ChatCompletionRequest req =
            new ChatCompletionRequest()
                .setMessages(Collections.singletonList(user("my-secret-prompt")));
        client.chat(req);
      } finally {
        client.close();
      }

      try (java.util.stream.Stream<Path> files = Files.walk(reportDir)) {
        assertFalse(files.anyMatch(p -> p.toString().endsWith(".jsonl")));
      }

      // Remote attestation materials are still written as files.
      Path materialDir = reportDir.resolve(Report.ATTESTATION_MATERIALS_DIR);
      assertTrue(
          Files.isDirectory(materialDir),
          "attestation-materials directory should exist: " + materialDir);
      List<Path> materials =
          Files.list(materialDir)
              .filter(p -> p.toString().endsWith(".json"))
              .collect(Collectors.toList());
      assertFalse(materials.isEmpty(), "at least one attestation material file should exist");
    } finally {
      server.stop();
      deleteRecursively(reportDir);
    }
  }

  @Test
  public void optInRecordsPrompt() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Path reportDir = Files.createTempDirectory("cmaas-report-optin-");
    try {
      Client client =
          Client.create(
              new Options()
                  .setEndpoint(server.endpoint())
                  .setApiKey("test-api-key")
                  .setModel("test-model")
                  .setTransparencyReportDir(reportDir.toString())
                  .setNoPromptInTransparencyReport(false)); // explicit opt-in
      client.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
      try {
        ChatCompletionRequest req =
            new ChatCompletionRequest()
                .setMessages(Collections.singletonList(user("explicitly-recorded-prompt")));
        client.chat(req);
      } finally {
        client.close();
      }

      List<Path> jsonl =
          Files.walk(reportDir)
              .filter(p -> p.toString().endsWith(".jsonl"))
              .collect(Collectors.toList());
      assertFalse(jsonl.isEmpty(), "a JSONL report should be written");
      String reportText = new String(Files.readAllBytes(jsonl.get(0)), StandardCharsets.UTF_8);
      assertTrue(
          reportText.contains("explicitly-recorded-prompt"),
          "opted-in prompt should be recorded: " + reportText);
      JsonObject record = Json.readTree(reportText.trim().split("\n")[0]).getAsJsonObject();
      assertFalse(Json.isNullOrMissing(record.get("request_id")), "opt-in keeps request_id");
      assertFalse(
          Json.isNullOrMissing(record.get("server_public_key")), "opt-in keeps server_public_key");
      assertFalse(
          Json.isNullOrMissing(record.get("ephemeral_key_share")),
          "opt-in keeps ephemeral_key_share");
      assertFalse(Json.isNullOrMissing(record.get("signature")), "opt-in keeps signature");
    } finally {
      server.stop();
      deleteRecursively(reportDir);
    }
  }

  private static void deleteRecursively(Path dir) {
    if (dir == null) {
      return;
    }
    try {
      Files.walk(dir)
          .sorted((a, b) -> b.compareTo(a))
          .forEach(
              p -> {
                try {
                  Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
              });
    } catch (Exception ignored) {
    }
  }

  @Test
  public void proxyAndInterceptorReportsCoverSuccessFailureCancellationAndPrivacy()
      throws Exception {
    for (boolean interceptor : new boolean[] {false, true}) {
      for (String outcome : new String[] {"json", "stream", "error", "cancel"}) {
        for (boolean noPrompt : new boolean[] {false, true}) {
          RecoveryTestServer server = new RecoveryTestServer();
          Path directory = Files.createTempDirectory("adapter-report");
          boolean streaming = outcome.equals("stream") || outcome.equals("cancel");
          server.setInferenceHandler(
              (exchange, input, key, id) -> {
                exchange.getResponseHeaders().set("X-Request-Id", "report-request");
                if (outcome.equals("error")) {
                  RecoveryTestServer.sendJson(
                      exchange,
                      400,
                      "{\"code\":\"InvalidParameter\",\"message\":\"bad"
                          + " request\",\"request_id\":\"report-error\"}");
                } else if (streaming) {
                  RecoveryTestServer.sendSse(
                      exchange,
                      server.sseChunk(key, "hello", outcome.equals("cancel") ? null : "stop"));
                } else {
                  com.google.gson.JsonObject frame =
                      com.google.gson.JsonParser.parseString(
                              server.sseChunk(key, "hello", "stop").substring(6).trim())
                          .getAsJsonObject();
                  com.google.gson.JsonObject choice =
                      frame
                          .getAsJsonObject("output")
                          .getAsJsonArray("choices")
                          .get(0)
                          .getAsJsonObject();
                  choice.add("message", choice.remove("delta"));
                  RecoveryTestServer.sendJson(exchange, 200, frame.toString());
                }
                return true;
              });
          Client owner =
              Client.create(
                  new Options()
                      .setEndpoint(server.endpoint())
                      .setApiKey("test")
                      .setModel("test-model")
                      .setTransparencyReportDir(directory.toString())
                      .setNoPromptInTransparencyReport(noPrompt));
          owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
          okhttp3.OkHttpClient http =
              new okhttp3.OkHttpClient.Builder()
                  .addInterceptor(CmaasInterceptor.openAiChatCompletion(owner))
                  .build();
          String request =
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"report-secret\"}],\"stream\":"
                  + streaming
                  + "}";
          try {
            if (interceptor) {
              okhttp3.Request req =
                  new okhttp3.Request.Builder()
                      .url(server.endpoint())
                      .post(
                          okhttp3.RequestBody.create(
                              request, okhttp3.MediaType.get("application/json")))
                      .build();
              try (okhttp3.Response response = http.newCall(req).execute()) {
                if (!outcome.equals("cancel")) response.body().string();
              }
            } else {
              CmaasProtocolProxy proxy = new CmaasProtocolProxy(owner);
              if (outcome.equals("error")) {
                org.junit.jupiter.api.Assertions.assertThrows(
                    RuntimeException.class, () -> proxy.openAiChatCompletion(request));
              } else if (outcome.equals("cancel")) {
                proxy.openAiChatCompletionStream(request).take(1).blockingSubscribe();
              } else if (streaming) {
                proxy.openAiChatCompletionStream(request).blockingSubscribe();
              } else {
                proxy.openAiChatCompletion(request);
              }
            }
            owner.close();
            List<Path> files;
            try (java.util.stream.Stream<Path> paths = Files.walk(directory)) {
              files =
                  paths
                      .filter(path -> path.toString().endsWith(".jsonl"))
                      .collect(Collectors.toList());
            }
            assertTrue(Files.isDirectory(directory.resolve(Report.ATTESTATION_MATERIALS_DIR)));
            if (noPrompt) {
              assertTrue(files.isEmpty(), outcome);
              continue;
            }
            org.junit.jupiter.api.Assertions.assertEquals(1, files.size(), outcome);
            List<String> lines = Files.readAllLines(files.get(0), StandardCharsets.UTF_8);
            org.junit.jupiter.api.Assertions.assertEquals(
                1, lines.size(), "one logical call, one report");
            com.google.gson.JsonObject record = Json.readTree(lines.get(0)).getAsJsonObject();
            org.junit.jupiter.api.Assertions.assertEquals(
                outcome.equals("error") || outcome.equals("cancel") ? "failed" : "success",
                record.get("status").getAsString(),
                outcome);
            assertTrue(lines.get(0).contains("report-secret"));
            assertTrue(record.has("request_id"), outcome);
          } finally {
            owner.close();
            http.connectionPool().evictAll();
            server.stop();
            deleteRecursively(directory);
          }
        }
      }
    }
  }

  @Test
  public void disabledReportsStayDisabledForAdapters() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Path directory = Files.createTempDirectory("disabled-adapter-report");
    Client owner =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setTransparencyReportDir(directory.toString())
                .setDisableTransparencyReport(true));
    owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    try {
      new CmaasProtocolProxy(owner)
          .openAiChatCompletion(
              "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}");
      owner.close();
      try (java.util.stream.Stream<Path> files = Files.list(directory)) {
        assertFalse(files.findAny().isPresent());
      }
    } finally {
      owner.close();
      server.stop();
      deleteRecursively(directory);
    }
  }

  @Test
  public void rejectedCallsAfterCloseDoNotReopenReportFiles() throws Exception {
    RecoveryTestServer server = new RecoveryTestServer();
    Path directory = Files.createTempDirectory("closed-adapter-report");
    Client owner =
        Client.create(
            new Options()
                .setEndpoint(server.endpoint())
                .setApiKey("test")
                .setModel("test-model")
                .setTransparencyReportDir(directory.toString()));
    owner.addPubKeyCacheForTest(server.serverPubKeyPem(), Instant.now());
    okhttp3.OkHttpClient http =
        new okhttp3.OkHttpClient.Builder()
            .addInterceptor(CmaasInterceptor.openAiChatCompletion(owner))
            .build();
    String request =
        "{\"model\":\"test-model\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
    try {
      owner.close();
      org.junit.jupiter.api.Assertions.assertThrows(
          RuntimeException.class,
          () -> new CmaasProtocolProxy(owner).openAiChatCompletion(request));
      org.junit.jupiter.api.Assertions.assertThrows(
          com.alibaba.dashscope.errors.ApiStatusException.class,
          () -> {
            try (okhttp3.Response response =
                http.newCall(
                        new okhttp3.Request.Builder()
                            .url(server.endpoint())
                            .post(
                                okhttp3.RequestBody.create(
                                    request, okhttp3.MediaType.get("application/json")))
                            .build())
                    .execute()) {
              response.body().string();
            }
          });
      try (java.util.stream.Stream<Path> files = Files.list(directory)) {
        assertFalse(files.findAny().isPresent());
      }
    } finally {
      owner.close();
      http.connectionPool().evictAll();
      server.stop();
      deleteRecursively(directory);
    }
  }

  private static Message user(String content) {
    return Message.builder().role("user").content(content).build();
  }
}
