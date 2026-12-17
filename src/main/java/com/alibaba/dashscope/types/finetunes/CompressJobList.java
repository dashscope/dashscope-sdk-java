// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import com.alibaba.dashscope.types.models.CatalogPage;
import java.util.Collections;
import java.util.List;

/** One page of compression jobs; cross pages via {@code iterPages()} / {@code nextPage()}. */
public final class CompressJobList extends CatalogPage<CompressJob, CompressJobList> {
  private final List<CompressJob> jobs;

  public CompressJobList(int pageNo, int pageSize, int totalCount, List<CompressJob> jobs) {
    super(pageNo, pageSize, totalCount);
    this.jobs = jobs == null ? Collections.emptyList() : Collections.unmodifiableList(jobs);
  }

  public List<CompressJob> getJobs() {
    return jobs;
  }

  @Override
  public List<CompressJob> getItems() {
    return jobs;
  }
}
