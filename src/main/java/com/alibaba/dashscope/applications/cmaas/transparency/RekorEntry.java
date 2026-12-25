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

package com.alibaba.dashscope.applications.cmaas.transparency;

import com.google.gson.annotations.SerializedName;
import java.util.List;

/** Decoded Rekor v1 log entry (port of {@code transparency.RekorEntry}). */
public class RekorEntry {

  @SerializedName("body")
  private String body;

  @SerializedName("integratedTime")
  private long integratedTime;

  @SerializedName("logID")
  private String logID;

  @SerializedName("logIndex")
  private long logIndex;

  @SerializedName("verification")
  private Verification verification;

  public String getBody() {
    return body;
  }

  public void setBody(String body) {
    this.body = body;
  }

  public long getIntegratedTime() {
    return integratedTime;
  }

  public void setIntegratedTime(long integratedTime) {
    this.integratedTime = integratedTime;
  }

  public String getLogID() {
    return logID;
  }

  public void setLogID(String logID) {
    this.logID = logID;
  }

  public long getLogIndex() {
    return logIndex;
  }

  public void setLogIndex(long logIndex) {
    this.logIndex = logIndex;
  }

  public Verification getVerification() {
    return verification;
  }

  public void setVerification(Verification verification) {
    this.verification = verification;
  }

  public static class Verification {

    @SerializedName("inclusionProof")
    private InclusionProof inclusionProof;

    @SerializedName("signedEntryTimestamp")
    private String signedEntryTimestamp;

    public InclusionProof getInclusionProof() {
      return inclusionProof;
    }

    public void setInclusionProof(InclusionProof inclusionProof) {
      this.inclusionProof = inclusionProof;
    }

    public String getSignedEntryTimestamp() {
      return signedEntryTimestamp;
    }

    public void setSignedEntryTimestamp(String signedEntryTimestamp) {
      this.signedEntryTimestamp = signedEntryTimestamp;
    }
  }

  public static class InclusionProof {

    @SerializedName("checkpoint")
    private String checkpoint;

    @SerializedName("hashes")
    private List<String> hashes;

    @SerializedName("logIndex")
    private long logIndex;

    @SerializedName("rootHash")
    private String rootHash;

    @SerializedName("treeSize")
    private long treeSize;

    public String getCheckpoint() {
      return checkpoint;
    }

    public void setCheckpoint(String checkpoint) {
      this.checkpoint = checkpoint;
    }

    public List<String> getHashes() {
      return hashes;
    }

    public void setHashes(List<String> hashes) {
      this.hashes = hashes;
    }

    public long getLogIndex() {
      return logIndex;
    }

    public void setLogIndex(long logIndex) {
      this.logIndex = logIndex;
    }

    public String getRootHash() {
      return rootHash;
    }

    public void setRootHash(String rootHash) {
      this.rootHash = rootHash;
    }

    public long getTreeSize() {
      return treeSize;
    }

    public void setTreeSize(long treeSize) {
      this.treeSize = treeSize;
    }
  }
}
