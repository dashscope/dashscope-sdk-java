// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.errors.DashScopeException;
import com.alibaba.dashscope.types.common.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;

/** Local audio files, hardware access and sanitized diagnostics for the examples. */
public final class AudioCommon {
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Decoded 16-bit mono PCM plus its sample rate. */
  public static final class PcmAudio {
    public final byte[] pcm;
    public final int sampleRate;

    PcmAudio(byte[] pcm, int sampleRate) {
      this.pcm = pcm;
      this.sampleRate = sampleRate;
    }
  }

  private AudioCommon() {}

  static final class ExampleFailure extends RuntimeException {
    final String code;

    ExampleFailure(String code) {
      super(code);
      this.code = code;
    }
  }

  static String safeDiagnostic(String value, String fallback) {
    String key = System.getenv("DASHSCOPE_API_KEY");
    return value != null
            && value.matches("[A-Za-z0-9_.:-]{1,128}")
            && !value.startsWith("sk-")
            && (key == null || key.isEmpty() || !value.contains(key))
        ? value
        : fallback;
  }

  static void logError(
      Exception error, String code, Integer statusCode, String requestId, String taskId) {
    if (error instanceof InterruptedException) Thread.currentThread().interrupt();
    if (error instanceof ExampleFailure) code = ((ExampleFailure) error).code;
    if (error instanceof DashScopeException) {
      DashScopeException failure = (DashScopeException) error;
      if (failure.getCode() != null) code = failure.getCode();
      statusCode = failure.getStatusCode();
      if (failure.getRequestId() != null) requestId = failure.getRequestId();
    }
    System.err.println(
        "code="
            + safeDiagnostic(code, "unavailable")
            + " statusCode="
            + statusCode
            + " requestId="
            + safeDiagnostic(requestId, requestId == null ? "null" : "unavailable")
            + " taskId="
            + safeDiagnostic(taskId, taskId == null ? "null" : "unavailable"));
  }

  /** One-line usage summary: the three token counters plus any service-specific extras. */
  public static String describe(Usage usage) {
    if (usage == null) {
      return "null";
    }
    StringBuilder out =
        new StringBuilder()
            .append("input_tokens=")
            .append(usage.getInputTokens())
            .append(" output_tokens=")
            .append(usage.getOutputTokens())
            .append(" total_tokens=")
            .append(usage.getTotalTokens());
    if (!usage.getExtra().isEmpty()) {
      out.append(" extra=").append(usage.getExtra());
    }
    return out.toString();
  }

  /**
   * Read a local WAV as raw PCM. Requires mono, 16-bit PCM at one of {@code allowedRates}; no
   * resampling is performed (convert with ffmpeg first if needed).
   */
  public static PcmAudio readWav(Path path, int... allowedRates) throws Exception {
    int maxBytes = 32 * 1024 * 1024;
    if (Files.size(path) > maxBytes) throw new IllegalArgumentException("WAV exceeds 32 MiB");
    try (AudioInputStream in = AudioSystem.getAudioInputStream(path.toFile())) {
      AudioFormat format = in.getFormat();
      if (format.getChannels() != 1
          || format.getSampleSizeInBits() != 16
          || format.getEncoding() != AudioFormat.Encoding.PCM_SIGNED
          || format.isBigEndian()
          || format.getFrameSize() != 2) {
        throw new IllegalArgumentException("need little-endian mono PCM16 WAV");
      }
      int rate = (int) format.getSampleRate();
      boolean allowedRate = false;
      for (int allowed : allowedRates) {
        if (rate == allowed) allowedRate = true;
      }
      if (!allowedRate) throw new IllegalArgumentException("unsupported sample rate");
      if (in.getFrameLength() > maxBytes / 2) {
        throw new IllegalArgumentException("PCM exceeds 32 MiB");
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) >= 0) {
        if (n > maxBytes - out.size()) throw new IllegalArgumentException("PCM exceeds 32 MiB");
        out.write(buf, 0, n);
      }
      return new PcmAudio(out.toByteArray(), rate);
    }
  }

  /** Write raw 16-bit mono PCM into a new WAV file; never overwrites an existing file. */
  public static void writeWav(Path path, byte[] pcm, int sampleRate) throws IOException {
    if (!path.toString().toLowerCase().endsWith(".wav")) {
      throw new IllegalArgumentException("PCM output must use the .wav extension");
    }
    if (pcm.length == 0 || pcm.length % 2 != 0) {
      throw new IllegalArgumentException("PCM must contain complete, nonempty 16-bit samples");
    }
    if (pcm.length >= 12
        && pcm[0] == 'R'
        && pcm[1] == 'I'
        && pcm[2] == 'F'
        && pcm[3] == 'F'
        && pcm[8] == 'W'
        && pcm[9] == 'A'
        && pcm[10] == 'V'
        && pcm[11] == 'E') {
      throw new IllegalArgumentException("WAV container cannot be wrapped as PCM");
    }
    AudioFormat format = new AudioFormat(sampleRate, 16, 1, true, false);
    try (AudioInputStream in =
            new AudioInputStream(new ByteArrayInputStream(pcm), format, pcm.length / 2);
        OutputStream out = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW)) {
      AudioSystem.write(in, AudioFileFormat.Type.WAVE, out);
    }
  }

  static void requireNewOutput(Path output) {
    if (Files.exists(output)
        || Files.exists(output.resolveSibling(output.getFileName() + ".usage.json"))) {
      throw new IllegalArgumentException("output already exists");
    }
  }

  static void writeText(Path output, String text) throws IOException {
    Files.write(output, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
  }

  static void writeStats(Path output, String model, String requestId, String taskId, Usage usage)
      throws IOException {
    writeRawStats(
        output, model, requestId, taskId, usage == null ? null : MAPPER.valueToTree(usage));
  }

  static void writeRawStats(
      Path output, String model, String requestId, String taskId, JsonNode usage)
      throws IOException {
    ObjectNode stats = MAPPER.createObjectNode();
    stats.put("model", model);
    stats.put("request_id", requestId);
    stats.put("task_id", taskId);
    stats.put("usage_available", usage != null);
    stats.set("usage", MAPPER.valueToTree(usage));
    Path path = output.resolveSibling(output.getFileName() + ".usage.json");
    Files.write(
        path,
        MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(stats),
        StandardOpenOption.CREATE_NEW);
  }

  /** Play a WAV synchronously; when no audio line exists (CI/headless), print a hint and skip. */
  public static void play(Path path) {
    try (AudioInputStream in = AudioSystem.getAudioInputStream(path.toFile())) {
      Clip clip = AudioSystem.getClip();
      clip.open(in);
      clip.start();
      while (clip.isRunning()) {
        Thread.sleep(50);
      }
      clip.close();
    } catch (LineUnavailableException | IOException e) {
      System.err.println("code=PlaybackUnavailable statusCode=null requestId=null taskId=null");
    } catch (Exception e) {
      throw new RuntimeException("playback failed: " + path, e);
    }
  }

  /** Open the default microphone at the given rate as 16-bit mono PCM. */
  public static TargetDataLine microphone(int sampleRate) throws LineUnavailableException {
    AudioFormat format = new AudioFormat(sampleRate, 16, 1, true, false);
    TargetDataLine line = AudioSystem.getTargetDataLine(format);
    line.open(format, sampleRate / 10 * 2);
    line.start();
    return line;
  }
}
