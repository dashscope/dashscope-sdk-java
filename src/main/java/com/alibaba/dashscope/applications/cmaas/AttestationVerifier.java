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

import com.alibaba.dashscope.applications.cmaas.model.TdxEvidence;
import com.alibaba.dashscope.applications.cmaas.tdx.EnclaveReportBody;
import com.alibaba.dashscope.applications.cmaas.tdx.QuoteVerificationOutcome;
import com.alibaba.dashscope.applications.cmaas.tdx.QuoteVerifier;
import com.alibaba.dashscope.applications.cmaas.tdx.TdReport10;
import com.alibaba.dashscope.applications.cmaas.tdx.TdReport15;
import com.alibaba.dashscope.applications.cmaas.tdx.Tdx;
import com.alibaba.dashscope.applications.cmaas.tdx.TdxConstants;
import com.alibaba.dashscope.applications.cmaas.tdx.TdxEcdsaQuote;
import com.alibaba.dashscope.applications.cmaas.utils.CryptoUtils;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** TEE evidence verification (port of {@code sdk/attestation.go}). */
final class AttestationVerifier {

  private static final Map<String, TeeVerifier> SUPPORTED = new HashMap<>();

  static {
    SUPPORTED.put("TDX", new TdxVerifier(null));
  }

  private AttestationVerifier() {}

  public static TeeVerifier supportedVerifier(String teeType) {
    return SUPPORTED.get(teeType);
  }

  /** Verifies TEE evidence and validates the server public key binding. */
  public interface TeeVerifier {

    void verifyEvidence(JsonElement evidence, String serverPubKeyPem);

    /** Returns TEE-type-specific key fields as JSON (e.g. MRTD, RTMR for TDX). */
    JsonElement extractDetails(JsonElement evidence);
  }

  /** {@link TeeVerifier} implementation for Intel TDX. */
  public static final class TdxVerifier implements TeeVerifier {

    private final QuoteVerifier quoteVerifier;

    public TdxVerifier(QuoteVerifier quoteVerifier) {
      this.quoteVerifier = quoteVerifier;
    }

    @Override
    public void verifyEvidence(JsonElement evidence, String serverPubKeyPem) {
      TdxEvidence tdxEvidence;
      try {
        tdxEvidence = Json.treeToValue(evidence, TdxEvidence.class);
      } catch (RuntimeException e) {
        throw CmaasErrors.of("failed to parse TDX evidence: " + CmaasErrors.message(e), e);
      }
      if (tdxEvidence.getQuote() == null || tdxEvidence.getQuote().isEmpty()) {
        throw CmaasErrors.of("missing quote in TDX evidence");
      }
      byte[] quoteBytes;
      try {
        quoteBytes = Base64.getDecoder().decode(tdxEvidence.getQuote());
      } catch (IllegalArgumentException e) {
        throw CmaasErrors.of("failed to decode TDX quote: " + CmaasErrors.message(e), e);
      }
      TdxEcdsaQuote parsedQuote;
      try {
        parsedQuote = Tdx.parseQuote(quoteBytes);
      } catch (RuntimeException e) {
        throw CmaasErrors.of("failed to parse TDX quote: " + CmaasErrors.message(e), e);
      }

      verifyQuote(parsedQuote, quoteBytes, serverPubKeyPem);

      if (tdxEvidence.getCcEventLog() == null || tdxEvidence.getCcEventLog().isEmpty()) {
        throw CmaasErrors.of("eventlog is required but not present in TDX evidence");
      }
      byte[] eventLog;
      try {
        eventLog = Base64.getDecoder().decode(tdxEvidence.getCcEventLog());
      } catch (IllegalArgumentException e) {
        throw CmaasErrors.of("failed to decode eventlog: " + CmaasErrors.message(e), e);
      }
      replayEventLog(parsedQuote, eventLog);
    }

