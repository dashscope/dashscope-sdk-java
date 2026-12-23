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
import java.nio.charset.StandardCharsets;
import org.erdtman.jcs.JsonCanonicalizer;

/** RFC 8785 (JCS) canonicalization and DSSE pre-authentication encoding. */
public final class JcsUtils {

  private JcsUtils() {}

  /** Produces an RFC 8785 canonical JSON representation of {@code value}. */
  public static byte[] jcsCanonicalize(Object value) {
    byte[] encoded = Json.toJsonBytes(value);
    try {
      return new JsonCanonicalizer(encoded).getEncodedUTF8();
    } catch (IOException e) {
      throw new CryptoException("jcs: canonicalize", e);
    }
  }

  /** Produces an RFC 8785 canonical JSON representation of an already-serialized document. */
  public static byte[] jcsCanonicalize(byte[] jsonBytes) {
    try {
      return new JsonCanonicalizer(jsonBytes).getEncodedUTF8();
    } catch (IOException e) {
      throw new CryptoException("jcs: canonicalize", e);
    }
  }

  /**
   * Builds a DSSE Pre-Authentication Encoding: {@code "DSSEv1 <len(type)> <type> <len(payload)>
   * <payload>"}.
   */
  public static byte[] dssePae(String payloadType, byte[] payload) {
    byte[] typeBytes = payloadType.getBytes(StandardCharsets.UTF_8);
    String prefix = "DSSEv1 " + typeBytes.length + " " + payloadType + " " + payload.length + " ";
    byte[] prefixBytes = prefix.getBytes(StandardCharsets.UTF_8);
    byte[] out = new byte[prefixBytes.length + payload.length];
    System.arraycopy(prefixBytes, 0, out, 0, prefixBytes.length);
    System.arraycopy(payload, 0, out, prefixBytes.length, payload.length);
    return out;
  }
}
