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

/** Date information extracted from collateral components (Unix epoch seconds). */
public class CollateralDates {

  private long earliestIssueDate;
  private long earliestExpirationDate;
  private long latestIssueDate;
  private long latestExpirationDate;
  private long qeIdenEarliestIssueDate;
  private long qeIdenLatestIssueDate;
  private long qeIdenEarliestExpirationDate;

  public long getEarliestIssueDate() {
    return earliestIssueDate;
  }

  public void setEarliestIssueDate(long earliestIssueDate) {
    this.earliestIssueDate = earliestIssueDate;
  }

  public long getEarliestExpirationDate() {
    return earliestExpirationDate;
  }

  public void setEarliestExpirationDate(long earliestExpirationDate) {
    this.earliestExpirationDate = earliestExpirationDate;
  }

  public long getLatestIssueDate() {
    return latestIssueDate;
  }

  public void setLatestIssueDate(long latestIssueDate) {
    this.latestIssueDate = latestIssueDate;
  }

  public long getLatestExpirationDate() {
    return latestExpirationDate;
  }

  public void setLatestExpirationDate(long latestExpirationDate) {
    this.latestExpirationDate = latestExpirationDate;
  }

  public long getQeIdenEarliestIssueDate() {
    return qeIdenEarliestIssueDate;
  }

  public void setQeIdenEarliestIssueDate(long qeIdenEarliestIssueDate) {
    this.qeIdenEarliestIssueDate = qeIdenEarliestIssueDate;
  }

  public long getQeIdenLatestIssueDate() {
    return qeIdenLatestIssueDate;
  }

  public void setQeIdenLatestIssueDate(long qeIdenLatestIssueDate) {
    this.qeIdenLatestIssueDate = qeIdenLatestIssueDate;
  }

  public long getQeIdenEarliestExpirationDate() {
    return qeIdenEarliestExpirationDate;
  }

  public void setQeIdenEarliestExpirationDate(long qeIdenEarliestExpirationDate) {
    this.qeIdenEarliestExpirationDate = qeIdenEarliestExpirationDate;
  }
}
