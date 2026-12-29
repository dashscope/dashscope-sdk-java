// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.finetunes;

import com.alibaba.dashscope.transport.HttpTransport;

/** {@code fineTunes().compress()} — model compression (quantization) sub-resources. */
public final class CompressService {
  private final CompressTemplatesService templates;
  private final CompressJobsService jobs;

  public CompressService(HttpTransport transport) {
    this.templates = new CompressTemplatesService(transport);
    this.jobs = new CompressJobsService(transport);
  }

  public CompressTemplatesService templates() {
    return templates;
  }

  public CompressJobsService jobs() {
    return jobs;
  }
}
