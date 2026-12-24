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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

public class TdxQuoteParseTest {

  @Test
  public void parsesProductionQuotes() {
    for (String name :
        new String[] {
          "tdx_quote_4.dat",
          "tdx_quote_5.dat",
          "tdx_quote_5_2.dat",
          "tdx_quote_5_gn8v-tee.dat",
          "tdx_quote_pai.dat"
        }) {
      TdxEcdsaQuote quote = Tdx.parseQuote(load("/cmaas/tdx/quote/" + name));
      assertTrue(
          quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_4
              || quote.getHeader().getVersion() == TdxConstants.QUOTE_VERSION_5,
          name + " version " + quote.getHeader().getVersion());
      assertEquals(TdxConstants.TEE_TYPE_TDX, quote.getHeader().getTeeType(), name);
      assertEquals(
          TdxConstants.ECDSA_256_WITH_P256_CURVE, quote.getHeader().getAttestationKeyType(), name);

      Object report = quote.getReport();
      byte[] mrtd;
      byte[] reportData;
      if (report instanceof TdReport10) {
        mrtd = ((TdReport10) report).getMrTd();
        reportData = ((TdReport10) report).getReportData();
      } else if (report instanceof TdReport15) {
        mrtd = ((TdReport15) report).getMrTd();
        reportData = ((TdReport15) report).getReportData();
      } else {
        throw new AssertionError(name + " produced unexpected report " + report);
      }
      assertEquals(TdxConstants.TDX_RTMR_LENGTH_BY_BYTES, mrtd.length, name);
      assertEquals(64, reportData.length, name);
    }
  }

  @Test
  public void rejectsEmptyAndShortQuotes() {
    assertTrue(
        assertThrows(TdxException.class, () -> Tdx.parseQuote(new byte[0]))
            .getMessage()
            .contains("quote too short to be parsed"));
    assertTrue(
        assertThrows(TdxException.class, () -> Tdx.parseQuote(new byte[] {'s', 'h', 'o', 'r', 't'}))
            .getMessage()
            .contains("quote too short to be parsed"));
  }

  @Test
  public void rejectsUnsupportedVersion() {
    byte[] quote = load("/cmaas/tdx/quote/tdx_quote_4.dat");
    quote[0] = 2;
    quote[1] = 0;
    assertTrue(
        assertThrows(TdxException.class, () -> Tdx.parseQuote(quote))
            .getMessage()
            .contains("unsupported quote version"));
  }

  @Test
  public void rejectsUnsupportedAttestationKeyType() {
    byte[] quote = load("/cmaas/tdx/quote/tdx_quote_4.dat");
    quote[2] = 99;
    quote[3] = 0;
    assertTrue(
        assertThrows(TdxException.class, () -> Tdx.parseQuote(quote))
            .getMessage()
            .contains("unsupported attestation key type"));
  }

  @Test
  public void rejectsUnsupportedTeeType() {
    byte[] quote = load("/cmaas/tdx/quote/tdx_quote_4.dat");
    quote[4] = (byte) 0x99;
    quote[5] = 0;
    quote[6] = 0;
    quote[7] = 0;
    assertTrue(
        assertThrows(TdxException.class, () -> Tdx.parseQuote(quote))
            .getMessage()
            .contains("unsupported TEE type"));
  }

  static byte[] load(String resource) {
    try (InputStream in = TdxQuoteParseTest.class.getResourceAsStream(resource)) {
      assertNotNull(in, "missing test resource " + resource);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
      }
      return out.toByteArray();
    } catch (IOException e) {
      throw new AssertionError("failed to read " + resource, e);
    }
  }
}