    private void verifyQuote(
        TdxEcdsaQuote parsedQuote, byte[] quoteBytes, String expectedServerPubKeyPem) {
      QuoteVerifier verifier = quoteVerifier != null ? quoteVerifier : Tdx.newQuoteVerifier("");
      QuoteVerificationOutcome outcome = verifier.verifyQuote(quoteBytes);
      if (outcome.getErrorType() != TdxConstants.SGX_QL_SUCCESS) {
        throw CmaasErrors.of(
            String.format("quote verification failed: 0x%08x", outcome.getErrorType()));
      }
      if (outcome.getResult() == null) {
        throw CmaasErrors.of("quote verification returned nil result");
      }

      long[] unacceptable = {
        TdxConstants.SGX_QL_QV_RESULT_INVALID_SIGNATURE,
        TdxConstants.SGX_QL_QV_RESULT_REVOKED,
        TdxConstants.SGX_QL_QV_RESULT_UNSPECIFIED
      };
      for (long code : unacceptable) {
        if (outcome.getResult().getQvResult() == code) {
          throw CmaasErrors.of(
              String.format(
                  "quote verification failed with QV result: 0x%x",
                  outcome.getResult().getQvResult()));
        }
      }

      validateDebugDisabled(parsedQuote);
      validateReportData(parsedQuote, expectedServerPubKeyPem);
    }

    private void validateDebugDisabled(TdxEcdsaQuote parsedQuote) {
      byte[] tdAttributes;
      Object report = parsedQuote.getReport();
      if (report instanceof TdReport10) {
        tdAttributes = ((TdReport10) report).getTdAttributes();
      } else if (report instanceof TdReport15) {
        tdAttributes = ((TdReport15) report).getTdAttributes();
      } else {
        throw CmaasErrors.of(
            "unsupported report type for TD attributes: "
                + (report == null ? "null" : report.getClass().getSimpleName()));
      }
      if (debugFromTdAttributesHex(CryptoUtils.toHex(tdAttributes))) {
        throw CmaasErrors.of("TDX debug mode is enabled");
      }
    }

    private void validateReportData(TdxEcdsaQuote parsedQuote, String expectedServerPubKeyPem) {
      byte[] expectedHash =
          CryptoUtils.sha256(expectedServerPubKeyPem.getBytes(StandardCharsets.UTF_8));

      byte[] reportData;
      Object report = parsedQuote.getReport();
      if (report instanceof EnclaveReportBody) {
        reportData = ((EnclaveReportBody) report).getReportData();
      } else if (report instanceof TdReport10) {
        reportData = ((TdReport10) report).getReportData();
      } else if (report instanceof TdReport15) {
        reportData = ((TdReport15) report).getReportData();
      } else {
        throw CmaasErrors.of(
            "unsupported report type: "
                + (report == null ? "null" : report.getClass().getSimpleName()));
      }

      if (reportData == null || reportData.length != 64) {
        throw CmaasErrors.of(
            "invalid report data length: expected 64 bytes, got "
                + (reportData == null ? 0 : reportData.length));
      }
      byte[] hashHex = CryptoUtils.toHex(expectedHash).getBytes(StandardCharsets.US_ASCII);
      if (!Arrays.equals(Arrays.copyOf(reportData, 64), hashHex)) {
        throw CmaasErrors.of("quote report data mismatch: public key hash does not match");
      }
    }

