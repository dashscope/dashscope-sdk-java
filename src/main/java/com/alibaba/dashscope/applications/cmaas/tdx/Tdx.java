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

import java.util.List;

/** Static facade mirroring the public functions of the Go {@code tdx} package. */
public final class Tdx {

  private Tdx() {}

  /** Parses a TDX/SGX ECDSA quote from raw bytes. */
  public static TdxEcdsaQuote parseQuote(byte[] rawQuote) {
    return TdxParser.parseQuote(rawQuote);
  }

  /** Creates a new quote verifier bound to the given PCCS URL. */
  public static QuoteVerifier newQuoteVerifier(String pccsUrl) {
    return new QuoteVerifier(pccsUrl);
  }

  /** Parses a TDX quote and returns the MRTD (MrTd) as a hex string. */
  public static String extractMRTD(byte[] quoteData) {
    return TdxParser.extractMRTD(quoteData);
  }

  /** Returns container image measurements from {@code kangaroo/pull-image} AAEL events. */
  public static List<AaelContainerEvent> extractAAELContainerEvents(byte[] data) {
    return TDEventLog.extractAAELContainerEvents(data);
  }

  /**
   * Parses and replays the event log to verify RTMR values.
   *
   * @return the replayed RTMR values of shape {@code [4][48]}
   */
  public static byte[][] replayEventLog(byte[] eventLogData) {
    return TDEventLog.replayEventLog(eventLogData);
  }
}
