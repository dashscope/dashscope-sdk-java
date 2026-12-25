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

/**
 * Parsed TDX ECDSA256 quote with all its components.
 *
 * <p>TDX quotes (v4/v5) have a nested QE certification data structure: outer {@link
 * QeCertificationData} with type 6 whose data contains the {@link QeReportCertificationData} bytes;
 * the inner certification data is usually a type-5 PCK certificate chain.
 */
public class TdxEcdsaQuote {

  private QuoteHeader header;
  private TdQuoteBodyDescriptor bodyDescriptor;
  private Object report;
  private long signatureDataLen;
  private byte[] quoteSignature;
  private byte[] ecdsaAttestationKey;
  private QeCertificationData qeCertificationData;

  public QuoteHeader getHeader() {
    return header;
  }

  public void setHeader(QuoteHeader header) {
    this.header = header;
  }

  public TdQuoteBodyDescriptor getBodyDescriptor() {
    return bodyDescriptor;
  }

  public void setBodyDescriptor(TdQuoteBodyDescriptor bodyDescriptor) {
    this.bodyDescriptor = bodyDescriptor;
  }

  public Object getReport() {
    return report;
  }

  public void setReport(Object report) {
    this.report = report;
  }

  public long getSignatureDataLen() {
    return signatureDataLen;
  }

  public void setSignatureDataLen(long signatureDataLen) {
    this.signatureDataLen = signatureDataLen;
  }

  public byte[] getQuoteSignature() {
    return quoteSignature;
  }

  public void setQuoteSignature(byte[] quoteSignature) {
    this.quoteSignature = quoteSignature;
  }

  public byte[] getEcdsaAttestationKey() {
    return ecdsaAttestationKey;
  }

  public void setEcdsaAttestationKey(byte[] ecdsaAttestationKey) {
    this.ecdsaAttestationKey = ecdsaAttestationKey;
  }

  public QeCertificationData getQeCertificationData() {
    return qeCertificationData;
  }

  public void setQeCertificationData(QeCertificationData qeCertificationData) {
    this.qeCertificationData = qeCertificationData;
  }
}
