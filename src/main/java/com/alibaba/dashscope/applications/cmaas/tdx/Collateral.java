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

/** Complete collateral structure needed for quote verification. */
public class Collateral {

  private long version;
  private long teeType;
  private byte[] pckCrlIssuerChain;
  private byte[] rootCaCrl;
  private byte[] pckCrl;
  private byte[] tcbInfoIssuerChain;
  private byte[] tcbInfo;
  private byte[] qeIdentityIssuerChain;
  private byte[] qeIdentity;
  private long retrievedAt;

  public long getVersion() {
    return version;
  }

  public void setVersion(long version) {
    this.version = version;
  }

  public long getTeeType() {
    return teeType;
  }

  public void setTeeType(long teeType) {
    this.teeType = teeType;
  }

  public byte[] getPckCrlIssuerChain() {
    return pckCrlIssuerChain;
  }

  public void setPckCrlIssuerChain(byte[] pckCrlIssuerChain) {
    this.pckCrlIssuerChain = pckCrlIssuerChain;
  }

  public byte[] getRootCaCrl() {
    return rootCaCrl;
  }

  public void setRootCaCrl(byte[] rootCaCrl) {
    this.rootCaCrl = rootCaCrl;
  }

  public byte[] getPckCrl() {
    return pckCrl;
  }

  public void setPckCrl(byte[] pckCrl) {
    this.pckCrl = pckCrl;
  }

  public byte[] getTcbInfoIssuerChain() {
    return tcbInfoIssuerChain;
  }

  public void setTcbInfoIssuerChain(byte[] tcbInfoIssuerChain) {
    this.tcbInfoIssuerChain = tcbInfoIssuerChain;
  }

  public byte[] getTcbInfo() {
    return tcbInfo;
  }

  public void setTcbInfo(byte[] tcbInfo) {
    this.tcbInfo = tcbInfo;
  }

  public byte[] getQeIdentityIssuerChain() {
    return qeIdentityIssuerChain;
  }

  public void setQeIdentityIssuerChain(byte[] qeIdentityIssuerChain) {
    this.qeIdentityIssuerChain = qeIdentityIssuerChain;
  }

  public byte[] getQeIdentity() {
    return qeIdentity;
  }

  public void setQeIdentity(byte[] qeIdentity) {
    this.qeIdentity = qeIdentity;
  }

  public long getRetrievedAt() {
    return retrievedAt;
  }

  public void setRetrievedAt(long retrievedAt) {
    this.retrievedAt = retrievedAt;
  }
}
