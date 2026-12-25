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

import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import java.util.Arrays;

/** Port of {@code pkg/tdx/parser.go}. Parses a TDX/SGX ECDSA quote from raw bytes. */
public final class TdxParser {

  private TdxParser() {}

  public static TdxEcdsaQuote parseQuote(byte[] rawQuote) {
    if (rawQuote == null || rawQuote.length < 48) {
      throw new TdxException("quote too short to be parsed");
    }

    QuoteHeader header = new QuoteHeader();
    header.setVersion(LittleEndian.uint16(rawQuote, 0));
    header.setAttestationKeyType(LittleEndian.uint16(rawQuote, 2));
    header.setTeeType(LittleEndian.uint32(rawQuote, 4));
    header.setQeSvn(LittleEndian.uint16(rawQuote, 8));
    header.setPceSvn(LittleEndian.uint16(rawQuote, 10));
    header.setQeVendorId(Arrays.copyOfRange(rawQuote, 12, 28));
    header.setUserData(Arrays.copyOfRange(rawQuote, 28, 48));

    if (header.getVersion() < TdxConstants.QUOTE_VERSION_3
        || header.getVersion() > TdxConstants.QUOTE_VERSION_5) {
      throw new TdxException("unsupported quote version: " + header.getVersion());
    }
    if (header.getAttestationKeyType() != TdxConstants.ECDSA_256_WITH_P256_CURVE) {
      throw new TdxException("unsupported attestation key type: " + header.getAttestationKeyType());
    }
    if (header.getTeeType() != TdxConstants.TEE_TYPE_SGX
        && header.getTeeType() != TdxConstants.TEE_TYPE_TDX) {
      throw new TdxException("unsupported TEE type: " + header.getTeeType());
    }

    TdxEcdsaQuote parsedQuote = new TdxEcdsaQuote();
    parsedQuote.setHeader(header);

    int[] offset = new int[] {48};
    switch (header.getVersion()) {
      case TdxConstants.QUOTE_VERSION_3:
        parseQuoteV3(rawQuote, parsedQuote, offset);
        break;
      case TdxConstants.QUOTE_VERSION_4:
        parseQuoteV4(rawQuote, parsedQuote, offset);
        break;
      case TdxConstants.QUOTE_VERSION_5:
        parseQuoteV5(rawQuote, parsedQuote, offset);
        break;
      default:
        throw new TdxException("unsupported quote version: " + header.getVersion());
    }

    return parsedQuote;
  }

  private static void parseQuoteV3(byte[] rawQuote, TdxEcdsaQuote parsedQuote, int[] offset) {
    if (parsedQuote.getHeader().getTeeType() != TdxConstants.TEE_TYPE_SGX) {
      throw new TdxException("v3 quotes are only supported for SGX");
    }
    parseReport(rawQuote, parsedQuote, offset, TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE);
    parseSignatureData(rawQuote, parsedQuote, offset);
  }

  private static void parseQuoteV4(byte[] rawQuote, TdxEcdsaQuote parsedQuote, int[] offset) {
    int reportType = 0;
    switch ((int) parsedQuote.getHeader().getTeeType()) {
      case TdxConstants.TEE_TYPE_SGX:
        reportType = TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE;
        break;
      case TdxConstants.TEE_TYPE_TDX:
        reportType = TdxConstants.BODY_TD_REPORT10_TYPE;
        break;
      default:
        break;
    }
    parseReport(rawQuote, parsedQuote, offset, reportType);
    parseSignatureData(rawQuote, parsedQuote, offset);
  }

  private static void parseQuoteV5(byte[] rawQuote, TdxEcdsaQuote parsedQuote, int[] offset) {
    if (offset[0] + 6 > rawQuote.length) {
      throw new TdxException("quote too short to parse body descriptor");
    }
    TdQuoteBodyDescriptor bodyDescriptor = new TdQuoteBodyDescriptor();
    bodyDescriptor.setTdQuoteBodyType(LittleEndian.uint16(rawQuote, offset[0]));
    bodyDescriptor.setSize(LittleEndian.uint32(rawQuote, offset[0] + 2));
    parsedQuote.setBodyDescriptor(bodyDescriptor);
    offset[0] += 6;

    int reportType = 0;
    switch ((int) parsedQuote.getHeader().getTeeType()) {
      case TdxConstants.TEE_TYPE_SGX:
        reportType = TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE;
        break;
      case TdxConstants.TEE_TYPE_TDX:
        reportType = parsedQuote.getBodyDescriptor().getTdQuoteBodyType();
        break;
      default:
        break;
    }
    parseReport(rawQuote, parsedQuote, offset, reportType);
    parseSignatureData(rawQuote, parsedQuote, offset);
  }

