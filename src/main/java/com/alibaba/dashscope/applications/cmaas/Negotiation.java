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
import com.alibaba.dashscope.applications.cmaas.transparency.LogEntry;
import com.alibaba.dashscope.applications.cmaas.transparency.ReleaseManifest;
import com.alibaba.dashscope.applications.cmaas.transparency.TranslogService;
import com.alibaba.dashscope.applications.cmaas.transparency.Transparency;
import com.alibaba.dashscope.applications.cmaas.transparency.TransparencyConstants;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasProtocol;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Key negotiation and attestation verification (port of {@code sdk/negotiation.go}). */
final class Negotiation {

  private static final Logger LOG = LoggerFactory.getLogger(Negotiation.class);

  private Negotiation() {}

  /** Result of building a key negotiation request. */
  static final class KeyNegotiationRequest {
    final DashScopeMessage message;
    final KeyPair clientKeyPair;
    final byte[] clientPublicKey;

    KeyNegotiationRequest(DashScopeMessage message, KeyPair clientKeyPair, byte[] clientPublicKey) {
      this.message = message;
      this.clientKeyPair = clientKeyPair;
      this.clientPublicKey = clientPublicKey;
    }
  }

  static KeyNegotiationRequest buildKeyNegotiationRequest(ModelRoute route, String model) {
    KeyPair clientKeyPair = CryptoUtils.generateP256KeyPair();
    ECPublicKey publicKey = (ECPublicKey) clientKeyPair.getPublic();
    String clientPubKeyPem = CryptoUtils.convertEcdsaPubKeyToPem(publicKey);
    byte[] clientPubKey = CryptoUtils.marshalEcdhPublicKey(publicKey);

    Map<String, Object> input = new LinkedHashMap<>();
    input.put("client_public_key", clientPubKeyPem);
    input.put("action", "key_negotiation");
    input.put("protocol_version", CmaasProtocol.CURRENT_PROTOCOL_VERSION);

    DashScopeMessage.DashScopePayload payload = new DashScopeMessage.DashScopePayload();
    payload.taskGroup = route.getTaskGroup();
    payload.task = route.getTask();
    payload.function = route.getFunction();
    payload.model = model;
    payload.input = input;

    return new KeyNegotiationRequest(
        new DashScopeMessage(null, payload), clientKeyPair, clientPubKey);
  }

  /** Bundles the verification dependencies shared by the Client and SessionManager paths. */
  static final class KeyNegotiationVerifier {
    private final PubKeyCache pubKeyCache;
    private final Map<String, AttestationVerifier.TeeVerifier> teeVerifiers;
    private final Map<String, TranslogService> transparencyServices;
    private final boolean allowFallback;

    KeyNegotiationVerifier(
        PubKeyCache pubKeyCache,
        Map<String, AttestationVerifier.TeeVerifier> teeVerifiers,
        Map<String, TranslogService> transparencyServices,
        boolean allowFallback) {
      this.pubKeyCache = pubKeyCache;
      this.teeVerifiers = teeVerifiers;
      this.transparencyServices = transparencyServices;
      this.allowFallback = allowFallback;
    }

    Map<String, AttestationVerifier.TeeVerifier> getTeeVerifiers() {
      return teeVerifiers;
    }

    /** Pre-populates the verified-public-key cache (test helper). */
    void putPubKeyCacheForTest(String pubKeyPem, java.time.Instant verifiedAt) {
      if (pubKeyCache != null) {
        pubKeyCache.put(pubKeyPem, verifiedAt);
      }
    }

