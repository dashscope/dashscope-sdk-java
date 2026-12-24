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
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.EcdsaUtils;
import com.alibaba.dashscope.applications.cmaas.utils.JcsUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.annotations.SerializedName;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Rekor v1 transparency log service (port of {@code transparency.RekorV1Service}). */
public class RekorV1Service implements TranslogService {

  private static final Logger LOG = LoggerFactory.getLogger(RekorV1Service.class);

  public static final String LOG_TYPE_REKOR_V1 = TransparencyConstants.LOG_TYPE_REKOR_V1;

  private final String logUrl;
  private final ECPublicKey rekorV1PubKey;
  private final ECPublicKey logEntryPubKey;

  public RekorV1Service(RekorV1ServiceConfig config) {
    if (config == null) {
      throw CmaasErrors.of("transparency: Rekor v1 config is required");
    }
    String rekorPem = config.getRekorV1PubKeyPem();
    if (rekorPem == null || rekorPem.isEmpty()) {
      rekorPem = TransparencyConstants.SIGSTORE_REKOR_V1_PUB_KEY_PEM;
    }
    ECPublicKey rekorKey;
    try {
      rekorKey = CryptoUtils.parseEcdsaPubKeyFromPem(rekorPem);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("transparency: parse rekorV1 public key: " + CmaasErrors.message(e), e);
    }

    String entryPem = config.getLogEntryPubKeyPem();
    if (entryPem == null || entryPem.isEmpty()) {
      entryPem = TransparencyConstants.LOG_ENTRY_PUB_KEY_PEM;
    }
    ECPublicKey entryKey;
    try {
      entryKey = CryptoUtils.parseEcdsaPubKeyFromPem(entryPem);
    } catch (RuntimeException e) {
      throw CmaasErrors.of(
          "transparency: parse log entry public key: " + CmaasErrors.message(e), e);
    }

    this.logUrl = trimRight(config.getLogUrl(), "/");
    this.rekorV1PubKey = rekorKey;
    this.logEntryPubKey = entryKey;
  }

  @Override
  public String type() {
    return LOG_TYPE_REKOR_V1;
  }

  @Override
  public String url() {
    return logUrl;
  }

  @Override
  public void verifyLogEntry(ReleaseManifest manifest, LogEntry logEntry) {
    if (logEntry == null) {
      throw CmaasErrors.of("log entry is nil");
    }
    if (!logUrl.isEmpty() && !trimRight(logEntry.getUrl(), "/").equals(logUrl)) {
      throw CmaasErrors.of("unexpected Rekor URL \"" + logEntry.getUrl() + "\"");
    }
    if (logEntry.getEntryVerifier() == null && logEntry.getLogVerifier() == null) {
      verifyLogEntryWithConfiguredKeys(manifest, logEntry);
      return;
    }
    if (logEntry.getEntryVerifier() == null || logEntry.getLogVerifier() == null) {
      throw CmaasErrors.of("entry_verifier and log_verifier must be provided together");
    }
    if (!TransparencyConstants.VERIFICATION_MATERIAL_TYPE_PUBLIC_KEY.equals(
        logEntry.getEntryVerifier().getType())) {
      throw CmaasErrors.of(
          "unsupported entry_verifier type \"" + logEntry.getEntryVerifier().getType() + "\"");
    }
    if (isEmpty(logEntry.getEntryVerifier().getContent())
        || isEmpty(logEntry.getLogVerifier().getPublicKeyPem())) {
      throw CmaasErrors.of("empty verifier public key");
    }

    RekorV1ServiceConfig responseConfig = new RekorV1ServiceConfig();
    responseConfig.setLogUrl(logEntry.getUrl());
    responseConfig.setLogEntryPubKeyPem(logEntry.getEntryVerifier().getContent());
    responseConfig.setRekorV1PubKeyPem(logEntry.getLogVerifier().getPublicKeyPem());
    RekorV1Service responseVerifier = new RekorV1Service(responseConfig);
    responseVerifier.verifyLogEntryWithConfiguredKeys(manifest, logEntry);

    boolean entryKeyEqual = publicKeysEqual(logEntryPubKey, responseVerifier.logEntryPubKey);
    boolean logKeyEqual = publicKeysEqual(rekorV1PubKey, responseVerifier.rekorV1PubKey);
    if (!entryKeyEqual || !logKeyEqual) {
      LOG.warn(
          "[WARN] transparency verification key differs from SDK trust baseline log_url=\""
              + logEntry.getUrl()
              + "\"; upgrade the SDK to refresh trusted keys");
    }
  }

  private void verifyLogEntryWithConfiguredKeys(ReleaseManifest manifest, LogEntry logEntry) {
    RekorEntry entry = decodeRekorLogEntry(logEntry);
    verifyRekorLogID(entry, rekorV1PubKey);
    RekorBody body = decodeRekorBody(entry);

    byte[] payload = canonicalReleaseManifest(manifest);
    verifyPayloadHash(
        payload,
        body.getSpec().getPayloadHash().getAlgorithm(),
        body.getSpec().getPayloadHash().getValue());
    verifyLogEntrySignature(payload, body);

    if (entry.getVerification() == null || entry.getVerification().getInclusionProof() == null) {
      throw CmaasErrors.of("inclusion proof is required but missing");
    }
    verifyCheckpoint(entry.getVerification().getInclusionProof());
    verifyInclusionProof(entry);

    if (!isEmpty(entry.getVerification().getSignedEntryTimestamp())) {
      verifySet(entry);
    }
  }

