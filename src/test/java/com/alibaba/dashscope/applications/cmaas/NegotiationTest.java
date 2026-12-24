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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.errors.ApiStatusException;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class NegotiationTest {
  private final KeyPair clientKey = CryptoUtils.generateP256KeyPair();
  private final KeyPair serverKey = CryptoUtils.generateP256KeyPair();
  private final String serverPublicKey =
      CryptoUtils.convertEcdsaPubKeyToPem((ECPublicKey) serverKey.getPublic());
  private final RuntimeException verificationFailure =
      new IllegalStateException("invalid evidence");
  private final PubKeyCache cache = new PubKeyCache(Duration.ofHours(1));

  @Test
  void rejectsAttestationFailureWhenFallbackIsDisabled() {
    ApiStatusException error = assertThrows(ApiStatusException.class, () -> negotiate(false));
    assertSame(verificationFailure, error.getCause());
    assertNull(cache.get(serverPublicKey));
  }

  @Test
  void allowsAttestationFallbackWithoutCachingPublicKey() {
    Negotiation.KeyNegotiationResult result = negotiate(true);
    assertEquals(32, result.sessionKey.length);
    assertNull(result.attestation.getVerifiedAt());
    assertSame(verificationFailure, result.attestation.getFallbackReason().getCause());
    assertNull(cache.get(serverPublicKey));
  }

  private Negotiation.KeyNegotiationResult negotiate(boolean allowFallback) {
    ECPublicKey ephemeral = (ECPublicKey) CryptoUtils.generateP256KeyPair().getPublic();
    JsonObject bundle = new JsonObject();
    bundle.addProperty("server_public_key", serverPublicKey);
    bundle.addProperty("ephemeral_key_share", CryptoUtils.convertEcdsaPubKeyToPem(ephemeral));
    bundle.addProperty(
        "signature",
        Base64.getEncoder()
            .encodeToString(
                CryptoUtils.signEcdsaPublicKey(ephemeral, (ECPrivateKey) serverKey.getPrivate())));
    bundle.addProperty("tee_type", "TEST");
    bundle.add("evidence", new JsonObject());
    JsonObject output = new JsonObject();
    output.addProperty("protocol_version", 1);
    output.add("attestation_bundle", bundle);

    AttestationVerifier.TeeVerifier teeVerifier =
        new AttestationVerifier.TeeVerifier() {
          @Override
          public void verifyEvidence(JsonElement evidence, String serverPubKeyPem) {
            throw verificationFailure;
          }

          @Override
          public JsonElement extractDetails(JsonElement evidence) {
            return null;
          }
        };
    return new Negotiation.KeyNegotiationVerifier(
            cache,
            Collections.singletonMap("TEST", teeVerifier),
            Collections.emptyMap(),
            allowFallback)
        .finishKeyNegotiation(
            (ECPrivateKey) clientKey.getPrivate(),
            CryptoUtils.marshalEcdhPublicKey((ECPublicKey) clientKey.getPublic()),
            output);
  }
}
