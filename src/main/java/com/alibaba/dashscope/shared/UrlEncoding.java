// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.shared;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

/** RFC3986 percent-encoding shared by request signing and resource path building. */
public final class UrlEncoding {
  private UrlEncoding() {}

  /**
   * RFC3986 percent-encoding with {@code ~} kept unreserved (and {@code /} too when {@code
   * keepSlash}): URLEncoder is form-encoding, so {@code +} goes back to {@code %20}, {@code *} is
   * encoded and {@code %7E} restored to {@code ~}. With {@code keepSlash=false} every reserved
   * character — including {@code / ? #} — is encoded, so a value can be embedded as exactly one
   * path segment; an already-percent-bearing value is encoded again ({@code %} → {@code %25}),
   * never decoded.
   */
  public static String percentEncode(String value, boolean keepSlash) {
    try {
      String encoded =
          URLEncoder.encode(value, "UTF-8")
              .replace("+", "%20")
              .replace("*", "%2A")
              .replace("%7E", "~");
      return keepSlash ? encoded.replace("%2F", "/") : encoded;
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException("UTF-8 unavailable", e);
    }
  }
}
