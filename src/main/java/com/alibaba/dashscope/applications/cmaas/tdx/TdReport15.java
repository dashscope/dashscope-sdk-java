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

/** TD report version 1.5. Based on Intel DCAP QVL: TD Report 1.5 structure. */
public class TdReport15 {

  private byte[] teeTcbSvn;
  private byte[] mrSeam;
  private byte[] mrSignerSeam;
  private byte[] seamAttributes;
  private byte[] tdAttributes;
  private byte[] xFam;
  private byte[] mrTd;
  private byte[] mrConfigId;
  private byte[] mrOwner;
  private byte[] mrOwnerConfig;
  private byte[] rtmr0;
  private byte[] rtmr1;
  private byte[] rtmr2;
  private byte[] rtmr3;
  private byte[] reportData;
  private byte[] teeTcbSvn2;
  private byte[] mrServiceTd;

  public byte[] getTeeTcbSvn() {
    return teeTcbSvn;
  }

  public void setTeeTcbSvn(byte[] teeTcbSvn) {
    this.teeTcbSvn = teeTcbSvn;
  }

  public byte[] getMrSeam() {
    return mrSeam;
  }

  public void setMrSeam(byte[] mrSeam) {
    this.mrSeam = mrSeam;
  }

  public byte[] getMrSignerSeam() {
    return mrSignerSeam;
  }

  public void setMrSignerSeam(byte[] mrSignerSeam) {
    this.mrSignerSeam = mrSignerSeam;
  }

  public byte[] getSeamAttributes() {
    return seamAttributes;
  }

  public void setSeamAttributes(byte[] seamAttributes) {
    this.seamAttributes = seamAttributes;
  }

  public byte[] getTdAttributes() {
    return tdAttributes;
  }

  public void setTdAttributes(byte[] tdAttributes) {
    this.tdAttributes = tdAttributes;
  }

  public byte[] getXFam() {
    return xFam;
  }

  public void setXFam(byte[] xFam) {
    this.xFam = xFam;
  }

  public byte[] getMrTd() {
    return mrTd;
  }

  public void setMrTd(byte[] mrTd) {
    this.mrTd = mrTd;
  }

  public byte[] getMrConfigId() {
    return mrConfigId;
  }

  public void setMrConfigId(byte[] mrConfigId) {
    this.mrConfigId = mrConfigId;
  }

  public byte[] getMrOwner() {
    return mrOwner;
  }

  public void setMrOwner(byte[] mrOwner) {
    this.mrOwner = mrOwner;
  }

  public byte[] getMrOwnerConfig() {
    return mrOwnerConfig;
  }

  public void setMrOwnerConfig(byte[] mrOwnerConfig) {
    this.mrOwnerConfig = mrOwnerConfig;
  }

  public byte[] getRtmr0() {
    return rtmr0;
  }

  public void setRtmr0(byte[] rtmr0) {
    this.rtmr0 = rtmr0;
  }

  public byte[] getRtmr1() {
    return rtmr1;
  }

  public void setRtmr1(byte[] rtmr1) {
    this.rtmr1 = rtmr1;
  }

  public byte[] getRtmr2() {
    return rtmr2;
  }

  public void setRtmr2(byte[] rtmr2) {
    this.rtmr2 = rtmr2;
  }

  public byte[] getRtmr3() {
    return rtmr3;
  }

  public void setRtmr3(byte[] rtmr3) {
    this.rtmr3 = rtmr3;
  }

  public byte[] getReportData() {
    return reportData;
  }

  public void setReportData(byte[] reportData) {
    this.reportData = reportData;
  }

  public byte[] getTeeTcbSvn2() {
    return teeTcbSvn2;
  }

  public void setTeeTcbSvn2(byte[] teeTcbSvn2) {
    this.teeTcbSvn2 = teeTcbSvn2;
  }

  public byte[] getMrServiceTd() {
    return mrServiceTd;
  }

  public void setMrServiceTd(byte[] mrServiceTd) {
    this.mrServiceTd = mrServiceTd;
  }
}
