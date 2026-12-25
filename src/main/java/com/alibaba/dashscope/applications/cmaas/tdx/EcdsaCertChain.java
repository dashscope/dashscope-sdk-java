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

import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

/** A parsed certificate chain. */
public class EcdsaCertChain {

  private List<X509Certificate> certificates = new ArrayList<>();
  private X509Certificate rootCA;
  private X509Certificate topMostCert;
  private X509Certificate pckCert;

  public List<X509Certificate> getCertificates() {
    return certificates;
  }

  public void setCertificates(List<X509Certificate> certificates) {
    this.certificates = certificates;
  }

  public X509Certificate getRootCA() {
    return rootCA;
  }

  public void setRootCA(X509Certificate rootCA) {
    this.rootCA = rootCA;
  }

  public X509Certificate getTopMostCert() {
    return topMostCert;
  }

  public void setTopMostCert(X509Certificate topMostCert) {
    this.topMostCert = topMostCert;
  }

  public X509Certificate getPCKCert() {
    return pckCert;
  }

  public void setPCKCert(X509Certificate pckCert) {
    this.pckCert = pckCert;
  }
}
