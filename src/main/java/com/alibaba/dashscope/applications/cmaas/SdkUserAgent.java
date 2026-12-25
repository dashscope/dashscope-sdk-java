// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.cmaas;

import com.alibaba.dashscope.shared.SdkInfo;

final class SdkUserAgent {
  static final String USER_AGENT =
      "dashscope/"
          + SdkInfo.VERSION
          + "; java/"
          + System.getProperty("java.version")
          + "; platform/"
          + System.getProperty("os.name")
          + "; processor/"
          + System.getProperty("os.arch");

  private SdkUserAgent() {}
}