  private static void parseReport(
      byte[] rawQuote, TdxEcdsaQuote parsedQuote, int[] offset, int reportType) {
    int o = offset[0];
    switch (reportType) {
      case TdxConstants.BODY_SGX_ENCLAVE_REPORT_TYPE:
        {
          if (o + 384 > rawQuote.length) {
            throw new TdxException("quote too short to parse enclave report");
          }
          EnclaveReportBody report = new EnclaveReportBody();
          report.setCpuSvn(Arrays.copyOfRange(rawQuote, o, o + 16));
          report.setMiscSelect(LittleEndian.uint32(rawQuote, o + 16));
          report.setReserved1(Arrays.copyOfRange(rawQuote, o + 20, o + 48));
          report.setAttributes(Arrays.copyOfRange(rawQuote, o + 48, o + 64));
          report.setMrEnclave(Arrays.copyOfRange(rawQuote, o + 64, o + 96));
          report.setReserved2(Arrays.copyOfRange(rawQuote, o + 96, o + 128));
          report.setMrSigner(Arrays.copyOfRange(rawQuote, o + 128, o + 160));
          report.setReserved3(Arrays.copyOfRange(rawQuote, o + 160, o + 256));
          report.setIsvProdID(LittleEndian.uint16(rawQuote, o + 256));
          report.setIsvSvn(LittleEndian.uint16(rawQuote, o + 258));
          report.setReserved4(Arrays.copyOfRange(rawQuote, o + 260, o + 320));
          report.setReportData(Arrays.copyOfRange(rawQuote, o + 320, o + 384));
          parsedQuote.setReport(report);
          offset[0] = o + 384;
          break;
        }
      case TdxConstants.BODY_TD_REPORT10_TYPE:
        {
          if (o + 584 > rawQuote.length) {
            throw new TdxException("quote too short to parse TD report 1.0");
          }
          TdReport10 report = new TdReport10();
          report.setTeeTcbSvn(Arrays.copyOfRange(rawQuote, o, o + 16));
          report.setMrSeam(Arrays.copyOfRange(rawQuote, o + 16, o + 64));
          report.setMrSignerSeam(Arrays.copyOfRange(rawQuote, o + 64, o + 112));
          report.setSeamAttributes(Arrays.copyOfRange(rawQuote, o + 112, o + 120));
          report.setTdAttributes(Arrays.copyOfRange(rawQuote, o + 120, o + 128));
          report.setXFam(Arrays.copyOfRange(rawQuote, o + 128, o + 136));
          report.setMrTd(Arrays.copyOfRange(rawQuote, o + 136, o + 184));
          report.setMrConfigId(Arrays.copyOfRange(rawQuote, o + 184, o + 232));
          report.setMrOwner(Arrays.copyOfRange(rawQuote, o + 232, o + 280));
          report.setMrOwnerConfig(Arrays.copyOfRange(rawQuote, o + 280, o + 328));
          report.setRtmr0(Arrays.copyOfRange(rawQuote, o + 328, o + 376));
          report.setRtmr1(Arrays.copyOfRange(rawQuote, o + 376, o + 424));
          report.setRtmr2(Arrays.copyOfRange(rawQuote, o + 424, o + 472));
          report.setRtmr3(Arrays.copyOfRange(rawQuote, o + 472, o + 520));
          report.setReportData(Arrays.copyOfRange(rawQuote, o + 520, o + 584));
          parsedQuote.setReport(report);
          offset[0] = o + 584;
          break;
        }
      case TdxConstants.BODY_TD_REPORT15_TYPE:
        {
          if (o + 648 > rawQuote.length) {
            throw new TdxException("quote too short to parse TD report 1.5");
          }
          TdReport15 report = new TdReport15();
          report.setTeeTcbSvn(Arrays.copyOfRange(rawQuote, o, o + 16));
          report.setMrSeam(Arrays.copyOfRange(rawQuote, o + 16, o + 64));
          report.setMrSignerSeam(Arrays.copyOfRange(rawQuote, o + 64, o + 112));
          report.setSeamAttributes(Arrays.copyOfRange(rawQuote, o + 112, o + 120));
          report.setTdAttributes(Arrays.copyOfRange(rawQuote, o + 120, o + 128));
          report.setXFam(Arrays.copyOfRange(rawQuote, o + 128, o + 136));
          report.setMrTd(Arrays.copyOfRange(rawQuote, o + 136, o + 184));
          report.setMrConfigId(Arrays.copyOfRange(rawQuote, o + 184, o + 232));
          report.setMrOwner(Arrays.copyOfRange(rawQuote, o + 232, o + 280));
          report.setMrOwnerConfig(Arrays.copyOfRange(rawQuote, o + 280, o + 328));
          report.setRtmr0(Arrays.copyOfRange(rawQuote, o + 328, o + 376));
          report.setRtmr1(Arrays.copyOfRange(rawQuote, o + 376, o + 424));
          report.setRtmr2(Arrays.copyOfRange(rawQuote, o + 424, o + 472));
          report.setRtmr3(Arrays.copyOfRange(rawQuote, o + 472, o + 520));
          report.setReportData(Arrays.copyOfRange(rawQuote, o + 520, o + 584));
          report.setTeeTcbSvn2(Arrays.copyOfRange(rawQuote, o + 584, o + 600));
          report.setMrServiceTd(Arrays.copyOfRange(rawQuote, o + 600, o + 648));
          parsedQuote.setReport(report);
          offset[0] = o + 648;
          break;
        }
      default:
        throw new TdxException("unsupported report type: " + reportType);
    }
  }

