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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.tdx.TdxConstants;
import com.alibaba.dashscope.applications.cmaas.transparency.Measurement;
import com.alibaba.dashscope.applications.cmaas.transparency.ReleaseManifest;
import com.alibaba.dashscope.applications.cmaas.transparency.Transparency;
import com.alibaba.dashscope.applications.cmaas.transparency.TransparencyConstants;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import org.junit.jupiter.api.Test;

public class TransparencyTest {
  private static final String KERNEL_DIGEST = String.join("", Collections.nCopies(96, "a"));
  private static final String RUNTIME_DIGEST =
      "sha256:" + String.join("", Collections.nCopies(64, "b"));
  private static final long KERNEL_SIZE = 32L << 20;

  @Test
  public void canonicalKernelAndShimMeasurementsAreAccepted() {
    Transparency.validateReleaseManifest(
        manifest(
            kernel(KERNEL_DIGEST),
            Measurement.newStringMeasurement(
                TransparencyConstants.MEASUREMENT_TYPE_TD_SHIM, KERNEL_DIGEST)));
  }

  @Test
  public void nonCanonicalKernelMeasurementsAreRejected() {
    for (String value :
        Arrays.asList(
            KERNEL_DIGEST.toUpperCase(),
            KERNEL_DIGEST.substring(2),
            KERNEL_DIGEST.substring(1) + "z",
            "sha384:" + KERNEL_DIGEST,
            "")) {
      assertThrows(
          ApiStatusException.class,
          () -> Transparency.validateReleaseManifest(manifest(kernel(value))),
          value);
    }
    assertThrows(
        ApiStatusException.class,
        () ->
            Transparency.validateReleaseManifest(
                manifest(
                    new Measurement(
                        TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL,
                        new JsonPrimitive(123)))));
    assertThrows(
        ApiStatusException.class,
        () ->
            Transparency.validateReleaseManifest(
                manifest(
                    new Measurement(
                        TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL, new JsonObject()))));
  }

