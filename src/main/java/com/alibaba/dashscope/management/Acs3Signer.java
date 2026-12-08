// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * ACS3-HMAC-SHA256 (V3, ROA) request signing for the management surface (design §2.2). Pure
 * {@code javax.crypto} / {@code java.security}, JDK 8 compatible, zero new dependencies. The
 * canonicalization matches the official {@code alibabacloud_openapi_util} client bit-for-bit so
 * the signature equals what the aliyun gateway recomputes. Two invariants make that hold:
 *
 * <ul>
 *   <li>the signed header set is exactly the sent header set — SDK identity headers and caller
 *       extra headers are folded in <em>before</em> signing (extra headers lowercased, caller
 *       wins over the defaults);
 *   <li>the canonical query string is also the wire query string — RFC3986 encoding with {@code
 *       ~} safe, so a {@code nextToken} carrying {@code =}/{@code +}/{@code /} is encoded
 *       identically on both sides.
 * </ul>
 */
public final class Acs3Signer {
  public static final String SIGN_TYPE = "ACS3-HMAC-SHA256";
  public static final String API_VERSION = "2026-02-10";

  private static final DateTimeFormatter ACS_DATE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

  private final Supplier<String> dateSupplier;
  private final Supplier<String> nonceSupplier;

  public Acs3Signer() {
    this(
        () -> ACS_DATE.format(Instant.now()),
        () -> UUID.randomUUID().toString().replace("-", ""));
  }

  /** Deterministic date/nonce injection for the official-signer oracle tests. */
  Acs3Signer(Supplier<String> dateSupplier, Supplier<String> nonceSupplier) {
    this.dateSupplier = dateSupplier;
    this.nonceSupplier = nonceSupplier;
  }

  /**
   * Sign one management request and return its wire form. {@code scheme} is {@code https} in
   * production; the transport may pass {@code http} for a local mock endpoint. {@code query}
   * values may be scalars, Lists (flat {@code .N} expansion) or Maps (dotted expansion), mirroring
   * the official {@code Client.query} flattening.
   */
  public SignedRequest sign(
      String method,
      String scheme,
      String host,
      String path,
      String action,
      Map<String, ?> query,
      byte[] body,
      ManagementCredential credential,
      String userAgent,
      Map<String, String> sdkHeaders,
      Map<String, String> extraHeaders) {
    byte[] payload = body == null ? new byte[0] : body;
    String payloadHex = sha256Hex(payload);
    Map<String, String> flatQuery = flattenQuery(query);
    String canonicalQuery = canonicalQueryString(flatQuery);
    String encodedPath = encodePath(path);
    String upperMethod = method.toUpperCase(Locale.ROOT);

    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("host", host);
    headers.put("x-acs-version", API_VERSION);
    headers.put("x-acs-action", action);
    headers.put("x-acs-date", dateSupplier.get());
    headers.put("x-acs-signature-nonce", nonceSupplier.get());
    headers.put("x-acs-content-sha256", payloadHex);
    headers.put("accept", "application/json");
    headers.put("user-agent", userAgent);
    if (body != null) {
      headers.put("content-type", "application/json");
    }
    if (credential.getSecurityToken() != null && !credential.getSecurityToken().isEmpty()) {
      headers.put("x-acs-security-token", credential.getSecurityToken());
      headers.put("x-acs-accesskey-id", credential.getAccessKeyId());
    }
    if (credential.getProviderName() != null && !credential.getProviderName().isEmpty()) {
      headers.put("x-acs-credentials-provider", credential.getProviderName());
    }
    if (sdkHeaders != null) {
      headers.putAll(sdkHeaders);
    }
    if (extraHeaders != null) {
      for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
        headers.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
      }
    }

