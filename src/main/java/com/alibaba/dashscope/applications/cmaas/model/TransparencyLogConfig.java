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

package com.alibaba.dashscope.applications.cmaas.model;

/** Configures one transparency log service instance (port of {@code sdk.TransparencyLogConfig}). */
public class TransparencyLogConfig {

  private String type;
  private Object config;

  public TransparencyLogConfig() {}

  public TransparencyLogConfig(String type, Object config) {
    this.type = type;
    this.config = config;
  }

  public String getType() {
    return type;
  }

  public TransparencyLogConfig setType(String type) {
    this.type = type;
    return this;
  }

  public Object getConfig() {
    return config;
  }

  public TransparencyLogConfig setConfig(Object config) {
    this.config = config;
    return this;
  }
}
