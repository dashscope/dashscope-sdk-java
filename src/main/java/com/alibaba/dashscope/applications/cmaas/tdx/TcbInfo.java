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

/** TCB information from the DCAP service. */
public class TcbInfo {

  @SerializedName("id")
  private String id;

  @SerializedName("version")
  private int version;

  @SerializedName("issueDate")
  private String issueDate;

  @SerializedName("nextUpdate")
  private String nextUpdate;

  @SerializedName("fmspc")
  private String fmspc;

  @SerializedName("pceId")
  private String pceId;

  @SerializedName("tcbType")
  private int tcbType;

  @SerializedName("tcbEvaluationDataNumber")
  private int tcbEvaluationDataNumber;

  @SerializedName("tdxModule")
  private TdxModule tdxModule;

  @SerializedName("tdxModuleIdentities")
  private List<TdxModuleIdentity> tdxModuleIdentities;

  @SerializedName("tcbLevels")
  private List<TcbLevel> tcbLevels;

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

  public String getFmspc() {
    return fmspc;
  }

  public void setFmspc(String fmspc) {
    this.fmspc = fmspc;
  }

  public String getPceId() {
    return pceId;
  }

  public void setPceId(String pceId) {
    this.pceId = pceId;
  }

  public int getTcbType() {
    return tcbType;
  }

  public void setTcbType(int tcbType) {
    this.tcbType = tcbType;
  }

  public int getTcbEvaluationDataNumber() {
    return tcbEvaluationDataNumber;
  }

  public void setTcbEvaluationDataNumber(int tcbEvaluationDataNumber) {
    this.tcbEvaluationDataNumber = tcbEvaluationDataNumber;
  }

  public TdxModule getTdxModule() {
    return tdxModule;
  }

  public void setTdxModule(TdxModule tdxModule) {
    this.tdxModule = tdxModule;
  }

  public List<TdxModuleIdentity> getTdxModuleIdentities() {
    return tdxModuleIdentities;
  }

  public void setTdxModuleIdentities(List<TdxModuleIdentity> tdxModuleIdentities) {
    this.tdxModuleIdentities = tdxModuleIdentities;
  }

  public List<TcbLevel> getTcbLevels() {
    return tcbLevels;
  }

  public void setTcbLevels(List<TcbLevel> tcbLevels) {
    this.tcbLevels = tcbLevels;
  }

  /** TDX Module information in TCB Info. */
  public static class TdxModule {
    @SerializedName("mrsigner")
    private String mrSigner;

    @SerializedName("attributes")
    private String attributes;

    @SerializedName("attributesMask")
    private String attributesMask;

    public String getMrSigner() {
      return mrSigner;
    }

    public void setMrSigner(String mrSigner) {
      this.mrSigner = mrSigner;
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
  }

  /** TDX Module TCB information. */
  public static class TdxModuleTcb {
    @SerializedName("isvsvn")
    private int isvSvn;

    public int getIsvSvn() {
      return isvSvn;
    }

    public void setIsvSvn(int isvSvn) {
      this.isvSvn = isvSvn;
    }
  }

  /** TDX Module TCB Level information. */
  public static class TdxModuleTcbLevel {
    @SerializedName("tcb")
    private TdxModuleTcb tcb;

    @SerializedName("tcbDate")
    private String tcbDate;

    @SerializedName("tcbStatus")
    private String tcbStatus;

    @SerializedName("advisoryIDs")
    private List<String> advisoryIDs;

    public TdxModuleTcb getTcb() {
      return tcb;
    }

    public void setTcb(TdxModuleTcb tcb) {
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

  /** TDX Module Identity information. */
  public static class TdxModuleIdentity {
    @SerializedName("id")
    private String id;

    @SerializedName("mrsigner")
    private String mrSigner;

    @SerializedName("attributes")
    private String attributes;

    @SerializedName("attributesMask")
    private String attributesMask;

    @SerializedName("tcbLevels")
    private List<TdxModuleTcbLevel> tcbLevels;

    public String getID() {
      return id;
    }

    public void setID(String id) {
      this.id = id;
    }

    public String getMrSigner() {
      return mrSigner;
    }

    public void setMrSigner(String mrSigner) {
      this.mrSigner = mrSigner;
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

    public List<TdxModuleTcbLevel> getTcbLevels() {
      return tcbLevels;
    }

    public void setTcbLevels(List<TdxModuleTcbLevel> tcbLevels) {
      this.tcbLevels = tcbLevels;
    }
  }

  /** A TCB component with SVN value (used by both SGX and TDX). */
  public static class TcbComponentSvn {
    @SerializedName("svn")
    private int svn;

    @SerializedName("category")
    private String category;

    @SerializedName("type")
    private String type;

    public int getSvn() {
      return svn;
    }

    public void setSvn(int svn) {
      this.svn = svn;
    }

    public String getCategory() {
      return category;
    }

    public void setCategory(String category) {
      this.category = category;
    }

    public String getType() {
      return type;
    }

    public void setType(String type) {
      this.type = type;
    }
  }

  /** TCB component levels. */
  public static class TcbComponent {
    @SerializedName("sgxtcbcomponents")
    private List<TcbComponentSvn> sgxTcbComponents;

    @SerializedName("tdxtcbcomponents")
    private List<TcbComponentSvn> tdxTcbComponents;

    @SerializedName("pcesvn")
    private int pceSvn;

    public List<TcbComponentSvn> getSgxTcbComponents() {
      return sgxTcbComponents;
    }

    public void setSgxTcbComponents(List<TcbComponentSvn> sgxTcbComponents) {
      this.sgxTcbComponents = sgxTcbComponents;
    }

    public List<TcbComponentSvn> getTdxTcbComponents() {
      return tdxTcbComponents;
    }

    public void setTdxTcbComponents(List<TcbComponentSvn> tdxTcbComponents) {
      this.tdxTcbComponents = tdxTcbComponents;
    }

    public int getPceSvn() {
      return pceSvn;
    }

    public void setPceSvn(int pceSvn) {
      this.pceSvn = pceSvn;
    }
  }

  /** A TCB level in TCB info. */
  public static class TcbLevel {
    @SerializedName("tcb")
    private TcbComponent tcb;

    @SerializedName("tcbDate")
    private String tcbDate;

    @SerializedName("tcbStatus")
    private String tcbStatus;

    @SerializedName("advisoryIDs")
    private List<String> advisoryIDs;

    public TcbComponent getTcb() {
      return tcb;
    }

    public void setTcb(TcbComponent tcb) {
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