  @Test
  public void kernelMeasurementUsesThePayloadDigest() {
    assertEquals(
        KERNEL_DIGEST,
        Transparency.extractKernelMeasurement(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE))));
  }

  @Test
  public void kernelOnlyManifestIsVerified() {
    Transparency.verifyTEEMeasurements(
        manifest(kernel(KERNEL_DIGEST)),
        evidence(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE))),
        "TDX");
  }

  @Test
  public void mismatchedKernelIsRejected() {
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () ->
                Transparency.verifyTEEMeasurements(
                    manifest(kernel(String.join("", Collections.nCopies(96, "c")))),
                    evidence(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE))),
                    "TDX"));
    assertTrue(error.getMessage().contains("tdx.kernel mismatch"));
  }

  @Test
  public void matchingRuntimeCannotHideAKernelMismatch() throws Exception {
    JsonObject evidence =
        evidence(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE), runtimeEntry()));
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () ->
                Transparency.verifyTEEMeasurements(
                    manifest(runtime(), kernel(String.join("", Collections.nCopies(96, "c")))),
                    evidence,
                    "TDX"));
    assertTrue(error.getMessage().contains("tdx.kernel mismatch"));
  }

  @Test
  public void kernelAndRuntimeAreVerifiedInEitherOrder() throws Exception {
    JsonObject evidence =
        evidence(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE), runtimeEntry()));
    Transparency.verifyTEEMeasurements(manifest(kernel(KERNEL_DIGEST), runtime()), evidence, "TDX");
    Transparency.verifyTEEMeasurements(manifest(runtime(), kernel(KERNEL_DIGEST)), evidence, "TDX");
  }

  @Test
  public void runtimeOnlyManifestRemainsSupported() throws Exception {
    Transparency.verifyTEEMeasurements(
        manifest(runtime()), evidence(eventLog(runtimeEntry())), "TDX");
  }

  @Test
  public void kernelRequiresADecodableEventLog() {
    ReleaseManifest manifest = manifest(kernel(KERNEL_DIGEST));
    ApiStatusException missing =
        assertThrows(
            ApiStatusException.class,
            () -> Transparency.verifyTEEMeasurements(manifest, new JsonObject(), "TDX"));
    assertTrue(missing.getMessage().contains("cc_eventlog is required"));
    JsonObject evidence = new JsonObject();
    evidence.addProperty("cc_eventlog", "not-base64");
    ApiStatusException malformed =
        assertThrows(
            ApiStatusException.class,
            () -> Transparency.verifyTEEMeasurements(manifest, evidence, "TDX"));
    assertTrue(malformed.getMessage().contains("decode eventlog"));
  }

  @Test
  public void unknownMeasurementsRemainSkippedButCannotSatisfyVerification() {
    Measurement unknown = Measurement.newStringMeasurement("future.measurement", "opaque");
    JsonObject evidence = evidence(eventLog(kernelEntry(KERNEL_DIGEST, KERNEL_SIZE)));
    Transparency.verifyTEEMeasurements(manifest(unknown, kernel(KERNEL_DIGEST)), evidence, "TDX");
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class,
            () -> Transparency.verifyTEEMeasurements(manifest(unknown), evidence, "TDX"));
    assertTrue(error.getMessage().contains("no supported TEE measurements verified"));
  }

  @Test
  public void missingPayloadEventIsRejected() {
    assertKernelError(eventLog(), "td_payload event not found");
    byte[] unrelated = tdPayload(KERNEL_SIZE);
    unrelated[1] = 'x';
    for (byte[] event : Arrays.asList(new byte[0], new byte[] {20}, unrelated)) {
      assertKernelError(
          eventLog(
              entry(
                  TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2,
                  2,
                  CryptoUtils.fromHex(KERNEL_DIGEST),
                  event)),
          "td_payload event not found");
    }
    assertKernelError(
        eventLog(
            entry(
                TdxConstants.EV_POST_CODE,
                2,
                CryptoUtils.fromHex(KERNEL_DIGEST),
                tdPayload(KERNEL_SIZE))),
        "td_payload event not found");
  }

  @Test
  public void malformedPayloadEventSizeIsRejected() {
    byte[] event = tdPayload(KERNEL_SIZE);
    for (int size : new int[] {event.length - 1, event.length + 1}) {
      assertKernelError(
          eventLog(
              entry(
                  TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2,
                  2,
                  CryptoUtils.fromHex(KERNEL_DIGEST),
                  Arrays.copyOf(event, size))),
          "invalid td_payload event size");
    }
  }

  @Test
  public void payloadMustExtendRtmr1() {
    for (int register : new int[] {1, 3}) {
      assertKernelError(
          eventLog(
              entry(
                  TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2,
                  register,
                  CryptoUtils.fromHex(KERNEL_DIGEST),
                  tdPayload(KERNEL_SIZE))),
          "td_payload must extend RTMR1");
    }
  }

  @Test
  public void payloadRequiresASha384Digest() {
    byte[] entry =
        entry(TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2, 2, new byte[32], tdPayload(KERNEL_SIZE));
    assertKernelError(eventLogWithDigestSize(32, entry), "td_payload has invalid SHA-384 digest");
  }

  @Test
  public void payloadMustBe32MiB() {
    for (long size : new long[] {0, 16L << 20, KERNEL_SIZE + 1, -1L}) {
      assertKernelError(
          eventLog(kernelEntry(KERNEL_DIGEST, size)), "td_payload length must be 33554432 bytes");
    }
  }

  @Test
  public void identicalPayloadEventsAreAccepted() {
    byte[] entry = kernelEntry(KERNEL_DIGEST, KERNEL_SIZE);
    assertEquals(KERNEL_DIGEST, Transparency.extractKernelMeasurement(eventLog(entry, entry)));
  }

  @Test
  public void conflictingPayloadEventsAreRejected() {
    byte[] first = kernelEntry(KERNEL_DIGEST, KERNEL_SIZE);
    assertKernelError(
        eventLog(first, kernelEntry(String.join("", Collections.nCopies(96, "c")), KERNEL_SIZE)),
        "conflicting td_payload events");
    assertKernelError(
        eventLog(first, kernelEntry(KERNEL_DIGEST, KERNEL_SIZE / 2)),
        "conflicting td_payload events");
  }

  @Test
  public void truncatedEventLogIsRejected() {
    assertKernelError(new byte[4], "parse eventlog");
  }

  private static void assertKernelError(byte[] eventLog, String message) {
    ApiStatusException error =
        assertThrows(
            ApiStatusException.class, () -> Transparency.extractKernelMeasurement(eventLog));
    assertTrue(error.getMessage().contains(message), error.getMessage());
  }

  private static Measurement kernel(String digest) {
    return Measurement.newStringMeasurement(
        TransparencyConstants.MEASUREMENT_TYPE_TD_KERNEL, digest);
  }

  private static Measurement runtime() {
    return Measurement.newStringMeasurement(
        TransparencyConstants.MEASUREMENT_TYPE_CMAAS_RUNTIME, RUNTIME_DIGEST);
  }

  private static ReleaseManifest manifest(Measurement... measurements) {
    ReleaseManifest manifest = new ReleaseManifest();
    manifest.setSchemaVersion(TransparencyConstants.RELEASE_MANIFEST_SCHEMA_VERSION);
    manifest.setMeasurements(Arrays.asList(measurements));
    return manifest;
  }

  private static JsonObject evidence(byte[] eventLog) {
    JsonObject evidence = new JsonObject();
    evidence.addProperty("cc_eventlog", Base64.getEncoder().encodeToString(eventLog));
    return evidence;
  }

  private static byte[] kernelEntry(String digest, long size) {
    return entry(
        TdxConstants.EV_EFI_PLATFORM_FIRMWARE_BLOB2,
        2,
        CryptoUtils.fromHex(digest),
        tdPayload(size));
  }

  private static byte[] tdPayload(long size) {
    byte[] descriptor = "td_payload\0".getBytes(StandardCharsets.US_ASCII);
    return ByteBuffer.allocate(1 + descriptor.length + 2 * Long.BYTES)
        .order(ByteOrder.LITTLE_ENDIAN)
        .put((byte) descriptor.length)
        .put(descriptor)
        .putLong(0x861000)
        .putLong(size)
        .array();
  }

  private static byte[] runtimeEntry() throws Exception {
    byte[] data =
        (TdxConstants.AAEL_KANGAROO_DOMAIN
                + " "
                + TdxConstants.AAEL_KANGAROO_PULL_IMAGE_OPERATION
                + " {\"reference\":\"registry/cmaas-runtime:latest\",\"digest\":\""
                + RUNTIME_DIGEST
                + "\"}")
            .getBytes(StandardCharsets.UTF_8);
    byte[] event =
        ByteBuffer.allocate(TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE + data.length)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(TdxConstants.AAEL_TAG_ID)
            .putInt(data.length)
            .put(data)
            .array();
    return entry(
        TdxConstants.EV_EVENT_TAG, 3, MessageDigest.getInstance("SHA-384").digest(event), event);
  }

  private static byte[] entry(long type, int register, byte[] digest, byte[] event) {
    return ByteBuffer.allocate(12 + 2 + digest.length + 4 + event.length)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putInt(register)
        .putInt((int) type)
        .putInt(1)
        .putShort((short) 0x000c)
        .put(digest)
        .putInt(event.length)
        .put(event)
        .array();
  }

  private static byte[] eventLog(byte[]... entries) {
    return eventLogWithDigestSize(TdxConstants.TDX_RTMR_LENGTH_BY_BYTES, entries);
  }

  private static byte[] eventLogWithDigestSize(int digestSize, byte[]... entries) {
    byte[] header = new byte[65];
    ByteBuffer buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
    buffer.putInt(4, (int) TdxConstants.EV_NO_ACTION);
    buffer.putInt(8, 1);
    buffer.putInt(56, 1);
    buffer.putShort(60, (short) 0x000c);
    buffer.putShort(62, (short) digestSize);
    int entrySize = Arrays.stream(entries).mapToInt(entry -> entry.length).sum();
    ByteBuffer result = ByteBuffer.allocate(header.length + entrySize).put(header);
    for (byte[] entry : entries) {
      result.put(entry);
    }
    return result.array();
  }
}
