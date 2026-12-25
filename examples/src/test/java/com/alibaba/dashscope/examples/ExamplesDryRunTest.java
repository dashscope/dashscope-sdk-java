// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.examples.recipes.agentstudio.SandboxWebUiOpen;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import javax.sound.sampled.spi.MixerProvider;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Dry-runs supported example {@code main} methods against a canned {@link MockWebServer} backend
 * (design §8: "compile and dry-run all examples with MockWebServer in CI"). Each example runs in a
 * child JVM (so its {@code System.exit} error paths stay isolated) with the config chain pointed at
 * the mock:
 *
 * <ul>
 *   <li>{@code -Ddashscope.api.key=dry-run}
 *   <li>{@code -Ddashscope.base.url=<mock>} (realtime derives its ws URL from this)
 *   <li>{@code -Ddashscope.ws.base.url=<mock>/api-ws/v1/inference} (or {@code /api-ws/v1/live} for
 *       Qwen Live, which uses the explicit endpoint as-is)
 *   <li>{@code DASHSCOPE_AGENTSTUDIO_URL=<mock>/api/v1/agentstudio/} (2.x shared service)
 * </ul>
 *
 * <p>Basic job/voice flows use local fixtures, including HTTPS transcription downloads and a
 * test-only Java Sound provider. {@code SandboxWebUiOpen} needs Node and a real Sandbox; its
 * wait/close behavior is tested separately. {@code TokenizationLocalCount} uses a synthetic vocab.
 *
 * <p>{@code examples/} is a standalone Maven project (the root pom declares no {@code <module>} for
 * it); the CI test job installs the current SDK first, then runs this suite via {@code mvn -f
 * examples/pom.xml clean test}. Run the same command locally after changing any example.
 */
class ExamplesDryRunTest {
  private static final String PKG = "com.alibaba.dashscope.examples.";
  private static final long CHILD_TIMEOUT_SECONDS = 120;

  private static MockWebServer server;
  private static Path sandbox;
  private static String speechWav;
  private static String qwenVocab;

  @BeforeAll
  static void setUp() throws IOException {
    server = new MockWebServer();
    server.setDispatcher(new DryRunDispatcher(server));
    server.start();
    sandbox = Paths.get("target", "dry-run").toAbsolutePath();
    deleteRecursively(sandbox);
    Files.createDirectories(sandbox);
    Path wav = sandbox.resolve("speech.wav");
    Files.write(wav, MockWs.wavFileBytes(16000));
    speechWav = wav.toString();
    qwenVocab = sandbox.resolve("qwen.tiktoken").toString();
    Files.write(sandbox.resolve("qwen.tiktoken"), syntheticVocab());
  }

