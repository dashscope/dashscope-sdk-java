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

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;
import okhttp3.Headers;

/** Header helpers mirroring {@code pkg/utils/headers.go}; the container is OkHttp's. */
public final class HeaderUtils {

  // OkHttp accepts printable ASCII names, including ':'; HTTP field names must be tokens.
  private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");

  private HeaderUtils() {}

  /**
   * Parses comma-separated {@code name=value} pairs. Header values may contain unescaped spaces and
   * equals signs; commas and percent signs must use RFC 3986 percent-encoding when they are part of
   * a value. Names must be HTTP tokens; values are validated by {@code okhttp3.Headers.Builder}.
   */
  public static Headers parseExtraHeaders(String raw) {
    Headers.Builder builder = new Headers.Builder();
    if (raw == null || raw.trim().isEmpty()) {
      return builder.build();
    }

    String[] pairs = raw.split(",", -1);
    for (int index = 0; index < pairs.length; index++) {
      String pair = pairs[index].trim();
      int separator = pair.indexOf('=');
      String name = separator < 0 ? "" : pair.substring(0, separator).trim();
      if (name.isEmpty()) {
        throw new IllegalArgumentException(
            "extra header " + (index + 1) + " must use name=value format");
      }
      String value;
      try {
        value = pathUnescape(pair.substring(separator + 1).trim());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException(
            "extra header " + (index + 1) + " \"" + name + "\" has invalid percent-encoding");
      }
      try {
        if (!isValidHttpHeaderName(name)) {
          throw new IllegalArgumentException("invalid HTTP header name");
        }
        builder.add(name, value);
      } catch (IllegalArgumentException e) {
        // OkHttp's message echoes the offending value for non-sensitive headers; keep it out of
        // configuration errors.
        throw new IllegalArgumentException(
            "extra header " + (index + 1) + " \"" + name + "\" is not a valid HTTP header");
      }
    }
    return builder.build();
  }

  /**
   * Copies host headers for affinity lookup, allowing non-ASCII values and skipping unusable names.
   */
  public static Headers fromMap(Map<String, String> headers) {
    Headers.Builder builder = new Headers.Builder();
    if (headers != null) {
      for (Map.Entry<String, String> entry : headers.entrySet()) {
        if (isValidHttpHeaderName(entry.getKey()) && entry.getValue() != null) {
          builder.addUnsafeNonAscii(entry.getKey(), entry.getValue());
        }
      }
    }
    return builder.build();
  }

  public static boolean isValidHttpHeaderName(String name) {
    return name != null && HEADER_NAME.matcher(name).matches();
  }

  /** Preserves Go's Header.Get semantics: the first value wins, including an empty value. */
  public static String firstValue(Headers headers, String name) {
    return headers == null ? null : headers.values(name).stream().findFirst().orElse(null);
  }

  /** Percent-decodes a value the way Go's {@code url.PathUnescape} does ('+' is left intact). */
  public static String pathUnescape(String value) {
    if (value == null || value.indexOf('%') < 0) {
      return value;
    }
    try {
      // URLDecoder is form decoding: it turns '+' into a space, so encode the plus signs first to
      // keep them literal as Go's path semantics require.
      return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name());
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException("UTF-8 unavailable", e);
    }
  }
}
