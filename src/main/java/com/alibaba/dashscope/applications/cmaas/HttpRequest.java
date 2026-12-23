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

import java.util.List;
import java.util.Map;
import lombok.Builder;
import lombok.Getter;

/** A raw HTTP request for the host to send: URL, headers, body and timeouts. */
@Getter
@Builder
public final class HttpRequest {

  /** Absolute URL of the request target. */
  private final String url;

  /**
   * Header multimap in wire order. Multiple values encode repeated headers, and each name appears
   * once. A configured header with an empty or {@code null} value list is removed rather than sent
   * with an empty value (Go {@code client.go} Del+Add parity), so the map never holds such an
   * entry.
   */
  private final Map<String, List<String>> headers;

  /** Request body bytes (already encoded; the Content-Type header describes them). */
  private final byte[] body;

  private final int connectTimeoutMs;
  private final int readTimeoutMs;
}