  /**
   * Minimal stand-in for the real ~151k-entry qwen.tiktoken: ranks 0-255 are the single bytes (so
   * any UTF-8 text encodes byte-wise), the rest are unique 3-byte filler tokens. The entry count
   * must reach 151643 because QwenTokenizer sizes its decode map to cover the hardcoded
   * special-token ids 151643-151850.
   */
  private static byte[] syntheticVocab() {
    StringBuilder vocab = new StringBuilder();
    for (int rank = 0; rank < 151643; rank++) {
      byte[] token;
      if (rank < 256) {
        token = new byte[] {(byte) rank};
      } else {
        int value = rank - 256;
        token = new byte[] {(byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
      }
      vocab.append(Base64.getEncoder().encodeToString(token)).append(' ').append(rank).append('\n');
    }
    return vocab.toString().getBytes(StandardCharsets.UTF_8);
  }

  @AfterAll
  static void tearDown() throws IOException {
    server.shutdown();
  }

  @TestFactory
  Stream<DynamicTest> examples() {
    List<DynamicTest> tests = new ArrayList<>();
    // 01 atomic: text/multimodal/vector domains.
    add(tests, "ChatCompletionsCreate", PKG + "atomic.chat.ChatCompletionsCreate");
    add(tests, "ChatCompletionsCreateAsync", PKG + "atomic.chat.ChatCompletionsCreateAsync");
    add(
        tests,
        "ChatCompletionsCreateEncrypted",
        PKG + "atomic.chat.ChatCompletionsCreateEncrypted");
    add(tests, "ChatCompletionsResponseFormat", PKG + "atomic.chat.ChatCompletionsResponseFormat");
    add(tests, "ChatCompletionsSearchOptions", PKG + "atomic.chat.ChatCompletionsSearchOptions");
    add(tests, "TokenizationCount", PKG + "atomic.chat.TokenizationCount");
    add(tests, "TokenizationLocalCount", PKG + "atomic.chat.TokenizationLocalCount");
    add(tests, "MultimodalChatCreate", PKG + "atomic.multimodal.MultimodalChatCreate");
    add(tests, "EmbeddingsCreate", PKG + "atomic.embeddings.EmbeddingsCreate");
    add(tests, "RerankCreate", PKG + "atomic.rerank.RerankCreate");
    add(tests, "ImagesGenerate", PKG + "atomic.images.ImagesGenerate");
    add(tests, "VideosGenerate", PKG + "atomic.videos.VideosGenerate");
    add(tests, "HappyHorseTextToVideo", PKG + "atomic.videos.HappyHorseTextToVideo");
    add(tests, "WanAnimateMoveVideo", PKG + "atomic.videos.WanAnimateMoveVideo");
    add(tests, "WanxImageEdit", PKG + "atomic.images.WanxImageEdit");
    add(tests, "QwenMtImageTranslate", PKG + "atomic.images.QwenMtImageTranslate");
    add(tests, "OpenAiChatCompletion", PKG + "atomic.openai.OpenAiChatCompletion");
    add(tests, "OpenAiEmbedding", PKG + "atomic.openai.OpenAiEmbedding");
    add(tests, "OpenAiImageGenerate", PKG + "atomic.openai.OpenAiImageGenerate");
    add(tests, "OssUpload", PKG + "atomic.oss.OssUpload");
    add(tests, "FilesManage", PKG + "atomic.files.FilesManage");
    add(tests, "ModelsList", PKG + "atomic.models.ModelsList");
    add(tests, "ModelsCatalog", PKG + "atomic.models.ModelsCatalog");
    add(tests, "ModelsRegionDiscovery", PKG + "atomic.models.ModelsRegionDiscovery");
    add(tests, "ManagementReadOnly", PKG + "atomic.management.ManagementReadOnly");
    add(tests, "FineTunesCreate", PKG + "atomic.finetunes.FineTunesCreate");
    add(tests, "DeploymentsManage", PKG + "atomic.deployments.DeploymentsManage");
    add(tests, "AppsCompletionsCreate", PKG + "atomic.apps.AppsCompletionsCreate");
    add(tests, "DecisionCreate", PKG + "atomic.decision.DecisionCreate");
    add(tests, "ResponsesMultiTurn", PKG + "atomic.responses.ResponsesMultiTurn");
    add(tests, "ResponsesFunctionCall", PKG + "atomic.responses.ResponsesFunctionCall");
    add(tests, "ResponsesStreaming", PKG + "atomic.responses.ResponsesStreaming");
    add(tests, "ConversationContext", PKG + "atomic.conversations.ConversationContext");
    add(tests, "MessagesStreaming", PKG + "atomic.messages.MessagesStreaming");
    add(tests, "HappyOysterAdventureWorld", PKG + "atomic.happyoyster.HappyOysterAdventureWorld");
    add(tests, "HappyOysterDirectingScript", PKG + "atomic.happyoyster.HappyOysterDirectingScript");
    add(tests, "HappyOysterActingSession", PKG + "atomic.happyoyster.HappyOysterActingSession");
    // 01 atomic: audio.
    add(
        tests,
        "AsrWebsocketRecognize",
        PKG + "atomic.audio.AsrWebsocketRecognize",
        speechWav,
        "asr.txt");
    add(tests, "AsrHttpRecognize", PKG + "atomic.audio.AsrHttpRecognize", speechWav, "asr.txt");
    add(
        tests,
        "AsrHttpStreamRecognize",
        PKG + "atomic.audio.AsrHttpStreamRecognize",
        speechWav,
        "asr.txt");
    add(
        tests,
        "TtsHttpSynthesize",
        PKG + "atomic.audio.TtsHttpSynthesize",
        "你好，这是一次干跑。",
        "out.wav",
        "--no-play");
    add(
        tests,
        "TtsHttpStreamSynthesize",
        PKG + "atomic.audio.TtsHttpStreamSynthesize",
        "你好，这是一次干跑。",
        "out.wav",
        "--no-play");
    add(
        tests,
        "TtsWebsocketConnect",
        PKG + "atomic.audio.TtsWebsocketConnect",
        "你好，这是第一段。",
        "out.wav",
        "--no-play");
    // Basic audio job/clone flows have dedicated artifact and lifecycle checks below.
    add(
        tests,
        "AudioConnectionReuse",
        PKG + "atomic.audio.AudioConnectionReuse",
        "fixture text",
        "reuse-tts-five");
    add(
        tests,
        "RealtimeOmniDialog",
        PKG + "atomic.audio.RealtimeOmniDialog",
        speechWav,
        "omni.wav",
        "--no-play");
    add(
        tests,
        "RealtimeQwenAudioDialog",
        PKG + "atomic.audio.RealtimeQwenAudioDialog",
        speechWav,
        "qwen-audio.wav",
        "--no-play");
    add(
        tests,
        "RealtimeTranslation",
        PKG + "atomic.audio.RealtimeTranslation",
        speechWav,
        "translation.wav",
        "--no-play");
    add(
        tests,
        "QwenLiveDialog",
        PKG + "atomic.audio.QwenLiveDialog",
        speechWav,
        "live.wav",
        "--no-play");
    add(
        tests,
        "AsrConnectionReuse",
        PKG + "atomic.audio.AsrConnectionReuse",
        speechWav,
        "reuse-asr");
    add(
        tests,
        "TtsConnectionReuse",
        PKG + "atomic.audio.TtsConnectionReuse",
        "fixture text",
        "reuse-tts");
    // 02 advanced engineering.
    add(tests, "CircuitBreakerRetry", PKG + "engineering.resilience.CircuitBreakerRetry");
    add(tests, "ClientSideCache", PKG + "engineering.cache.ClientSideCache");
    add(tests, "LocalMockDebugging", PKG + "engineering.testing.LocalMockDebugging");
    // 03 agent recipes.
    add(tests, "ToolCallLoop", PKG + "recipes.chat.ToolCallLoop");
    add(tests, "RagExpertSystem", PKG + "recipes.rag.RagExpertSystem");
    add(tests, "AgentStudioQuickStart", PKG + "recipes.agentstudio.AgentStudioQuickStart");
    add(
        tests,
        "AgentStudioDeploymentsManage",
        PKG + "recipes.agentstudio.AgentStudioDeploymentsManage");
    add(tests, "AgentStudioMemoryStores", PKG + "recipes.agentstudio.AgentStudioMemoryStores");
    add(
        tests,
        "AgentStudioDynamicWorkflows",
        PKG + "recipes.agentstudio.AgentStudioDynamicWorkflows");
    add(tests, "SandboxCreate", PKG + "recipes.agentstudio.SandboxCreate");
    add(tests, "SandboxAgentChat", PKG + "recipes.agentstudio.SandboxAgentChat");
    add(tests, "SandboxManage", PKG + "recipes.agentstudio.SandboxManage");
    add(tests, "SandboxTemplateFiles", PKG + "recipes.agentstudio.SandboxTemplateFiles");
    add(tests, "SandboxAgentBrowse", PKG + "recipes.agentstudio.SandboxAgentBrowse");
    // Native Web UI needs Node and a real Sandbox; its wait/close collaboration is tested below.
    // 04 real-world scenarios (default offline harness modes).
    add(
        tests,
        "CustomerServiceAssistant",
        PKG + "scenarios.customerservice.CustomerServiceAssistant");
    add(tests, "ProductionRagHarness", PKG + "scenarios.rag.ProductionRagHarness");
    add(tests, "RealtimeMeetingHarness", PKG + "scenarios.meeting.RealtimeMeetingHarness");
    add(tests, "TicketTriageHarness", PKG + "scenarios.triage.TicketTriageHarness");
    return tests.stream();
  }

  @TestFactory
  Stream<DynamicTest> basicAudio() throws Exception {
    Path store = sandbox.resolve("localhost.p12");
    Process certificate =
        new ProcessBuilder(
                Paths.get(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair",
                "-alias",
                "localhost",
                "-keyalg",
                "RSA",
                "-storetype",
                "PKCS12",
                "-keystore",
                store.toString(),
                "-storepass",
                "changeit",
                "-keypass",
                "changeit",
                "-dname",
                "CN=localhost",
                "-ext",
                "SAN=dns:localhost,ip:127.0.0.1",
                "-validity",
                "1")
            .redirectErrorStream(true)
            .redirectOutput(sandbox.resolve("keytool.log").toFile())
            .start();
    assertTrue(certificate.waitFor(30, TimeUnit.SECONDS));
    assertEquals(0, certificate.exitValue());
    KeyStore keys = KeyStore.getInstance("PKCS12");
    try (InputStream input = Files.newInputStream(store)) {
      keys.load(input, "changeit".toCharArray());
    }
    KeyManagerFactory managers =
        KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    managers.init(keys, "changeit".toCharArray());
    SSLContext tls = SSLContext.getInstance("TLS");
    tls.init(managers.getKeyManagers(), null, null);

    List<DynamicTest> tests = new ArrayList<>();
    for (String scenario :
        Arrays.asList(
            "success",
            "sentences",
            "failed",
            "subtask-failed",
            "download-error",
            "empty-transcript")) {
      tests.add(
          DynamicTest.dynamicTest(
              "AsrJobs-" + scenario,
              () -> {
                try (MockWebServer backend = basicServer(tls, scenario)) {
                  BasicChild child =
                      basicChild(
                          backend,
                          store,
                          "AsrJobs-" + scenario,
                          "AsrJobsTranscribe",
                          true,
                          "https://example.com/input.wav",
                          "asr.txt");
                  boolean success = scenario.equals("success") || scenario.equals("sentences");
                  assertEquals(success ? 0 : 1, child.exit, child.output);
                  assertBasicLogs(child.output);
                  List<RecordedRequest> requests = drain(backend);
                  JsonNode submitted =
                      new ObjectMapper().readTree(requests.get(0).getBody().readUtf8());
                  assertEquals(
                      "qwen-audio-3.1-asr-flash-filetrans", submitted.path("model").asText());
                  assertEquals(
                      "https://example.com/input.wav", submitted.at("/input/file_urls/0").asText());
                  assertEquals(1, submitted.at("/input/file_urls").size());
                  assertEquals("enable", requests.get(0).getHeader("X-DashScope-Async"));
                  assertEquals("/tasks/dry-asr", requests.get(1).getPath());
                  assertEquals("/tasks/dry-asr", requests.get(2).getPath());
                  assertEquals(
                      scenario.equals("failed") || scenario.equals("subtask-failed") ? 3 : 4,
                      requests.size());
                  if (requests.size() == 4)
                    assertTrue(requests.get(3).getHeader("Authorization") == null);
                  if (success) {
                    assertEquals(
                        "private transcript",
                        new String(
                                Files.readAllBytes(child.work.resolve("asr.txt")),
                                StandardCharsets.UTF_8)
                            .trim());
                    assertJobStats(child.work.resolve("asr.txt"), "dry-asr");
                  } else assertFalse(Files.exists(child.work.resolve("asr.txt")));
                }
              }));
    }
    for (String scenario : Arrays.asList("success", "failed", "create-error")) {
      tests.add(
          DynamicTest.dynamicTest(
              "TingWu-" + scenario,
              () -> {
                try (MockWebServer backend = basicServer(null, scenario)) {
                  BasicChild child =
                      basicChild(
                          backend,
                          null,
                          "TingWu-" + scenario,
                          "TingWuJobsCreate",
                          true,
                          "https://example.com/input.wav",
                          "app-fixture",
                          "result.json");
                  assertEquals(scenario.equals("success") ? 0 : 1, child.exit, child.output);
                  assertBasicLogs(child.output);
                  List<RecordedRequest> requests = drain(backend);
                  assertEquals(scenario.equals("create-error") ? 1 : 3, requests.size());
                  JsonNode submitted =
                      new ObjectMapper().readTree(requests.get(0).getBody().readUtf8());
                  assertEquals(
                      "tingwu-automotive-service-inspection", submitted.path("model").asText());
                  assertEquals("app-fixture", submitted.at("/input/appid").asText());
                  assertEquals(
                      "https://example.com/input.wav", submitted.at("/input/fileUrl").asText());
                  assertEquals("enable", requests.get(0).getHeader("X-DashScope-Async"));
                  if (scenario.equals("success")) {
                    JsonNode output =
                        new ObjectMapper().readTree(child.work.resolve("result.json").toFile());
                    assertEquals("dry-tw", output.path("task_id").asText());
                    assertEquals(
                        "{\"summary\":\"private transcript\"}", output.path("Result").asText());
                    assertJobStats(child.work.resolve("result.json"), "dry-tw");
                  } else assertFalse(Files.exists(child.work.resolve("result.json")));
                }
              }));
    }
    for (String scenario : Arrays.asList("success", "unavailable", "query-error")) {
      tests.add(
          DynamicTest.dynamicTest(
              "VoiceClone-" + scenario,
              () -> {
                try (MockWebServer backend = basicServer(null, scenario)) {
                  BasicChild child =
                      basicChild(
                          backend,
                          null,
                          "VoiceClone-" + scenario,
                          "VoiceCloneManage",
                          true,
                          "https://example.com/reference.wav",
                          "voice.json");
                  assertEquals(scenario.equals("success") ? 0 : 1, child.exit, child.output);
                  assertBasicLogs(child.output);
                  List<RecordedRequest> requests = drain(backend);
                  assertEquals(scenario.equals("success") ? 3 : 2, requests.size());
                  for (int i = 0; i < requests.size(); i++) {
                    JsonNode submitted =
                        new ObjectMapper().readTree(requests.get(i).getBody().readUtf8());
                    assertEquals("voice-enrollment", submitted.path("model").asText());
                    assertEquals(
                        i == 0 ? "create_voice" : "query_voice",
                        submitted.at("/input/action").asText());
                    if (i == 0) {
                      assertEquals(
                          "qwen-audio-3.0-tts-flash", submitted.at("/input/target_model").asText());
                      assertEquals(
                          "https://example.com/reference.wav", submitted.at("/input/url").asText());
                    } else assertEquals("voice-dry", submitted.at("/input/voice_id").asText());
                  }
                  JsonNode output =
                      new ObjectMapper().readTree(child.work.resolve("voice.json").toFile());
                  assertEquals("voice-dry", output.path("voice_id").asText());
                  assertEquals("qwen-audio-3.0-tts-flash", output.path("target_model").asText());
                  if (scenario.equals("query-error")) assertTrue(output.path("status").isNull());
                  else
                    assertEquals(
                        scenario.equals("success") ? "OK" : "UNDEPLOYED",
                        output.path("status").asText());
                  assertEquals(scenario.equals("success"), output.path("ready").asBoolean());
                  assertAudioStats(child.work.resolve("voice.json"), false);
                }
              }));
    }
    for (String name :
        Arrays.asList(
            "AsrJobsTranscribe",
            "VoiceCloneManage",
            "TingWuJobsCreate",
            "AsrMicrophoneRecognize")) {
      tests.add(
          DynamicTest.dynamicTest(
              name + "-requires-env-key",
              () -> {
                try (MockWebServer backend = basicServer(null, "success")) {
                  String[] args =
                      name.equals("AsrMicrophoneRecognize")
                          ? new String[] {"--seconds", "0.2"}
                          : new String[] {"https://example.com/input.wav", "app-fixture"};
                  BasicChild child =
                      basicChild(backend, null, name + "-requires-env-key", name, false, args);
                  assertEquals(1, child.exit, child.output);
                  assertEquals(0, backend.getRequestCount());
                  assertBasicLogs(child.output);
                }
              }));
      tests.add(
          DynamicTest.dynamicTest(
              name + "-preserves-existing-output",
              () -> {
                String outputName =
                    name.equals("AsrMicrophoneRecognize")
                        ? "mic.txt"
                        : name.equals("AsrJobsTranscribe") ? "asr.txt" : "result.json";
                String testName = name + "-preserves-existing-output";
                Path work = Files.createDirectories(sandbox.resolve(testName));
                Files.write(
                    work.resolve(outputName), "owned-output".getBytes(StandardCharsets.UTF_8));
                String[] args =
                    name.equals("AsrMicrophoneRecognize")
                        ? new String[] {"--output", outputName}
                        : name.equals("TingWuJobsCreate")
                            ? new String[] {
                              "https://example.com/input.wav", "app-fixture", outputName
                            }
                            : new String[] {"https://example.com/input.wav", outputName};
                try (MockWebServer backend = basicServer(null, "success")) {
                  BasicChild child = basicChild(backend, null, testName, name, true, args);
                  assertEquals(1, child.exit, child.output);
                  assertEquals(0, backend.getRequestCount());
                  assertEquals(
                      "owned-output",
                      new String(
                          Files.readAllBytes(work.resolve(outputName)), StandardCharsets.UTF_8));
                  assertBasicLogs(child.output);
                }
              }));
    }
    for (String value : Arrays.asList("NaN", "Infinity", "0", "-1")) {
      tests.add(
          DynamicTest.dynamicTest(
              "Microphone-invalid-seconds-" + value,
              () -> {
                try (MockWebServer backend = basicServer(null, "success")) {
                  BasicChild child =
                      basicChild(
                          backend,
                          null,
                          "Microphone-invalid-seconds-" + value,
                          "AsrMicrophoneRecognize",
                          true,
                          "--seconds",
                          value);
                  assertEquals(1, child.exit, child.output);
                  assertEquals(0, backend.getRequestCount());
                  assertBasicLogs(child.output);
                }
              }));
    }
    for (String scenario : Arrays.asList("success", "incomplete")) {
      tests.add(
          DynamicTest.dynamicTest(
              "Microphone-" + scenario,
              () -> {
                try (MockWebServer backend = new MockWebServer()) {
                  ByteArrayOutputStream received = new ByteArrayOutputStream();
                  List<String> actions = new ArrayList<>();
                  List<JsonNode> runFrames = new ArrayList<>();
                  backend.setDispatcher(
                      new Dispatcher() {
                        @Override
                        public MockResponse dispatch(RecordedRequest request) {
                          return new MockResponse()
                              .withWebSocketUpgrade(
                                  new WebSocketListener() {
                                    String taskId;

                                    @Override
                                    public void onMessage(WebSocket socket, String text) {
                                      try {
                                        JsonNode frame = new ObjectMapper().readTree(text);
                                        String action = frame.at("/header/action").asText();
                                        actions.add(action);
                                        taskId = frame.at("/header/task_id").asText();
                                        if (action.equals("run-task")) {
                                          runFrames.add(frame);
                                          socket.send(micEvent(taskId, "task-started", "{}"));
                                          socket.send(
                                              micEvent(
                                                  taskId,
                                                  "result-generated",
                                                  "{\"output\":{\"sentence\":{\"text\":\"partial"
                                                      + " private"
                                                      + " transcript\",\"sentence_end\":false}}}"));
                                        } else if (action.equals("finish-task")) {
                                          socket.send(
                                              micEvent(
                                                  taskId,
                                                  "result-generated",
                                                  "{\"output\":{\"sentence\":{\"text\":\"private"
                                                      + " transcript\",\"sentence_end\":true}}}"));
                                          socket.send(
                                              micEvent(
                                                  taskId,
                                                  "task-finished",
                                                  "{\"usage\":{\"duration\":0.2}}"));
                                        }
                                      } catch (IOException e) {
                                        throw new AssertionError(e);
                                      }
                                    }

                                    @Override
                                    public void onMessage(WebSocket socket, ByteString pcm) {
                                      received.write(pcm.toByteArray(), 0, pcm.size());
                                    }

                                    @Override
                                    public void onClosing(
                                        WebSocket socket, int code, String reason) {
                                      socket.close(code, reason);
                                    }
                                  });
                        }
                      });
                  backend.start();
                  BasicChild child =
                      basicChild(
                          backend,
                          null,
                          "Microphone-" + scenario,
                          "AsrMicrophoneRecognize",
                          true,
                          "--seconds",
                          "0.2",
                          "--output",
                          "mic.txt",
                          "--recording",
                          "take.wav");
                  assertEquals(scenario.equals("success") ? 0 : 1, child.exit, child.output);
                  assertBasicLogs(child.output);
                  if (scenario.equals("success")) {
                    assertEquals(Arrays.asList("run-task", "finish-task"), actions);
                    assertEquals(1, runFrames.size());
                    JsonNode run = runFrames.get(0);
                    assertEquals(
                        "qwen-audio-3.1-asr-flash-streaming", run.at("/payload/model").asText());
                    assertEquals("pcm", run.at("/payload/parameters/format").asText());
                    assertEquals(16000, run.at("/payload/parameters/sample_rate").asInt());
                    assertEquals(6400, received.size());
                    assertEquals(
                        "private transcript",
                        new String(
                                Files.readAllBytes(child.work.resolve("mic.txt")),
                                StandardCharsets.UTF_8)
                            .trim());
                    assertAudioStats(child.work.resolve("mic.txt"), true);
                    try (AudioInputStream audio =
                        AudioSystem.getAudioInputStream(child.work.resolve("take.wav").toFile())) {
                      assertEquals(16000, (int) audio.getFormat().getSampleRate());
                      assertEquals(1, audio.getFormat().getChannels());
                      assertEquals(16, audio.getFormat().getSampleSizeInBits());
                      byte[] saved = new byte[6400];
                      assertEquals(6400, audio.read(saved));
                      org.junit.jupiter.api.Assertions.assertArrayEquals(
                          received.toByteArray(), saved);
                    }
                  } else {
                    assertFalse(Files.exists(child.work.resolve("mic.txt")));
                    assertFalse(Files.exists(child.work.resolve("take.wav")));
                  }
                }
              }));
    }
    return tests.stream();
  }

  private static String micEvent(String taskId, String event, String payload) {
    return "{\"header\":{\"task_id\":\""
        + taskId
        + "\",\"request_id\":\"mic-request\",\"event\":\""
        + event
        + "\"},\"payload\":"
        + payload
        + "}";
  }

  /** Test-only PCM microphone, discovered by the real Java Sound boundary in the child JVM. */
  public static final class MicrophoneProvider extends MixerProvider {
    private static final Mixer.Info INFO =
        new Mixer.Info("dry-microphone", "test", "PCM16", "1") {};
    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private static final DataLine.Info LINE = new DataLine.Info(TargetDataLine.class, FORMAT);

    @Override
    public Mixer.Info[] getMixerInfo() {
      return new Mixer.Info[] {INFO};
    }

    @Override
    public Mixer getMixer(Mixer.Info info) {
      if (info != null && info != INFO) throw new IllegalArgumentException();
      return (Mixer)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {Mixer.class},
              (proxy, method, args) -> {
                switch (method.getName()) {
                  case "getMixerInfo":
                    return INFO;
                  case "isLineSupported":
                    return LINE.matches((Line.Info) args[0]);
                  case "getTargetLineInfo":
                    return new Line.Info[] {LINE};
                  case "getSourceLineInfo":
                    return new Line.Info[0];
                  case "getMaxLines":
                    return 1;
                  case "getLine":
                    return microphone();
                  default:
                    return defaultValue(method.getReturnType());
                }
              });
    }

    private TargetDataLine microphone() {
      int[] position = {0};
      return (TargetDataLine)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {TargetDataLine.class},
              (proxy, method, args) -> {
                if (method.getName().equals("getFormat")) return FORMAT;
                if (method.getName().equals("read")) {
                  if (Boolean.getBoolean("dry.microphone.incomplete") && position[0] >= 800)
                    return -1;
                  byte[] buffer = (byte[]) args[0];
                  int offset = (Integer) args[1];
                  int count = Math.min((Integer) args[2], 800);
                  Thread.sleep(
                      25); // Real blocking capture; short reads must be assembled into PCM frames.
                  for (int i = 0; i < count; i++) buffer[offset + i] = (byte) (position[0]++ % 127);
                  return count;
                }
                return defaultValue(method.getReturnType());
              });
    }

    private static Object defaultValue(Class<?> type) {
      if (type == boolean.class) return false;
      if (type == int.class) return 0;
      if (type == long.class) return 0L;
      if (type == float.class) return 0f;
      return null;
    }
  }

  private static MockWebServer basicServer(SSLContext tls, String scenario) throws IOException {
    MockWebServer backend = new MockWebServer();
    if (tls != null) backend.useHttps(tls.getSocketFactory(), false);
    backend.setDispatcher(new DryRunDispatcher(backend, scenario));
    backend.start();
    return backend;
  }

  private static List<RecordedRequest> drain(MockWebServer backend) throws InterruptedException {
    List<RecordedRequest> requests = new ArrayList<>();
    for (int i = 0; i < backend.getRequestCount(); i++) {
      RecordedRequest request = backend.takeRequest(1, TimeUnit.SECONDS);
      assertTrue(request != null);
      requests.add(request);
    }
    return requests;
  }

  private static void assertBasicLogs(String output) {
    assertSafeAudioLogs(output);
    assertFalse(output.contains("private transcript"));
    assertFalse(output.contains("fixture-signature"));
    assertFalse(output.contains("https://"));
    for (String line : output.split("\\R")) {
      if (!line.trim().isEmpty()) {
        assertTrue(
            line.matches(
                "(?:\\[stderr\\] )?(?:code|statusCode|requestId|taskId)=[A-Za-z0-9_.:-]+(?:"
                    + " (?:code|statusCode|requestId|taskId)=[A-Za-z0-9_.:-]+)*"),
            line);
      }
    }
  }

  private static void assertJobStats(Path artifact, String taskId) throws IOException {
    JsonNode stats =
        new ObjectMapper()
            .readTree(artifact.resolveSibling(artifact.getFileName() + ".usage.json").toFile());
    assertEquals(taskId, stats.path("task_id").asText());
    assertEquals("basic-fetch", stats.path("request_id").asText());
    assertTrue(stats.path("usage_available").asBoolean());
    assertEquals(1.25, stats.at("/usage/duration").asDouble());
  }

  private static BasicChild basicChild(
      MockWebServer backend, Path store, String testName, String name, boolean key, String... args)
      throws Exception {
    Path work = Files.createDirectories(sandbox.resolve(testName));
    List<String> command = new ArrayList<>();
    command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-cp");
    Path providers = work.resolve("providers");
    if (name.equals("AsrMicrophoneRecognize")) {
      Path services = Files.createDirectories(providers.resolve("META-INF/services"));
      Files.write(
          services.resolve("javax.sound.sampled.spi.MixerProvider"),
          (MicrophoneProvider.class.getName() + "\n").getBytes(StandardCharsets.UTF_8));
    }
    command.add(providers + java.io.File.pathSeparator + System.getProperty("java.class.path"));
    if (testName.equals("Microphone-incomplete")) command.add("-Ddry.microphone.incomplete=true");
    command.add(
        "-Ddashscope.api.key=dry-run"); // Must not substitute for the required environment key.
    command.add("-Ddashscope.base.url=" + backend.url("/"));
    command.add("-Ddashscope.ws.base.url=" + backend.url("/api-ws/v1/inference"));
    if (store != null) {
      command.add("-Djavax.net.ssl.trustStore=" + store);
      command.add("-Djavax.net.ssl.trustStorePassword=changeit");
    }
    command.add(PKG + "atomic.audio." + name);
    command.addAll(Arrays.asList(args));
    ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile());
    builder.environment().keySet().removeIf(k -> k.startsWith("DASHSCOPE_"));
    builder.environment().put("DASHSCOPE_CONFIG", "/nonexistent/dashscope-config.toml");
    if (key) builder.environment().put("DASHSCOPE_API_KEY", "dry-run");
    Process child = builder.start();
    StringBuilder captured = new StringBuilder();
    Thread stdout = pump(child.getInputStream(), captured, "");
    Thread stderr = pump(child.getErrorStream(), captured, "[stderr] ");
    boolean finished = child.waitFor(30, TimeUnit.SECONDS);
    if (!finished) child.destroyForcibly();
    stdout.join(10000);
    stderr.join(10000);
    assertTrue(finished, name + " timed out: " + captured);
    return new BasicChild(work, child.exitValue(), captured.toString());
  }

