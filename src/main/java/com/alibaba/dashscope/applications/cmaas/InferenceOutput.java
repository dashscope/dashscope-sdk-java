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

package com.alibaba.dashscope.applications.cmaas;

import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;
import java.util.List;

/** Output structure for inference responses (port of {@code sdk.InferenceOutput}). */
class InferenceOutput {

  @SerializedName("protocol_version")
  private int protocolVersion;

  @SerializedName("choices")
  private List<InferenceChoice> choices;

  public int getProtocolVersion() {
    return protocolVersion;
  }

  public void setProtocolVersion(int protocolVersion) {
    this.protocolVersion = protocolVersion;
  }

  public List<InferenceChoice> getChoices() {
    return choices;
  }

  public void setChoices(List<InferenceChoice> choices) {
    this.choices = choices;
  }

  /** A single choice in an inference response. */
  public static class InferenceChoice {

    @SerializedName("index")
    private int index;

    @SerializedName("finish_reason")
    private String finishReason;

    @SerializedName("matched_stop")
    private JsonElement matchedStop;

    @SerializedName("message")
    private ResponseMessage message;

    @SerializedName("delta")
    private ResponseMessage delta;

    @SerializedName("logprobs")
    private JsonElement logprobs;

    public int getIndex() {
      return index;
    }

    public void setIndex(int index) {
      this.index = index;
    }

    public String getFinishReason() {
      return finishReason;
    }

    public void setFinishReason(String finishReason) {
      this.finishReason = finishReason;
    }

    public JsonElement getMatchedStop() {
      return matchedStop;
    }

    public void setMatchedStop(JsonElement matchedStop) {
      this.matchedStop = matchedStop;
    }

    public ResponseMessage getMessage() {
      return message;
    }

    public void setMessage(ResponseMessage message) {
      this.message = message;
    }

    public ResponseMessage getDelta() {
      return delta;
    }

    public void setDelta(ResponseMessage delta) {
      this.delta = delta;
    }

    public JsonElement getLogprobs() {
      return logprobs;
    }

    public void setLogprobs(JsonElement logprobs) {
      this.logprobs = logprobs;
    }
  }
}
