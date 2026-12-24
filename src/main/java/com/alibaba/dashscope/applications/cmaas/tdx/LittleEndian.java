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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Little-endian integer reads mirroring Go's {@code binary.LittleEndian} unsigned helpers. */
public final class LittleEndian {

  private LittleEndian() {}

  public static int uint16(byte[] data, int offset) {
    return littleEndian(data).getShort(offset) & 0xffff;
  }

  public static long uint32(byte[] data, int offset) {
    return littleEndian(data).getInt(offset) & 0xffffffffL;
  }

  public static long uint64(byte[] data, int offset) {
    return littleEndian(data).getLong(offset);
  }

  private static ByteBuffer littleEndian(byte[] data) {
    return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
  }
}
