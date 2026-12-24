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

import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Content encryption/decryption helpers (port of {@code sdk/crypto.go}). */
final class ContentCrypto {

  private ContentCrypto() {}

  /** Encrypts content with the session key and returns base64-encoded ciphertext. */
  static String encryptContent(String content, byte[] sessionKey) {
    byte[] encrypted;
    try {
      encrypted =
          CryptoUtils.encryptWithAesGcm(content.getBytes(StandardCharsets.UTF_8), sessionKey);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to encrypt content: " + CmaasErrors.message(e), e);
    }
    return Base64.getEncoder().encodeToString(encrypted);
  }

  /** Decrypts base64-encoded ciphertext with the session key. */
  static String decryptContent(String encryptedBase64, byte[] sessionKey) {
    byte[] encrypted;
    try {
      encrypted = Base64.getDecoder().decode(encryptedBase64);
    } catch (IllegalArgumentException e) {
      throw CmaasErrors.of("failed to decode base64: " + CmaasErrors.message(e), e);
    }
    byte[] decrypted;
    try {
      decrypted = CryptoUtils.decryptWithAesGcm(encrypted, sessionKey);
    } catch (RuntimeException e) {
      throw CmaasErrors.of("failed to decrypt content: " + CmaasErrors.message(e), e);
    }
    return new String(decrypted, StandardCharsets.UTF_8);
  }
}
