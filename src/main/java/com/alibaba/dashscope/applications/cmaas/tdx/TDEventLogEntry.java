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

import java.util.ArrayList;
import java.util.List;

/** A single entry in the TD event log. */
public class TDEventLogEntry {

  private long tdRegisterIndex;
  private long eventType;
  private long digestCount;
  private int algorithmId;
  private List<byte[]> digests = new ArrayList<>();
  private long eventSize;
  private byte[] event;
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

  public int getAlgorithmId() {
    return algorithmId;
  }

  public void setAlgorithmId(int algorithmId) {
    this.algorithmId = algorithmId;
  }

  public List<byte[]> getDigests() {
    return digests;
  }

  public void setDigests(List<byte[]> digests) {
    this.digests = digests;
  }

  public long getEventSize() {
    return eventSize;
  }

  public void setEventSize(long eventSize) {
    this.eventSize = eventSize;
  }

  public byte[] getEvent() {
    return event;
  }

  public void setEvent(byte[] event) {
    this.event = event;
  }

  public byte[] getRawData() {
    return rawData;
  }

  public void setRawData(byte[] rawData) {
    this.rawData = rawData;
  }
}