  private static void parseSignatureData(byte[] rawQuote, TdxEcdsaQuote parsedQuote, int[] offset) {
    int o = offset[0];
    if (o + 4 > rawQuote.length) {
      throw new TdxException("quote too short to parse signature data size");
    }
    long signatureDataSize = LittleEndian.uint32(rawQuote, o);
    parsedQuote.setSignatureDataLen(signatureDataSize);
    o += 4;

    if (signatureDataSize < 128) {
      throw new TdxException(
          "signature data size "
              + signatureDataSize
              + " is too small, expected at least 128 bytes");
    }
    if (o + (int) signatureDataSize > rawQuote.length) {
      throw new TdxException("quote too short to parse signature data");
    }

    if (o + 64 > rawQuote.length) {
      throw new TdxException("quote too short to parse ECDSA signature");
    }
    parsedQuote.setQuoteSignature(Arrays.copyOfRange(rawQuote, o, o + 64));
    o += 64;

    if (o + 64 > rawQuote.length) {
      throw new TdxException("quote too short to parse ECDSA attestation key");
    }
    parsedQuote.setEcdsaAttestationKey(Arrays.copyOfRange(rawQuote, o, o + 64));
    o += 64;

    offset[0] = o;

    switch ((int) parsedQuote.getHeader().getTeeType()) {
      case TdxConstants.TEE_TYPE_SGX:
        {
          byte[] remainingData = Arrays.copyOfRange(rawQuote, o, rawQuote.length);
          QeReportCertificationData qeReportCertData =
              parseQeReportCertificationData(remainingData);
          QeCertificationData certData = new QeCertificationData();
          certData.setCertificationDataType(6);
          certData.setSize(remainingData.length);
          certData.setCertificationData(qeReportCertData);
          parsedQuote.setQeCertificationData(certData);
          offset[0] = rawQuote.length;
          break;
        }
      case TdxConstants.TEE_TYPE_TDX:
        {
          QeCertificationData certData = parseQeCertificationData(rawQuote, offset);
          parsedQuote.setQeCertificationData(certData);
          if (certData.getCertificationDataType() != 6) {
            throw new TdxException(
                "TDX quote must have certification data type 6 (QE Report "
                    + "Certification Data), got type "
                    + certData.getCertificationDataType());
          }
          break;
        }
      default:
        throw new TdxException(
            "unsupported TEE type for signature data parsing: "
                + parsedQuote.getHeader().getTeeType());
    }
  }

