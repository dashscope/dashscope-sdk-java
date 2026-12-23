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

import com.alibaba.dashscope.applications.cmaas.model.AttestationBundle;
import com.alibaba.dashscope.applications.cmaas.model.ChatCompletionRequest;
import com.alibaba.dashscope.applications.cmaas.model.Message;
import com.alibaba.dashscope.applications.cmaas.model.TransparencyData;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Local transparency audit report persistence (port of {@code sdk/report.go}). */
final class Report {

  private static final Logger LOG = LoggerFactory.getLogger(Report.class);

  static final String ATTESTATION_MATERIALS_DIR = "attestation-materials";

  private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
  private static final DateTimeFormatter TIMESTAMP_FORMATTER =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX").withZone(ZoneId.systemDefault());

  private Report() {}

  /** The reusable, large portion of an attestation bundle. */
  static class AttestationMaterial {

    @SerializedName("tee_type")
    String teeType;

    @SerializedName("evidence")
    JsonElement evidence;

    @SerializedName("transparency")
    TransparencyData transparency;
  }

  /** Persisted locally after each inference call for offline auditing. */
  static class TransparencyAuditRecord {

    @SerializedName("request_id")
    String requestId;

    @SerializedName("timestamp")
    String timestamp;

    @SerializedName("verified_at")
    String verifiedAt;

    @SerializedName("model")
    String model;

    @SerializedName("prompt")
    List<Message> prompt;

    @SerializedName("status")
    String status;

    @SerializedName("error")
    String error;

    @SerializedName("attestation_fallback_used")
    boolean attestationFallbackUsed;

    @SerializedName("attestation_fallback_reason")
    String attestationFallbackReason;

    @SerializedName("attestation_material_id")
    String attestationMaterialId;

    @SerializedName("server_public_key")
    String serverPublicKey;

    @SerializedName("ephemeral_key_share")
    String ephemeralKeyShare;

    @SerializedName("signature")
    String signature;
  }

  static String defaultReportDir() {
    String appName = "dashscope-confidential-maas";
    String subDir = "transparency-reports";
    String os = System.getProperty("os.name", "").toLowerCase();
    String home = System.getProperty("user.home", "");
    if (os.startsWith("mac")) {
      return Paths.get(home, "Library", "Application Support", appName, subDir).toString();
    }
    if (os.startsWith("win")) {
      String appData = System.getenv("APPDATA");
      if (appData == null || appData.isEmpty()) {
        appData = Paths.get(home, "AppData", "Roaming").toString();
      }
      return Paths.get(appData, appName, subDir).toString();
    }
    String dataDir = System.getenv("XDG_DATA_HOME");
    if (dataDir == null || dataDir.isEmpty()) {
      dataDir = Paths.get(home, ".local", "share").toString();
    }
    return Paths.get(dataDir, appName, subDir).toString();
  }

  /** Merges TEE details JSON into raw evidence under key "details". */
  static JsonElement enrichEvidence(JsonElement rawEvidence, JsonElement detailsJson) {
    if (detailsJson == null || rawEvidence == null || rawEvidence.isJsonNull()) {
      return rawEvidence;
    }
    if (!rawEvidence.isJsonObject()) {
      return rawEvidence;
    }
    JsonObject node = rawEvidence.getAsJsonObject().deepCopy();
    node.add("details", detailsJson);
    return node;
  }

  /** Appends transparency audit records to a JSONL file, rotating on local-date change. */
  static final class ReportWriter implements AutoCloseable {

    private final Path dir;
    private final int pid;
    private String currentDate;
    private Writer currentWriter;

    ReportWriter(String dir) {
      this.dir = Paths.get(dir);
      this.pid = currentProcessId();
    }

    private static int currentProcessId() {
      String name = java.lang.management.ManagementFactory.getRuntimeMXBean().getName();
      int at = name.indexOf('@');
      String pid = at > 0 ? name.substring(0, at) : name;
      try {
        return Integer.parseInt(pid);
      } catch (NumberFormatException e) {
        return 0;
      }
    }

