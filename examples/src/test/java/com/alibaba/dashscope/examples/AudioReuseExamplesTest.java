// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.ByteString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Private, reactive task-protocol fixtures; exercises the actual mains in isolated JVMs. */
class AudioReuseExamplesTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PKG = "com.alibaba.dashscope.examples.atomic.audio.";
  private static final String SECRET_TEXT = "private-transcript-and-input-6f274";
  private static final String SECRET_MESSAGE =
      "private-server-message-https://secret.example/audio";
  private static final String SECRET_KEY = "private-api-key-17f274";
  private static final byte[] INPUT_PCM = new byte[6400];
  @TempDir Path sandbox;

  // Catch reconnecting, wrong model/action/voice, summed or stale usage, missing artifacts,
  // unconsumed binary frames, and sessions closed before the task finishes.
  @Test
  void asrReusesOneSocketForThreeIndependentTasksWithExactLatestUsage() throws Exception {
    success(true, false);
  }

  @Test
  void ttsReusesOneSocketForThreeIndependentTasksWithExactLatestUsage() throws Exception {
    success(false, false);
  }

  @Test
  void asrDoesNotInventMissingUsage() throws Exception {
    success(true, true);
  }

  @Test
  void ttsDoesNotInventMissingUsage() throws Exception {
    success(false, true);
  }

  @Test
  void asrSecondTaskFailureClosesConnectionWithoutLeakingContent() throws Exception {
    failure(true);
  }

  @Test
  void ttsSecondTaskFailureClosesConnectionWithoutLeakingContent() throws Exception {
    failure(false);
  }

  @Test
  void asrRejectsExistingDirectoryBeforeConnecting() throws Exception {
    overwrite(true);
  }

  @Test
  void ttsRejectsExistingDirectoryBeforeConnecting() throws Exception {
    overwrite(false);
  }

  @Test
  void fiveTasksTtsReusesOneSocketForFiveTasksWithUsageSidecars() throws Exception {
    success(false, false, true);
  }

  @Test
  void fiveTasksTtsDoesNotInventMissingUsage() throws Exception {
    success(false, true, true);
  }

  @Test
  void fiveTasksTtsFailureStopsReuseWithoutLeakingContent() throws Exception {
    failure(false, true);
  }

  @Test
  void fiveTaskTtsRejectsExistingDirectoryBeforeConnecting() throws Exception {
    overwrite(false, true);
  }

  @Test
  void fiveTasksRequiresEnvironmentKeyEvenWhenPropertyCredentialExists() throws Exception {
    Peer peer = new Peer(false, false, false, true);
    try (MockWebServer server = server(peer)) {
      Path output = sandbox.resolve("output");
      Child child = run(server, false, output, true, null);
      assertNotEquals(0, child.exit, child.log);
      assertEquals(0, server.getRequestCount());
      assertFalse(Files.exists(output));
      assertTrue(child.log.contains("code=MISSING_API_KEY"), child.log);
      assertSafe(child.log);
    }
  }

  private void success(boolean asr, boolean missingUsage) throws Exception {
    success(asr, missingUsage, false);
  }

  private void success(boolean asr, boolean missingUsage, boolean fiveTasks) throws Exception {
    Peer peer = new Peer(asr, false, missingUsage, fiveTasks);
    try (MockWebServer server = server(peer)) {
      Path output = sandbox.resolve("output");
      Child child = run(server, asr, output, fiveTasks, SECRET_KEY);
      assertEquals(0, child.exit, child.log);
      assertProtocol(server, peer, fiveTasks ? 5 : 3);
      assertArtifacts(output, peer, asr, fiveTasks ? 5 : 3, missingUsage);
      assertSafe(child.log);
      assertTrue(
          child.log.trim().isEmpty(), "Successful task callbacks must not log payloads or events");
    }
  }

  private void failure(boolean asr) throws Exception {
    failure(asr, false);
  }

  private void failure(boolean asr, boolean fiveTasks) throws Exception {
    Peer peer = new Peer(asr, true, false, fiveTasks);
    try (MockWebServer server = server(peer)) {
      Path output = sandbox.resolve("output");
      Child child = run(server, asr, output, fiveTasks, SECRET_KEY);
      assertNotEquals(0, child.exit, child.log);
      assertProtocol(server, peer, 2);
      assertArtifacts(output, peer, asr, 1, false);
      assertSafe(child.log);
      assertTrue(child.log.contains("code="), child.log);
      assertFalse(child.log.contains("event="), child.log);
    }
  }

  private void overwrite(boolean asr) throws Exception {
    overwrite(asr, false);
  }

  private void overwrite(boolean asr, boolean fiveTasks) throws Exception {
    Peer peer = new Peer(asr, false, false, fiveTasks);
    try (MockWebServer server = server(peer)) {
      Path output = Files.createDirectory(sandbox.resolve("output"));
      Path sentinel = output.resolve("keep.txt");
      Files.write(sentinel, "unchanged".getBytes(StandardCharsets.UTF_8));
      Child child = run(server, asr, output, fiveTasks, SECRET_KEY);
      assertNotEquals(0, child.exit, child.log);
      assertTrue(child.log.contains("code=OUTPUT_EXISTS"), child.log);
      assertEquals(0, server.getRequestCount());
      assertEquals("unchanged", new String(Files.readAllBytes(sentinel), StandardCharsets.UTF_8));
      try (Stream<Path> files = Files.list(output)) {
        assertEquals(1L, files.count());
      }
      assertSafe(child.log);
    }
  }

  private static void assertProtocol(MockWebServer server, Peer peer, int rounds) throws Exception {
    assertTrue(peer.closed.await(5, TimeUnit.SECONDS), "physical socket was not released");
    assertNull(peer.failure.get(), "fixture rejected client protocol: " + peer.failure.get());
    assertEquals(1, server.getRequestCount(), "must use exactly one physical WebSocket");
    assertEquals(rounds, peer.ids.size());
    assertEquals(rounds, new HashSet<>(peer.ids).size(), "every task needs a new id");
    assertEquals(rounds, peer.inputs.size());
    for (int i = 0; i < rounds; i++) {
      String id = peer.ids.get(i);
      List<String> actions = peer.actions.get(id);
      if (peer.asr) {
        assertEquals(Arrays.asList("run-task", "finish-task"), actions);
        assertArrayEquals(INPUT_PCM, peer.inputs.get(id).toByteArray());
        assertEquals(2, peer.audioTimes.get(id).size());
        long interval = peer.audioTimes.get(id).get(1) - peer.audioTimes.get(id).get(0);
        assertTrue(interval >= TimeUnit.MILLISECONDS.toNanos(50), "PCM must be paced");
      } else {
        assertEquals(Arrays.asList("run-task", "continue-task", "finish-task"), actions);
        assertEquals(
            peer.fiveTasks ? "第" + (i + 1) + "次。" + SECRET_TEXT : SECRET_TEXT,
            new String(peer.inputs.get(id).toByteArray(), StandardCharsets.UTF_8));
      }
    }
  }

  private static void assertArtifacts(
      Path output, Peer peer, boolean asr, int count, boolean missingUsage) throws Exception {
    List<String> expectedNames = new ArrayList<>();
    for (int i = 1; i <= count; i++) {
      String stem = String.format("%s-%02d", asr ? "asr" : "tts", i);
      Path artifact = output.resolve(stem + (asr ? ".txt" : ".wav"));
      expectedNames.add(artifact.getFileName().toString());
      expectedNames.add(artifact.getFileName() + ".usage.json");
      if (asr) {
        assertEquals(
            SECRET_TEXT + "-" + i + "\n",
            new String(Files.readAllBytes(artifact), StandardCharsets.UTF_8));
      } else {
        try (AudioInputStream audio = AudioSystem.getAudioInputStream(artifact.toFile())) {
          assertEquals(24000.0f, audio.getFormat().getSampleRate());
          assertEquals(16, audio.getFormat().getSampleSizeInBits());
          assertEquals(1, audio.getFormat().getChannels());
          assertArrayEquals(pcm(i), readAll(audio));
        }
      }
      JsonNode stats =
          JSON.readTree(
              Files.readAllBytes(artifact.resolveSibling(artifact.getFileName() + ".usage.json")));
      assertEquals(peer.model(), stats.path("model").asText());
      assertEquals(peer.ids.get(i - 1), stats.path("task_id").asText());
      assertEquals("request-" + i + "-finish", stats.path("request_id").asText());
      assertEquals(!missingUsage, stats.path("usage_available").asBoolean());
      assertTrue(stats.has("usage"));
      if (missingUsage) {
        assertTrue(stats.get("usage").isNull());
      } else {
        // Counters and service-specific extras must reflect the LAST actual usage, not a sum.
        JsonNode usage = stats.get("usage");
        ObjectNode actual = ((ObjectNode) usage).deepCopy();
        JsonNode extra = actual.remove("extra");
        if (extra != null && extra.isObject()) {
          extra.fields().forEachRemaining(e -> actual.set(e.getKey(), e.getValue()));
        }
        assertEquals(latestUsage(i), actual);
      }
    }
    try (Stream<Path> files = Files.list(output)) {
      assertEquals(
          new HashSet<>(expectedNames),
          files.map(p -> p.getFileName().toString()).collect(Collectors.toSet()));
    }
  }

  private Child run(MockWebServer server, boolean asr, Path output, boolean fiveTasks, String key)
      throws Exception {
    Path wav = sandbox.resolve("input.wav");
    try (AudioInputStream audio =
        new AudioInputStream(
            new ByteArrayInputStream(INPUT_PCM),
            new AudioFormat(16000, 16, 1, true, false),
            INPUT_PCM.length / 2)) {
      AudioSystem.write(audio, AudioFileFormat.Type.WAVE, wav.toFile());
    }
    List<String> command = new ArrayList<>();
    command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add("-Ddashscope.base.url=" + server.url("/"));
    command.add("-Ddashscope.ws.base.url=" + server.url("/ws"));
    if (key == null) command.add("-Ddashscope.api.key=" + SECRET_KEY);
    command.add(
        PKG
            + (fiveTasks
                ? "AudioConnectionReuse"
                : asr ? "AsrConnectionReuse" : "TtsConnectionReuse"));
    command.add(asr ? wav.toString() : SECRET_TEXT);
    command.add(output.toString());
    ProcessBuilder builder =
        new ProcessBuilder(command).directory(sandbox.toFile()).redirectErrorStream(true);
    builder
        .environment()
        .keySet()
        .removeIf(
            k ->
                k.startsWith("DASHSCOPE_")
                    || k.equals("AGENTSTUDIO_URL")
                    || k.equals("JAVA_TOOL_OPTIONS")
                    || k.equals("JDK_JAVA_OPTIONS")
                    || k.equals("_JAVA_OPTIONS"));
    if (key != null) builder.environment().put("DASHSCOPE_API_KEY", key);
    builder.environment().put("DASHSCOPE_CONFIG", "/nonexistent/dashscope-config.toml");
    Process process = builder.start();
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    AtomicReference<Throwable> pumpFailure = new AtomicReference<>();
    Thread pump =
        new Thread(
            () -> {
              try (InputStream in = process.getInputStream()) {
                byte[] buffer = new byte[4096];
                int n;
                while ((n = in.read(buffer)) != -1) captured.write(buffer, 0, n);
              } catch (Throwable e) {
                pumpFailure.set(e);
              }
            },
            "audio-reuse-child-output");
    pump.setDaemon(true);
    pump.start();
    try {
      assertTrue(process.waitFor(45, TimeUnit.SECONDS), "child did not terminate within bound");
      pump.join(5000);
      assertFalse(pump.isAlive(), "child output did not close");
      assertNull(pumpFailure.get());
      return new Child(
          process.exitValue(), new String(captured.toByteArray(), StandardCharsets.UTF_8));
    } finally {
      if (process.isAlive()) {
        process.destroyForcibly();
        process.waitFor(5, TimeUnit.SECONDS);
      }
    }
  }

  private static void assertSafe(String log) {
    assertFalse(log.contains(SECRET_TEXT), log);
    assertFalse(log.contains(SECRET_MESSAGE), log);
    assertFalse(log.contains(SECRET_KEY), log);
    assertFalse(log.contains("http://") || log.contains("https://"), log);
    assertFalse(log.contains("Exception") || log.contains("\tat "), log);
  }

  private static byte[] readAll(InputStream in) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[1024];
    int n;
    while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
    return out.toByteArray();
  }

  private static byte[] pcm(int round) {
    return new byte[] {(byte) round, 0, 2, 0, 3, 0, 4, 0};
  }

  private static ObjectNode latestUsage(int round) {
    ObjectNode usage = JSON.createObjectNode();
    usage.put("input_tokens", round * 11);
    usage.put("output_tokens", round * 3);
    usage.put("total_tokens", round * 14);
    usage.put("characters", round * 7);
    usage.putObject("billing").put("seconds", round * 0.25);
    return usage;
  }

  private static MockWebServer server(Peer peer) throws Exception {
    MockWebServer server = new MockWebServer();
    server.setDispatcher(
        new Dispatcher() {
          @Override
          public MockResponse dispatch(RecordedRequest request) {
            return new MockResponse().withWebSocketUpgrade(peer);
          }
        });
    server.start();
    return server;
  }

  private static final class Child {
    final int exit;
    final String log;

    Child(int exit, String log) {
      this.exit = exit;
      this.log = log;
    }
  }

  private static final class Peer extends WebSocketListener {
    final boolean asr;
    final boolean failSecond;
    final boolean missingUsage;
    final boolean fiveTasks;
    final CountDownLatch closed = new CountDownLatch(1);
    final AtomicReference<Throwable> failure = new AtomicReference<>();
    final List<String> ids = new ArrayList<>();
    final Map<String, List<String>> actions = new LinkedHashMap<>();
    final Map<String, ByteArrayOutputStream> inputs = new LinkedHashMap<>();
    final Map<String, List<Long>> audioTimes = new LinkedHashMap<>();
    String active;
    boolean sentInputResult;

    Peer(boolean asr, boolean failSecond, boolean missingUsage, boolean fiveTasks) {
      this.asr = asr;
      this.failSecond = failSecond;
      this.missingUsage = missingUsage;
      this.fiveTasks = fiveTasks;
    }

    String model() {
      return asr ? "qwen-audio-3.1-asr-flash-streaming" : "qwen-audio-3.1-tts-flash";
    }

    @Override
    public void onMessage(WebSocket socket, String text) {
      try {
        JsonNode frame = JSON.readTree(text);
        String id = frame.path("header").path("task_id").asText();
        String action = frame.path("header").path("action").asText();
        assertEquals("duplex", frame.path("header").path("streaming").asText());
        if ("run-task".equals(action)) {
          assertNull(active, "previous task must finish before next run-task");
          assertFalse(id.isEmpty());
          assertFalse(ids.contains(id));
          JsonNode payload = frame.path("payload");
          assertEquals(model(), payload.path("model").asText());
          assertEquals("audio", payload.path("task_group").asText());
          assertEquals(asr ? "asr" : "tts", payload.path("task").asText());
          assertEquals(
              asr ? "recognition" : "SpeechSynthesizer", payload.path("function").asText());
          assertEquals("pcm", payload.path("parameters").path("format").asText());
          assertEquals(asr ? 16000 : 24000, payload.path("parameters").path("sample_rate").asInt());
          if (!asr)
            assertEquals("longanhuan_v3.1", payload.path("parameters").path("voice").asText());
          ids.add(id);
          active = id;
          sentInputResult = false;
          actions.put(id, new ArrayList<>());
          inputs.put(id, new ByteArrayOutputStream());
          audioTimes.put(id, new ArrayList<>());
          socket.send(event("task-started", id, "start", null).toString());
        } else {
          assertEquals(active, id);
        }
        actions.get(id).add(action);
        if ("continue-task".equals(action)) {
          assertFalse(asr);
          String input = frame.path("payload").path("input").path("text").asText();
          byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
          inputs.get(id).write(bytes, 0, bytes.length);
          byte[] pcm = pcm(ids.size());
          // Binary is returned immediately on continue-task, not artificially after finish-task.
          socket.send(ByteString.of(Arrays.copyOfRange(pcm, 0, 4)));
          socket.send(ByteString.of(Arrays.copyOfRange(pcm, 4, 8)));
          emitInputResult(socket);
        } else if ("finish-task".equals(action)) {
          assertTrue(sentInputResult);
          if (failSecond && ids.size() == 2) {
            ObjectNode failed = event("task-failed", id, "failure", null);
            ((ObjectNode) failed.get("header"))
                .put("error_code", "InvalidParameter")
                .put("error_message", SECRET_MESSAGE);
            socket.send(failed.toString());
          } else {
            // Round 1 has a newer terminal usage; round 2 empty terminal usage;
            // round 3 absent terminal usage. All must keep exactly the latest actual counters.
            JsonNode terminalUsage =
                missingUsage || ids.size() >= 3
                    ? null
                    : ids.size() == 2 ? JSON.createObjectNode() : latestUsage(1);
            socket.send(event("task-finished", id, "finish", terminalUsage).toString());
          }
          active = null;
        } else {
          assertEquals("run-task", action);
        }
      } catch (Throwable e) {
        failure.compareAndSet(null, e);
        socket.close(1002, "protocol rejected");
      }
    }

    @Override
    public void onMessage(WebSocket socket, ByteString bytes) {
      try {
        assertTrue(asr);
        assertNotNull(active);
        byte[] data = bytes.toByteArray();
        inputs.get(active).write(data, 0, data.length);
        audioTimes.get(active).add(System.nanoTime());
        if (!sentInputResult) emitInputResult(socket);
      } catch (Throwable e) {
        failure.compareAndSet(null, e);
        socket.close(1002, "protocol rejected");
      }
    }

    private void emitInputResult(WebSocket socket) {
      sentInputResult = true;
      int round = ids.size();
      ObjectNode early =
          event("result-generated", active, "early", missingUsage ? null : latestUsage(9));
      if (asr)
        ((ObjectNode) early.get("payload"))
            .putObject("output")
            .putObject("sentence")
            .put("text", SECRET_TEXT + "-partial")
            .put("sentence_end", false);
      socket.send(early.toString());
      ObjectNode result =
          event(
              "result-generated",
              active,
              "result",
              missingUsage ? null : latestUsage(round == 1 ? 8 : round));
      if (asr)
        ((ObjectNode) result.get("payload"))
            .putObject("output")
            .putObject("sentence")
            .put("text", SECRET_TEXT + "-" + round)
            .put("sentence_end", true);
      socket.send(result.toString());
    }

    private ObjectNode event(String event, String id, String suffix, JsonNode usage) {
      ObjectNode frame = JSON.createObjectNode();
      frame
          .putObject("header")
          .put("event", event)
          .put("task_id", id)
          .put("request_id", "request-" + ids.size() + "-" + suffix);
      ObjectNode payload = frame.putObject("payload");
      if (usage != null) payload.set("usage", usage);
      return frame;
    }

    @Override
    public void onClosing(WebSocket socket, int code, String reason) {
      socket.close(code, null);
      closed.countDown();
    }

    @Override
    public void onClosed(WebSocket socket, int code, String reason) {
      closed.countDown();
    }

    @Override
    public void onFailure(WebSocket socket, Throwable error, Response response) {
      failure.compareAndSet(null, error);
      closed.countDown();
    }
  }
}