  /** Parses QE certification data; reusable for outer and inner parsing. */
  static QeCertificationData parseQeCertificationData(byte[] data, int[] offset) {
    int o = offset[0];
    if (o + 2 > data.length) {
      throw new TdxException("data too short to parse certification data type");
    }
    int certDataType = LittleEndian.uint16(data, o);
    o += 2;

    if (o + 4 > data.length) {
      throw new TdxException("data too short to parse certification data size");
    }
    long certDataSize = LittleEndian.uint32(data, o);
    o += 4;

    if (o + (int) certDataSize > data.length) {
      throw new TdxException("data too short to parse certification data");
    }

    Object certificationData;
    byte[] certDataBytes = Arrays.copyOfRange(data, o, o + (int) certDataSize);
    if (certDataType == 6) {
      try {
        certificationData = parseQeReportCertificationData(certDataBytes);
      } catch (TdxException e) {
        throw new TdxException(
            "failed to parse QE Report Certification Data: " + CmaasErrors.message(e), e);
      }
    } else {
      certificationData = certDataBytes;
    }

    offset[0] = o + (int) certDataSize;

    QeCertificationData result = new QeCertificationData();
    result.setCertificationDataType(certDataType);
    result.setSize(certDataSize);
    result.setCertificationData(certificationData);
    return result;
  }

  static QeReportCertificationData parseQeReportCertificationData(byte[] data) {
    if (data.length < 384 + 64 + 2) {
      throw new TdxException("data too short for QE Report Certification Data");
    }

    QeReportCertificationData result = new QeReportCertificationData();
    int offset = 0;

    EnclaveReportBody qeReport = new EnclaveReportBody();
    qeReport.setCpuSvn(Arrays.copyOfRange(data, offset, offset + 16));
    qeReport.setMiscSelect(LittleEndian.uint32(data, offset + 16));
    qeReport.setReserved1(Arrays.copyOfRange(data, offset + 20, offset + 48));
    qeReport.setAttributes(Arrays.copyOfRange(data, offset + 48, offset + 64));
    qeReport.setMrEnclave(Arrays.copyOfRange(data, offset + 64, offset + 96));
    qeReport.setReserved2(Arrays.copyOfRange(data, offset + 96, offset + 128));
    qeReport.setMrSigner(Arrays.copyOfRange(data, offset + 128, offset + 160));
    qeReport.setReserved3(Arrays.copyOfRange(data, offset + 160, offset + 256));
    qeReport.setIsvProdID(LittleEndian.uint16(data, offset + 256));
    qeReport.setIsvSvn(LittleEndian.uint16(data, offset + 258));
    qeReport.setReserved4(Arrays.copyOfRange(data, offset + 260, offset + 320));
    qeReport.setReportData(Arrays.copyOfRange(data, offset + 320, offset + 384));
    result.setQeReport(qeReport);
    offset += 384;

    if (offset + 64 > data.length) {
      throw new TdxException("data too short to parse QE report signature");
    }
    result.setQeReportSignature(Arrays.copyOfRange(data, offset, offset + 64));
    offset += 64;

    if (offset + 2 > data.length) {
      throw new TdxException("data too short to parse QE auth data size");
    }
    int qeAuthDataSize = LittleEndian.uint16(data, offset);
    offset += 2;

    if (offset + qeAuthDataSize > data.length) {
      throw new TdxException("data too short to parse QE authentication data");
    }
    result.setQeAuthenticationData(Arrays.copyOfRange(data, offset, offset + qeAuthDataSize));
    offset += qeAuthDataSize;

    int[] tempOffset = new int[] {0};
    QeCertificationData innerCertData =
        parseQeCertificationData(Arrays.copyOfRange(data, offset, data.length), tempOffset);
    result.setQeCertificationData(innerCertData);

    return result;
  }

  /** Parses a TDX quote and returns the MRTD (MrTd) as a hex string. */
  public static String extractMRTD(byte[] quoteData) {
    TdxEcdsaQuote quote;
    try {
      quote = parseQuote(quoteData);
    } catch (TdxException e) {
      throw new TdxException("parse TDX quote: " + CmaasErrors.message(e), e);
    }
    Object report = quote.getReport();
    if (report instanceof TdReport10) {
      return toHex(((TdReport10) report).getMrTd());
    }
    if (report instanceof TdReport15) {
      return toHex(((TdReport15) report).getMrTd());
    }
    throw new TdxException(
        "unexpected report type: " + (report == null ? "null" : report.getClass().getSimpleName()));
  }

  static String toHex(byte[] data) {
    StringBuilder builder = new StringBuilder(data.length * 2);
    for (byte b : data) {
      builder.append(Character.forDigit((b >> 4) & 0xF, 16));
      builder.append(Character.forDigit(b & 0xF, 16));
    }
    return builder.toString();
  }
}
