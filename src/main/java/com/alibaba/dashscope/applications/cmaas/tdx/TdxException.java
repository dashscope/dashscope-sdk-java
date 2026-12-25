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

import com.alibaba.dashscope.errors.ApiStatusException;

/** TDX failure exposed to callers as an {@link ApiStatusException}. */
public class TdxException extends ApiStatusException {

  private static final long serialVersionUID = 1L;

  public TdxException(String message) {
    super(message, null, null, null, null, null);
  }

  public TdxException(String message, Throwable cause) {
    super(message, null, null, null, null, null, cause);
  }
}
