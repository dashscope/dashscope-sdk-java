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

import com.google.gson.annotations.SerializedName;
import java.util.List;

/** QE Identity information. Based on Intel DCAP QVL EnclaveIdentityV2. */
public class QeIdentity {

  @SerializedName("id")
  private String id;

  @SerializedName("version")
  private int version;

  @SerializedName("issueDate")
  private String issueDate;

  @SerializedName("nextUpdate")
  private String nextUpdate;

  @SerializedName("tcbEvaluationDataNumber")
  private int tcbEvaluationDataNumber;

  @SerializedName("miscselect")
  private String miscSelect;

  @SerializedName("miscselectMask")
  private String miscSelectMask;

  @SerializedName("attributes")
  private String attributes;

  @SerializedName("attributesMask")
  private String attributesMask;

  @SerializedName("mrsigner")
  private String mrSigner;

  @SerializedName("isvprodid")
  private int isvProdId;

  @SerializedName("tcbLevels")
  private List<QeIdentityTcbLevel> tcbLevels;

  public String getID() {
    return id;
  }

  public void setID(String id) {
    this.id = id;
  }

  public int getVersion() {
    return version;
  }

  public void setVersion(int version) {
    this.version = version;
  }

  public String getIssueDate() {
    return issueDate;
  }

  public void setIssueDate(String issueDate) {
    this.issueDate = issueDate;
  }

  public String getNextUpdate() {
    return nextUpdate;
  }

  public void setNextUpdate(String nextUpdate) {
    this.nextUpdate = nextUpdate;
  }

  public int getTcbEvaluationDataNumber() {
    return tcbEvaluationDataNumber;
  }

  public void setTcbEvaluationDataNumber(int tcbEvaluationDataNumber) {
    this.tcbEvaluationDataNumber = tcbEvaluationDataNumber;
  }

  public String getMiscSelect() {
    return miscSelect;
  }

  public void setMiscSelect(String miscSelect) {
    this.miscSelect = miscSelect;
  }

  public String getMiscSelectMask() {
    return miscSelectMask;
  }

  public void setMiscSelectMask(String miscSelectMask) {
    this.miscSelectMask = miscSelectMask;
  }

  public String getAttributes() {
    return attributes;
  }

  public void setAttributes(String attributes) {
    this.attributes = attributes;
  }

  public String getAttributesMask() {
    return attributesMask;
  }

  public void setAttributesMask(String attributesMask) {
    this.attributesMask = attributesMask;
  }

  public String getMrSigner() {
    return mrSigner;
  }

  public void setMrSigner(String mrSigner) {
    this.mrSigner = mrSigner;
  }

  public int getIsvProdId() {
    return isvProdId;
  }

  public void setIsvProdId(int isvProdId) {
    this.isvProdId = isvProdId;
  }

  public List<QeIdentityTcbLevel> getTcbLevels() {
    return tcbLevels;
  }

  public void setTcbLevels(List<QeIdentityTcbLevel> tcbLevels) {
    this.tcbLevels = tcbLevels;
  }

  /** QE Identity TCB component levels. */
  public static class QeIdentityTcbComponent {
    @SerializedName("isvsvn")
    private int isvSvn;

    public int getIsvSvn() {
      return isvSvn;
    }

    public void setIsvSvn(int isvSvn) {
      this.isvSvn = isvSvn;
    }
  }

  /** QE Identity TCB Level information. */
  public static class QeIdentityTcbLevel {
    @SerializedName("tcb")
    private QeIdentityTcbComponent tcb;

    @SerializedName("tcbDate")
    private String tcbDate;

    @SerializedName("tcbStatus")
    private String tcbStatus;

    @SerializedName("advisoryIDs")
    private List<String> advisoryIDs;

    public QeIdentityTcbComponent getTcb() {
      return tcb;
    }

    public void setTcb(QeIdentityTcbComponent tcb) {
      this.tcb = tcb;
    }

    public String getTcbDate() {
      return tcbDate;
    }

    public void setTcbDate(String tcbDate) {
      this.tcbDate = tcbDate;
    }

    public String getTcbStatus() {
      return tcbStatus;
    }

    public void setTcbStatus(String tcbStatus) {
      this.tcbStatus = tcbStatus;
    }

    public List<String> getAdvisoryIDs() {
      return advisoryIDs;
    }

    public void setAdvisoryIDs(List<String> advisoryIDs) {
      this.advisoryIDs = advisoryIDs;
    }
  }
}
