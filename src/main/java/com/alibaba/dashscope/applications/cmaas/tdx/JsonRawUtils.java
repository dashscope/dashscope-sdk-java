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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Returns the exact raw bytes of a top-level JSON member's value.
 *
 * <p>The PCS collateral ({@code tcbInfo} / {@code enclaveIdentity}) is signed over the original
 * bytes, mirroring Go's {@code json.RawMessage}. Parsing into a tree and re-serializing is not
 * equivalent: key order, whitespace and number formatting can change, and the signature would no
 * longer match. This helper scans the input and copies out the member's value untouched so it can
 * be fed to the verifier directly.
 *
 * <p>It is not a general-purpose JSON parser and requires valid JSON: only members of the top-level
 * object are read, the first member with a matching name wins, and {@code null} is returned when
 * the input is not an object or the member is absent. It stops at the matching value without
 * validating the rest of the document. The returned slice is the value token exactly as written in
 * the input, without surrounding whitespace.
 */
public final class JsonRawUtils {

  private JsonRawUtils() {}

  public static byte[] extractTopLevelField(byte[] json, String fieldName) {
    if (json == null) {
      return null;
    }
    int i = skipWhitespace(json, 0);
    if (i >= json.length || json[i] != '{') {
      return null;
    }
    i++;
    while (true) {
      i = skipWhitespace(json, i);
      if (i >= json.length) {
        return null;
      }
      if (json[i] == '}') {
        return null;
      }
      if (json[i] != '"') {
        return null;
      }
      int[] cursor = new int[] {i};
      String key = readString(json, cursor);
      i = cursor[0];
      i = skipWhitespace(json, i);
      if (i >= json.length || json[i] != ':') {
        return null;
      }
      i++;
      i = skipWhitespace(json, i);
      int valueStart = i;
      int valueEnd = skipValue(json, i);
      if (valueEnd < 0) {
        return null;
      }
      if (fieldName.equals(key)) {
        return Arrays.copyOfRange(json, valueStart, valueEnd);
      }
      i = valueEnd;
      i = skipWhitespace(json, i);
      if (i < json.length && json[i] == ',') {
        i++;
      }
    }
  }

  private static int skipWhitespace(byte[] json, int index) {
    int i = index;
    while (i < json.length) {
      byte c = json[i];
      if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
        i++;
      } else {
        break;
      }
    }
    return i;
  }

  private static String readString(byte[] json, int[] cursor) {
    int i = cursor[0];
    // json[i] == '"'
    i++;
    StringBuilder builder = new StringBuilder();
    while (i < json.length) {
      byte c = json[i];
      if (c == '"') {
        i++;
        break;
      }
      if (c == '\\') {
        i++;
        if (i >= json.length) {
          break;
        }
        byte esc = json[i];
        switch (esc) {
          case '"':
            builder.append('"');
            i++;
            break;
          case '\\':
            builder.append('\\');
            i++;
            break;
          case '/':
            builder.append('/');
            i++;
            break;
          case 'b':
            builder.append('\b');
            i++;
            break;
          case 'f':
            builder.append('\f');
            i++;
            break;
          case 'n':
            builder.append('\n');
            i++;
            break;
          case 'r':
            builder.append('\r');
            i++;
            break;
          case 't':
            builder.append('\t');
            i++;
            break;
          case 'u':
            if (i + 4 < json.length) {
              String hex = new String(json, i + 1, 4, StandardCharsets.US_ASCII);
              builder.append((char) Integer.parseInt(hex, 16));
              i += 5;
            } else {
              i++;
            }
            break;
          default:
            i++;
            break;
        }
      } else {
        builder.append((char) (c & 0xff));
        i++;
      }
    }
    cursor[0] = i;
    return builder.toString();
  }

  private static int skipValue(byte[] json, int index) {
    if (index >= json.length) {
      return -1;
    }
    byte c = json[index];
    if (c == '"') {
      int[] cursor = new int[] {index};
      readString(json, cursor);
      return cursor[0];
    }
    if (c == '{' || c == '[') {
      int depth = 0;
      int i = index;
      while (i < json.length) {
        byte b = json[i];
        if (b == '"') {
          int[] cursor = new int[] {i};
          readString(json, cursor);
          i = cursor[0];
          continue;
        }
        if (b == '{' || b == '[') {
          depth++;
        } else if (b == '}' || b == ']') {
          depth--;
          if (depth == 0) {
            return i + 1;
          }
        }
        i++;
      }
      return -1;
    }
    // Primitive literal.
    int i = index;
    while (i < json.length) {
      byte b = json[i];
      if (b == ',' || b == '}' || b == ']' || b == ' ' || b == '\t' || b == '\n' || b == '\r') {
        break;
      }
      i++;
    }
    return i;
  }
}
