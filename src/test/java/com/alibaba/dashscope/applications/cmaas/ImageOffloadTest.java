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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class ImageOffloadTest {
  private static final String PREFIX = "data:application/octet-stream;base64,";

  /** Independent gateway-side reader of Go's CMAASENC v1 wire layout. */
  static String decryptImage(String url, byte[] key) {
    assertTrue(url.startsWith(PREFIX), "missing media offload prefix");
    byte[] object = Base64.getDecoder().decode(url.substring(PREFIX.length()));
    assertEquals("CMAASENC", new String(object, 0, 8, StandardCharsets.US_ASCII));
    assertEquals(1, object[8]);
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(key, "AES"),
          new GCMParameterSpec(128, object, 9, 12));
      cipher.updateAAD(object, 0, 9);
      ByteBuffer plain = ByteBuffer.wrap(cipher.doFinal(object, 21, object.length - 21));
      byte[] mime = new byte[Short.toUnsignedInt(plain.getShort())];
      plain.get(mime);
      byte[] image = new byte[plain.remaining()];
      plain.get(image);
      return "data:"
          + new String(mime, StandardCharsets.US_ASCII)
          + ";base64,"
          + Base64.getEncoder().encodeToString(image);
    } catch (GeneralSecurityException e) {
      throw new AssertionError("invalid authenticated media object", e);
    }
  }

  @Test
  void encryptsCanonicalMimeWithFreshNonceAndRejectsAlreadyEncryptedImages() {
    byte[] key = new byte[32];
    String url = "data:IMAGE/PNG;name=sample;base64,aGVs\r\nbG8=";
    String encrypted = ImageInput.encrypt(url, key);
    assertEquals("data:image/png;base64,aGVsbG8=", decryptImage(encrypted, key));
    assertNotEquals(encrypted, ImageInput.encrypt(url, key));
    assertThrows(ValidationException.class, () -> ImageInput.encrypt(encrypted, key));
  }
}
