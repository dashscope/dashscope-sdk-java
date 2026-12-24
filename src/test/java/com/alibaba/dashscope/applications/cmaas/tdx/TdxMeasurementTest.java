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

import static com.alibaba.dashscope.applications.cmaas.tdx.TdxQuoteParseTest.load;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Covers the quote/eventlog RTMR comparison that TDX attestation relies on. */
public class TdxMeasurementTest {

  @Test
  public void paiQuoteRtmrsMatchReplayedEventLog() {
    TdxEcdsaQuote quote = Tdx.parseQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));
    byte[][] replayed = Tdx.replayEventLog(load("/cmaas/tdx/quote/tdx_CCEL_data_pai"));
    byte[][] measured = rtmrsOf(quote);

    for (int i = 0; i < measured.length; i++) {
      assertArrayEquals(measured[i], replayed[i], "RTMR" + i);
    }
  }

  @Test
  public void unrelatedEventLogProducesDifferentRtmrs() {
    TdxEcdsaQuote quote = Tdx.parseQuote(load("/cmaas/tdx/quote/tdx_quote_pai.dat"));
    byte[][] replayed = Tdx.replayEventLog(load("/cmaas/tdx/quote/tdx_CCEL_data"));
    byte[][] measured = rtmrsOf(quote);

    boolean differs = false;
    for (int i = 0; i < measured.length; i++) {
      if (!Arrays.equals(measured[i], replayed[i])) {
        differs = true;
        break;
      }
    }
    assertTrue(differs, "expected the unrelated event log to produce different RTMRs");
  }

  private static byte[][] rtmrsOf(TdxEcdsaQuote quote) {
    Object report = quote.getReport();
    if (report instanceof TdReport15) {
      TdReport15 td = (TdReport15) report;
      return new byte[][] {td.getRtmr0(), td.getRtmr1(), td.getRtmr2(), td.getRtmr3()};
    }
    if (report instanceof TdReport10) {
      TdReport10 td = (TdReport10) report;
      return new byte[][] {td.getRtmr0(), td.getRtmr1(), td.getRtmr2(), td.getRtmr3()};
    }
    throw new AssertionError("unexpected report type: " + report.getClass().getName());
  }
}
