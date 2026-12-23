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
 * QE certification data. The {@code certificationData} field is either a {@link
 * QeReportCertificationData} (type 6) or a {@code byte[]} for other types.
 */
public class QeCertificationData {

  private int certificationDataType;
  private long size;
  private Object certificationData;

  public int getCertificationDataType() {
    return certificationDataType;
  }

  public void setCertificationDataType(int certificationDataType) {
    this.certificationDataType = certificationDataType;
  }

  public long getSize() {
    return size;
  }

  public void setSize(long size) {
    this.size = size;
  }

  public Object getCertificationData() {
    return certificationData;
  }

  public void setCertificationData(Object certificationData) {
    this.certificationData = certificationData;
  }
}
