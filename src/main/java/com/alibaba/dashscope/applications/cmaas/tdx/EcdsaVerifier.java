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

package com.alibaba.dashscope.applications.cmaas.tdx;

import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.EcdsaUtils;
import java.security.interfaces.ECPublicKey;

/**
 * ECDSA verification over a precomputed SHA-256 digest, delegating to the shared
 * BouncyCastle-backed {@link EcdsaUtils}. Mirrors the Go helpers in {@code pkg/tdx/utils.go}.
 */
public final class EcdsaVerifier {

  private EcdsaVerifier() {}

  /** Verifies a signature over {@code message} (SHA-256 hashed first). */
  public static boolean verifyEcdsaSignature(
      ECPublicKey publicKey, byte[] message, byte[] signature) {
    return EcdsaUtils.verifyMessage(publicKey, message, signature);
  }

  /** Verifies a signature over a precomputed SHA-256 digest. */
  public static boolean verifyDigest(ECPublicKey publicKey, byte[] digest, byte[] signature) {
    return EcdsaUtils.verifyDigest(publicKey, digest, signature);
  }

  /** Parses an ECDSA public key from a 64-byte raw (x || y) key. */
  public static ECPublicKey parseEcdsaPublicKey(byte[] rawKey) {
    return EcdsaUtils.parseRawPublicKey(rawKey);
  }

  static byte[] sha256(byte[] message) {
    return CryptoUtils.sha256(message);
  }
}
