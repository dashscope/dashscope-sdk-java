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
 * Supplemental data structure for quote verification. Date fields are Unix epoch seconds (Go {@code
 * time.Time}).
 */
public class SupplementalData {

  private long version;
  private long earliestIssueDate;
  private long latestIssueDate;
  private long earliestExpirationDate;
  private long tcbLevelDateTag;
  private long pckCrlNum;
  private long rootCaCrlNum;
  private long tcbEvalRefNum;
  private byte[] rootKeyId;
  private byte[] pckPpid;
  private byte[] tcbCpusvn;
  private int tcbPceIsvsvn;
  private int pceId;
  private long teeType;
  private int sgxType;
  private byte[] platformInstanceId;
  private int dynamicPlatform;
  private int cachedKeys;
  private int smtEnabled;
  private String securityAdvisories;
  private long qeIdentEarliestIssueDate;
  private long qeIdentLatestIssueDate;
  private long qeIdentEarliestExpDate;
  private long qeIdentTcbLevelDateTag;
  private long qeIdentTcbEvalRefNum;
  private int qeIdentStatus;

  public long getVersion() {
    return version;
  }

  public void setVersion(long version) {
    this.version = version;
  }

  public long getEarliestIssueDate() {
    return earliestIssueDate;
  }

  public void setEarliestIssueDate(long earliestIssueDate) {
    this.earliestIssueDate = earliestIssueDate;
  }

  public long getLatestIssueDate() {
    return latestIssueDate;
  }

  public void setLatestIssueDate(long latestIssueDate) {
    this.latestIssueDate = latestIssueDate;
  }

  public long getEarliestExpirationDate() {
    return earliestExpirationDate;
  }

  public void setEarliestExpirationDate(long earliestExpirationDate) {
    this.earliestExpirationDate = earliestExpirationDate;
  }

  public long getTcbLevelDateTag() {
    return tcbLevelDateTag;
  }

  public void setTcbLevelDateTag(long tcbLevelDateTag) {
    this.tcbLevelDateTag = tcbLevelDateTag;
  }

  public long getPckCrlNum() {
    return pckCrlNum;
  }

  public void setPckCrlNum(long pckCrlNum) {
    this.pckCrlNum = pckCrlNum;
  }

  public long getRootCaCrlNum() {
    return rootCaCrlNum;
  }

  public void setRootCaCrlNum(long rootCaCrlNum) {
    this.rootCaCrlNum = rootCaCrlNum;
  }

  public long getTcbEvalRefNum() {
    return tcbEvalRefNum;
  }

  public void setTcbEvalRefNum(long tcbEvalRefNum) {
    this.tcbEvalRefNum = tcbEvalRefNum;
  }

  public byte[] getRootKeyId() {
    return rootKeyId;
  }

  public void setRootKeyId(byte[] rootKeyId) {
    this.rootKeyId = rootKeyId;
  }

  public byte[] getPckPpid() {
    return pckPpid;
  }

  public void setPckPpid(byte[] pckPpid) {
    this.pckPpid = pckPpid;
  }

  public byte[] getTcbCpusvn() {
    return tcbCpusvn;
  }

  public void setTcbCpusvn(byte[] tcbCpusvn) {
    this.tcbCpusvn = tcbCpusvn;
  }

  public int getTcbPceIsvsvn() {
    return tcbPceIsvsvn;
  }

  public void setTcbPceIsvsvn(int tcbPceIsvsvn) {
    this.tcbPceIsvsvn = tcbPceIsvsvn;
  }

  public int getPceId() {
    return pceId;
  }

  public void setPceId(int pceId) {
    this.pceId = pceId;
  }

  public long getTeeType() {
    return teeType;
  }

  public void setTeeType(long teeType) {
    this.teeType = teeType;
  }

  public int getSgxType() {
    return sgxType;
  }

  public void setSgxType(int sgxType) {
    this.sgxType = sgxType;
  }

  public byte[] getPlatformInstanceId() {
    return platformInstanceId;
  }

  public void setPlatformInstanceId(byte[] platformInstanceId) {
    this.platformInstanceId = platformInstanceId;
  }

  public int getDynamicPlatform() {
    return dynamicPlatform;
  }

  public void setDynamicPlatform(int dynamicPlatform) {
    this.dynamicPlatform = dynamicPlatform;
  }

  public int getCachedKeys() {
    return cachedKeys;
  }

  public void setCachedKeys(int cachedKeys) {
    this.cachedKeys = cachedKeys;
  }

  public int getSmtEnabled() {
    return smtEnabled;
  }

  public void setSmtEnabled(int smtEnabled) {
    this.smtEnabled = smtEnabled;
  }

  public String getSecurityAdvisories() {
    return securityAdvisories;
  }

  public void setSecurityAdvisories(String securityAdvisories) {
    this.securityAdvisories = securityAdvisories;
  }

  public long getQeIdentEarliestIssueDate() {
    return qeIdentEarliestIssueDate;
  }

  public void setQeIdentEarliestIssueDate(long qeIdentEarliestIssueDate) {
    this.qeIdentEarliestIssueDate = qeIdentEarliestIssueDate;
  }

  public long getQeIdentLatestIssueDate() {
    return qeIdentLatestIssueDate;
  }

  public void setQeIdentLatestIssueDate(long qeIdentLatestIssueDate) {
    this.qeIdentLatestIssueDate = qeIdentLatestIssueDate;
  }

  public long getQeIdentEarliestExpDate() {
    return qeIdentEarliestExpDate;
  }

  public void setQeIdentEarliestExpDate(long qeIdentEarliestExpDate) {
    this.qeIdentEarliestExpDate = qeIdentEarliestExpDate;
  }

  public long getQeIdentTcbLevelDateTag() {
    return qeIdentTcbLevelDateTag;
  }

  public void setQeIdentTcbLevelDateTag(long qeIdentTcbLevelDateTag) {
    this.qeIdentTcbLevelDateTag = qeIdentTcbLevelDateTag;
  }

  public long getQeIdentTcbEvalRefNum() {
    return qeIdentTcbEvalRefNum;
  }

  public void setQeIdentTcbEvalRefNum(long qeIdentTcbEvalRefNum) {
    this.qeIdentTcbEvalRefNum = qeIdentTcbEvalRefNum;
  }

  public int getQeIdentStatus() {
    return qeIdentStatus;
  }

  public void setQeIdentStatus(int qeIdentStatus) {
    this.qeIdentStatus = qeIdentStatus;
  }
}
