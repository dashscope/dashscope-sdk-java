// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.examples.recipes.agentstudio.SandboxWebUiOpen;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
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
 *   <li>{@code -Ddashscope.ws.base.url=<mock>/api-ws/v1/inference}
 *   <li>{@code DASHSCOPE_AGENTSTUDIO_URL=<mock>/api/v1/agentstudio/} (2.x shared service)
 * </ul>
 *
 * <p>Skipped: {@code AsrMicrophoneRecognize} (needs microphone hardware) and {@code
 * AsrJobsTranscribe} (enforces https:// download URLs, which a plain-http mock cannot serve).
 * {@code SandboxWebUiOpen} needs Node and a real Sandbox; its wait/close collaboration is tested
 * separately. {@code TokenizationLocalCount} runs offline against a synthetic {@code qwen.tiktoken}
 * vocab injected via {@code DASHSCOPE_QWEN_VOCAB}, so the dry-run never downloads from ModelScope.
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
    add(tests, "RealtimeWebRtcSdpExchange", PKG + "atomic.audio.RealtimeWebRtcSdpExchange");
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
    add(tests, "AsrWebsocketRecognize", PKG + "atomic.audio.AsrWebsocketRecognize", speechWav);
    add(
        tests,
        "AsrHttpStreamRecognize",
        PKG + "atomic.audio.AsrHttpStreamRecognize",
        "--file",
        speechWav);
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
        "--text",
        "你好，这是第一段。",
        "--output",
        "out.wav",
        "--no-play");
    add(
        tests,
        "VoiceCloneCreate",
        PKG + "atomic.audio.VoiceCloneManage",
        "create",
        "--url",
        "https://example.com/ref.wav",
        "--prefix",
        "dry");
    add(tests, "VoiceCloneList", PKG + "atomic.audio.VoiceCloneManage", "list", "--prefix", "dry");
    add(
        tests,
        "VoiceCloneDelete",
        PKG + "atomic.audio.VoiceCloneManage",
        "delete",
        "--voice-id",
        "voice-dry",
        "--yes");
    add(
        tests,
        "TingWuJobsCreate",
        PKG + "atomic.audio.TingWuJobsCreate",
        "--url",
        "https://example.com/audio.wav");
    add(
        tests,
        "AudioConnectionReuseAsr",
        PKG + "atomic.audio.AudioConnectionReuse",
        "asr",
        speechWav,
        "--output-dir",
        "reuse-asr");
    add(
        tests,
        "AudioConnectionReuseTts",
        PKG + "atomic.audio.AudioConnectionReuse",
        "tts",
        "--output-dir",
        "reuse-tts");
    add(
        tests,
        "RealtimeOmniDialog",
        PKG + "atomic.audio.RealtimeOmniDialog",
        "--wav",
        speechWav,
        "--output",
        "omni.wav",
        "--no-play");
    add(
        tests,
        "RealtimeQwenAudioDialog",
        PKG + "atomic.audio.RealtimeQwenAudioDialog",
        "--wav",
        speechWav,
        "--output",
        "qwen-audio.wav",
        "--no-play");
    add(
        tests,
        "RealtimeTranslation",
        PKG + "atomic.audio.RealtimeTranslation",
        "--wav",
        speechWav,
        "--language",
        "en",
        "--output",
        "translation.wav",
        "--no-play");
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
    command.add("-Ddashscope.ws.base.url=" + server.url("/api-ws/v1/inference"));
    command.add(className);
    command.addAll(Arrays.asList(args));

    ProcessBuilder builder = new ProcessBuilder(command);
    builder.directory(workDir.toFile());
    Map<String, String> env = builder.environment();
    // Deterministic config chain: scrub ambient DashScope env, then set the dry-run values.
    env.keySet().removeIf(key -> key.startsWith("DASHSCOPE_") || key.equals("AGENTSTUDIO_URL"));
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
