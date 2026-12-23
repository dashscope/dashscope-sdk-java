// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.*;

import com.alibaba.dashscope.types.audio.QwenLiveEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

/** Local PCM fixtures do not verify speech quality. */
class RealtimeModelExamplesTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String SECRET = "private-message-sk-test https://private.invalid/audio";
  private static final String INPUT_TEXT = "private input transcript";
  private static final String OUTPUT_TEXT = "private output transcript";
  private static final byte[] PCM = {11, 0, 22, 0, 33, 0, 44, 0};
  private static final String[] EXAMPLES = {
    "RealtimeOmniDialog", "RealtimeQwenAudioDialog", "RealtimeTranslation", "QwenLiveDialog"
  };
  private static final String[] MODELS = {
    "qwen3.8-omni-flash-realtime", "qwen-audio-3.1-realtime-plus",
    "qwen3.8-livetranslate-flash-realtime", "qwen-audio-3.1-live"
  };
  @TempDir Path temp;

  @Test
  void liveLocalCloseDoesNotReportAnIteratorCloseRace() throws Exception {
    assertNull(liveReceiverFailure(true, new NoSuchElementException()));
  }

  @Test
  void liveUnexpectedIteratorExhaustionRemainsAFailure() throws Exception {
    RuntimeException failure = new NoSuchElementException();
    assertSame(failure, liveReceiverFailure(false, failure));
  }

  @Test
  void liveLocalCloseDoesNotHideOtherReceiverFailures() throws Exception {
    RuntimeException failure = new IllegalStateException("transport failure");
    assertSame(failure, liveReceiverFailure(true, failure));
  }

  private static RuntimeException liveReceiverFailure(boolean closing, RuntimeException failure)
      throws Exception {
    Class<?> demo = Class.forName("com.alibaba.dashscope.examples.atomic.audio.QwenLiveDialog");
    Class<?> state = Class.forName(demo.getName() + "$Reply");
    Constructor<?> constructor = state.getDeclaredConstructor();
    constructor.setAccessible(true);
    Object reply = constructor.newInstance();
    java.lang.reflect.Field localClosing = state.getDeclaredField("localClosing");
    localClosing.setAccessible(true);
    localClosing.setBoolean(reply, closing);
    Iterator<QwenLiveEvent> events =
        new Iterator<QwenLiveEvent>() {
          @Override
          public boolean hasNext() {
            return true;
          }

          @Override
          public QwenLiveEvent next() {
            throw failure;
          }
        };
    Method receiver =
        Arrays.stream(demo.getDeclaredMethods())
            .filter(
                method ->
                    method.isSynthetic()
                        && Arrays.equals(
                            method.getParameterTypes(), new Class<?>[] {Iterator.class, state}))
            .findFirst()
            .orElseThrow(() -> new AssertionError("missing receiver body"));
    receiver.setAccessible(true);
    receiver.invoke(null, events, reply);
    java.lang.reflect.Field result = state.getDeclaredField("failure");
    result.setAccessible(true);
    return (RuntimeException) result.get(reply);
  }

  @TestFactory
  Stream<DynamicTest> modelFlows() {
    List<DynamicTest> tests = new ArrayList<>();
    for (int i = 0; i < EXAMPLES.length; i++) {
      final int model = i;
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " artifacts/config/sequence/close", () -> success(model, "ok")));
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " missing usage is not invented",
              () -> success(model, "missing-usage")));
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " explicit zero usage is retained",
              () -> success(model, "zero-usage")));
      for (String usageMode : Arrays.asList("partial-usage", "extras-only-usage")) {
        tests.add(
            DynamicTest.dynamicTest(
                EXAMPLES[i] + " exact " + usageMode, () -> success(model, usageMode)));
      }
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " env wins property conflict",
              () -> success(model, "property-conflict")));
      for (String fallback : Arrays.asList("property", "blank-property")) {
        tests.add(
            DynamicTest.dynamicTest(
                EXAMPLES[i] + " rejects absent/blank env with " + fallback,
                () -> absentEnvironment(model, fallback)));
      }
      if (i < 2) {
        for (String failure :
            Arrays.asList(
                "replacement-response", "wrong-audio", "wrong-text", "wrong-transcript")) {
          tests.add(
              DynamicTest.dynamicTest(
                  EXAMPLES[i] + " rejects " + failure, () -> failure(model, failure)));
        }
      }
      if (i == 2) {
        tests.add(
            DynamicTest.dynamicTest(
                "Translation retains segments queued during upload",
                () -> success(model, "during-upload")));
      }
      if (i == 3) {
        for (String grace : Arrays.asList("completed", "late-completed")) {
          tests.add(
              DynamicTest.dynamicTest(
                  "Live grace window waits after " + grace, () -> success(model, grace)));
        }
      }
      for (String failure :
          Arrays.asList(
              "update-error",
              "no-update",
              "reply-error",
              "late-error",
              "key-code",
              "key-request-id",
              "empty",
              "odd",
              "disconnect")) {
        tests.add(
            DynamicTest.dynamicTest(EXAMPLES[i] + " " + failure, () -> failure(model, failure)));
      }
      if (i != 3) {
        for (String failure : Arrays.asList("failed", "missing-status", "wrong-response")) {
          tests.add(
              DynamicTest.dynamicTest(EXAMPLES[i] + " " + failure, () -> failure(model, failure)));
        }
      }
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " refuses existing artifacts before connect",
              () -> existingOutput(model)));
      tests.add(
          DynamicTest.dynamicTest(EXAMPLES[i] + " safe missing key", () -> missingKey(model)));
      tests.add(
          DynamicTest.dynamicTest(
              EXAMPLES[i] + " safe forbidden handshake", () -> forbiddenHandshake(model)));
    }
    for (String wireType :
        Arrays.asList(
            "response.audio.delta",
            "response.audio.done",
            "response.text.delta",
            "response.text.done",
            "response.audio_transcript.delta",
            "response.audio_transcript.done")) {
      for (String phase : Arrays.asList("after-done", "new-active")) {
        String mode = phase + ":" + wireType;
        tests.add(
            DynamicTest.dynamicTest(
                "Translation rejects old response " + mode, () -> failure(2, mode)));
      }
    }
    for (String kind : Arrays.asList("audio", "text", "input-transcript", "response-done")) {
      tests.add(
          DynamicTest.dynamicTest(
              "Translation rejects repeated event id " + kind, () -> failure(2, "repeat:" + kind)));
    }
    for (String boundary : Arrays.asList("excessive-header", "excessive-length", "wrong-format")) {
      tests.add(
          DynamicTest.dynamicTest(
              "shared WAV helper rejects " + boundary, () -> invalidInput(boundary)));
    }
    tests.add(
        DynamicTest.dynamicTest("shared WAV helper allows longer ASR input", () -> longerInput()));
    return tests.stream();
  }

  private void success(int model, String mode) throws Exception {
    try (MockWebServer server = new MockWebServer();
        Fixture fixture = new Fixture(model, mode)) {
      server.enqueue(new MockResponse().withWebSocketUpgrade(fixture));
      server.start();
      Path work = Files.createTempDirectory(temp, EXAMPLES[model]);
      Path output = work.resolve("output.wav");
      Child child = run(server, model, work, output, true, mode);
      // Against the old positional-incompatible mains this is an assertion RED, not a javac error.
      assertTrue(Files.exists(output), "new WAV-only positional contract must produce output.wav");
      assertEquals(0, child.exit, child.log);
      try (AudioInputStream audio = AudioSystem.getAudioInputStream(output.toFile())) {
        assertEquals(24000, (int) audio.getFormat().getSampleRate());
        assertEquals(1, audio.getFormat().getChannels());
        assertEquals(16, audio.getFormat().getSampleSizeInBits());
        assertArrayEquals(
            "during-upload".equals(mode) ? new byte[] {9, 0, 11, 0, 22, 0, 33, 0, 44, 0} : PCM,
            readBytes(audio),
            "raw deltas must be wrapped exactly once, including queued early segments");
      }
      String transcript =
          new String(Files.readAllBytes(Paths.get(output + ".txt")), StandardCharsets.UTF_8);
      assertTrue(transcript.contains(OUTPUT_TEXT));
      assertEquals(1, occurrences(transcript, OUTPUT_TEXT), "delta + done must not duplicate text");
      if (model >= 2) assertTrue(transcript.contains(INPUT_TEXT));
      if ("during-upload".equals(mode)) assertTrue(transcript.contains("early translation"));
      JsonNode stats = JSON.readTree(Files.readAllBytes(Paths.get(output + ".usage.json")));
      assertEquals(MODELS[model], stats.path("model").asText());
      assertEquals("request-final", stats.path("request_id").asText());
      assertTrue(stats.path("task_id").isNull(), "realtime has no task protocol id");
      JsonNode usage = stats.path("usage");
      if ("missing-usage".equals(mode)) {
        assertTrue(usage.isNull(), "do not manufacture zero counters when usage was not reported");
        assertFalse(stats.path("usage_available").asBoolean());
      } else if ("zero-usage".equals(mode)) {
        assertTrue(stats.path("usage_available").asBoolean());
        assertEquals(0, usage.path("input_tokens").asInt(-1));
        assertEquals(0, usage.path("output_tokens").asInt(-1));
        assertEquals(0, usage.path("total_tokens").asInt(-1));
      } else if ("partial-usage".equals(mode)) {
        assertEquals(JSON.readTree("{\"input_tokens\":7,\"seconds\":2.5}"), usage);
      } else if ("extras-only-usage".equals(mode)) {
        assertEquals(JSON.readTree("{\"seconds\":2.5}"), usage);
      } else {
        assertEquals(7, usage.path("input_tokens").asInt());
        assertEquals(5, usage.path("output_tokens").asInt());
        assertEquals(
            12, usage.path("total_tokens").asInt(), "retain latest nonempty snapshot, never sum");
        assertTrue(usage.toString().contains("seconds"), "retain model-specific Usage extras");
        assertTrue(usage.toString().contains("2.5"));
      }
      assertTrue(fixture.closed.await(5, TimeUnit.SECONDS), "session socket leaked");
      assertNull(fixture.failure.get());
      assertEquals(1, server.getRequestCount(), "factory already connects; no second handshake");
      RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
      assertNotNull(request);
      assertEquals("Bearer sk-test-private-key", request.getHeader("Authorization"));
      assertEquals(MODELS[model], request.getRequestUrl().queryParameter("model"));
      verifyFrames(fixture);
      assertSafe(child.log);
      if ("completed".equals(mode) || "late-completed".equals(mode)) {
        assertTrue(child.log.contains("code=ResponseCompleted"));
        assertTrue(fixture.completedNanos != 0);
        assertTrue(
            fixture.closeNanos - fixture.completedNanos >= TimeUnit.MILLISECONDS.toNanos(2800));
      }
    }
  }

  private void failure(int model, String mode) throws Exception {
    try (MockWebServer server = new MockWebServer();
        Fixture fixture = new Fixture(model, mode)) {
      server.enqueue(new MockResponse().withWebSocketUpgrade(fixture));
      server.start();
      Path work = Files.createTempDirectory(temp, "failure");
      Path output = work.resolve("output.wav");
      Child child = run(server, model, work, output);
      assertNotEquals(0, child.exit, "server errors/truncation must not become success");
      assertFalse(Files.exists(output), "failed reply must not be published");
      assertFalse(Files.exists(Paths.get(output + ".usage.json")));
      assertTrue(child.log.contains("code="), "safe diagnostic required");
      assertSafe(child.log);
      assertTrue(fixture.closed.await(5, TimeUnit.SECONDS), "error path leaked socket");
      assertNull(fixture.failure.get());
      if (mode.endsWith("error")) assertTrue(child.log.contains("code=ExampleServerError"));
      if ("update-error".equals(mode) || "no-update".equals(mode)) {
        assertEquals(model == 3 ? 2 : 1, fixture.frames.size(), "upload before update ack/error");
        if (model == 3) assertEquals("session.close", fixture.frames.get(1).path("type").asText());
      }
    }
  }

  private void existingOutput(int model) throws Exception {
    for (String suffix : Arrays.asList("", ".usage.json", ".txt")) {
      try (MockWebServer server = new MockWebServer()) {
        server.start();
        Path work = Files.createTempDirectory(temp, "existing");
        Path output = work.resolve("output.wav");
        Path existing = Paths.get(output + suffix);
        Files.write(existing, new byte[] {73});
        Child child = run(server, model, work, output);
        assertNotEquals(0, child.exit);
        assertArrayEquals(new byte[] {73}, Files.readAllBytes(existing));
        assertEquals(0, server.getRequestCount());
        assertSafe(child.log);
      }
    }
  }

  private void missingKey(int model) throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.start();
      Path work = Files.createTempDirectory(temp, "missing-key");
      Child child = run(server, model, work, work.resolve("output.wav"), false);
      assertNotEquals(0, child.exit);
      assertEquals(0, server.getRequestCount());
      assertTrue(child.log.contains("code="));
      assertFalse(child.log.contains("https://"), "missing-key guidance must not leak URLs");
      assertSafe(child.log);
    }
  }

  private void absentEnvironment(int model, String mode) throws Exception {
    try (MockWebServer server = new MockWebServer();
        Fixture fixture = new Fixture(model, "ok")) {
      server.enqueue(new MockResponse().withWebSocketUpgrade(fixture));
      server.start();
      Path work = Files.createTempDirectory(temp, "no-env");
      Path output = work.resolve("output.wav");
      Child child = run(server, model, work, output, false, mode);
      assertNotEquals(0, child.exit);
      assertFalse(Files.exists(output));
      assertEquals(0, server.getRequestCount());
      assertSafe(child.log);
    }
  }

  private void invalidInput(String mode) throws Exception {
    Path input = temp.resolve(mode + ".wav");
    try (AudioInputStream audio =
        new AudioInputStream(
            new ByteArrayInputStream(new byte[6400]),
            new AudioFormat(16000, 16, "wrong-format".equals(mode) ? 2 : 1, true, false),
            "wrong-format".equals(mode) ? 1600 : 3200)) {
      AudioSystem.write(audio, AudioFileFormat.Type.WAVE, input.toFile());
    }
    if ("excessive-header".equals(mode)) {
      try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(input.toFile(), "rw")) {
        file.seek(40);
        file.write(new byte[] {(byte) 0xfe, (byte) 0xff, (byte) 0xff, 0x7f});
      }
    } else if ("excessive-length".equals(mode)) {
      try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(input.toFile(), "rw")) {
        file.setLength(32L * 1024 * 1024 + 1);
      }
    }
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> com.alibaba.dashscope.examples.atomic.audio.AudioCommon.readWav(input, 16000));
  }

  private void longerInput() throws Exception {
    Path input = temp.resolve("longer.wav");
    byte[] pcm = new byte[21 * 32000];
    try (AudioInputStream audio =
        new AudioInputStream(
            new ByteArrayInputStream(pcm),
            new AudioFormat(16000, 16, 1, true, false),
            pcm.length / 2)) {
      AudioSystem.write(audio, AudioFileFormat.Type.WAVE, input.toFile());
    }
    assertEquals(
        pcm.length,
        com.alibaba.dashscope.examples.atomic.audio.AudioCommon.readWav(input, 16000).pcm.length);
  }

  private void forbiddenHandshake(int model) throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(
          new MockResponse()
              .setResponseCode(403)
              .setBody(SECRET)
              .addHeader("x-request-id", "request-forbidden"));
      server.start();
      Path work = Files.createTempDirectory(temp, "forbidden");
      Path output = work.resolve("output.wav");
      Child child = run(server, model, work, output);
      assertNotEquals(0, child.exit);
      assertFalse(Files.exists(output));
      assertEquals(1, server.getRequestCount());
      assertTrue(child.log.contains("statusCode=403"));
      assertTrue(child.log.contains("requestId=request-forbidden"));
      assertSafe(child.log);
    }
  }

  private void verifyFrames(Fixture fixture) throws Exception {
    verifyFrames(fixture, false);
  }

  private void verifyFrames(Fixture fixture, boolean omniFinish) throws Exception {
    List<JsonNode> frames = fixture.frames;
    assertFalse(frames.isEmpty());
    JsonNode session = frames.get(0).path("session");
    assertEquals("session.update", frames.get(0).path("type").asText());
    int model = fixture.model;
    if (model == 1 || model == 3) {
      assertEquals("pcm", session.path("input_audio_format").asText());
      assertEquals("pcm", session.path("output_audio_format").asText());
      assertFalse(session.has("audio"));
    } else {
      assertEquals("pcm", session.path("audio").path("input").path("format").path("type").asText());
      assertEquals(
          16000, session.path("audio").path("input").path("format").path("sample_rate").asInt());
      assertEquals(
          24000, session.path("audio").path("output").path("format").path("sample_rate").asInt());
      assertFalse(session.has("input_audio_format"));
    }
    if (model < 2) {
      assertTrue(session.path("turn_detection").isNull());
      assertEquals(
          model == 0 ? "longanlingxin" : "longanqian_v3.1",
          model == 0
              ? session.path("audio").path("output").path("voice").asText()
              : session.path("voice").asText());
      assertFalse(session.path("instructions").asText().isEmpty());
    } else if (model == 2) {
      assertFalse(session.has("modalities"));
      assertEquals(JSON.readTree("[\"text\",\"audio\"]"), session.path("output_modalities"));
      assertEquals("en", session.path("translation").path("language").asText());
      assertEquals(
          "speaker_detection",
          session.path("audio").path("input").path("turn_detection").path("type").asText());
    } else {
      assertEquals("qwen-audio-4.0-realtime-preview", session.path("model").asText());
      assertEquals("duplex", session.path("turn_detection").path("type").asText());
      assertEquals("responses", session.path("delegation").path("type").asText());
      JsonNode backend = session.path("delegation").path("responses");
      assertEquals("qwen4-max", backend.path("model").asText());
      assertFalse(backend.path("instructions").asText().isEmpty());
      assertEquals(JSON.readTree("[]"), backend.path("tools"));
      assertFalse(session.has("context"));
    }
    int appendCount = model == 3 ? 7 : 2;
    for (int i = 1; i <= appendCount; i++) {
      assertEquals(
          model == 3 ? "session.input_audio.append" : "input_audio_buffer.append",
          frames.get(i).path("type").asText());
      byte[] actual = Base64.getDecoder().decode(frames.get(i).path("audio").asText());
      assertEquals(3200, actual.length);
      assertArrayEquals(
          i <= 2 ? Arrays.copyOfRange(inputPcm(6400), (i - 1) * 3200, i * 3200) : new byte[3200],
          actual);
    }
    if (model < 2) {
      assertEquals("input_audio_buffer.commit", frames.get(3).path("type").asText());
      assertEquals("response.create", frames.get(4).path("type").asText());
      assertEquals(omniFinish ? 6 : 5, frames.size());
      if (omniFinish) assertEquals("session.finish", frames.get(5).path("type").asText());
      if (model == 1) assertEquals(JSON.readTree("{}"), frames.get(4).path("response"));
    } else if (model == 2) {
      assertEquals("session.finish", frames.get(3).path("type").asText());
      assertEquals(4, frames.size());
    } else {
      assertEquals(9, frames.size(), "Live has no invented commit/done request");
      assertEquals("session.close", frames.get(8).path("type").asText());
      assertFalse(frames.get(8).path("event_id").asText().isEmpty());
    }
  }

  private Child run(MockWebServer server, int model, Path work, Path output) throws Exception {
    return run(server, model, work, output, true);
  }

  private Child run(MockWebServer server, int model, Path work, Path output, boolean withKey)
      throws Exception {
    return run(server, model, work, output, withKey, "ok");
  }

  private Child run(
      MockWebServer server, int model, Path work, Path output, boolean withKey, String mode)
      throws Exception {
    Path input = work.resolve("input.wav");
    byte[] inputPcm = inputPcm(6400);
    try (AudioInputStream audio =
        new AudioInputStream(
            new ByteArrayInputStream(inputPcm),
            new AudioFormat(16000, 16, 1, true, false),
            inputPcm.length / 2)) {
      AudioSystem.write(audio, AudioFileFormat.Type.WAVE, input.toFile());
    }
    List<String> command =
        new ArrayList<>(
            Arrays.asList(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "-Duser.home=" + work,
                "-Ddashscope.api.key="
                    + ("property-conflict".equals(mode)
                            || "property".equals(mode)
                            || "blank-property".equals(mode)
                        ? "sk-property-conflict"
                        : withKey ? "sk-test-private-key" : ""),
                "-Ddashscope.base.url=" + server.url("/"),
                "-Ddashscope.ws.base.url=" + server.url("/api-ws/v1/inference"),
                "com.alibaba.dashscope.examples.atomic.audio." + EXAMPLES[model],
                input.toString(),
                output.toString(),
                "--no-play"));
    ProcessBuilder builder =
        new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true);
    Map<String, String> env = builder.environment();
    env.keySet().removeIf(key -> key.startsWith("DASHSCOPE_") || key.equals("AGENTSTUDIO_URL"));
    if (withKey) env.put("DASHSCOPE_API_KEY", "sk-test-private-key");
    else if ("blank-property".equals(mode)) env.put("DASHSCOPE_API_KEY", "  ");
    env.put("DASHSCOPE_CONFIG", work.resolve("missing-config.toml").toString());
    env.put("DASHSCOPE_WORKSPACE", "private-workspace");
    Process process = builder.start();
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    Thread pump =
        new Thread(
            () -> {
              try {
                byte[] bytes = readBytes(process.getInputStream());
                captured.write(bytes, 0, bytes.length);
              } catch (Exception ignored) {
                /* process timeout is asserted below */
              }
            });
    pump.setDaemon(true);
    pump.start();
    try {
      assertTrue(
          process.waitFor(40, TimeUnit.SECONDS), "child must finish within receiver deadline");
      pump.join(5000);
      assertFalse(pump.isAlive());
      return new Child(process.exitValue(), captured.toString("UTF-8"));
    } finally {
      if (process.isAlive()) process.destroyForcibly();
      process.waitFor(5, TimeUnit.SECONDS);
      pump.join(5000);
    }
  }

  private static byte[] inputPcm(int length) {
    byte[] bytes = new byte[length];
    for (int i = 0; i < length; i += 2) bytes[i] = (byte) (i / 2 % 97 + 1);
    return bytes;
  }

  private static byte[] readBytes(java.io.InputStream in) throws java.io.IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[4096];
    int n;
    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    return out.toByteArray();
  }

  private static int occurrences(String text, String needle) {
    return (text.length() - text.replace(needle, "").length()) / needle.length();
  }

  private static void assertSafe(String log) {
    for (String secret :
        Arrays.asList(
            SECRET,
            INPUT_TEXT,
            OUTPUT_TEXT,
            "sk-test-private-key",
            "https://private.invalid",
            "private-workspace",
            Base64.getEncoder().encodeToString(PCM))) {
      assertFalse(log.contains(secret), "sensitive payload leaked");
    }
    for (String line : log.split("\\R")) {
      assertTrue(
          line.matches(
              "(?:code|statusCode|requestId|taskId)=[A-Za-z0-9_.-]{1,128}"
                  + "(?: (?:code|statusCode|requestId|taskId)=[A-Za-z0-9_.-]{1,128})*"),
          "only sanitized diagnostic fields may be logged");
    }
    assertFalse(log.contains("\tat "), "no stack traces");
    assertFalse(log.contains("Exception:"), "no raw exception messages");
  }

  private static final class Child {
    final int exit;
    final String log;

    Child(int exit, String log) {
      this.exit = exit;
      this.log = log;
    }
  }

  private static final class Fixture extends WebSocketListener implements AutoCloseable {
    final int model;
    final String mode;
    final List<JsonNode> frames = Collections.synchronizedList(new ArrayList<>());
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<Throwable> failure = new AtomicReference<>();
    final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    volatile boolean acknowledged;
    volatile long replyNanos;
    volatile long completedNanos;
    volatile long closeNanos;
    int appends;

    Fixture(int model, String mode) {
      this.model = model;
      this.mode = mode;
    }

    @Override
    public void onOpen(WebSocket socket, Response response) {
      socket.send("{\"type\":\"session.created\",\"session\":{\"id\":\"session-test\"}}");
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = JSON.readTree(text);
        frames.add(frame);
        String type = frame.path("type").asText();
        if ("session.update".equals(type)) {
          if ("no-update".equals(mode)) return;
          scheduler.schedule(
              () -> {
                if ("update-error".equals(mode)) error(socket);
                else {
                  acknowledged = true;
                  socket.send("{\"type\":\"session.updated\"}");
                }
              },
              80,
              TimeUnit.MILLISECONDS);
        } else if (model == 3 && "session.close".equals(type)) {
          socket.send("{\"type\":\"session.closed\",\"reason\":\"close_requested\"}");
        } else {
          assertTrue(acknowledged, "client uploaded before session.updated");
          if (type.endsWith(".append")) {
            appends++;
            if (model == 2 && appends == 1 && "during-upload".equals(mode)) {
              socket.send(
                  "{\"type\":\"response.created\",\"response\":{\"id\":\"early-segment\"}}");
              socket.send(
                  "{\"type\":\"response.audio.delta\",\"response_id\":\"early-segment\",\"delta\":\"CQA=\"}");
              socket.send(
                  "{\"type\":\"response.text.done\",\"response_id\":\"early-segment\",\"text\":\"early"
                      + " translation\"}");
              socket.send(
                  "{\"type\":\"response.done\",\"response\":{\"id\":\"early-segment\",\"status\":\"completed\",\"usage\":{\"total_tokens\":99}}}");
            }
            if (model == 3 && appends == 7) reply(socket);
          } else if (model == 0 && "session.finish".equals(type)) {
            socket.send("{\"type\":\"session.finished\"}");
          } else if ("response.create".equals(type) || "session.finish".equals(type)) reply(socket);
        }
      } catch (Throwable error) {
        failure.compareAndSet(null, error);
        socket.close(1011, "fixture protocol failure");
      }
    }

    private void reply(WebSocket socket) {
      replyNanos = System.nanoTime();
      if ("key-code".equals(mode) || "key-request-id".equals(mode)) {
        ObjectNode event = JSON.createObjectNode().put("type", "error");
        if ("key-request-id".equals(mode)) event.put("request_id", "prefix-sk-test-private-key");
        event
            .putObject("error")
            .put("code", "key-code".equals(mode) ? "sk-test-private-key" : "ExampleServerError")
            .put("message", SECRET);
        socket.send(event.toString());
        return;
      }
      if ("reply-error".equals(mode)) {
        error(socket);
        return;
      }
      if ("disconnect".equals(mode)) {
        socket.close(1000, "private disconnect message");
        return;
      }
      if (model == 2 && (mode.contains(":") || mode.startsWith("repeat"))) {
        protocolViolation(socket);
        return;
      }
      if (model == 3) {
        sendText(socket, "session.input_transcript.delta", INPUT_TEXT);
        sendText(socket, "session.output_transcript.delta", OUTPUT_TEXT);
        audio(socket, "session.output_audio.delta");
        if (!"missing-usage".equals(mode)) {
          usage(socket, 1, 1, 2);
          usage(socket, 7, 5, 12);
        }
        if ("zero-usage".equals(mode)) {
          socket.send(
              "{\"type\":\"session.usage.updated\",\"usage\":{\"input_tokens\":0,\"output_tokens\":0,\"total_tokens\":0}}");
        }
        if ("partial-usage".equals(mode) || "extras-only-usage".equals(mode)) {
          ObjectNode partial = JSON.createObjectNode().put("type", "session.usage.updated");
          partial.set("usage", finalUsage());
          socket.send(partial.toString());
        }
        socket.send(
            "{\"type\":\"session.usage.updated\",\"request_id\":\"request-final\",\"usage\":{}}");
        if ("late-error".equals(mode)) {
          completed(socket);
          scheduler.schedule(() -> error(socket), 100, TimeUnit.MILLISECONDS);
        } else if ("late-completed".equals(mode)) {
          scheduler.schedule(() -> completed(socket), 1500, TimeUnit.MILLISECONDS);
        } else {
          completed(socket);
          if (!"completed".equals(mode))
            socket.send("{\"type\":\"session.closed\",\"reason\":\"private close reason\"}");
        }
      } else {
        if ("replacement-response".equals(mode)) {
          socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"unrelated\"}}");
        }
        socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"response-test\"}}");
        if (mode.startsWith("wrong-")) {
          String kind = mode.substring("wrong-".length());
          if ("audio".equals(kind) || "text".equals(kind) || "transcript".equals(kind)) {
            socket.send(
                JSON.createObjectNode()
                    .put(
                        "type",
                        "audio".equals(kind)
                            ? "response.audio.delta"
                            : "text".equals(kind)
                                ? "response.text.delta"
                                : "response.audio_transcript.delta")
                    .put("response_id", "unrelated")
                    .put("delta", "audio".equals(kind) ? "CQA=" : "unrelated private transcript")
                    .toString());
          }
        }
        if (model == 2) {
          ObjectNode transcript =
              JSON.createObjectNode()
                  .put("type", "conversation.item.input_audio_transcription.completed")
                  .put("transcript", INPUT_TEXT);
          socket.send(transcript.toString());
        }
        if ("text-only".equals(mode)) {
          sendText(socket, "response.text.delta", "partial text");
          socket.send(
              JSON.createObjectNode()
                  .put("type", "response.text.done")
                  .put("response_id", "response-test")
                  .put("text", OUTPUT_TEXT)
                  .toString());
        } else {
          sendText(socket, "response.audio_transcript.delta", OUTPUT_TEXT);
          socket.send(
              JSON.createObjectNode()
                  .put("type", "response.audio_transcript.done")
                  .put("response_id", "response-test")
                  .put("transcript", OUTPUT_TEXT)
                  .toString());
        }
        audio(socket, "response.audio.delta");
        if (model != 2 && "late-error".equals(mode)) {
          error(socket);
          return;
        }
        ObjectNode done =
            JSON.createObjectNode().put("type", "response.done").put("request_id", "request-final");
        ObjectNode response =
            done.putObject("response")
                .put("id", "wrong-response".equals(mode) ? "unrelated" : "response-test");
        if (!"missing-status".equals(mode))
          response.put("status", "failed".equals(mode) ? "failed" : "completed");
        if (!"missing-usage".equals(mode)) {
          response
              .putObject("usage")
              .put("input_tokens", model == 2 ? 1 : 7)
              .put("output_tokens", model == 2 ? 1 : 5)
              .put("total_tokens", model == 2 ? 2 : 12)
              .put("seconds", 2.5);
        }
        if (model != 2 && "zero-usage".equals(mode)) {
          response
              .putObject("usage")
              .put("input_tokens", 0)
              .put("output_tokens", 0)
              .put("total_tokens", 0);
        }
        if ("partial-usage".equals(mode) || "extras-only-usage".equals(mode))
          response.set("usage", finalUsage());
        socket.send(done.toString());
        if (model == 2) {
          if ("late-error".equals(mode)) {
            error(socket);
            return;
          }
          socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"late-segment\"}}");
          if (!"empty".equals(mode) && !"odd".equals(mode)) {
            socket.send(
                JSON.createObjectNode()
                    .put("type", "response.audio.delta")
                    .put("response_id", "late-segment")
                    .put(
                        "delta",
                        Base64.getEncoder().encodeToString(Arrays.copyOfRange(PCM, 4, PCM.length)))
                    .toString());
          }
          ObjectNode late = JSON.createObjectNode().put("type", "response.done");
          ObjectNode lateResponse =
              late.putObject("response").put("id", "late-segment").put("status", "completed");
          if (!"missing-usage".equals(mode)) {
            lateResponse
                .putObject("usage")
                .put("input_tokens", 7)
                .put("output_tokens", 5)
                .put("total_tokens", 12)
                .put("seconds", 2.5);
          }
          if ("zero-usage".equals(mode)) {
            lateResponse
                .putObject("usage")
                .put("input_tokens", 0)
                .put("output_tokens", 0)
                .put("total_tokens", 0);
          }
          if ("partial-usage".equals(mode) || "extras-only-usage".equals(mode))
            lateResponse.set("usage", finalUsage());
          socket.send(late.toString());
          socket.send(
              "{\"type\":\"response.created\",\"response\":{\"id\":\"empty-usage-segment\"}}");
          socket.send(
              "{\"type\":\"response.done\",\"response\":{\"id\":\"empty-usage-segment\",\"status\":\"completed\",\"usage\":{}}}");
          socket.send("{\"type\":\"session.finished\"}");
        }
      }
    }

    private void completed(WebSocket socket) {
      completedNanos = System.nanoTime();
      socket.send(
          "{\"type\":\"response.event\",\"event\":{\"type\":\"response.completed\","
              + "\"response\":{\"id\":\"resp-live\"}}}");
    }

    private ObjectNode finalUsage() {
      ObjectNode usage = JSON.createObjectNode().put("seconds", 2.5);
      if ("partial-usage".equals(mode)) usage.put("input_tokens", 7);
      return usage;
    }

    private void protocolViolation(WebSocket socket) {
      socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"response-test\"}}");
      ObjectNode event =
          JSON.createObjectNode()
              .put("event_id", "event-repeat")
              .put("response_id", "response-test");
      String kind = mode.substring(mode.indexOf(':') + 1);
      if (mode.startsWith("repeat:")) {
        if (!"audio".equals(kind)) audio(socket, "response.audio.delta");
        if ("audio".equals(kind))
          event
              .put("type", "response.audio.delta")
              .put("delta", Base64.getEncoder().encodeToString(PCM));
        else if ("text".equals(kind))
          event.put("type", "response.text.delta").put("delta", OUTPUT_TEXT);
        else if ("input-transcript".equals(kind))
          event
              .put("type", "conversation.item.input_audio_transcription.completed")
              .put("transcript", INPUT_TEXT);
        else {
          event.put("type", "response.done");
          event.putObject("response").put("id", "response-test").put("status", "completed");
        }
        socket.send(event.toString());
        socket.send(event.toString());
        if (!"response-done".equals(kind))
          socket.send(
              "{\"type\":\"response.done\",\"response\":{\"id\":\"response-test\",\"status\":\"completed\"}}");
      } else {
        audio(socket, "response.audio.delta");
        socket.send(
            "{\"type\":\"response.done\",\"response\":{\"id\":\"response-test\",\"status\":\"completed\"}}");
        if (mode.startsWith("new-active:"))
          socket.send("{\"type\":\"response.created\",\"response\":{\"id\":\"new-response\"}}");
        event
            .put("type", kind)
            .put("delta", Base64.getEncoder().encodeToString(PCM))
            .put("text", OUTPUT_TEXT)
            .put("transcript", OUTPUT_TEXT);
        socket.send(event.toString());
        if (mode.startsWith("new-active:"))
          socket.send(
              "{\"type\":\"response.done\",\"response\":{\"id\":\"new-response\",\"status\":\"completed\"}}");
      }
      socket.send("{\"type\":\"session.finished\"}");
    }

    private void audio(WebSocket socket, String type) {
      if ("empty".equals(mode)) return;
      byte[] bytes = "odd".equals(mode) ? new byte[] {11, 0, 22} : PCM;
      // Two raw deltas exercise concatenation, not prebuilt WAV fixtures.
      int split = "odd".equals(mode) ? 2 : 4;
      socket.send(
          JSON.createObjectNode()
              .put("type", type)
              .put("response_id", "response-test")
              .put("delta", Base64.getEncoder().encodeToString(Arrays.copyOfRange(bytes, 0, split)))
              .toString());
      if (model != 2 || "odd".equals(mode)) {
        socket.send(
            JSON.createObjectNode()
                .put("type", type)
                .put("response_id", "response-test")
                .put(
                    "delta",
                    Base64.getEncoder()
                        .encodeToString(Arrays.copyOfRange(bytes, split, bytes.length)))
                .toString());
      }
    }

    private static void sendText(WebSocket socket, String type, String text) {
      socket.send(
          JSON.createObjectNode()
              .put("type", type)
              .put("response_id", "response-test")
              .put("delta", text)
              .toString());
    }

    private static void usage(WebSocket socket, int input, int output, int total) {
      ObjectNode event = JSON.createObjectNode().put("type", "session.usage.updated");
      event
          .putObject("usage")
          .put("input_tokens", input)
          .put("output_tokens", output)
          .put("total_tokens", total)
          .put("seconds", 2.5);
      socket.send(event.toString());
    }

    private static void error(WebSocket socket) {
      ObjectNode event = JSON.createObjectNode().put("type", "error");
      event.putObject("error").put("code", "ExampleServerError").put("message", SECRET);
      socket.send(event.toString());
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      closeNanos = System.nanoTime();
      socket.close(code, "fixture closed");
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket socket, Throwable error, Response response) {
      closed.countDown();
    }

    @Override
    public void close() throws Exception {
      scheduler.shutdownNow();
      assertTrue(scheduler.awaitTermination(5, TimeUnit.SECONDS));
    }
  }
}
