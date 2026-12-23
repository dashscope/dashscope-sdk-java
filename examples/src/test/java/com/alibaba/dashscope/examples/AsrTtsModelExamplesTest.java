// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/** Child JVMs exercise real SDK builders/transports, never live APIs or playback. */
class AsrTtsModelExamplesTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PKG = "com.alibaba.dashscope.examples.atomic.audio.";
  private static final String KEY = "fake-audio-env-key-do-not-log";
  private static final String PROPERTY_KEY = "fake-property-key-do-not-log";
  private static final String CONFIG_KEY = "fake-config-key-do-not-log";
  private static final String FILE_KEY = "fake-legacy-file-key-do-not-log";
  private static final String ZERO_USAGE =
      "{\"input_tokens\":0,\"output_tokens\":0,\"total_tokens\":0}";
  private static final String TEXT = "private-transcript-fixture";
  private static final String MESSAGE = "private-server-message https://private.invalid/audio";
  private static final String USAGE =
      "{\"input_tokens\":12,\"output_tokens\":5,\"total_tokens\":17,"
          + "\"duration\":0.75,\"characters\":23}";
  private static final String EARLY_USAGE =
      "{\"input_tokens\":1,\"output_tokens\":2,\"total_tokens\":3}";
  private static final List<Example> EXAMPLES =
      Arrays.asList(
          new Example(
              "AsrWebsocketRecognize",
              true,
              true,
              "qwen-audio-3.1-asr-flash-streaming",
              null,
              "asr-websocket.txt"),
          new Example(
              "AsrHttpRecognize", true, false, "qwen-audio-3.1-asr-flash", null, "asr-http.txt"),
          new Example(
              "AsrHttpStreamRecognize",
              true,
              false,
              "qwen-audio-3.1-asr-flash",
              null,
              "asr-http-stream.txt"),
          new Example(
              "TtsHttpSynthesize",
              false,
              false,
              "qwen-audio-3.1-tts-flash",
              "longanhuan_v3.1",
              null),
          new Example(
              "TtsHttpStreamSynthesize",
              false,
              false,
              "qwen-audio-3.1-tts-flash",
              "longanhuan_v3.1",
              null),
          new Example(
              "TtsWebsocketConnect",
              false,
              true,
              "qwen-audio-3.1-tts-flash",
              "longanhuan_v3.1",
              null));

  @TempDir Path sandbox;

  @TestFactory
  Stream<DynamicTest> modelFlows() {
    List<DynamicTest> tests = new ArrayList<>();
    for (Example example : EXAMPLES) {
      add(tests, example, "success", () -> succeeds(example, "success", false));
      add(
          tests,
          example,
          "absent-env-property",
          () -> rejectsCredentials(example, null, PROPERTY_KEY));
      add(tests, example, "absent-env-config", () -> rejectsCredentials(example, null, null));
      add(tests, example, "absent-env-keyfile", () -> rejectsCredentials(example, null, ""));
      add(tests, example, "empty-env", () -> rejectsCredentials(example, "", PROPERTY_KEY));
      add(tests, example, "blank-env", () -> rejectsCredentials(example, " \t ", PROPERTY_KEY));
      add(
          tests,
          example,
          "property-conflict",
          () -> succeeds(example, "success", false, PROPERTY_KEY));
      if (!example.name.equals("TtsHttpStreamSynthesize")) {
        add(tests, example, "zero-usage", () -> succeeds(example, "zero-usage", false));
      }
      add(tests, example, "usage-unavailable", () -> succeeds(example, "no-usage", false));
      add(tests, example, "business-error", () -> rejects(example, "error", null));
      add(tests, example, "empty-output", () -> rejects(example, "empty", null));
      add(tests, example, "output-overwrite", () -> rejects(example, "success", "output"));
      add(tests, example, "stats-overwrite", () -> rejects(example, "success", "stats"));
      if (example.asr) {
        add(tests, example, "default-output", () -> succeeds(example, "success", true));
      } else {
        add(tests, example, "odd-pcm", () -> rejects(example, "odd", null));
        add(tests, example, "container-doublewrap", () -> rejects(example, "container", null));
      }
      if (!example.ws && !example.name.equals("TtsHttpStreamSynthesize")) {
        add(tests, example, "incomplete-response", () -> rejects(example, "incomplete", null));
      }
      if (example.ws) {
        add(
            tests,
            example,
            "startup-business-error",
            () -> rejects(example, "startup-error", null));
      }
    }
    return tests.stream();
  }

  @Test
  void httpStreamsKeepReadingWhileFramesArriveBeyondThirtySeconds() throws Exception {
    List<HttpCase> cases = new ArrayList<>();
    try {
      for (Example example : EXAMPLES) {
        if (example.ws) continue;
        Path work = Files.createTempDirectory(sandbox, example.name + "-slow");
        Path input = work.resolve("input.wav");
        Files.write(input, MockWs.wavFileBytes(16000));
        HttpCase test = new HttpCase(example, work.resolve(example.asr ? "out.txt" : "out.wav"));
        cases.add(test);
        test.server.setDispatcher(test.fixture);
        test.server.start();
        test.child = start(test.server, work, example, input, test.output, false, KEY, null);
      }
      assertAll(
          cases.stream()
              .map(
                  test ->
                      (org.junit.jupiter.api.function.Executable)
                          () -> {
                            long remaining =
                                TimeUnit.SECONDS.toNanos(45)
                                    - (System.nanoTime() - test.child.started);
                            assertTrue(
                                test.child.process.waitFor(
                                    Math.max(0, remaining), TimeUnit.NANOSECONDS),
                                test.example.name + " stalled after the stream ended");
                            assertEquals(0, test.child.process.exitValue(), test.example.name);
                            assertPrivate(
                                new String(
                                    Files.readAllBytes(test.child.log), StandardCharsets.UTF_8));
                            assertTrue(Files.exists(test.output));
                            if (test.example.asr) {
                              assertEquals(
                                  TEXT,
                                  new String(
                                      Files.readAllBytes(test.output), StandardCharsets.UTF_8));
                            } else {
                              try (AudioInputStream wav =
                                  AudioSystem.getAudioInputStream(test.output.toFile())) {
                                assertEquals(4, wav.getFrameLength());
                              }
                            }
                            JsonNode stats =
                                JSON.readTree(Paths.get(test.output + ".usage.json").toFile());
                            assertEquals(
                                !test.example.name.equals("TtsHttpStreamSynthesize"),
                                stats.path("usage_available").asBoolean());
                            if (stats.path("usage_available").asBoolean()) {
                              assertEquals(17, stats.path("usage").path("total_tokens").asInt());
                            }
                            assertContract(test.fixture, test.example);
                          }));
    } finally {
      for (HttpCase test : cases) {
        if (test.child != null && test.child.process.isAlive()) {
          test.child.process.destroyForcibly();
          assertTrue(test.child.process.waitFor(5, TimeUnit.SECONDS));
        }
        test.server.close();
      }
    }
  }

  private void add(
      List<DynamicTest> tests,
      Example example,
      String name,
      org.junit.jupiter.api.function.Executable test) {
    tests.add(DynamicTest.dynamicTest(example.name + "/" + name, test));
  }

  private void succeeds(Example example, String mode, boolean useDefault) throws Exception {
    succeeds(example, mode, useDefault, null);
  }

  private void succeeds(Example example, String mode, boolean useDefault, String propertyKey)
      throws Exception {
    Path work = Files.createTempDirectory(sandbox, example.name);
    Path input = work.resolve("input.wav");
    Files.write(input, MockWs.wavFileBytes(16000));
    Path output =
        work.resolve(useDefault ? example.defaultOutput : example.asr ? "out.txt" : "out.wav");
    try (MockWebServer server = new MockWebServer()) {
      AudioDispatcher fixture = new AudioDispatcher(server, example, mode);
      server.setDispatcher(fixture);
      server.start();
      Child child = run(server, work, example, input, output, useDefault, KEY, propertyKey);
      assertEquals(0, child.exit, "example must succeed with minimal positional CLI");
      assertPrivate(child.log);
      assertTrue(Files.exists(output), "final artifact missing");
      if (example.asr) {
        assertEquals(TEXT, new String(Files.readAllBytes(output), StandardCharsets.UTF_8).trim());
      } else {
        try (AudioInputStream wav = AudioSystem.getAudioInputStream(output.toFile())) {
          assertEquals(24000, (int) wav.getFormat().getSampleRate());
          assertEquals(16, wav.getFormat().getSampleSizeInBits());
          assertEquals(1, wav.getFormat().getChannels());
          assertEquals(4, wav.getFrameLength(), "exact PCM size must survive WAV wrapping");
          byte[] pcm = new byte[8];
          assertEquals(8, wav.read(pcm));
          assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}, pcm);
        }
        assertTrue(Files.size(output) > 44);
      }
      Path stats = Paths.get(output.toString() + ".usage.json");
      assertTrue(Files.exists(stats), "usage sidecar missing");
      JsonNode data = JSON.readTree(stats.toFile());
      assertEquals(example.model, data.path("model").asText());
      boolean available =
          !mode.equals("no-usage") && !example.name.equals("TtsHttpStreamSynthesize");
      assertEquals(available, data.path("usage_available").asBoolean());
      if (available) {
        JsonNode usage = data.path("usage");
        boolean zero = mode.equals("zero-usage");
        assertTrue(usage.isObject(), "reported usage must remain available");
        assertEquals(zero ? 0 : 12, usage.path("input_tokens").asInt(-1));
        assertEquals(zero ? 0 : 5, usage.path("output_tokens").asInt(-1));
        assertEquals(
            zero ? 0 : 17, usage.path("total_tokens").asInt(-1), "latest usage, not sum of frames");
        JsonNode extras = usage.has("extra") ? usage.get("extra") : usage;
        if (zero) {
          assertFalse(extras.has("duration"), "earlier usage must not survive a zero snapshot");
          assertFalse(extras.has("characters"));
        } else {
          assertEquals(0.75, extras.path("duration").asDouble(), 0.00001);
          assertEquals(23, extras.path("characters").asInt());
        }
      } else {
        assertTrue(data.has("usage") && data.get("usage").isNull(), "no fabricated zero usage");
      }
      if (example.ws) {
        assertEquals(fixture.taskId, data.path("task_id").asText());
        assertEquals("ws-request", data.path("request_id").asText());
      } else if (!example.name.equals("TtsHttpStreamSynthesize")) {
        assertEquals("http-request", data.path("request_id").asText());
        assertTrue(data.get("task_id").isNull());
      } else {
        assertTrue(data.get("request_id").isNull());
        assertTrue(data.get("task_id").isNull());
      }
      assertContract(fixture, example);
    }
  }

  private void rejects(Example example, String mode, String existing) throws Exception {
    Path work = Files.createTempDirectory(sandbox, example.name);
    Path input = work.resolve("input.wav");
    Files.write(input, MockWs.wavFileBytes(16000));
    Path output = work.resolve(example.asr ? "out.txt" : "out.wav");
    Path stats = Paths.get(output.toString() + ".usage.json");
    byte[] sentinel = "preserve-existing-artifact".getBytes(StandardCharsets.UTF_8);
    if (existing != null) {
      Files.write(existing.equals("output") ? output : stats, sentinel);
    }
    try (MockWebServer server = new MockWebServer()) {
      AudioDispatcher fixture = new AudioDispatcher(server, example, mode);
      server.setDispatcher(fixture);
      server.start();
      Child child = run(server, work, example, input, output, false);
      assertNotEquals(0, child.exit, "invalid response/overwrite must fail");
      assertPrivate(child.log);
      assertTrue(child.log.contains("code="), "safe diagnostic code missing");
      if (mode.endsWith("error")) {
        assertTrue(child.log.contains("code=InvalidParameter"), "typed wire error code missing");
        assertTrue(child.log.contains("statusCode=200"));
        assertTrue(
            child.log.contains(example.ws ? "requestId=ws-request" : "requestId=http-request"));
        if (example.ws) {
          assertTrue(
              child.log.contains("taskId=" + fixture.taskId), "actual failed task ID missing");
        }
      }
      if (existing != null) {
        assertArrayEquals(sentinel, Files.readAllBytes(existing.equals("output") ? output : stats));
        assertEquals(0, fixture.requests.get(), "preflight must prevent paid/network requests");
      }
      assertEquals("output".equals(existing), Files.exists(output), "failed flow saved output");
      assertEquals("stats".equals(existing), Files.exists(stats), "failed flow saved usage");
    }
  }

  private void rejectsCredentials(Example example, String envKey, String propertyKey)
      throws Exception {
    Path work = Files.createTempDirectory(sandbox, example.name);
    Path input = work.resolve("input.wav");
    Files.write(input, MockWs.wavFileBytes(16000));
    Path output = work.resolve(example.asr ? "out.txt" : "out.wav");
    try (MockWebServer server = new MockWebServer()) {
      AudioDispatcher fixture = new AudioDispatcher(server, example, "success");
      server.setDispatcher(fixture);
      server.start();
      Child child = run(server, work, example, input, output, false, envKey, propertyKey);
      assertNotEquals(0, child.exit, "missing/blank env key must fail despite fake fallbacks");
      assertPrivate(child.log);
      assertTrue(child.log.contains("code=ExampleFailed"), "env preflight diagnostic missing");
      assertEquals(0, fixture.requests.get(), "env preflight must prevent every SDK request");
      assertFalse(Files.exists(output), "credential rejection saved output");
      assertFalse(
          Files.exists(Paths.get(output + ".usage.json")), "credential rejection saved usage");
    }
  }

  private static Child run(
      MockWebServer server, Path work, Example example, Path input, Path output, boolean useDefault)
      throws Exception {
    return run(server, work, example, input, output, useDefault, KEY, null);
  }

  private static Child run(
      MockWebServer server,
      Path work,
      Example example,
      Path input,
      Path output,
      boolean useDefault,
      String envKey,
      String propertyKey)
      throws Exception {
    StartedChild child =
        start(server, work, example, input, output, useDefault, envKey, propertyKey);
    try {
      assertTrue(child.process.waitFor(40, TimeUnit.SECONDS), "bounded child completion exceeded");
      return new Child(
          child.process.exitValue(),
          new String(Files.readAllBytes(child.log), StandardCharsets.UTF_8));
    } finally {
      if (child.process.isAlive()) {
        child.process.destroyForcibly();
        assertTrue(child.process.waitFor(5, TimeUnit.SECONDS), "own child cleanup failed");
      }
    }
  }

  private static StartedChild start(
      MockWebServer server,
      Path work,
      Example example,
      Path input,
      Path output,
      boolean useDefault,
      String envKey,
      String propertyKey)
      throws Exception {
    Path home = Files.createDirectories(work.resolve("home"));
    Path credentials = Files.createDirectories(home.resolve(".dashscope"));
    Path config = credentials.resolve("config.toml");
    // All discovered credentials are fabricated inside this child's hermetic home.
    Files.write(credentials.resolve("api_key"), FILE_KEY.getBytes(StandardCharsets.UTF_8));
    if (!"".equals(propertyKey)) {
      Files.write(config, ("api_key = \"" + CONFIG_KEY + "\"\n").getBytes(StandardCharsets.UTF_8));
    }
    List<String> command = new ArrayList<>();
    command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add("-Duser.home=" + home);
    if (propertyKey != null) command.add("-Ddashscope.api.key=" + propertyKey);
    command.add("-Ddashscope.base.url=" + server.url("/"));
    command.add("-Ddashscope.ws.base.url=" + server.url("/api-ws/v1/inference"));
    command.add("-Ddashscope.timeout=5");
    command.add("-Ddashscope.max.retries=0");
    command.add("-Dorg.slf4j.simpleLogger.defaultLogLevel=off");
    command.add(PKG + example.name);
    if (example.asr) {
      command.add(input.toString());
      if (!useDefault) command.add(output.toString());
    } else {
      command.add(TEXT);
      command.add(output.toString());
      command.add("--no-play");
    }
    Path log = work.resolve("child.log");
    ProcessBuilder builder =
        new ProcessBuilder(command)
            .directory(work.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile());
    Map<String, String> environment = builder.environment();
    environment
        .keySet()
        .removeIf(
            key ->
                key.startsWith("DASHSCOPE_")
                    || key.equals("JAVA_TOOL_OPTIONS")
                    || key.equals("JDK_JAVA_OPTIONS")
                    || key.equals("_JAVA_OPTIONS"));
    environment.put("HOME", home.toString());
    if (envKey != null) environment.put("DASHSCOPE_API_KEY", envKey);
    environment.put("DASHSCOPE_CONFIG", config.toString());
    long started = System.nanoTime();
    return new StartedChild(builder.start(), log, started);
  }

  private static void assertPrivate(String log) {
    for (String key : Arrays.asList(KEY, PROPERTY_KEY, CONFIG_KEY, FILE_KEY)) {
      assertFalse(log.contains(key), "fake credential leaked");
    }
    for (String line : log.split("\\R")) {
      if (!line.trim().isEmpty()) {
        assertTrue(
            line.matches(
                "code=[A-Za-z0-9_.:-]+ statusCode=[A-Za-z0-9_.:-]+"
                    + " requestId=[A-Za-z0-9_.:-]+ taskId=[A-Za-z0-9_.:-]+"),
            "log fields must be restricted to safe diagnostic metadata");
      }
    }
    assertFalse(log.contains(TEXT), "transcript/input text leaked");
    assertFalse(log.contains(MESSAGE), "server message leaked");
    assertFalse(log.contains("private.invalid"), "audio URL leaked");
    assertFalse(log.contains("oss://"), "uploaded audio reference leaked");
    assertFalse(log.contains("AQIDBAUGBwg="), "base64 audio leaked");
    assertFalse(log.contains("\tat "), "stack trace leaked");
  }

  private static void assertContract(AudioDispatcher fixture, Example example) {
    assertEquals(1, fixture.bodies.size(), "one SDK flow per example");
    assertEquals(
        example.asr && !example.ws ? 2 : 1,
        fixture.authenticatedRequests.get(),
        "authenticate inference/handshake and ASR upload policy");
    assertEquals(0, fixture.authMismatches.get(), "only the environment credential may be sent");
    JsonNode body = fixture.bodies.get(0);
    JsonNode params = !example.asr && !example.ws ? body.path("input") : body.path("parameters");
    assertEquals(example.model, body.path("model").asText());
    assertEquals(example.asr && !example.ws ? "wav" : "pcm", params.path("format").asText());
    assertEquals(example.asr ? 16000 : 24000, params.path("sample_rate").asInt());
    if (example.asr) {
      if (example.ws) {
        assertEquals("asr", body.path("task").asText());
        assertEquals("recognition", body.path("function").asText());
        assertEquals(16000, fixture.audioBytes.get(), "send decoded PCM, not WAV container");
      } else {
        assertEquals(1, fixture.uploads.get());
        assertEquals("enable", fixture.resolveHeader);
        assertTrue(
            body.path("input")
                .path("messages")
                .get(0)
                .path("content")
                .get(0)
                .path("audio")
                .asText()
                .startsWith("oss://"));
      }
    } else {
      assertEquals(example.voice, params.path("voice").asText());
      assertEquals(TEXT, fixture.sentText);
      if (example.ws) {
        assertEquals("tts", body.path("task").asText());
        assertEquals("SpeechSynthesizer", body.path("function").asText());
      }
    }
  }

  private static final class Example {
    final String name, model, voice, defaultOutput;
    final boolean asr, ws;

    Example(
        String name, boolean asr, boolean ws, String model, String voice, String defaultOutput) {
      this.name = name;
      this.asr = asr;
      this.ws = ws;
      this.model = model;
      this.voice = voice;
      this.defaultOutput = defaultOutput;
    }
  }

  private static final class Child {
    final int exit;
    final String log;

    Child(int exit, String log) {
      this.exit = exit;
      this.log = log;
    }
  }

  private static final class StartedChild {
    final Process process;
    final Path log;
    final long started;

    StartedChild(Process process, Path log, long started) {
      this.process = process;
      this.log = log;
      this.started = started;
    }
  }

  private static final class HttpCase {
    final Example example;
    final Path output;
    final MockWebServer server = new MockWebServer();
    final AudioDispatcher fixture;
    StartedChild child;

    HttpCase(Example example, Path output) {
      this.example = example;
      this.output = output;
      this.fixture = new AudioDispatcher(server, example, "slow");
    }
  }

  private static final class AudioDispatcher extends Dispatcher {
    final MockWebServer server;
    final Example example;
    final String mode;
    final AtomicInteger requests = new AtomicInteger();
    final AtomicInteger authenticatedRequests = new AtomicInteger();
    final AtomicInteger authMismatches = new AtomicInteger();
    final AtomicInteger uploads = new AtomicInteger();
    final AtomicInteger audioBytes = new AtomicInteger();
    final List<JsonNode> bodies = new CopyOnWriteArrayList<>();
    volatile String taskId, resolveHeader, sentText;

    AudioDispatcher(MockWebServer server, Example example, String mode) {
      this.server = server;
      this.example = example;
      this.mode = mode;
    }

    @Override
    public MockResponse dispatch(RecordedRequest request) {
      requests.incrementAndGet();
      if (!request.getPath().startsWith("/oss/")) {
        authenticatedRequests.incrementAndGet();
        if (!("Bearer " + KEY).equals(request.getHeader("Authorization"))) {
          authMismatches.incrementAndGet();
        }
      }
      try {
        if (request.getPath().startsWith("/api-ws/v1/inference")) {
          return new MockResponse().withWebSocketUpgrade(new SocketFixture(this));
        }
        if (request.getPath().startsWith("/uploads")) {
          return new MockResponse()
              .setHeader("Content-Type", "application/json")
              .setBody(
                  "{\"data\":{\"upload_host\":\""
                      + server.url("/oss/")
                      + "\",\"oss_access_key_id\":\"ak\",\"signature\":\"sig\",\"policy\":\"pol\","
                      + "\"upload_dir\":\"dir/audio\",\"x_oss_object_acl\":\"private\","
                      + "\"x_oss_forbid_overwrite\":\"true\"}}");
        }
        if (request.getPath().startsWith("/oss/")) {
          uploads.incrementAndGet();
          return new MockResponse().setResponseCode(200);
        }
        String expectedPath =
            example.asr
                ? "/services/aigc/multimodal-generation/generation"
                : "/services/audio/tts/SpeechSynthesizer";
        if (!request.getPath().equals(expectedPath)) return new MockResponse().setResponseCode(404);
        JsonNode body = JSON.readTree(request.getBody().readUtf8());
        bodies.add(body);
        resolveHeader = request.getHeader("X-DashScope-OssResourceResolve");
        if (!example.asr) sentText = body.path("input").path("text").asText();
        String data;
        if (mode.equals("error")) {
          data =
              "data: {\"request_id\":\"http-request\",\"code\":\"InvalidParameter\","
                  + "\"message\":\""
                  + MESSAGE
                  + "\"}\n\n";
        } else if (example.asr) {
          data =
              mode.equals("empty")
                  ? ""
                  : asrFrame("private-partial", false, EARLY_USAGE)
                      + asrFrame(TEXT, !mode.equals("incomplete"), null);
          data +=
              "data: {\"request_id\":\"http-request\",\"usage\":"
                  + (mode.equals("no-usage") ? "{}" : USAGE)
                  + "}\n\n";
        } else {
          data =
              mode.equals("empty")
                  ? ""
                  : "data: {\"request_id\":\"http-request\","
                      + "\"usage\":"
                      + EARLY_USAGE
                      + ",\"output\":{\"audio\":{\"data\":\""
                      + Base64.getEncoder().encodeToString(audio())
                      + "\"}}}\n\n";
          data +=
              "data: {\"request_id\":\"http-request\",\"usage\":"
                  + (mode.equals("no-usage") ? "{}" : USAGE)
                  + ",\"output\":{"
                  + (mode.equals("incomplete") ? "" : "\"finish_reason\":\"stop\"")
                  + "}}\n\n";
        }
        if (mode.equals("no-usage")) {
          data =
              data.replace("\"usage\":" + EARLY_USAGE + ",", "")
                  .replace(",\"usage\":{}", "")
                  .replace("\"usage\":{},", "");
        } else if (mode.equals("zero-usage")) {
          data = data.replace(USAGE, ZERO_USAGE);
        }
        if (mode.equals("slow")) {
          StringBuilder prefix = new StringBuilder();
          String heartbeat = ":" + new String(new char[253]).replace('\0', ' ') + "\n\n";
          for (int i = 0; i < 33; i++) prefix.append(heartbeat);
          return new MockResponse()
              .setHeader("Content-Type", "text/event-stream")
              .setBody(prefix + data)
              .throttleBody(256, 1, TimeUnit.SECONDS);
        }
        return new MockResponse().setHeader("Content-Type", "text/event-stream").setBody(data);
      } catch (Exception e) {
        return new MockResponse().setResponseCode(500);
      }
    }

    private static String asrFrame(String text, boolean finished, String usage) {
      return "data: {\"request_id\":\"http-request\","
          + (usage == null ? "" : "\"usage\":" + usage + ",")
          + "\"output\":{\"choices\":[{"
          + (finished ? "\"finish_reason\":\"stop\"," : "")
          + "\"message\":{\"role\":\"assistant\",\"content\":[{\"text\":\""
          + text
          + "\"}]}}]}}\n\n";
    }

    byte[] audio() {
      if (mode.equals("odd")) return new byte[] {1, 2, 3};
      if (mode.equals("container")) return MockWs.wavFileBytes(24000);
      return new byte[] {1, 2, 3, 4, 5, 6, 7, 8};
    }
  }

  private static final class SocketFixture extends WebSocketListener {
    final AudioDispatcher fixture;

    SocketFixture(AudioDispatcher fixture) {
      this.fixture = fixture;
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = JSON.readTree(text);
        String action = frame.path("header").path("action").asText();
        String task = frame.path("header").path("task_id").asText();
        fixture.taskId = task;
        if (action.equals("run-task")) {
          fixture.bodies.add(frame.path("payload"));
          if (fixture.mode.equals("startup-error")) {
            fail(socket, task);
            return;
          }
          send(socket, task, "task-started", "{}");
        } else if (action.equals("continue-task") && !fixture.example.asr) {
          fixture.sentText = frame.path("payload").path("input").path("text").asText();
        } else if (action.equals("finish-task")) {
          if (fixture.mode.equals("error")) {
            fail(socket, task);
            return;
          }
          if (!fixture.mode.equals("empty")) {
            if (fixture.example.asr) {
              send(
                  socket,
                  task,
                  "result-generated",
                  "{"
                      + (fixture.mode.equals("no-usage") ? "" : "\"usage\":" + EARLY_USAGE + ",")
                      + "\"output\":{\"sentence\":{\"text\":\"private-partial\",\"sentence_end\":false}}}");
              send(
                  socket,
                  task,
                  "result-generated",
                  "{\"output\":{\"sentence\":{\"text\":\"" + TEXT + "\",\"sentence_end\":true}}}");
            } else {
              socket.send(ByteString.of(fixture.audio()));
            }
          }
          send(
              socket,
              task,
              "task-finished",
              "{\"output\":{}"
                  + (fixture.mode.equals("no-usage")
                      ? ""
                      : ",\"usage\":" + (fixture.mode.equals("zero-usage") ? ZERO_USAGE : USAGE))
                  + "}");
        }
      } catch (IOException e) {
        socket.close(1002, "fixture-error");
      }
    }

    @Override
    public void onMessage(WebSocket socket, ByteString audio) {
      fixture.audioBytes.addAndGet(audio.size());
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, reason);
    }

    private static void fail(WebSocket socket, String task) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + task
              + "\",\"request_id\":\"ws-request\",\"event\":\"task-failed\","
              + "\"error_code\":\"InvalidParameter\",\"error_message\":\""
              + MESSAGE
              + "\"},\"payload\":{}}");
    }

    private static void send(WebSocket socket, String task, String event, String payload) {
      socket.send(
          "{\"header\":{\"task_id\":\""
              + task
              + "\",\"request_id\":\"ws-request\",\"event\":\""
              + event
              + "\"},\"payload\":"
              + payload
              + "}");
    }
  }
}
