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

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.util.BigIntegers;
import org.bouncycastle.util.encoders.Hex;

/**
 * Cryptographic helpers mirroring {@code pkg/utils/crypto.go}: PEM (de)serialization, AES-GCM
 * encryption, ECDH key agreement, HKDF-SHA256 session key derivation and ECDSA signatures.
 */
public final class CryptoUtils {

  private static final String EC = "EC";
  private static final String ECDH = "ECDH";
  private static final SecureRandom RANDOM = new SecureRandom();

  private CryptoUtils() {}

  // ------------------------------------------------------------------
  // Key generation helpers
  // ------------------------------------------------------------------

  public static KeyPair generateP256KeyPair() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance(EC);
      generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to generate P-256 key pair", e);
    }
  }

  private static ECPublicKey decodePublicKey(PublicKey publicKey) {
    if (!(publicKey instanceof ECPublicKey)) {
      throw new CryptoException("parsed key is not an ECDSA public key");
    }
    return (ECPublicKey) publicKey;
  }

  // ------------------------------------------------------------------
  // PEM encoding / decoding
  // ------------------------------------------------------------------

  public static String convertEcdsaPubKeyToPem(ECPublicKey publicKey) {
    return new String(convertEcdsaPubKeyToPemBytes(publicKey), StandardCharsets.US_ASCII);
  }

  public static byte[] convertEcdsaPubKeyToPemBytes(ECPublicKey publicKey) {
    StringWriter writer = new StringWriter();
    try (JcaPEMWriter pemWriter = new JcaPEMWriter(writer)) {
      pemWriter.writeObject(publicKey);
    } catch (IOException e) {
      throw new CryptoException("failed to encode public key", e);
    }
    // Signatures are computed over these exact bytes and must stay identical to Go's
    // pem.Encode, which always emits LF line endings.
    String pem = writer.toString().replace("\r\n", "\n");
    return pem.getBytes(StandardCharsets.US_ASCII);
  }

  public static ECPublicKey parseEcdsaPubKeyFromPem(String pem) {
    try (PEMParser parser = new PEMParser(new StringReader(pem))) {
      Object parsed = parser.readObject();
      if (!(parsed instanceof SubjectPublicKeyInfo)) {
        throw new CryptoException("failed to parse public key: not a PEM public key block");
      }
      return decodePublicKey(new JcaPEMKeyConverter().getPublicKey((SubjectPublicKeyInfo) parsed));
    } catch (IOException e) {
      throw new CryptoException("failed to parse public key", e);
    }
  }

  // ------------------------------------------------------------------
  // ECDH
  // ------------------------------------------------------------------

  /** Marshals an EC public key into the uncompressed point form (0x04 || X || Y). */
  public static byte[] marshalEcdhPublicKey(ECPublicKey publicKey) {
    if (publicKey == null) {
      throw new CryptoException("ECDH public key is nil");
    }
    ECParameterSpec spec = publicKey.getParams();
    int fieldSize = (spec.getCurve().getField().getFieldSize() + 7) / 8;
    byte[] x = toFixedLength(publicKey.getW().getAffineX(), fieldSize);
    byte[] y = toFixedLength(publicKey.getW().getAffineY(), fieldSize);
    return org.bouncycastle.util.Arrays.concatenate(new byte[] {0x04}, x, y);
  }

  /** Parses an uncompressed point (0x04 || X || Y) into an EC public key on P-256. */
  public static ECPublicKey parseEcdhPublicKeyFromRaw(byte[] raw) {
    ECParameterSpec spec = p256ParameterSpec();
    int coordinateLength = (spec.getCurve().getField().getFieldSize() + 7) / 8;
    // Match Go's ecdh.NewPublicKey: the encoding must be exactly 0x04 || X || Y with X
    // and Y one field element each (65 bytes for P-256); reject any other length instead
    // of silently re-splitting coordinates.
    if (raw == null || raw.length != 1 + 2 * coordinateLength || raw[0] != 0x04) {
      throw new CryptoException("ECDH public key is invalid: expected uncompressed point");
    }
    BigInteger x = new BigInteger(1, slice(raw, 1, 1 + coordinateLength));
    BigInteger y = new BigInteger(1, slice(raw, 1 + coordinateLength, raw.length));
    try {
      KeyFactory factory = KeyFactory.getInstance(EC);
      return decodePublicKey(factory.generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec)));
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to parse ECDH public key", e);
    } catch (RuntimeException e) {
      // JDK internals (e.g. ECUtil.encodePoint) signal out-of-range coordinates with
      // unchecked exceptions; fold them into the CryptoException contract like Go's error.
      throw new CryptoException("failed to parse ECDH public key", e);
    }
  }

  public static ECParameterSpec p256ParameterSpec() {
    try {
      AlgorithmParameters parameters = AlgorithmParameters.getInstance(EC);
      parameters.init(new ECGenParameterSpec("secp256r1"));
      return parameters.getParameterSpec(ECParameterSpec.class);
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to load P-256 parameters", e);
    }
  }

  public static byte[] computeEcdhSharedSecret(ECPrivateKey privateKey, ECPublicKey peerPublicKey) {
    try {
      KeyAgreement agreement = KeyAgreement.getInstance(ECDH);
      agreement.init(privateKey);
      agreement.doPhase(peerPublicKey, true);
      return agreement.generateSecret();
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to compute ECDH shared secret", e);
    }
  }

  /** Computes the ECDH shared secret from a raw peer point. */
  public static byte[] computeEcdhSharedSecret(ECPrivateKey privateKey, byte[] peerPublicKey) {
    return computeEcdhSharedSecret(privateKey, parseEcdhPublicKeyFromRaw(peerPublicKey));
  }

  // ------------------------------------------------------------------
  // AES-GCM
  // ------------------------------------------------------------------

  private static final int GCM_NONCE_LENGTH = 12;
  private static final int GCM_TAG_BITS = 128;
  private static final byte[] NO_HEADER = {};

  /** Returns nonce || ciphertext || tag, with no associated data (ordinary CMaaS content). */
  public static byte[] encryptWithAesGcm(byte[] plaintext, byte[] sessionKey) {
    return encryptWithAesGcmAndHeader(plaintext, sessionKey, NO_HEADER);
  }

  /**
   * Returns header || nonce || ciphertext || tag. The header is public but authenticated as AAD.
   */
  public static byte[] encryptWithAesGcmAndHeader(
      byte[] plaintext, byte[] sessionKey, byte[] header) {
    validateSessionKey(sessionKey);
    try {
      byte[] nonce = new byte[GCM_NONCE_LENGTH];
      RANDOM.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE,
          new SecretKeySpec(sessionKey, "AES"),
          new GCMParameterSpec(GCM_TAG_BITS, nonce));
      cipher.updateAAD(header);
      int offset = header.length + nonce.length;
      byte[] object = new byte[offset + cipher.getOutputSize(plaintext.length)];
      System.arraycopy(header, 0, object, 0, header.length);
      System.arraycopy(nonce, 0, object, header.length, nonce.length);
      cipher.doFinal(plaintext, 0, plaintext.length, object, offset);
      return object;
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to encrypt data", e);
    }
  }

  public static byte[] decryptWithAesGcm(byte[] ciphertext, byte[] sessionKey) {
    validateSessionKey(sessionKey);
    if (ciphertext.length < GCM_NONCE_LENGTH) {
      throw new CryptoException("ciphertext too short");
    }
    byte[] nonce = slice(ciphertext, 0, GCM_NONCE_LENGTH);
    byte[] sealed = slice(ciphertext, GCM_NONCE_LENGTH, ciphertext.length);
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(sessionKey, "AES"),
          new GCMParameterSpec(GCM_TAG_BITS, nonce));
      return cipher.doFinal(sealed);
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to decrypt data", e);
    }
  }

  private static void validateSessionKey(byte[] sessionKey) {
    if (sessionKey == null || sessionKey.length != 32) {
      throw new CryptoException("invalid session key length: expected 32 bytes");
    }
  }

  // ------------------------------------------------------------------
  // HKDF-SHA256
  // ------------------------------------------------------------------

  public static byte[] deriveSessionKey(
      byte[] sharedSecret, byte[] clientPublicKey, byte[] serverPublicKey) {
    byte[] info = concat(clientPublicKey, serverPublicKey);
    return hkdfSha256(sharedSecret, new byte[32], info, 32);
  }

  private static byte[] hkdfSha256(byte[] ikm, byte[] salt, byte[] info, int length) {
    HKDFBytesGenerator generator = new HKDFBytesGenerator(new SHA256Digest());
    generator.init(new HKDFParameters(ikm, salt, info));
    byte[] output = new byte[length];
    generator.generateBytes(output, 0, length);
    return output;
  }

  // ------------------------------------------------------------------
  // ECDSA signatures
  // ------------------------------------------------------------------

  public static byte[] signEcdsaPublicKey(
      ECPublicKey publicKeyToSign, ECPrivateKey signingPrivateKey) {
    byte[] pem = convertEcdsaPubKeyToPemBytes(publicKeyToSign);
    try {
      Signature signature = Signature.getInstance("SHA256withECDSA");
      signature.initSign(signingPrivateKey, RANDOM);
      signature.update(pem);
      return signature.sign();
    } catch (GeneralSecurityException e) {
      throw new CryptoException("failed to sign data", e);
    }
  }

  public static void verifyEcdsaPublicKeySignature(
      ECPublicKey publicKey, byte[] signatureDer, ECPublicKey signingPublicKey) {
    byte[] pem = convertEcdsaPubKeyToPemBytes(publicKey);
    try {
      Signature signature = Signature.getInstance("SHA256withECDSA");
      signature.initVerify(signingPublicKey);
      signature.update(pem);
      if (!signature.verify(signatureDer)) {
        throw new CryptoException("signature verification failed");
      }
    } catch (GeneralSecurityException e) {
      throw new CryptoException("signature verification failed", e);
    }
  }

  // ------------------------------------------------------------------
  // Misc
  // ------------------------------------------------------------------

  public static byte[] sha256(byte[] data) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(data);
    } catch (GeneralSecurityException e) {
      throw new CryptoException("SHA-256 unavailable", e);
    }
  }

  public static byte[] sha256(String data) {
    return sha256(data.getBytes(StandardCharsets.UTF_8));
  }

  public static String toHex(byte[] data) {
    return Hex.toHexString(data);
  }

  public static byte[] fromHex(String hex) {
    if (hex == null) {
      return new byte[0];
    }
    return Hex.decodeStrict(hex);
  }

  public static byte[] slice(byte[] data, int from, int to) {
    if (to > data.length) {
      throw new IndexOutOfBoundsException("slice end exceeds input length");
    }
    return Arrays.copyOfRange(data, from, to);
  }

  public static byte[] concat(byte[] left, byte[] right) {
    return org.bouncycastle.util.Arrays.concatenate(
        Objects.requireNonNull(left), Objects.requireNonNull(right));
  }

  /** Left-pads ({@code 0x00}) a positive integer to exactly {@code length} bytes. */
  static byte[] toFixedLength(BigInteger value, int length) {
    return BigIntegers.asUnsignedByteArray(length, value);
  }
}