  /** Validates and decodes the opaque Rekor v1 log_entry. */
  public static RekorEntry decodeRekorLogEntry(LogEntry logEntry) {
    if (logEntry == null) {
      throw CmaasErrors.of("log entry is nil");
    }
    if (!LOG_TYPE_REKOR_V1.equals(logEntry.getType())) {
      throw CmaasErrors.of("unexpected log entry type \"" + logEntry.getType() + "\"");
    }
    if (isEmpty(logEntry.getUrl())) {
      throw CmaasErrors.of("Rekor URL is required");
    }
    if (logEntry.getEntry() == null || logEntry.getEntry().isJsonNull()) {
      throw CmaasErrors.of("Rekor log_entry is required");
    }
    try {
      return Json.treeToValue(logEntry.getEntry(), RekorEntry.class);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("parse Rekor log_entry: " + CmaasErrors.message(e), e);
    }
  }

  private static void verifyRekorLogID(RekorEntry entry, ECPublicKey key) {
    String expected = publicKeyID(key);
    if (entry.getLogID() == null || !entry.getLogID().equalsIgnoreCase(expected)) {
      throw CmaasErrors.of("Rekor log ID mismatch: entry=" + entry.getLogID() + " key=" + expected);
    }
  }

  private static RekorBody decodeRekorBody(RekorEntry entry) {
    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(entry.getBody());
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("decode Rekor body: " + CmaasErrors.message(e), e);
    }
    RekorBody body;
    try {
      body = Json.fromJson(raw, RekorBody.class);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("parse Rekor body: " + CmaasErrors.message(e), e);
    }
    if (!"dsse".equals(body.getKind())) {
      throw CmaasErrors.of("unexpected body kind: " + body.getKind() + " (expected dsse)");
    }
    return body;
  }

  private static byte[] canonicalReleaseManifest(ReleaseManifest manifest) {
    Transparency.validateReleaseManifest(manifest);
    return JcsUtils.jcsCanonicalize(manifest);
  }

  private static void verifyPayloadHash(byte[] payload, String algorithm, String expectedHex) {
    if (!"sha256".equals(algorithm)) {
      throw CmaasErrors.of("unsupported payloadHash algorithm \"" + algorithm + "\"");
    }
    String got = CryptoUtils.toHex(CryptoUtils.sha256(payload));
    if (!got.equals(expectedHex)) {
      throw CmaasErrors.of("payloadHash mismatch: " + got + " != " + expectedHex);
    }
  }

  private void verifyLogEntrySignature(byte[] payload, RekorBody body) {
    if (body.getSpec().getSignatures() == null || body.getSpec().getSignatures().isEmpty()) {
      throw CmaasErrors.of("no signatures in Rekor body");
    }
    byte[] signature;
    try {
      signature = Base64.getDecoder().decode(body.getSpec().getSignatures().get(0).getSignature());
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("decode log entry signature: " + CmaasErrors.message(e), e);
    }
    byte[] pae = JcsUtils.dssePae(TransparencyConstants.DSSE_PAYLOAD_TYPE, payload);
    byte[] hash = CryptoUtils.sha256(pae);
    if (!EcdsaUtils.verifyDigest(logEntryPubKey, hash, signature)) {
      throw CmaasErrors.of("log entry signature verification failed");
    }
  }

  private void verifyInclusionProof(RekorEntry entry) {
    RekorEntry.InclusionProof proof = entry.getVerification().getInclusionProof();
    if (proof.getTreeSize() <= 0) {
      throw CmaasErrors.of("invalid tree size: " + proof.getTreeSize());
    }
    if (proof.getLogIndex() < 0 || proof.getLogIndex() >= proof.getTreeSize()) {
      throw CmaasErrors.of(
          "log index " + proof.getLogIndex() + " out of range [0, " + proof.getTreeSize() + ")");
    }

    byte[] raw;
    try {
      raw = Base64.getDecoder().decode(entry.getBody());
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("decode entry body: " + CmaasErrors.message(e), e);
    }
    byte[] leafHash = MerkleProof.hashLeaf(raw);

    List<byte[]> hashes = new ArrayList<>();
    if (proof.getHashes() != null) {
      for (String hash : proof.getHashes()) {
        try {
          hashes.add(hexDecode(hash));
        } catch (RuntimeException e) {
          throw CmaasErrors.of("decode hash: " + CmaasErrors.message(e), e);
        }
      }
    }
    byte[] rootHash = hexDecode(proof.getRootHash());
    MerkleProof.verifyInclusion(
        proof.getLogIndex(), proof.getTreeSize(), leafHash, hashes, rootHash);
  }

  private void verifyCheckpoint(RekorEntry.InclusionProof proof) {
    String checkpoint = proof.getCheckpoint();
    if (checkpoint == null) {
      throw CmaasErrors.of("invalid checkpoint format");
    }
    String separator = "\n\u2014 ";
    int separatorIndex = checkpoint.indexOf(separator);
    if (separatorIndex < 0) {
      throw CmaasErrors.of("invalid checkpoint format");
    }
    String noteBody = checkpoint.substring(0, separatorIndex);
    String sigLine = checkpoint.substring(separatorIndex + separator.length());
    if (sigLine.endsWith("\n")) {
      sigLine = sigLine.substring(0, sigLine.length() - 1);
    }
    int spaceIndex = sigLine.indexOf(' ');
    if (spaceIndex < 0) {
      throw CmaasErrors.of("invalid checkpoint signature line");
    }
    String base64Signature = sigLine.substring(spaceIndex + 1);
    byte[] sigBytes;
    try {
      sigBytes = Base64.getDecoder().decode(base64Signature);
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("decode checkpoint signature: " + CmaasErrors.message(e), e);
    }
    if (sigBytes.length < 5) {
      throw CmaasErrors.of("checkpoint signature too short");
    }
    byte[] rawSig = Arrays.copyOfRange(sigBytes, 4, sigBytes.length);

    byte[] noteHash = CryptoUtils.sha256(noteBody.getBytes(StandardCharsets.UTF_8));
    if (!EcdsaUtils.verifyDigest(rekorV1PubKey, noteHash, rawSig)) {
      throw CmaasErrors.of("checkpoint signature verification failed");
    }

    String trimmed = noteBody;
    while (trimmed.endsWith("\n")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    String[] lines = trimmed.split("\n", -1);
    if (lines.length < 3) {
      throw CmaasErrors.of("checkpoint note body too short");
    }
    long checkpointTreeSize;
    try {
      checkpointTreeSize = Long.parseLong(lines[1].trim());
    } catch (NumberFormatException e) {
      throw CmaasErrors.of("parse checkpoint tree size: " + CmaasErrors.message(e), e);
    }
    if (checkpointTreeSize != proof.getTreeSize()) {
      throw CmaasErrors.of(
          "checkpoint tree size mismatch: checkpoint="
              + checkpointTreeSize
              + " proof="
              + proof.getTreeSize());
    }
    byte[] cpRoot;
    byte[] proofRoot;
    try {
      cpRoot = Base64.getDecoder().decode(lines[2].trim());
      proofRoot = hexDecode(proof.getRootHash());
    } catch (RuntimeException e) {
      throw CmaasErrors.of("decode checkpoint root hash: " + CmaasErrors.message(e), e);
    }
    if (!Arrays.equals(cpRoot, proofRoot)) {
      throw CmaasErrors.of("checkpoint root hash mismatch");
    }
  }

  private void verifySet(RekorEntry entry) {
    SetPayload payload = new SetPayload();
    payload.body = entry.getBody();
    payload.integratedTime = entry.getIntegratedTime();
    payload.logID = entry.getLogID();
    payload.logIndex = entry.getLogIndex();

    byte[] canonical;
    try {
      canonical = Json.toJsonBytes(payload);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("marshal SET payload: " + CmaasErrors.message(e), e);
    }
    byte[] signature;
    try {
      signature = Base64.getDecoder().decode(entry.getVerification().getSignedEntryTimestamp());
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("decode SET signature: " + CmaasErrors.message(e), e);
    }
    byte[] hash = CryptoUtils.sha256(canonical);
    if (!EcdsaUtils.verifyDigest(rekorV1PubKey, hash, signature)) {
      throw CmaasErrors.of("SET signature verification failed");
    }
  }

  private static String publicKeyID(ECPublicKey key) {
    return CryptoUtils.toHex(CryptoUtils.sha256(key.getEncoded()));
  }

  private static boolean publicKeysEqual(ECPublicKey left, ECPublicKey right) {
    return publicKeyID(left).equals(publicKeyID(right));
  }

  /** Compares two PEM-encoded ECDSA public keys by canonical DER. */
  public static boolean publicKeysEqual(String leftPem, String rightPem) {
    try {
      ECPublicKey left = CryptoUtils.parseEcdsaPubKeyFromPem(leftPem);
      ECPublicKey right = CryptoUtils.parseEcdsaPubKeyFromPem(rightPem);
      return publicKeysEqual(left, right);
    } catch (RuntimeException e) {
      return false;
    }
  }

  private static byte[] hexDecode(String hex) {
    return CryptoUtils.fromHex(hex);
  }

  private static String trimRight(String value, String suffix) {
    if (value == null) {
      return "";
    }
    String result = value;
    while (result.endsWith(suffix) && result.length() >= suffix.length()) {
      result = result.substring(0, result.length() - suffix.length());
    }
    return result;
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }

  private static class SetPayload {
    @SerializedName("body")
    public String body;

    @SerializedName("integratedTime")
    public long integratedTime;

    @SerializedName("logID")
    public String logID;

    @SerializedName("logIndex")
    public long logIndex;
  }
}
