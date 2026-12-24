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

import java.util.LinkedHashMap;
import java.util.Map;

/** Header of a TD event log. */
public class TDEventLogSpecIdHeader {

  private long tdRegisterIndex;
  private long eventType;
  private long digestCount;
  private byte[] zeroDigest;
  private byte[] noIdea;
  private long algorithmNumber;
  private Map<Integer, Integer> algorithmId2DigestSize = new LinkedHashMap<>();
  private int vendorSize;
  private byte[] rawData;

  public long getTDRegisterIndex() {
    return tdRegisterIndex;
  }

  public void setTDRegisterIndex(long tdRegisterIndex) {
    this.tdRegisterIndex = tdRegisterIndex;
  }

  public long getEventType() {
    return eventType;
  }

  public void setEventType(long eventType) {
    this.eventType = eventType;
  }

  public long getDigestCount() {
    return digestCount;
  }

  public void setDigestCount(long digestCount) {
    this.digestCount = digestCount;
  }

  public byte[] getZeroDigest() {
    return zeroDigest;
  }

  public void setZeroDigest(byte[] zeroDigest) {
    this.zeroDigest = zeroDigest;
  }

  public byte[] getNoIdea() {
    return noIdea;
  }

  public void setNoIdea(byte[] noIdea) {
    this.noIdea = noIdea;
  }

  public long getAlgorithmNumber() {
    return algorithmNumber;
  }

  public void setAlgorithmNumber(long algorithmNumber) {
    this.algorithmNumber = algorithmNumber;
  }

  public Map<Integer, Integer> getAlgorithmId2DigestSize() {
    return algorithmId2DigestSize;
  }

  public void setAlgorithmId2DigestSize(Map<Integer, Integer> algorithmId2DigestSize) {
    this.algorithmId2DigestSize = algorithmId2DigestSize;
  }

  public int getVendorSize() {
    return vendorSize;
  }

  public void setVendorSize(int vendorSize) {
    this.vendorSize = vendorSize;
  }

  public byte[] getRawData() {
    return rawData;
  }

  public void setRawData(byte[] rawData) {
    this.rawData = rawData;
  }
}
