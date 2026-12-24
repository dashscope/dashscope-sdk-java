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

/** Pairs a {@link VerificationResult} with the quote-library error type. */
public final class QuoteVerificationOutcome {

  private final VerificationResult result;
  private final long errorType;

  public QuoteVerificationOutcome(VerificationResult result, long errorType) {
    this.result = result;
    this.errorType = errorType;
  }

  public VerificationResult getResult() {
    return result;
  }

  public long getErrorType() {
    return errorType;
  }
}
