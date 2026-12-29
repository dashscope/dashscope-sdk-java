// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.models;

import com.alibaba.dashscope.config.ResolvedConfig;
import com.alibaba.dashscope.transport.QueryParams;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Short-TTL catalog cache shared by every {@code /models} read on one service instance. Entries are
 * keyed by region + workspace + credential fingerprint + normalized query, so different credentials
 * or filters never share a response. Only successful envelopes are stored; cached bodies are
 * treated as immutable (callers re-parse into fresh objects).
 */
final class CatalogCache {
  static final long TTL_MILLIS = 60_000L;
  static final int MAX_ENTRIES = 256;

  private static final class Entry {
    final long storedAtNanos;
    final ResponseEnvelope envelope;

    Entry(long storedAtNanos, ResponseEnvelope envelope) {
      this.storedAtNanos = storedAtNanos;
      this.envelope = envelope;
    }
  }

  private final long ttlNanos;
  private final LongSupplier nanoClock;
  private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

  CatalogCache() {
    this(TTL_MILLIS, System::nanoTime);
  }

  CatalogCache(long ttlMillis, LongSupplier nanoClock) {
    this.ttlNanos = TimeUnit.MILLISECONDS.toNanos(ttlMillis);
    this.nanoClock = nanoClock;
  }

  synchronized ResponseEnvelope get(String key) {
    Entry entry = entries.get(key);
    if (entry == null) {
      return null;
    }
    if (nanoClock.getAsLong() - entry.storedAtNanos >= ttlNanos) {
      entries.remove(key);
      return null;
    }
    return entry.envelope;
  }

  synchronized void put(String key, ResponseEnvelope envelope) {
    if (!entries.containsKey(key) && entries.size() >= MAX_ENTRIES) {
      // Evict the oldest stored entry (O(n) scan is fine at the 256-entry cap).
      String oldest = null;
      long oldestAt = Long.MAX_VALUE;
      for (Map.Entry<String, Entry> e : entries.entrySet()) {
        if (e.getValue().storedAtNanos < oldestAt) {
          oldestAt = e.getValue().storedAtNanos;
          oldest = e.getKey();
        }
      }
      if (oldest != null) {
        entries.remove(oldest);
      }
    }
    entries.put(key, new Entry(nanoClock.getAsLong(), envelope));
  }

  /** First 16 hex chars of SHA-256(apiKey); the plaintext key never enters a cache key. */
  static String credentialFingerprint(String apiKey) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest((apiKey == null ? "" : apiKey).getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte b : hash) {
        hex.append(String.format("%02x", b));
      }
      return hex.substring(0, 16);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  static String key(
      ResolvedConfig config, QueryParams query, String effApiKey, String effWorkspace) {
    return config.getRegion()
        + '\u0000'
        + (effWorkspace == null ? "" : effWorkspace)
        + '\u0000'
        + credentialFingerprint(effApiKey)
        + '\u0000'
        + normalizedQuery(query);
  }

  // Key order is irrelevant (sorted), value order is significant (repeated-key semantics).
  private static String normalizedQuery(QueryParams query) {
    if (query == null) {
      return "";
    }
    TreeMap<String, List<String>> sorted = new TreeMap<>(query.asMap());
    StringBuilder sb = new StringBuilder();
    boolean firstKey = true;
    for (Map.Entry<String, List<String>> e : sorted.entrySet()) {
      if (!firstKey) {
        sb.append('&');
      }
      firstKey = false;
      sb.append(urlEncode(e.getKey())).append('=');
      boolean firstValue = true;
      for (String value : e.getValue()) {
        if (!firstValue) {
          sb.append(',');
        }
        firstValue = false;
        sb.append(urlEncode(value));
      }
    }
    return sb.toString();
  }

  private static String urlEncode(String value) {
    try {
      return URLEncoder.encode(value, "UTF-8");
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException("UTF-8 unavailable", e);
    }
  }
}
