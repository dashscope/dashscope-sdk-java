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

import com.alibaba.dashscope.errors.ApiStatusException;

/**
 * A key-negotiation timeout that concurrent waiters may retry. Callers can distinguish it from
 * other {@link ApiStatusException} failures.
 */
public class NegotiationTimeoutException extends ApiStatusException {

  private static final long serialVersionUID = 1L;

  NegotiationTimeoutException(String message, Throwable cause) {
    super(message, null, null, null, null, null, cause);
  }
}
