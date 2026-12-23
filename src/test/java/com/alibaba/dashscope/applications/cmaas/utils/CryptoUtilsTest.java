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

package com.alibaba.dashscope.applications.cmaas.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import java.util.Base64;
import org.bouncycastle.util.encoders.DecoderException;
import org.junit.jupiter.api.Test;

/** Regression tests for crypto helpers (port of Go's crypto_test.go cases). */
public class CryptoUtilsTest {

  @Test
  public void parsesValidUncompressedPoint() {
    KeyPair kp = CryptoUtils.generateP256KeyPair();
    byte[] raw = CryptoUtils.marshalEcdhPublicKey((ECPublicKey) kp.getPublic());
    assertEquals(65, raw.length);
    ECPublicKey parsed = CryptoUtils.parseEcdhPublicKeyFromRaw(raw);
    assertArrayEquals(raw, CryptoUtils.marshalEcdhPublicKey(parsed));
  }

  @Test
  public void rejectsMalformedEcdhPublicKeyLengths() {
    KeyPair kp = CryptoUtils.generateP256KeyPair();
    byte[] raw = CryptoUtils.marshalEcdhPublicKey((ECPublicKey) kp.getPublic());

    // 64 bytes: one coordinate byte short. Go's ecdh.NewPublicKey rejects anything
    // other than exactly 0x04 || X(32) || Y(32); re-splitting must not happen.
    byte[] short64 = Arrays.copyOf(raw, 64);
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdhPublicKeyFromRaw(short64));

    // 66 bytes: previously escaped as a bare JDK RuntimeException from ECUtil; must
    // surface as CryptoException per the method's error contract.
    byte[] long66 = Arrays.copyOf(raw, 66);
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdhPublicKeyFromRaw(long66));

    // Wrong prefix / empty / null.
    byte[] badPrefix = raw.clone();
    badPrefix[0] = 0x02;
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdhPublicKeyFromRaw(badPrefix));
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdhPublicKeyFromRaw(new byte[0]));
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdhPublicKeyFromRaw(null));
  }

  @Test
  public void pemRoundTripPreservesPublicKey() {
    KeyPair kp = CryptoUtils.generateP256KeyPair();
    String pem = CryptoUtils.convertEcdsaPubKeyToPem((ECPublicKey) kp.getPublic());
    ECPublicKey parsed = CryptoUtils.parseEcdsaPubKeyFromPem(pem);
    assertArrayEquals(kp.getPublic().getEncoded(), parsed.getEncoded());
  }

  @Test
  public void pemEncodingMatchesGoPemEncodeLayout() {
    KeyPair kp = CryptoUtils.generateP256KeyPair();
    byte[] pem = CryptoUtils.convertEcdsaPubKeyToPemBytes((ECPublicKey) kp.getPublic());

    // Signatures are computed over these bytes, so they must match Go's pem.Encode exactly:
    // LF line endings, base64 wrapped at 64 columns, trailing newline after END.
    String base64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
    StringBuilder expected = new StringBuilder("-----BEGIN PUBLIC KEY-----\n");
    for (int i = 0; i < base64.length(); i += 64) {
      expected.append(base64, i, Math.min(i + 64, base64.length())).append('\n');
    }
    expected.append("-----END PUBLIC KEY-----\n");
    assertEquals(expected.toString(), new String(pem, StandardCharsets.US_ASCII));
  }

  @Test
  public void rejectsMalformedPem() {
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdsaPubKeyFromPem("not a pem"));
    assertThrows(CryptoException.class, () -> CryptoUtils.parseEcdsaPubKeyFromPem(""));
  }

  @Test
  public void hexRoundTripPreservesBytes() {
    byte[] bytes = {0, 1, 127, (byte) 128, (byte) 255};
    assertArrayEquals(bytes, CryptoUtils.fromHex(CryptoUtils.toHex(bytes)));
    assertArrayEquals(bytes, CryptoUtils.fromHex("00017F80FF"));
    assertArrayEquals(new byte[0], CryptoUtils.fromHex(null));
    assertArrayEquals(new byte[0], CryptoUtils.fromHex(""));
  }

  @Test
  public void rejectsNonHexInputWithoutIgnoringWhitespace() {
    for (String value : new String[] {"0 1", "00 ", "\t00", "00\n", "00\r", "a", "abc", "0g"}) {
      assertThrows(DecoderException.class, () -> CryptoUtils.fromHex(value));
    }
  }

  @Test
  public void sliceCopiesExactRange() {
    byte[] input = {1, 2, 3};
    byte[] sliced = CryptoUtils.slice(input, 1, 3);
    assertArrayEquals(new byte[] {2, 3}, sliced);
    sliced[0] = 9;
    assertArrayEquals(new byte[] {1, 2, 3}, input);
    assertArrayEquals(new byte[0], CryptoUtils.slice(input, 3, 3));
  }

  @Test
  public void sliceRejectsTruncatedAndInvalidRanges() {
    byte[] input = {1};
    assertThrows(IndexOutOfBoundsException.class, () -> CryptoUtils.slice(input, 0, 2));
    assertThrows(IndexOutOfBoundsException.class, () -> CryptoUtils.slice(input, 2, 2));
    assertThrows(IndexOutOfBoundsException.class, () -> CryptoUtils.slice(input, -1, 1));
    assertThrows(IllegalArgumentException.class, () -> CryptoUtils.slice(input, 1, 0));
  }

  @Test
  public void concatPreservesBytesAndRejectsMissingInputs() {
    byte[] left = {1, 2};
    byte[] right = {3};
    assertArrayEquals(new byte[] {1, 2, 3}, CryptoUtils.concat(left, right));
    byte[] copy = CryptoUtils.concat(left, new byte[0]);
    copy[0] = 9;
    assertArrayEquals(new byte[] {1, 2}, left);
    assertThrows(NullPointerException.class, () -> CryptoUtils.concat(null, right));
    assertThrows(NullPointerException.class, () -> CryptoUtils.concat(left, null));
  }

  @Test
  public void deriveSessionKeyMatchesRfc5869Case3() {
    byte[] sharedSecret = new byte[22];
    Arrays.fill(sharedSecret, (byte) 0x0b);
    byte[] expected =
        CryptoUtils.fromHex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d");
    assertArrayEquals(
        expected, CryptoUtils.deriveSessionKey(sharedSecret, new byte[0], new byte[0]));
  }

  @Test
  public void aesGcmRoundTripRejectsTampering() {
    byte[] key = new byte[32];
    for (byte[] plaintext : new byte[][] {new byte[0], new byte[] {0, 1, (byte) 255}}) {
      byte[] ciphertext = CryptoUtils.encryptWithAesGcm(plaintext, key);
      assertEquals(12 + plaintext.length + 16, ciphertext.length);
      assertArrayEquals(plaintext, CryptoUtils.decryptWithAesGcm(ciphertext, key));
      ciphertext[ciphertext.length - 1] ^= 1;
      assertThrows(CryptoException.class, () -> CryptoUtils.decryptWithAesGcm(ciphertext, key));
    }
  }
}