    KeyNegotiationResult finishKeyNegotiation(
        ECPrivateKey clientPrivateKey, byte[] clientPublicKey, JsonElement output) {
      KeyNegotiationOutput keyNegOutput;
      try {
        keyNegOutput = Json.treeToValue(output, KeyNegotiationOutput.class);
      } catch (RuntimeException e) {
        throw CmaasErrors.of(
            "failed to parse key negotiation output: " + CmaasErrors.message(e), e);
      }
      if (keyNegOutput.getProtocolVersion() != 0
          && keyNegOutput.getProtocolVersion() != CmaasProtocol.CURRENT_PROTOCOL_VERSION) {
        throw CmaasErrors.of(
            "unsupported protocol_version in key negotiation response: "
                + keyNegOutput.getProtocolVersion());
      }

      AttestationBundle bundle = keyNegOutput.getAttestationBundle();
      if (bundle == null) {
        throw CmaasErrors.of("missing attestation_bundle in key negotiation response");
      }
      if (isEmpty(bundle.getServerPublicKey())) {
        throw CmaasErrors.of("missing server_public_key in attestation bundle");
      }
      if (isEmpty(bundle.getEphemeralKeyShare())) {
        throw CmaasErrors.of("missing ephemeral_key_share in attestation bundle");
      }
      if (isEmpty(bundle.getSignature())) {
        throw CmaasErrors.of("missing signature in attestation bundle");
      }

      String serverPubKeyPem = bundle.getServerPublicKey();

      // Cache hit: reuse previously verified result, derive new session key.
      Instant cachedVerifiedAt = pubKeyCache == null ? null : pubKeyCache.get(serverPubKeyPem);
      if (cachedVerifiedAt != null) {
        byte[] sessionKey =
            deriveSessionKeyFromEphemeral(
                clientPrivateKey,
                clientPublicKey,
                bundle.getEphemeralKeyShare(),
                bundle.getSignature(),
                serverPubKeyPem);
        AttestationResult result = new AttestationResult();
        result.setVerifiedAt(cachedVerifiedAt);
        result.setBundle(bundle);
        return new KeyNegotiationResult(sessionKey, result, keyNegOutput);
      }

      Throwable verificationError = null;
      if (bundle.getEvidence() == null || bundle.getEvidence().isJsonNull()) {
        verificationError = CmaasErrors.of("missing evidence in attestation bundle");
      }
      AttestationVerifier.TeeVerifier verifier = teeVerifiers.get(bundle.getTeeType());
      if (verificationError == null && verifier == null) {
        verificationError = CmaasErrors.of("unsupported TEE type: " + bundle.getTeeType());
      }
      if (verificationError == null) {
        try {
          verifier.verifyEvidence(bundle.getEvidence(), serverPubKeyPem);
        } catch (RuntimeException e) {
          verificationError =
              CmaasErrors.of("TEE verification failed: " + CmaasErrors.message(e), e);
        }
      }

      if (verificationError == null && bundle.getTransparency() == null) {
        verificationError = CmaasErrors.of("missing transparency data in attestation bundle");
      }
      if (verificationError == null
          && (bundle.getTransparency().getLogEntries() == null
              || bundle.getTransparency().getLogEntries().isEmpty())) {
        verificationError = CmaasErrors.of("no transparency log entries in attestation bundle");
      }
      if (verificationError == null) {
        try {
          verifyTransparencyLogEntries(
              bundle.getTransparency().getReleaseManifest(),
              bundle.getTransparency().getLogEntries());
        } catch (RuntimeException e) {
          verificationError =
              CmaasErrors.of("transparency log verification failed: " + CmaasErrors.message(e), e);
        }
      }
      if (verificationError == null) {
        try {
          Transparency.verifyTEEMeasurements(
              bundle.getTransparency().getReleaseManifest(),
              bundle.getEvidence(),
              bundle.getTeeType());
        } catch (RuntimeException e) {
          verificationError =
              CmaasErrors.of(
                  "TEE measurement cross-validation failed: " + CmaasErrors.message(e), e);
        }
      }
      if (verificationError != null && !allowFallback) {
        throw asCmaas(verificationError);
      }

      // Derive session key. These checks cannot be bypassed by attestation fallback.
      byte[] sessionKey =
          deriveSessionKeyFromEphemeral(
              clientPrivateKey,
              clientPublicKey,
              bundle.getEphemeralKeyShare(),
              bundle.getSignature(),
              serverPubKeyPem);

      AttestationResult result = new AttestationResult();
      result.setBundle(bundle);
      if (verificationError != null) {
        result.setFallbackReason(verificationError);
        LOG.warn(
            "[SECURITY][WARN] attestation verification failed; continuing with an unverified "
                + "server because AllowAttestationFallback is enabled: "
                + verificationError.getMessage());
        return new KeyNegotiationResult(sessionKey, result, keyNegOutput);
      }

      result.setVerifiedAt(Instant.now());
      if (pubKeyCache != null) {
        pubKeyCache.put(serverPubKeyPem, result.getVerifiedAt());
      }
      return new KeyNegotiationResult(sessionKey, result, keyNegOutput);
    }