    /** Stores a reusable attestation material file and returns its content-derived identifier. */
    synchronized String writeAttestationMaterial(AttestationMaterial material) throws IOException {
      byte[] data = Json.toJsonBytes(material);
      String id = CryptoUtils.toHex(CryptoUtils.sha256(data));

      Path materialDir = dir.resolve(ATTESTATION_MATERIALS_DIR);
      Files.createDirectories(materialDir);
      Path path = materialDir.resolve(id + ".json");
      if (Files.exists(path)) {
        return id;
      }
      Path tmp = Files.createTempFile(materialDir, "." + id + ".", ".tmp");
      try {
        Files.write(tmp, data, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        try {
          Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
          if (Files.exists(path)) {
            return id;
          }
          throw e;
        }
      } finally {
        Files.deleteIfExists(tmp);
      }
      return id;
    }

    /** Appends one record as a single JSONL line. */
    synchronized void write(TransparencyAuditRecord record) throws IOException {
      String dateStr = DATE_FORMATTER.format(java.time.LocalDate.now());
      if (currentWriter == null || !dateStr.equals(currentDate)) {
        closeQuietly();
        Files.createDirectories(dir);
        String filename = "reports-" + dateStr + "-" + pid + ".jsonl";
        Path path = dir.resolve(filename);
        currentWriter =
            Files.newBufferedWriter(
                path, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        currentDate = dateStr;
      }
      byte[] data = Json.toJsonBytes(record);
      currentWriter.write(new String(data, StandardCharsets.UTF_8));
      currentWriter.write('\n');
      currentWriter.flush();
    }

    @Override
    public synchronized void close() {
      closeQuietly();
    }

    private void closeQuietly() {
      if (currentWriter != null) {
        try {
          currentWriter.close();
        } catch (IOException ignored) {
          // ignore
        }
        currentWriter = null;
        currentDate = null;
      }
    }
  }

  static void writeTransparencyReport(
      ReportWriter writer,
      Map<String, AttestationVerifier.TeeVerifier> teeVerifiers,
      String model,
      boolean httpEndpoint,
      boolean noPromptInReport,
      ChatCompletionRequest req,
      ChatCompletion completion,
      Throwable requestErr) {
    if (writer == null) {
      return;
    }

    List<Message> messages = req.getMessages();
    String requestId = null;
    AttestationResult attest = null;
    if (completion != null) {
      if (completion.getReportMessages() != null) {
        messages = completion.getReportMessages();
      }
      requestId = completion.getRequestId();
      if (isEmpty(requestId)) {
        requestId = completion.getTaskId();
      }
      attest = completion.getAttestation();
    }
    String errorRequestId = CmaasErrors.requestIdFrom(requestErr);
    if (!isEmpty(errorRequestId)) {
      requestId = errorRequestId;
    }
    if (isEmpty(requestId) && !httpEndpoint) {
      requestId = req.getRequestId();
    }

    TransparencyAuditRecord record = new TransparencyAuditRecord();
    record.timestamp = TIMESTAMP_FORMATTER.format(Instant.now());
    record.model = model;
    record.status = "success";
    // Stricter than the Go reference: with prompt suppression on, the local report also omits the
    // request id and per-key-negotiation material (public key share, ephemeral share, signature),
    // so a persisted record cannot be correlated back to a specific request or handshake.
    if (!noPromptInReport) {
      record.requestId = requestId;
      record.prompt = messages;
    }
    if (requestErr != null) {
      record.status = "failed";
      record.error = requestErr.getMessage();
    }

    boolean materialError = false;
    String requestIdLog = noPromptInReport ? "" : " request_id=" + requestId;
    if (attest != null && attest.getBundle() != null) {
      AttestationBundle bundle = attest.getBundle();
      JsonElement evidence = bundle.getEvidence();
      AttestationVerifier.TeeVerifier verifier = teeVerifiers.get(bundle.getTeeType());
      if (verifier != null && evidence != null) {
        try {
          JsonElement details = verifier.extractDetails(evidence);
          evidence = enrichEvidence(evidence, details);
        } catch (RuntimeException ignored) {
          // keep raw evidence
        }
      }

      if (attest.getVerifiedAt() != null) {
        record.verifiedAt = TIMESTAMP_FORMATTER.format(attest.getVerifiedAt());
      }
      record.attestationFallbackUsed = attest.getVerifiedAt() == null;
      if (attest.getFallbackReason() != null) {
        record.attestationFallbackReason = attest.getFallbackReason().getMessage();
      }
      if (!noPromptInReport) {
        record.serverPublicKey = bundle.getServerPublicKey();
        record.ephemeralKeyShare = bundle.getEphemeralKeyShare();
        record.signature = bundle.getSignature();
      }

      AttestationMaterial material = new AttestationMaterial();
      material.teeType = bundle.getTeeType();
      material.evidence = evidence;
      material.transparency = bundle.getTransparency();
      try {
        record.attestationMaterialId = writer.writeAttestationMaterial(material);
      } catch (IOException e) {
        materialError = true;
        LOG.warn(
            "[WARN] attestation material write failed" + requestIdLog + " error=" + e.getMessage());
      }
    }

    // Materials above are shared; only full reporting appends a per-request JSONL record.
    if (noPromptInReport) return;

    try {
      writer.write(record);
    } catch (IOException e) {
      LOG.warn(
          "[WARN] transparency report write failed" + requestIdLog + " error=" + e.getMessage());
    }
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }
}
