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

import static com.alibaba.dashscope.applications.cmaas.tdx.TdxQuoteParseTest.load;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

public class TDEventLogTest {

  @Test
  public void replaysProductionEventLogs() {
    for (String name :
        new String[] {
          "tdx_CCEL_data", "tdx_CCEL_data_ovmf", "tdx_CCEL_data_uki", "tdx_CCEL_data_pai"
        }) {
      byte[][] rtmrs = Tdx.replayEventLog(load("/cmaas/tdx/quote/" + name));
      assertEquals(TdxConstants.TDX_RTMR_COUNT, rtmrs.length, name);
      for (int i = 0; i < rtmrs.length; i++) {
        assertEquals(TdxConstants.TDX_RTMR_LENGTH_BY_BYTES, rtmrs[i].length, name + " RTMR" + i);
      }
    }
  }

  @Test
  public void rejectsTamperedAaelEventData() {
    byte[] data = load("/cmaas/tdx/quote/tdx_CCEL_data_pai");
    int offset = indexOf(data, "busybox".getBytes(StandardCharsets.US_ASCII));
    assertTrue(offset > 0, "expected the container reference inside the AAEL event");
    data[offset] = 'B';

    TdxException error = assertThrows(TdxException.class, () -> Tdx.replayEventLog(data));
    assertTrue(error.getMessage().contains("AAEL event digest mismatch"), error.getMessage());
  }

  @Test
  public void rejectsTruncatedEventLog() {
    byte[] data = load("/cmaas/tdx/quote/tdx_CCEL_data_pai");
    byte[] truncated = Arrays.copyOf(data, 120);

    TdxException error = assertThrows(TdxException.class, () -> Tdx.replayEventLog(truncated));
    assertTrue(error.getMessage().contains("truncated"), error.getMessage());
  }

  @Test
  public void extractsAAELContainerMeasurements() {
    byte[] data = load("/cmaas/tdx/quote/tdx_CCEL_data_pai");
    java.util.List<AaelContainerEvent> events = Tdx.extractAAELContainerEvents(data);
    assertEquals(1, events.size());
    assertEquals(
        "pai-registry.cn-wulanchabu-acdr-1.cr.aliyuncs.com/default/busybox:2025052701",
        events.get(0).getReference());
    assertEquals(
        "sha256:16ece118a36d152ed7562347741470b1bb0b0f7561ff1fe0049857a03d4fec5d",
        events.get(0).getDigest());
  }

  @Test
  public void replayDoesNotMutateInput() {
    byte[] data = load("/cmaas/tdx/quote/tdx_CCEL_data_pai");
    byte[] copy = data.clone();
    Tdx.replayEventLog(data);
    assertArrayEquals(copy, data);
  }

  private static int indexOf(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return i;
    }
    return -1;
  }
}
