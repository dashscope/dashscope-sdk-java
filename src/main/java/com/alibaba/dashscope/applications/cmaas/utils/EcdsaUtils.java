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

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPublicKeySpec;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.ASN1Primitive;
import org.bouncycastle.asn1.ASN1Sequence;
import org.bouncycastle.asn1.x9.ECNamedCurveTable;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.signers.ECDSASigner;
import org.bouncycastle.math.ec.ECPoint;

/**
 * ECDSA helpers built on BouncyCastle. Verifies signatures against an already-computed digest
 * (matching Go's {@code ecdsa.VerifyASN1}, which does NOT hash its input) and accepts both DER and
 * P1363 (64-byte {@code r || s}) encodings.
 */
public final class EcdsaUtils {

  private static final ECDomainParameters P256 = p256();

  private EcdsaUtils() {}

  private static ECDomainParameters p256() {
    X9ECParameters parameters = ECNamedCurveTable.getByName("secp256r1");
    if (parameters == null) {
      throw new CryptoException("P-256 curve parameters unavailable");
    }
    return new ECDomainParameters(
        parameters.getCurve(), parameters.getG(), parameters.getN(), parameters.getH());
  }

  /** Verifies a signature over a message that is SHA-256 hashed first. */
  public static boolean verifyMessage(ECPublicKey publicKey, byte[] message, byte[] signature) {
    return verifyDigest(publicKey, CryptoUtils.sha256(message), signature);
  }

  /** Verifies a signature over a precomputed SHA-256 digest. */
  public static boolean verifyDigest(ECPublicKey publicKey, byte[] digest, byte[] signature) {
    if (publicKey == null || digest == null || signature == null) {
      return false;
    }
    BigInteger[] rs = decodeSignature(signature);
    if (rs == null || rs[0] == null || rs[1] == null) {
      return false;
    }
    ECPoint point =
        P256.getCurve()
            .decodePoint(
                encodeUncompressedPoint(
                    publicKey.getW().getAffineX(), publicKey.getW().getAffineY()));
    ECDSASigner signer = new ECDSASigner();
    signer.init(false, new ECPublicKeyParameters(point, P256));
    return signer.verifySignature(digest, rs[0], rs[1]);
  }

  private static byte[] encodeUncompressedPoint(BigInteger x, BigInteger y) {
    byte[] out = new byte[65];
    out[0] = 0x04;
    System.arraycopy(CryptoUtils.toFixedLength(x, 32), 0, out, 1, 32);
    System.arraycopy(CryptoUtils.toFixedLength(y, 32), 0, out, 33, 32);
    return out;
  }

  private static BigInteger[] decodeSignature(byte[] signature) {
    try {
      if (signature.length == 64) {
        return new BigInteger[] {
          new BigInteger(1, CryptoUtils.slice(signature, 0, 32)),
          new BigInteger(1, CryptoUtils.slice(signature, 32, 64))
        };
      }
      ASN1Sequence sequence = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(signature));
      if (sequence.size() < 2) {
        return null;
      }
      return new BigInteger[] {
        ASN1Integer.getInstance(sequence.getObjectAt(0)).getValue(),
        ASN1Integer.getInstance(sequence.getObjectAt(1)).getValue()
      };
    } catch (Exception e) {
      return null;
    }
  }

  /** Parses an ECDSA public key from a 64-byte raw {@code x || y} key. */
  public static ECPublicKey parseRawPublicKey(byte[] rawKey) {
    if (rawKey == null || rawKey.length != 64) {
      throw new CryptoException("raw key must be 64 bytes long");
    }
    byte[] uncompressed = new byte[65];
    uncompressed[0] = 0x04;
    System.arraycopy(rawKey, 0, uncompressed, 1, 64);
    ECPoint point;
    try {
      point = P256.getCurve().decodePoint(uncompressed);
    } catch (RuntimeException e) {
      throw new CryptoException("failed to parse public key: " + e.getMessage(), e);
    }
    BigInteger x = point.getAffineXCoord().toBigInteger();
    BigInteger y = point.getAffineYCoord().toBigInteger();
    try {
      ECParameterSpec spec = CryptoUtils.p256ParameterSpec();
      KeyFactory factory = KeyFactory.getInstance("EC");
      return (ECPublicKey)
          factory.generatePublic(new ECPublicKeySpec(new java.security.spec.ECPoint(x, y), spec));
    } catch (Exception e) {
      throw new CryptoException("failed to parse public key: " + e.getMessage(), e);
    }
  }
}
