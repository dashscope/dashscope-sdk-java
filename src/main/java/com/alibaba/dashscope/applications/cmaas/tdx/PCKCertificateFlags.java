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

/** Configuration flags extracted from a PCK certificate. Values: 0=undefined, 1=false, 2=true. */
public class PCKCertificateFlags {

  private int dynamicPlatform;
  private int cachedKeys;
  private int smtEnabled;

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
}
