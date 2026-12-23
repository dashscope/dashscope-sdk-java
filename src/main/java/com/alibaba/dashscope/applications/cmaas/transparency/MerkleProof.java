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
import java.util.Arrays;
import java.util.List;

/**
 * RFC 6962 Merkle tree hashing and inclusion proof verification. Ports the algorithm used by {@code
 * github.com/transparency-dev/merkle/proof}.
 */
public final class MerkleProof {

  private static final byte LEAF_PREFIX = 0x00;
  private static final byte NODE_PREFIX = 0x01;

  private MerkleProof() {}

  public static byte[] hashLeaf(byte[] leaf) {
    byte[] input = new byte[1 + leaf.length];
    input[0] = LEAF_PREFIX;
    System.arraycopy(leaf, 0, input, 1, leaf.length);
    return CryptoUtils.sha256(input);
  }

  public static byte[] hashChildren(byte[] left, byte[] right) {
    byte[] input = new byte[1 + left.length + right.length];
    input[0] = NODE_PREFIX;
    System.arraycopy(left, 0, input, 1, left.length);
    System.arraycopy(right, 0, input, 1 + left.length, right.length);
    return CryptoUtils.sha256(input);
  }

  /** Verifies an RFC 6962 inclusion proof. */
  public static void verifyInclusion(
      long index, long size, byte[] leafHash, List<byte[]> proof, byte[] root) {
    byte[] computed = rootFromInclusionProof(index, size, leafHash, proof);
    if (!Arrays.equals(computed, root)) {
      throw CmaasErrors.of("calculated root does not match expected root");
    }
  }

  public static byte[] rootFromInclusionProof(
      long index, long size, byte[] leafHash, List<byte[]> proof) {
    if (index >= size) {
      throw CmaasErrors.of("index is beyond size: " + index + " >= " + size);
    }
    int inner = innerProofSize(index, size);
    int border = Long.bitCount(index >>> inner);
    if (proof.size() != inner + border) {
      throw CmaasErrors.of("wrong proof size " + proof.size() + ", want " + (inner + border));
    }
    byte[] result = chainInner(leafHash, proof.subList(0, inner), index);
    result = chainBorderRight(result, proof.subList(inner, proof.size()));
    return result;
  }

  private static int innerProofSize(long index, long size) {
    return 64 - Long.numberOfLeadingZeros(index ^ (size - 1));
  }

  private static byte[] chainInner(byte[] seed, List<byte[]> proof, long index) {
    byte[] result = seed;
    for (int i = 0; i < proof.size(); i++) {
      byte[] hash = proof.get(i);
      if (((index >>> i) & 1L) == 0) {
        result = hashChildren(result, hash);
      } else {
        result = hashChildren(hash, result);
      }
    }
    return result;
  }

  private static byte[] chainBorderRight(byte[] seed, List<byte[]> proof) {
    byte[] result = seed;
    for (byte[] hash : proof) {
      result = hashChildren(hash, result);
    }
    return result;
  }
}
