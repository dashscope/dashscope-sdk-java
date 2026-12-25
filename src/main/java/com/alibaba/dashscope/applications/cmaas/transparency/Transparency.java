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

package com.alibaba.dashscope.applications.cmaas.transparency;

import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import com.alibaba.dashscope.applications.cmaas.model.TdxEvidence;
import com.alibaba.dashscope.applications.cmaas.tdx.AaelContainerEvent;
import com.alibaba.dashscope.applications.cmaas.tdx.TDEventLog;
import com.alibaba.dashscope.applications.cmaas.tdx.TDEventLogEntry;
import com.alibaba.dashscope.applications.cmaas.tdx.Tdx;
import com.alibaba.dashscope.applications.cmaas.tdx.TdxConstants;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonElement;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Facade mirroring the package-level helpers in {@code pkg/transparency}. */
public final class Transparency {

  private static final int TD_KERNEL_PAYLOAD_SIZE = 32 << 20;
  private static final byte[] TD_PAYLOAD_DESCRIPTOR =
      "td_payload\0".getBytes(StandardCharsets.US_ASCII);

  private Transparency() {}

  /** Creates one supported transparency log service. */
  public static TranslogService newTranslogService(String logType, Object config) {
    if (TransparencyConstants.LOG_TYPE_REKOR_V1.equals(logType)) {
      if (!(config instanceof RekorV1ServiceConfig)) {
        throw CmaasErrors.of(
            "transparency: rekor-v1 expects RekorV1ServiceConfig, got "
                + (config == null ? "null" : config.getClass().getName()));
      }
      return new RekorV1Service((RekorV1ServiceConfig) config);
    }
    throw CmaasErrors.of("transparency: unsupported log type: " + logType);
  }

  /** Validates the current release manifest contract. */
  public static void validateReleaseManifest(ReleaseManifest manifest) {
    if (manifest == null) {
      throw CmaasErrors.of("release manifest is required");
    }
    if (!TransparencyConstants.RELEASE_MANIFEST_SCHEMA_VERSION.equals(
        manifest.getSchemaVersion())) {
      throw CmaasErrors.of(
          "unsupported release manifest schemaVersion \"" + manifest.getSchemaVersion() + "\"");
    }
    if (manifest.getMeasurements() == null || manifest.getMeasurements().isEmpty()) {
      throw CmaasErrors.of("release manifest must contain at least one measurement");
    }
    Set<String> seen = new HashSet<>();
    List<Measurement> measurements = manifest.getMeasurements();
    for (int i = 0; i < measurements.size(); i++) {
      Measurement measurement = measurements.get(i);
      if (measurement.getType() == null || measurement.getType().isEmpty()) {
        throw CmaasErrors.of("measurement[" + i + "] type is required");
      }
      if (measurement.getValue() == null || measurement.getValue().isJsonNull()) {
        throw CmaasErrors.of(
            "measurement[" + i + "] " + measurement.getType() + " value is required");
      }
      if (!seen.add(measurement.getType())) {
        throw CmaasErrors.of("duplicate measurement type \"" + measurement.getType() + "\"");
      }
      switch (measurement.getType()) {
        case TransparencyConstants.MEASUREMENT_TYPE_TD_SHIM:
        case TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL:
          validateCanonicalHexMeasurement(measurement, "", 96);
          break;
        case TransparencyConstants.MEASUREMENT_TYPE_CMAAS_RUNTIME:
          validateCanonicalHexMeasurement(measurement, "sha256:", 64);
          break;
        default:
          break;
      }
    }
  }

  private static void validateCanonicalHexMeasurement(
      Measurement measurement, String prefix, int hexLength) {
    String value = measurement.stringValue();
    if (!value.startsWith(prefix) || value.length() != prefix.length() + hexLength) {
      throw CmaasErrors.of(
          "measurement "
              + measurement.getType()
              + " value must be "
              + prefix
              + hexLength
              + " lowercase hex characters");
    }
    String hexValue = value.substring(prefix.length());
    if (!hexValue.equals(hexValue.toLowerCase())) {
      throw CmaasErrors.of(
          "measurement " + measurement.getType() + " value must use lowercase hex");
    }
    try {
      CryptoUtils.fromHex(hexValue);
    } catch (RuntimeException e) {
      throw CmaasErrors.of(
          "measurement "
              + measurement.getType()
              + " value is not valid hex: "
              + CmaasErrors.message(e),
          e);
    }
  }