    private void replayEventLog(TdxEcdsaQuote parsedQuote, byte[] eventLogData) {
      byte[][] replayed;
      try {
        replayed = Tdx.replayEventLog(eventLogData);
      } catch (RuntimeException e) {
        throw CmaasErrors.of("eventlog replay failed: " + CmaasErrors.message(e), e);
      }

      byte[][] quoteRtmrs = new byte[4][];
      Object report = parsedQuote.getReport();
      if (report instanceof TdReport10) {
        TdReport10 td = (TdReport10) report;
        quoteRtmrs[0] = td.getRtmr0();
        quoteRtmrs[1] = td.getRtmr1();
        quoteRtmrs[2] = td.getRtmr2();
        quoteRtmrs[3] = td.getRtmr3();
      } else if (report instanceof TdReport15) {
        TdReport15 td = (TdReport15) report;
        quoteRtmrs[0] = td.getRtmr0();
        quoteRtmrs[1] = td.getRtmr1();
        quoteRtmrs[2] = td.getRtmr2();
        quoteRtmrs[3] = td.getRtmr3();
      } else {
        throw CmaasErrors.of(
            "unsupported report type for RTMR comparison: "
                + (report == null ? "null" : report.getClass().getSimpleName()));
      }

      StringBuilder mismatched = new StringBuilder();
      for (int i = 0; i < 4; i++) {
        if (!Arrays.equals(quoteRtmrs[i], replayed[i])) {
          if (mismatched.length() > 0) {
            mismatched.append(", ");
          }
          mismatched.append(i);
        }
      }
      if (mismatched.length() > 0) {
        throw CmaasErrors.of(
            "RTMR mismatch: RTMRs [" + mismatched + "] do not match between Quote and EventLog");
      }
    }

    @Override
    public JsonElement extractDetails(JsonElement evidence) {
      TdxEvidence tdxEvidence;
      try {
        tdxEvidence = Json.treeToValue(evidence, TdxEvidence.class);
      } catch (RuntimeException e) {
        throw CmaasErrors.of("failed to parse TDX evidence: " + CmaasErrors.message(e), e);
      }
      byte[] quoteBytes;
      try {
        quoteBytes = Base64.getDecoder().decode(tdxEvidence.getQuote());
      } catch (IllegalArgumentException e) {
        throw CmaasErrors.of("failed to decode TDX quote: " + CmaasErrors.message(e), e);
      }
      TdxEcdsaQuote parsedQuote = Tdx.parseQuote(quoteBytes);

      JsonObject details = Json.object();
      Object report = parsedQuote.getReport();
      if (report instanceof TdReport10 || report instanceof TdReport15) {
        byte[] tdAttributes;
        byte[] mrTd;
        byte[][] rtmrs = new byte[4][];
        if (report instanceof TdReport10) {
          TdReport10 td = (TdReport10) report;
          tdAttributes = td.getTdAttributes();
          mrTd = td.getMrTd();
          rtmrs[0] = td.getRtmr0();
          rtmrs[1] = td.getRtmr1();
          rtmrs[2] = td.getRtmr2();
          rtmrs[3] = td.getRtmr3();
        } else {
          TdReport15 td = (TdReport15) report;
          tdAttributes = td.getTdAttributes();
          mrTd = td.getMrTd();
          rtmrs[0] = td.getRtmr0();
          rtmrs[1] = td.getRtmr1();
          rtmrs[2] = td.getRtmr2();
          rtmrs[3] = td.getRtmr3();
        }
        String tdAttr = CryptoUtils.toHex(tdAttributes);
        details.addProperty("mrtd", CryptoUtils.toHex(mrTd));
        JsonArray rtmrArray = new JsonArray();
        details.add("rtmr", rtmrArray);
        for (byte[] rtmr : rtmrs) {
          rtmrArray.add(CryptoUtils.toHex(rtmr));
        }
        details.addProperty("td_attributes", tdAttr);
        details.addProperty("debug_enabled", debugFromTdAttributesHex(tdAttr));
      }
      return details;
    }

    private static boolean debugFromTdAttributesHex(String tdAttributesHex) {
      if (tdAttributesHex != null && tdAttributesHex.length() >= 2) {
        try {
          int firstByte = Integer.parseInt(tdAttributesHex.substring(0, 2), 16);
          return (firstByte & 0x01) != 0;
        } catch (NumberFormatException ignored) {
          return false;
        }
      }
      return false;
    }
  }
}