    void verifyTransparencyLogEntries(ReleaseManifest manifest, List<LogEntry> entries) {
      int verified = 0;
      List<Throwable> verificationErrors = new ArrayList<>();

      for (int i = 0; i < entries.size(); i++) {
        LogEntry entry = entries.get(i);
        TranslogService service =
            transparencyServices.get(serviceKey(entry.getType(), trimRight(entry.getUrl(), "/")));
        if (service == null) {
          continue;
        }
        if (entry.getEntryVerifier() != null
            && !TransparencyConstants.VERIFICATION_MATERIAL_TYPE_PUBLIC_KEY.equals(
                entry.getEntryVerifier().getType())) {
          continue;
        }
        try {
          service.verifyLogEntry(manifest, entry);
        } catch (RuntimeException e) {
          verificationErrors.add(
              CmaasErrors.of(
                  "log_entries["
                      + i
                      + "] "
                      + entry.getType()
                      + " "
                      + entry.getUrl()
                      + ": "
                      + CmaasErrors.message(e),
                  e));
          continue;
        }
        verified++;
      }

      if (verified > 0) {
        for (Throwable error : verificationErrors) {
          LOG.warn(
              "[WARN] transparency log entry verification failed but another entry succeeded: "
                  + error.getMessage());
        }
        return;
      }
      if (!verificationErrors.isEmpty()) {
        StringBuilder builder = new StringBuilder("no supported transparency log entries verified");
        for (Throwable error : verificationErrors) {
          builder.append("; ").append(error.getMessage());
        }
        throw CmaasErrors.of(builder.toString());
      }
      throw CmaasErrors.of("no supported transparency log entries verified");
    }

    static String serviceKey(String type, String url) {
      return type + "\u0000" + url;
    }

    private static ApiStatusException asCmaas(Throwable error) {
      return error instanceof ApiStatusException
          ? (ApiStatusException) error
          : CmaasErrors.of(CmaasErrors.message(error), error);
    }
  }

  static final class KeyNegotiationResult {
    final byte[] sessionKey;
    final AttestationResult attestation;
    final KeyNegotiationOutput output;

    KeyNegotiationResult(
        byte[] sessionKey, AttestationResult attestation, KeyNegotiationOutput output) {
      this.sessionKey = sessionKey;
      this.attestation = attestation;
      this.output = output;
    }
  }

  /** Computes the shared secret and derives the session key from the ephemeral key share. */
  static byte[] deriveSessionKeyFromEphemeral(
      ECPrivateKey clientPrivateKey,
      byte[] clientPublicKey,
      String ephemeralKeySharePem,
      String signatureBase64,
      String serverPubKeyPem) {
    ECPublicKey ephemeralKey;
    try {
      ephemeralKey = CryptoUtils.parseEcdsaPubKeyFromPem(ephemeralKeySharePem);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to parse ephemeral key share: " + CmaasErrors.message(e), e);
    }

    byte[] signature;
    try {
      signature = Base64.getDecoder().decode(signatureBase64);
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("failed to decode signature: " + CmaasErrors.message(e), e);
    }

    ECPublicKey serverPubKey;
    try {
      serverPubKey = CryptoUtils.parseEcdsaPubKeyFromPem(serverPubKeyPem);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to parse server public key: " + CmaasErrors.message(e), e);
    }

    try {
      CryptoUtils.verifyEcdsaPublicKeySignature(ephemeralKey, signature, serverPubKey);
    } catch (RuntimeException e) {
      throw CmaasErrors.of(
          "ephemeral key share signature verification failed: " + CmaasErrors.message(e), e);
    }

    byte[] ephemeralEcdhPublic;
    try {
      ephemeralEcdhPublic = CryptoUtils.marshalEcdhPublicKey(ephemeralKey);
    } catch (RuntimeException e) {
      throw CmaasErrors.of(
          "failed to marshal ephemeral ECDH public key: " + CmaasErrors.message(e), e);
    }

    byte[] sharedSecret;
    try {
      sharedSecret = CryptoUtils.computeEcdhSharedSecret(clientPrivateKey, ephemeralEcdhPublic);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to compute ECDH shared secret: " + CmaasErrors.message(e), e);
    }

    byte[] sessionKey;
    try {
      sessionKey = CryptoUtils.deriveSessionKey(sharedSecret, clientPublicKey, ephemeralEcdhPublic);
    } finally {
      java.util.Arrays.fill(sharedSecret, (byte) 0);
    }
    return sessionKey;
  }

  private static boolean isEmpty(String value) {
    return value == null || value.isEmpty();
  }

  static String trimRight(String value, String suffix) {
    if (value == null) {
      return "";
    }
    String result = value;
    while (result.endsWith(suffix) && result.length() >= suffix.length()) {
      result = result.substring(0, result.length() - suffix.length());
    }
    return result;
  }
}