  /**
   * Finds one container image by its repository name in the current AAEL format (port of {@code
   * ExtractContainerImageDigest}).
   */
  public static String extractContainerImageDigest(byte[] eventLog, String repositoryName) {
    if (repositoryName == null || repositoryName.isEmpty()) {
      throw CmaasErrors.of("container image repository name is required");
    }
    List<AaelContainerEvent> events;
    try {
      events = Tdx.extractAAELContainerEvents(eventLog);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("extract AAEL container events: " + CmaasErrors.message(e), e);
    }
    String digest = null;
    for (AaelContainerEvent event : events) {
      String image = event.getReference();
      int slash = image.lastIndexOf('/');
      if (slash >= 0) {
        image = image.substring(slash + 1);
      }
      int separator = indexOfAny(image, ":@");
      if (separator >= 0) {
        image = image.substring(0, separator);
      }
      if (!image.equals(repositoryName)) {
        continue;
      }
      if (!event.getDigest().startsWith("sha256:")
          || event.getDigest().length() != "sha256:".length() + 64) {
        throw CmaasErrors.of(
            "container image \""
                + repositoryName
                + "\" digest must be sha256: followed by 64 lowercase hex characters");
      }
      String hexValue = event.getDigest().substring("sha256:".length());
      if (!hexValue.equals(hexValue.toLowerCase())) {
        throw CmaasErrors.of(
            "container image \"" + repositoryName + "\" digest must use lowercase hex");
      }
      try {
        CryptoUtils.fromHex(hexValue);
      } catch (RuntimeException e) {
        throw CmaasErrors.of(
            "container image \""
                + repositoryName
                + "\" digest is not valid hex: "
                + CmaasErrors.message(e),
            e);
      }
      if (digest != null && !digest.equals(event.getDigest())) {
        throw CmaasErrors.of(
            "conflicting \"" + repositoryName + "\" image measurements in AAEL events");
      }
      digest = event.getDigest();
    }
    if (digest == null) {
      throw CmaasErrors.of(
          "container image \"" + repositoryName + "\" measurement not found in AAEL events");
    }
    return digest;
  }

  public static String extractKernelMeasurement(byte[] eventLog) {
    TDEventLog parsed;
    try {
      parsed = TDEventLog.parse(eventLog);
    } catch (RuntimeException e) {
      throw CmaasErrors.of(
          "extract kernel measurement: parse eventlog: " + CmaasErrors.message(e), e);
    }
    byte[] digest = null;
    long blobLength = 0;
    for (TDEventLogEntry entry : parsed.getEntries()) {
      if (entry.getEventType() != TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2) {
        continue;
      }
      byte[] event = entry.getEvent();
      if (event.length == 0) {
        continue;
      }
      int descriptionSize = Byte.toUnsignedInt(event[0]);
      if (event.length < 1 + descriptionSize
          || descriptionSize != TD_PAYLOAD_DESCRIPTOR.length
          || !Arrays.equals(
              TD_PAYLOAD_DESCRIPTOR, Arrays.copyOfRange(event, 1, 1 + descriptionSize))) {
        continue;
      }
      if (event.length != 1 + descriptionSize + 2 * Long.BYTES) {
        throw CmaasErrors.of("extract kernel measurement: invalid td_payload event size");
      }
      if (entry.getTDRegisterIndex() != 2) {
        throw CmaasErrors.of(
            "extract kernel measurement: td_payload must extend RTMR1, got register index "
                + entry.getTDRegisterIndex());
      }
      if (entry.getDigests().isEmpty()
          || entry.getDigests().get(0).length != TdxConstants.TDX_RTMR_LENGTH_BY_BYTES) {
        throw CmaasErrors.of("extract kernel measurement: td_payload has invalid SHA-384 digest");
      }
      long candidateLength =
          ByteBuffer.wrap(event).order(ByteOrder.LITTLE_ENDIAN).getLong(event.length - Long.BYTES);
      // The digest measures the payload binary, not the event descriptor.
      byte[] candidateDigest = entry.getDigests().get(0);
      if (digest != null
          && (!Arrays.equals(digest, candidateDigest) || blobLength != candidateLength)) {
        throw CmaasErrors.of("extract kernel measurement: conflicting td_payload events");
      }
      digest = candidateDigest;
      blobLength = candidateLength;
    }
    if (digest == null) {
      throw CmaasErrors.of("extract kernel measurement: td_payload event not found");
    }
    if (blobLength != TD_KERNEL_PAYLOAD_SIZE) {
      throw CmaasErrors.of(
          "extract kernel measurement: td_payload length must be "
              + TD_KERNEL_PAYLOAD_SIZE
              + " bytes, got "
              + Long.toUnsignedString(blobLength));
    }
    return CryptoUtils.toHex(digest);
  }

