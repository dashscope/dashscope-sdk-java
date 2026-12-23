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

/** A UEFI variable log entry. */
public class VariableLog {

  private byte[] variableName;
  private long unicodeNameLength;
  private long variableDataLength;
  private int[] unicodeName;
  private byte[] variableData;

  public byte[] getVariableName() {
    return variableName;
  }

  public void setVariableName(byte[] variableName) {
    this.variableName = variableName;
  }

  public long getUnicodeNameLength() {
    return unicodeNameLength;
  }

  public void setUnicodeNameLength(long unicodeNameLength) {
    this.unicodeNameLength = unicodeNameLength;
  }

  public long getVariableDataLength() {
    return variableDataLength;
  }

  public void setVariableDataLength(long variableDataLength) {
    this.variableDataLength = variableDataLength;
  }

  public int[] getUnicodeName() {
    return unicodeName;
  }

  public void setUnicodeName(int[] unicodeName) {
    this.unicodeName = unicodeName;
  }

  public byte[] getVariableData() {
    return variableData;
  }

  public void setVariableData(byte[] variableData) {
    this.variableData = variableData;
  }
}
