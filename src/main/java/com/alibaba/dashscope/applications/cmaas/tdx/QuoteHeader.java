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
 * Header of an SGX/TDX quote compatible with v4 of the TrustedPlatform API. Based on Intel DCAP
 * QVL: QuoteHeader structure.
 */
public class QuoteHeader {

  private int version;
  private int attestationKeyType;
  private long teeType;
  private int qeSvn;
  private int pceSvn;
  private byte[] qeVendorId;
  private byte[] userData;

  public int getVersion() {
    return version;
  }

  public void setVersion(int version) {
    this.version = version;
  }

  public int getAttestationKeyType() {
    return attestationKeyType;
  }

  public void setAttestationKeyType(int attestationKeyType) {
    this.attestationKeyType = attestationKeyType;
  }

  public long getTeeType() {
    return teeType;
  }

  public void setTeeType(long teeType) {
    this.teeType = teeType;
  }

  public int getQeSvn() {
    return qeSvn;
  }

  public void setQeSvn(int qeSvn) {
    this.qeSvn = qeSvn;
  }

  public int getPceSvn() {
    return pceSvn;
  }

  public void setPceSvn(int pceSvn) {
    this.pceSvn = pceSvn;
  }

  public byte[] getQeVendorId() {
    return qeVendorId;
  }

  public void setQeVendorId(byte[] qeVendorId) {
    this.qeVendorId = qeVendorId;
  }

  public byte[] getUserData() {
    return userData;
  }

  public void setUserData(byte[] userData) {
    this.userData = userData;
  }
}
