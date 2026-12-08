// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A fully signed management request ready to send verbatim. The URL is assembled from the
 * canonical path/query so the signed query string is exactly the
 * wire query string; the transport must feed OkHttp {@link #getEncodedPath()} / {@link
 * #getCanonicalQuery()} through {@code encodedPath}/{@code encodedQuery} and never let it
 * re-encode.
 */
public final class SignedRequest {
  private final String method;
  private final String url;
  private final String encodedPath;
  private final String canonicalQuery;
  private final Map<String, String> headers;
  private final byte[] body;

  SignedRequest(
      String method,
      String url,
      String encodedPath,
      String canonicalQuery,
      Map<String, String> headers,
      byte[] body) {
    this.method = method;
    this.url = url;
    this.encodedPath = encodedPath;
    this.canonicalQuery = canonicalQuery;
    this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    this.body = body;
  }

  public String getMethod() {
    return method;
  }

  public String getUrl() {
    return url;
  }

  /** Percent-encoded ROA path (encoded exactly once by the signer). */
  public String getEncodedPath() {
    return encodedPath;
  }

  /** Canonical query string; empty when the request carries no query parameters. */
  public String getCanonicalQuery() {
    return canonicalQuery;
  }

  /** Sent header set, including {@code authorization}; equals the signed set plus authorization. */
  public Map<String, String> getHeaders() {
    return headers;
  }

  /** Request payload; null for body-less reads. */
  public byte[] getBody() {
    return body;
  }
}