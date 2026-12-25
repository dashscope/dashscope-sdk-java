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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes OpenAI-compatible image inputs.
 *
 * <p>Only inline base64 data URLs ({@code data:image/...;base64,...}) are supported. Remote image
 * URLs are rejected instead of downloaded: fetching caller-supplied URLs from the SDK process is an
 * SSRF surface, and the confidential request must carry the image bytes itself.
 */
final class ImageInput {

  // MIME tokens (RFC 2045), rather than HTTP tokens: Go mime.ParseMediaType uses these too.
  private static final String MIME_TOKEN = "[\\x21-\\x7e&&[^()<>@,;:\\\\\"/\\[\\]?=]]+";
  private static final Pattern IMAGE_MEDIA_TYPE = Pattern.compile("image/" + MIME_TOKEN);
  private static final Pattern MIME_PARAMETER =
      Pattern.compile(
          ";\\s*("
              + MIME_TOKEN
              + ")\\s*=\\s*(\"(?:[^\"\\r\\n\\\\]++|\\\\[^\\r\\n])*+\"|"
              + MIME_TOKEN
              + ")",
          Pattern.UNICODE_CHARACTER_CLASS);

  private static final byte[] V1_HEADER = {'C', 'M', 'A', 'A', 'S', 'E', 'N', 'C', 0x01};
  private static final String OBJECT_PREFIX = "data:application/octet-stream;base64,";

  private ImageInput() {}

  /** Go's EncryptImage: the gateway can offload this opaque object without seeing the image. */
  static String encrypt(String url, byte[] sessionKey) {
    Decoded image = decode(url);
    try {
      if (image.mediaType.length() > 0xffff) {
        throw new ValidationException("image media type is too long");
      }
      byte[] mime = image.mediaType.getBytes(StandardCharsets.US_ASCII);
      byte[] plaintext =
          ByteBuffer.allocate(2 + mime.length + image.bytes.length)
              .putShort((short) mime.length)
              .put(mime)
              .put(image.bytes)
              .array();
      try {
        byte[] object = CryptoUtils.encryptWithAesGcmAndHeader(plaintext, sessionKey, V1_HEADER);
        return OBJECT_PREFIX + Base64.getEncoder().encodeToString(object);
      } finally {
        Arrays.fill(plaintext, (byte) 0);
      }
    } finally {
      Arrays.fill(image.bytes, (byte) 0);
    }
  }

  private static final class Decoded {
    final String mediaType;
    final byte[] bytes;

    Decoded(String mediaType, byte[] bytes) {
      this.mediaType = mediaType;
      this.bytes = bytes;
    }
  }

  static String normalizeImageUrl(String rawUrl) {
    if (rawUrl == null) {
      throw new ValidationException("image_url.url is required");
    }
    decode(rawUrl);
    return rawUrl;
  }

  private static Decoded decode(String dataUrl) {
    int comma = dataUrl.indexOf(',');
    if (comma < 5 || !dataUrl.startsWith("data:")) {
      throw new ValidationException(
          "image input must be a base64 data URL; remote URLs are not supported");
    }
    String header = dataUrl.substring(5, comma);
    if (!header.endsWith(";base64")) {
      throw new ValidationException("image data URL must use base64 encoding");
    }
    String media = header.substring(0, header.length() - 7);
    if (!validImageMediaType(media)) {
      throw new ValidationException("image data URL must declare a valid image media type");
    }
    // Go StdEncoding.Strict permits CR/LF, but requires padding and zero unused bits.
    String encoded = dataUrl.substring(comma + 1).replace("\r", "").replace("\n", "");
    if (encoded.isEmpty()) {
      throw new ValidationException("image data URL must contain non-empty data");
    }
    try {
      byte[] decoded = Base64.getDecoder().decode(encoded);
      if ((encoded.length() & 3) != 0 || !hasZeroPaddingBits(encoded)) {
        throw new IllegalArgumentException("non-canonical base64");
      }
      int semicolon = media.indexOf(';');
      String mime = trimMimeSpace(semicolon < 0 ? media : media.substring(0, semicolon));
      return new Decoded(mime.toLowerCase(Locale.ROOT), decoded);
    } catch (IllegalArgumentException e) {
      throw new ValidationException("invalid image base64 data", e);
    }
  }

  // The JDK decoder validates the alphabet and placement of '=' but ignores unused trailing
  // bits. Check the last sextet rather than re-encoding the entire image to test canonicality.
  private static boolean hasZeroPaddingBits(String encoded) {
    if (!encoded.endsWith("=")) return true;
    boolean twoPads = encoded.endsWith("==");
    int last = encoded.length() - (twoPads ? 3 : 2);
    int sextet =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            .indexOf(encoded.charAt(last));
    return (sextet & (twoPads ? 0x0f : 0x03)) == 0;
  }

  private static boolean validImageMediaType(String media) {
    int separator = media.indexOf(';');
    String base = trimMimeSpace(separator < 0 ? media : media.substring(0, separator));
    if (!StandardCharsets.US_ASCII.newEncoder().canEncode(base)
        || !IMAGE_MEDIA_TYPE.matcher(base.toLowerCase(Locale.ROOT)).matches()
        || base.contains("*")) {
      return false;
    }
    String rest = separator < 0 ? "" : media.substring(separator);
    Map<String, String> parameters = new HashMap<>();
    while (!(rest = trimMimeSpace(rest)).isEmpty()) {
      if (rest.equals(";")) return true; // Go accepts one trailing semicolon.
      Matcher match = MIME_PARAMETER.matcher(rest);
      if (!match.lookingAt()) return false;
      String name = match.group(1).toLowerCase(Locale.ROOT);
      String value = match.group(2);
      if (value.startsWith("\"")) {
        value = value.substring(1, value.length() - 1);
        // Match Go's quoted-string handling: only MIME special characters are unescaped.
        value = value.replaceAll("\\\\([()<>@,;:\\\\\"/\\[\\]?=])", "$1");
      }
      String previous = parameters.put(name, value);
      if (previous != null && !previous.equals(value)) return false;
      rest = rest.substring(match.end());
    }
    return true;
  }

  private static String trimMimeSpace(String value) {
    return value.replaceAll("(?U)^\\s+|\\s+$", "");
  }
}