    // Canonical headers: lowercase keys sorted, values trimmed, one "key:value\n" per line.
    TreeMap<String, String> sorted = new TreeMap<>(headers);
    StringBuilder canonicalHeaders = new StringBuilder();
    List<String> signedNames = new ArrayList<>();
    for (Map.Entry<String, String> entry : sorted.entrySet()) {
      canonicalHeaders
          .append(entry.getKey())
          .append(':')
          .append(entry.getValue().trim())
          .append('\n');
      signedNames.add(entry.getKey());
    }
    String signedHeaders = String.join(";", signedNames);

    String canonicalRequest =
        upperMethod
            + "\n"
            + encodedPath
            + "\n"
            + canonicalQuery
            + "\n"
            + canonicalHeaders
            + "\n"
            + signedHeaders
            + "\n"
            + payloadHex;
    String stringToSign = SIGN_TYPE + "\n" + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
    String signature = hmacSha256Hex(credential.getAccessKeySecret(), stringToSign);
    headers.put(
        "authorization",
        SIGN_TYPE
            + " Credential="
            + credential.getAccessKeyId()
            + ",SignedHeaders="
            + signedHeaders
            + ",Signature="
            + signature);

    String url = scheme + "://" + host + encodedPath;
    if (!canonicalQuery.isEmpty()) {
      url = url + "?" + canonicalQuery;
    }
    return new SignedRequest(upperMethod, url, encodedPath, canonicalQuery, headers, body);
  }

  /**
   * Port of the official {@code Client.query} flattening: Maps expand to {@code key.child},
   * Lists to 1-based {@code key.N}, scalars stringify, nulls are skipped and leading dots are
   * stripped. Java's {@code String.valueOf(boolean)} already yields lowercase {@code true}/{@code
   * false}, so no boolean pre-normalization is needed here.
   */
  static Map<String, String> flattenQuery(Map<String, ?> query) {
    Map<String, String> out = new LinkedHashMap<>();
    if (query != null) {
      for (Map.Entry<String, ?> entry : query.entrySet()) {
        flattenValue(out, entry.getKey(), entry.getValue());
      }
    }
    return out;
  }

  private static void flattenValue(Map<String, String> out, String key, Object value) {
    if (value == null) {
      return;
    }
    if (value instanceof Map) {
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        flattenValue(out, key + "." + entry.getKey(), entry.getValue());
      }
    } else if (value instanceof Iterable) {
      int index = 1;
      for (Object item : (Iterable<?>) value) {
        flattenValue(out, key + "." + index, item);
        index++;
      }
    } else {
      String name = key;
      while (name.startsWith(".")) {
        name = name.substring(1);
      }
      out.put(name, String.valueOf(value));
    }
  }

  /**
   * Official {@code get_canonical_query_string}: keys sorted and left raw, values RFC3986-encoded
   * with {@code ~} safe, joined {@code k=v&}. The result is also the wire query string.
   */
  static String canonicalQueryString(Map<String, String> flatQuery) {
    TreeMap<String, String> sorted = new TreeMap<>(flatQuery);
    StringBuilder out = new StringBuilder();
    for (Map.Entry<String, String> entry : sorted.entrySet()) {
      if (out.length() > 0) {
        out.append('&');
      }
      out.append(entry.getKey()).append('=').append(percentEncode(entry.getValue(), false));
    }
    return out.toString();
  }

  /** Official {@code get_encode_path}: {@code quote(path, safe='/~')} — encode once, keep '/'. */
  static String encodePath(String path) {
    return percentEncode(path, true);
  }

  /**
   * RFC3986 percent-encoding with {@code ~} kept unreserved (and {@code /} too when {@code
   * keepSlash}): URLEncoder is form-encoding, so {@code +} goes back to {@code %20},
   * {@code *} is encoded and {@code %7E} restored to {@code ~}.
   */
  static String percentEncode(String value, boolean keepSlash) {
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

  static String sha256Hex(byte[] data) {
    try {
      return hex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  static String hmacSha256Hex(String secret, String data) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return hex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }

  private static String hex(byte[] bytes) {
    StringBuilder out = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) {
      out.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
    }
    return out.toString();
  }
}