  private static final class BasicChild {
    final Path work;
    final int exit;
    final String output;

    BasicChild(Path work, int exit, String output) {
      this.work = work;
      this.exit = exit;
      this.output = output;
    }
  }

  private void add(List<DynamicTest> tests, String name, String className, String... args) {
    tests.add(DynamicTest.dynamicTest(name, () -> runExample(name, className, args)));
  }

  private static void runExample(String name, String className, String... args) throws Exception {
    Path workDir = Files.createDirectories(sandbox.resolve(name));
    List<String> command = new ArrayList<>();
    command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add("-Ddashscope.api.key=dry-run");
    command.add("-Ddashscope.base.url=" + server.url("/"));
    String wsPath = "QwenLiveDialog".equals(name) ? "/api-ws/v1/live" : "/api-ws/v1/inference";
    command.add("-Ddashscope.ws.base.url=" + server.url(wsPath));
    command.add(className);
    command.addAll(Arrays.asList(args));

    ProcessBuilder builder = new ProcessBuilder(command);
    builder.directory(workDir.toFile());
    Map<String, String> env = builder.environment();
    // Deterministic config chain: scrub ambient DashScope env, then set the dry-run values.
    env.keySet().removeIf(key -> key.startsWith("DASHSCOPE_") || key.equals("AGENTSTUDIO_URL"));
    env.put("DASHSCOPE_API_KEY", "dry-run");
    env.put("DASHSCOPE_CONFIG", "/nonexistent/dashscope-config.toml");
    env.put("DASHSCOPE_WORKSPACE", "dry");
    env.put("DASHSCOPE_APP_ID", "app-dry");
    env.put("DASHSCOPE_AGENT_ID", "agent-dry");
    env.put("DASHSCOPE_AGENTSTUDIO_URL", server.url("/api/v1/agentstudio/").toString());
    if (name.equals("SandboxAgentChat") || name.equals("SandboxAgentBrowse")) {
      env.put("DASHSCOPE_MODEL_BASE_URL", "https://model.example/v1");
      env.put("DASHSCOPE_MODEL_API_KEY", "dry-model-key");
    }
    if (name.equals("ManagementReadOnly")) {
      // The management plane signs with RAM AK/SK, not the DashScope API key.
      env.put("ALIBABA_CLOUD_ACCESS_KEY_ID", "ak-dry");
      env.put("ALIBABA_CLOUD_ACCESS_KEY_SECRET", "sk-dry");
      env.remove("ALIBABA_CLOUD_SECURITY_TOKEN");
      env.put("DASHSCOPE_MANAGEMENT_ENDPOINT", server.url("/").toString());
    }
    // Offline tokenizer vocab for TokenizationLocalCount; ignored by every other example.
    env.put("DASHSCOPE_QWEN_VOCAB", qwenVocab);

    Process process = builder.start();
    StringBuilder captured = new StringBuilder();
    Thread outPump = pump(process.getInputStream(), captured, "");
    Thread errPump = pump(process.getErrorStream(), captured, "[stderr] ");
    boolean finished = process.waitFor(CHILD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    if (!finished) {
      process.destroyForcibly();
    }
    outPump.join(TimeUnit.SECONDS.toMillis(10));
    errPump.join(TimeUnit.SECONDS.toMillis(10));
    String output = captured.toString();
    assertTrue(finished, name + " timed out after " + CHILD_TIMEOUT_SECONDS + "s\n" + output);
    assertEquals(
        0, process.exitValue(), () -> name + " exit=" + process.exitValue() + "\n" + output);
    assertSandboxArtifacts(name, output);
    assertAudioArtifacts(name, workDir, output);
  }

  private static void assertSandboxArtifacts(String name, String output) throws Exception {
    if (name.equals("SandboxCreate")
        || name.equals("SandboxManage")
        || name.equals("SandboxAgentChat")
        || name.equals("SandboxAgentBrowse")) {
      List<String> requests = drainRequests();
      boolean platformSandbox = name.equals("SandboxCreate") || name.equals("SandboxManage");
      String template = platformSandbox ? "tpl-sandbox-dry" : "tpl-agent-dry";
      String resource =
          platformSandbox
              ? "/sandbox/sandboxes/sbx-sandbox-dry"
              : "/agent-runtime/instances/ai-sandbox-dry";
      assertTrue(requests.contains("DELETE /api/v1/agentstudio" + resource), requests.toString());
      String templateDelete = "DELETE /api/v1/agentstudio/sandbox/templates/" + template;
      if (platformSandbox) {
        assertTrue(requests.contains(templateDelete), requests.toString());
      } else {
        assertFalse(
            requests.contains(templateDelete), "Managed Agent must preserve its reusable template");
      }
      String expected;
      switch (name) {
        case "SandboxCreate":
          expected = "state=running";
          break;
        case "SandboxManage":
          expected = "resumed=sbx-sandbox-dry";
          break;
        case "SandboxAgentBrowse":
          expected = "turns=1 reply=56";
          break;
        default:
          expected = "56";
      }
      assertTrue(output.contains(expected), output);
    } else if (name.equals("SandboxTemplateFiles")) {
      List<String> requests = drainRequests();
      assertTrue(
          requests.contains("DELETE /api/v1/agentstudio/files/file-multipart-dry"),
          requests.toString());
      assertTrue(
          requests.contains("DELETE /api/v1/agentstudio/files/file-signed-dry"),
          requests.toString());
      assertTrue(output.contains("multipart download=ok"), output);
    }
  }

  private static List<String> drainRequests() throws InterruptedException {
    List<String> requests = new ArrayList<>();
    RecordedRequest request;
    while ((request = server.takeRequest(100, TimeUnit.MILLISECONDS)) != null) {
      requests.add(request.getMethod() + " " + request.getPath());
    }
    return requests;
  }

  @Test
  void nativePreviewClosesOnInputAndReadFailureWithoutClosingCallerInput() throws Exception {
    AtomicInteger previewCloses = new AtomicInteger();
    AtomicInteger inputCloses = new AtomicInteger();
    InputStream input =
        new ByteArrayInputStream(new byte[] {'\n'}) {
          @Override
          public void close() {
            inputCloses.incrementAndGet();
          }
        };
    SandboxWebUiOpen.waitForExit(previewCloses::incrementAndGet, input);
    assertEquals(1, previewCloses.get());
    assertEquals(0, inputCloses.get());
    assertThrows(
        IOException.class,
        () ->
            SandboxWebUiOpen.waitForExit(
                previewCloses::incrementAndGet,
                new InputStream() {
                  @Override
                  public int read() throws IOException {
                    throw new IOException("input failed");
                  }
                }));
    assertEquals(2, previewCloses.get());
  }

  private static void assertAudioArtifacts(String name, Path workDir, String output)
      throws Exception {
    if (Arrays.asList("AsrWebsocketRecognize", "AsrHttpRecognize", "AsrHttpStreamRecognize")
        .contains(name)) {
      Path transcript = workDir.resolve("asr.txt");
      assertEquals("你好", new String(Files.readAllBytes(transcript), StandardCharsets.UTF_8).trim());
      assertAudioStats(transcript, true);
      assertSafeAudioLogs(output);
    } else if (Arrays.asList("TtsHttpSynthesize", "TtsHttpStreamSynthesize", "TtsWebsocketConnect")
        .contains(name)) {
      Path audio = workDir.resolve("out.wav");
      assertValidReply(audio);
      assertAudioStats(audio, !"TtsHttpStreamSynthesize".equals(name));
      assertSafeAudioLogs(output);
    } else if (Arrays.asList(
            "RealtimeOmniDialog",
            "RealtimeQwenAudioDialog",
            "RealtimeTranslation",
            "QwenLiveDialog")
        .contains(name)) {
      String file =
          "RealtimeOmniDialog".equals(name)
              ? "omni.wav"
              : "RealtimeQwenAudioDialog".equals(name)
                  ? "qwen-audio.wav"
                  : "RealtimeTranslation".equals(name) ? "translation.wav" : "live.wav";
      Path audio = workDir.resolve(file);
      assertValidReply(audio);
      assertAudioStats(audio, true);
      assertTrue(Files.size(workDir.resolve(file + ".txt")) > 0);
      assertSafeAudioLogs(output);
    } else if ("AsrConnectionReuse".equals(name) || "TtsConnectionReuse".equals(name)) {
      boolean asr = "AsrConnectionReuse".equals(name);
      Path directory = workDir.resolve(asr ? "reuse-asr" : "reuse-tts");
      for (int index = 1; index <= 3; index++) {
        Path artifact =
            directory.resolve(String.format(asr ? "asr-%02d.txt" : "tts-%02d.wav", index));
        if (asr) {
          assertEquals(
              "你好", new String(Files.readAllBytes(artifact), StandardCharsets.UTF_8).trim());
        } else {
          assertValidReply(artifact);
        }
        assertAudioStats(artifact, true);
      }
      assertSafeAudioLogs(output);
    } else if ("AudioConnectionReuse".equals(name)) {
      Path directory = workDir.resolve("reuse-tts-five");
      for (int index = 1; index <= 5; index++) {
        Path artifact = directory.resolve(String.format("tts-%02d.wav", index));
        assertValidReply(artifact);
        assertAudioStats(artifact, true);
      }
      try (Stream<Path> files = Files.list(directory)) {
        assertEquals(10, files.count());
      }
      assertSafeAudioLogs(output);
    }
  }

  private static void assertAudioStats(Path artifact, boolean available) throws IOException {
    JsonNode stats =
        new ObjectMapper()
            .readTree(artifact.resolveSibling(artifact.getFileName() + ".usage.json").toFile());
    assertTrue(stats.path("model").isTextual());
    assertEquals(available, stats.path("usage_available").asBoolean());
    if (available) {
      assertTrue(stats.path("usage").isObject());
    } else {
      assertTrue(stats.path("usage").isNull());
    }
  }

  private static void assertValidReply(Path path) throws Exception {
    try (AudioInputStream audio = AudioSystem.getAudioInputStream(path.toFile())) {
      assertEquals(24000, (int) audio.getFormat().getSampleRate());
      assertEquals(16, audio.getFormat().getSampleSizeInBits());
      assertEquals(1, audio.getFormat().getChannels());
      assertTrue(audio.getFrameLength() > 0);
      byte[] frame = new byte[256];
      int read = audio.read(frame);
      assertTrue(read > 0);
      boolean nonzero = false;
      for (int index = 0; index < read; index++) {
        nonzero |= frame[index] != 0;
      }
      assertTrue(nonzero, "The mock reply must preserve non-silent PCM samples");
    }
  }

  private static void assertSafeAudioLogs(String output) {
    assertFalse(output.contains("你好"));
    assertFalse(output.contains("hello"));
    assertFalse(output.contains("fixture text"));
    assertFalse(output.contains("dry-run"));
  }

  private static Thread pump(java.io.InputStream stream, StringBuilder target, String prefix) {
    Thread thread =
        new Thread(
            () ->
                new java.io.BufferedReader(new java.io.InputStreamReader(stream))
                    .lines()
                    .forEach(line -> appendLine(target, prefix + line)));
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  private static synchronized void appendLine(StringBuilder target, String line) {
    target.append(line).append('\n');
  }

  private static void deleteRecursively(Path path) throws IOException {
    if (!Files.exists(path)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(path)) {
      for (Path item : walk.sorted((a, b) -> b.compareTo(a)).collect(Collectors.toList())) {
        Files.delete(item);
      }
    }
  }
}
