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

/** SGX enclave report body. Based on Intel DCAP QVL: SGX Enclave Report structure. */
public class EnclaveReportBody {

  private byte[] cpuSvn;
  private long miscSelect;
  private byte[] reserved1;
  private byte[] attributes;
  private byte[] mrEnclave;
  private byte[] reserved2;
  private byte[] mrSigner;
  private byte[] reserved3;
  private int isvProdID;
  private int isvSvn;
  private byte[] reserved4;
  private byte[] reportData;

  public byte[] getCpuSvn() {
    return cpuSvn;
  }

  public void setCpuSvn(byte[] cpuSvn) {
    this.cpuSvn = cpuSvn;
  }

  public long getMiscSelect() {
    return miscSelect;
  }

  public void setMiscSelect(long miscSelect) {
    this.miscSelect = miscSelect;
  }

  public byte[] getReserved1() {
    return reserved1;
  }

  public void setReserved1(byte[] reserved1) {
    this.reserved1 = reserved1;
  }

  public byte[] getAttributes() {
    return attributes;
  }

  public void setAttributes(byte[] attributes) {
    this.attributes = attributes;
  }

  public byte[] getMrEnclave() {
    return mrEnclave;
  }

  public void setMrEnclave(byte[] mrEnclave) {
    this.mrEnclave = mrEnclave;
  }

  public byte[] getReserved2() {
    return reserved2;
  }

  public void setReserved2(byte[] reserved2) {
    this.reserved2 = reserved2;
  }

  public byte[] getMrSigner() {
    return mrSigner;
  }

  public void setMrSigner(byte[] mrSigner) {
    this.mrSigner = mrSigner;
  }

  public byte[] getReserved3() {
    return reserved3;
  }

  public void setReserved3(byte[] reserved3) {
    this.reserved3 = reserved3;
  }

  public int getIsvProdID() {
    return isvProdID;
  }

  public void setIsvProdID(int isvProdID) {
    this.isvProdID = isvProdID;
  }

  public int getIsvSvn() {
    return isvSvn;
  }

  public void setIsvSvn(int isvSvn) {
    this.isvSvn = isvSvn;
  }

  public byte[] getReserved4() {
    return reserved4;
  }

  public void setReserved4(byte[] reserved4) {
    this.reserved4 = reserved4;
  }

  public byte[] getReportData() {
    return reportData;
  }

  public void setReportData(byte[] reportData) {
    this.reportData = reportData;
  }
}