  private static int indexOfAny(String value, String chars) {
    for (int i = 0; i < value.length(); i++) {
      if (chars.indexOf(value.charAt(i)) >= 0) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Cross-validates known release manifest measurements against TDX evidence. Unknown measurement
   * types are skipped.
   */
  public static void verifyTEEMeasurements(
      ReleaseManifest manifest, JsonElement evidence, String teeType) {
    validateReleaseManifest(manifest);
    if (evidence == null || evidence.isJsonNull()) {
      throw CmaasErrors.of("evidence is required for TEE measurement cross-validation");
    }
    if (!"TDX".equals(teeType)) {
      throw CmaasErrors.of("unsupported TEE type for measurement cross-validation: " + teeType);
    }

    TdxEvidence tdxEvidence;
    try {
      tdxEvidence = Json.treeToValue(evidence, TdxEvidence.class);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("parse TDX evidence: " + CmaasErrors.message(e), e);
    }

    byte[] quoteBytes = null;
    byte[] eventLogBytes = null;
    int verified = 0;
    for (Measurement measurement : manifest.getMeasurements()) {
      switch (measurement.getType()) {
        case TransparencyConstants.MEASUREMENT_TYPE_TD_SHIM:
          {
            if (quoteBytes == null) {
              if (tdxEvidence.getQuote() == null || tdxEvidence.getQuote().isEmpty()) {
                throw CmaasErrors.of("quote is required in TDX evidence");
              }
              try {
                quoteBytes = Base64.getDecoder().decode(tdxEvidence.getQuote());
              } catch (IllegalArgumentException e) {
                throw CmaasErrors.of("decode quote: " + CmaasErrors.message(e), e);
              }
            }
            String expected = measurement.stringValue();
            String actual = Tdx.extractMRTD(quoteBytes);
            if (!expected.equals(actual)) {
              throw CmaasErrors.of(
                  measurement.getType() + " mismatch: manifest=" + expected + " quote=" + actual);
            }
            verified++;
            break;
          }
        case TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL:
        case TransparencyConstants.MEASUREMENT_TYPE_CMAAS_RUNTIME:
          {
            if (eventLogBytes == null) {
              if (tdxEvidence.getCcEventLog() == null || tdxEvidence.getCcEventLog().isEmpty()) {
                throw CmaasErrors.of("cc_eventlog is required in TDX evidence");
              }
              try {
                eventLogBytes = Base64.getDecoder().decode(tdxEvidence.getCcEventLog());
              } catch (IllegalArgumentException e) {
                throw CmaasErrors.of("decode eventlog: " + CmaasErrors.message(e), e);
              }
            }
            String expected = measurement.stringValue();
            String actual =
                TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL.equals(measurement.getType())
                    ? extractKernelMeasurement(eventLogBytes)
                    : extractContainerImageDigest(eventLogBytes, "cmaas-runtime");
            if (!expected.equals(actual)) {
              throw CmaasErrors.of(
                  measurement.getType()
                      + " mismatch: manifest="
                      + expected
                      + " eventlog="
                      + actual);
            }
            verified++;
            break;
          }
        default:
          break;
      }
    }
    if (verified == 0) {
      throw CmaasErrors.of("no supported TEE measurements verified");
    }
  }
}
