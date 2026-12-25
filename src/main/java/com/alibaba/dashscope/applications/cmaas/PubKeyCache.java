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

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TTL cache of verified server public keys (replaces Go's {@code patrickmn/go-cache} usage in
 * {@code sdk/negotiation.go}).
 */
final class PubKeyCache {

  private static final class Entry {
    final Instant verifiedAt;
    final long expiresAtMillis;

    Entry(Instant verifiedAt, long expiresAtMillis) {
      this.verifiedAt = verifiedAt;
      this.expiresAtMillis = expiresAtMillis;
    }
  }

  private final long ttlMillis;
  private final Map<String, Entry> entries = new ConcurrentHashMap<>();

  PubKeyCache(Duration ttl) {
    this.ttlMillis = ttl.toMillis();
  }

  Instant get(String publicKey) {
    if (publicKey == null) {
      return null;
    }
    Entry entry = entries.get(publicKey);
    if (entry == null) {
      return null;
    }
    if (System.currentTimeMillis() >= entry.expiresAtMillis) {
      entries.remove(publicKey);
      return null;
    }
    return entry.verifiedAt;
  }

  void put(String publicKey, Instant verifiedAt) {
    if (publicKey == null) {
      return;
    }
    entries.put(publicKey, new Entry(verifiedAt, System.currentTimeMillis() + ttlMillis));
  }
}
