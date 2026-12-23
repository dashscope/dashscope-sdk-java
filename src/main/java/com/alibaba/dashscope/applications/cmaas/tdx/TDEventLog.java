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

import com.alibaba.dashscope.applications.cmaas.CmaasErrors;
import com.alibaba.dashscope.applications.cmaas.utils.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Complete TD event log. Port of {@code pkg/tdx/eventlog.go} types and algorithms. */
public class TDEventLog {

  private List<TDEventLogEntry> entries = new ArrayList<>();
  private TDEventLogSpecIdHeader header;

  public TDEventLog() {}

  public TDEventLog(byte[] data) {
    TDEventLog parsed = parse(data);
    this.entries = parsed.entries;
    this.header = parsed.header;
  }

  public List<TDEventLogEntry> getEntries() {
    return entries;
  }

  public void setEntries(List<TDEventLogEntry> entries) {
    this.entries = entries;
  }

  public TDEventLogSpecIdHeader getHeader() {
    return header;
  }

  public void setHeader(TDEventLogSpecIdHeader header) {
    this.header = header;
  }

  // ------------------------------------------------------------------
  // Parsing
  // ------------------------------------------------------------------

  /** Parses a TD event log spec ID header from raw bytes. */
  public static TDEventLogSpecIdHeader newTDEventLogSpecIdHeader(byte[] data) {
    if (data.length < 60) {
      throw new TdxException("truncated spec ID header");
    }
    TDEventLogSpecIdHeader specIdHeader = new TDEventLogSpecIdHeader();

    specIdHeader.setTDRegisterIndex(LittleEndian.uint32(data, 0));
    specIdHeader.setEventType(LittleEndian.uint32(data, 4));
    specIdHeader.setDigestCount(LittleEndian.uint32(data, 8));
    specIdHeader.setZeroDigest(Arrays.copyOfRange(data, 12, 32));
    specIdHeader.setNoIdea(Arrays.copyOfRange(data, 32, 56));
    specIdHeader.setAlgorithmNumber(LittleEndian.uint32(data, 56));

    int index = 60;
    for (long i = 0; i < specIdHeader.getAlgorithmNumber(); i++) {
      if (data.length - index < 4) {
        throw new TdxException("truncated digest algorithm");
      }
      int algorithmId = LittleEndian.uint16(data, index);
      int digestSize = LittleEndian.uint16(data, index + 2);
      index += 4;
      if (digestSize == 0) {
        throw new TdxException(
            "digest algorithm 0x" + Integer.toHexString(algorithmId) + " has zero size");
      }
      specIdHeader.getAlgorithmId2DigestSize().put(algorithmId, digestSize);
    }
    if (data.length == index) {
      throw new TdxException("truncated vendor info");
    }
    specIdHeader.setVendorSize(data[index] & 0xff);
    index++;
    if (data.length - index < specIdHeader.getVendorSize()) {
      throw new TdxException("truncated vendor info");
    }
    index += specIdHeader.getVendorSize();
    specIdHeader.setRawData(Arrays.copyOfRange(data, 0, index));

    return specIdHeader;
  }

  /** Parses a single TD event log entry from raw bytes. */
  public static TDEventLogEntry newTDEventLogEntry(
      byte[] data, TDEventLogSpecIdHeader specIdHeader) {
    if (specIdHeader == null) {
      throw new TdxException("event log entry appears before spec ID header");
    }
    if (data.length < 12) {
      throw new TdxException("truncated event log entry");
    }
    TDEventLogEntry entry = new TDEventLogEntry();
    int index = 12;

    entry.setTDRegisterIndex(LittleEndian.uint32(data, 0));
    entry.setEventType(LittleEndian.uint32(data, 4));
    entry.setDigestCount(LittleEndian.uint32(data, 8));
    if (entry.getDigestCount() == 0) {
      throw new TdxException("event log entry has no digests");
    }

    for (long i = 0; i < entry.getDigestCount(); i++) {
      if (data.length - index < 2) {
        throw new TdxException("truncated event digest algorithm");
      }
      entry.setAlgorithmId(LittleEndian.uint16(data, index));
      index += 2;
      Integer digestSize = specIdHeader.getAlgorithmId2DigestSize().get(entry.getAlgorithmId());
      if (digestSize == null) {
        throw new TdxException(
            "unknown digest algorithm 0x" + Integer.toHexString(entry.getAlgorithmId()));
      }
      if (data.length - index < digestSize) {
        throw new TdxException("truncated event digest");
      }
      entry.getDigests().add(Arrays.copyOfRange(data, index, index + digestSize));
      index += digestSize;
    }
    if (data.length - index < 4) {
      throw new TdxException("truncated event size");
    }
    entry.setEventSize(LittleEndian.uint32(data, index));
    index += 4;
    if (entry.getEventSize() > (long) (data.length - index)) {
      throw new TdxException("truncated event data");
    }
    entry.setEvent(Arrays.copyOfRange(data, index, index + (int) entry.getEventSize()));
    index += (int) entry.getEventSize();
    entry.setRawData(Arrays.copyOfRange(data, 0, index));

    return entry;
  }

  /** Parses event log data into a {@link TDEventLog} structure. */
  public static TDEventLog parse(byte[] eventLog) {
    TDEventLog tdEventLog = new TDEventLog();
    int index = 0;
    while (index < eventLog.length) {
      int start = index;
      if (eventLog.length - index < 4) {
        throw new TdxException("truncated event log at offset " + start);
      }
      long rtmr = LittleEndian.uint32(eventLog, index);
      index += 4;
      if (rtmr == 0xFFFFFFFFL) {
        break;
      }
      if (eventLog.length - index < 4) {
        throw new TdxException("truncated event type at offset " + start);
      }
      long eventType = LittleEndian.uint32(eventLog, index);
      index += 4;

      if (eventType == TdxConstants.EV_NO_ACTION) {
        TDEventLogSpecIdHeader specHeader;
        try {
          specHeader =
              newTDEventLogSpecIdHeader(Arrays.copyOfRange(eventLog, start, eventLog.length));
        } catch (TdxException e) {
          throw new TdxException(
              "parse spec ID header at offset " + start + ": " + CmaasErrors.message(e), e);
        }
        tdEventLog.setHeader(specHeader);
        index = start + specHeader.getRawData().length;
      } else {
        TDEventLogEntry entry;
        try {
          entry =
              newTDEventLogEntry(
                  Arrays.copyOfRange(eventLog, start, eventLog.length), tdEventLog.getHeader());
        } catch (TdxException e) {
          throw new TdxException(
              "parse event at offset " + start + ": " + CmaasErrors.message(e), e);
        }
        tdEventLog.getEntries().add(entry);
        index = start + entry.getRawData().length;
      }
    }
    return tdEventLog;
  }

  // ------------------------------------------------------------------
  // Replay
  // ------------------------------------------------------------------

  /**
   * Replays the event log to calculate RTMR values.
   *
   * @return the calculated RTMR values {@code [RTMR0, RTMR1, RTMR2, RTMR3]}
   */
  public byte[][] replay() {
    byte[][] rtmrs = new byte[TdxConstants.TDX_RTMR_COUNT][TdxConstants.TDX_RTMR_LENGTH_BY_BYTES];

    for (TDEventLogEntry entry : entries) {
      if (entry == null) {
        throw new TdxException("nil event log entry");
      }
      if (entry.getTDRegisterIndex() < 1
          || entry.getTDRegisterIndex() > TdxConstants.TDX_RTMR_COUNT) {
        throw new TdxException("invalid TD register index " + entry.getTDRegisterIndex());
      }
      if (entry.getDigests().isEmpty()
          || entry.getDigests().get(0).length != TdxConstants.TDX_RTMR_LENGTH_BY_BYTES) {
        throw new TdxException("invalid SHA-384 digest");
      }

      long eventType = entry.getEventType();
      if (eventType == TdxConstants.EV_EFI_VARIABLE_BOOT) {
        VariableLog variableLog = newVariableLog(entry.getEvent());
        if (!constantTimeEquals(sha384(variableLog.getVariableData()), entry.getDigests().get(0))) {
          throw new TdxException("mismatch digests");
        }
      } else if (eventType == TdxConstants.EV_EFI_VARIABLE_DRIVER_CONFIG
          || eventType == TdxConstants.EV_SEPARATOR
          || eventType == TdxConstants.EV_EFI_ACTION
          || eventType == TdxConstants.EV_EFI_GPT_EVENT
          || eventType == TdxConstants.EV_EFI_VARIABLE_AUTHORITY) {
        if (!constantTimeEquals(sha384(entry.getEvent()), entry.getDigests().get(0))) {
          throw new TdxException("mismatch digests");
        }
      } else if (eventType == TdxConstants.EV_POST_CODE
          || eventType == TdxConstants.EV_PLATFORM_CONFIG_FLAGS) {
        // No verification performed for these event types.
      } else if (eventType == TdxConstants.EV_IPL) {
        byte[] event = entry.getEvent();
        if (startsWith(event, TdxConstants.IPL_KEYWORD_KERNEL_CMDLINE)
            || startsWith(event, TdxConstants.IPL_KEYWORD_MODULE_CMDLINE)
            || startsWith(event, TdxConstants.IPL_KEYWORD_GRUB_CMDLINE)) {
          int spaceIndex = indexOfByte(event, (byte) ' ');
          byte[] cmdline = Arrays.copyOfRange(event, spaceIndex + 1, event.length);
          int zero = indexOfByte(cmdline, (byte) 0x00);
          if (zero >= 0) {
            cmdline = Arrays.copyOfRange(cmdline, 0, zero + 1);
          }
          if (!constantTimeEquals(sha384(cmdline), entry.getDigests().get(0))) {
            throw new TdxException("mismatch digests");
          }
        } else if (byteArrayEquals(event, TdxConstants.IPL_KEYWORD_MOK_LIST_TRUSTED_BYES)) {
          if (!constantTimeEquals(TdxConstants.SHA384_DIGEST_ONE, entry.getDigests().get(0))
              && !constantTimeEquals(TdxConstants.SHA384_DIGEST_ZERO, entry.getDigests().get(0))) {
            throw new TdxException("mismatch digests");
          }
        } else if (startsWith(event, TdxConstants.IPL_KEYWORD_GRUB_LINUXEFI)) {
          // The measured file: Kernel or Initrd. No digest verification.
          if (event.length > TdxConstants.IPL_KEYWORD_GRUB_LINUXEFI.length) {
            new String(
                event,
                TdxConstants.IPL_KEYWORD_GRUB_LINUXEFI.length + 1,
                event.length - TdxConstants.IPL_KEYWORD_GRUB_LINUXEFI.length - 1,
                StandardCharsets.UTF_8);
          }
        } else if (startsWith(event, TdxConstants.IPL_KEYWORD_GRUB_KERNEL_CMDLINE)) {
          // The grub kernel cmdline and grub.cfg. No digest verification.
          if (event.length > TdxConstants.IPL_KEYWORD_GRUB_KERNEL_CMDLINE.length) {
            new String(
                event,
                TdxConstants.IPL_KEYWORD_GRUB_KERNEL_CMDLINE.length + 1,
                event.length - TdxConstants.IPL_KEYWORD_GRUB_KERNEL_CMDLINE.length - 1,
                StandardCharsets.UTF_8);
          }
        } else if (byteArrayEquals(event, TdxConstants.IPL_KEYWORD_MOK_LIST)
            || byteArrayEquals(event, TdxConstants.IPL_KEYWORD_MOK_LISTX)) {
          // TODO: how to verify?
        } else {
          throw new TdxException("unknown data");
        }
      } else if (eventType == TdxConstants.EV_EVENT_TAG) {
        byte[] event = entry.getEvent();
        if (event.length >= 4 && LittleEndian.uint32(event, 0) == TdxConstants.AAEL_TAG_ID) {
          if (event.length < TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE) {
            throw new TdxException("truncated AAEL tagged event");
          }
          long tagSize = LittleEndian.uint32(event, 4);
          if (tagSize != (long) (event.length - TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE)) {
            throw new TdxException("invalid AAEL tagged event size");
          }
          if (!constantTimeEquals(sha384(event), entry.getDigests().get(0))) {
            throw new TdxException("AAEL event digest mismatch");
          }
        }
      }
      // Other event types are not fatal: digest accumulation still happens below.

      MessageDigest sha384 = newSha384();
      sha384.update(rtmrs[(int) entry.getTDRegisterIndex() - 1]);
      sha384.update(entry.getDigests().get(0));
      byte[] accumulated = sha384.digest();
      System.arraycopy(
          accumulated, 0, rtmrs[(int) entry.getTDRegisterIndex() - 1], 0, accumulated.length);
    }

    return rtmrs;
  }

  /** Parses UEFI variable log data. */
  public static VariableLog newVariableLog(byte[] data) {
    if (data.length < 32) {
      throw new TdxException("truncated UEFI variable log");
    }
    VariableLog variableLog = new VariableLog();

    variableLog.setVariableName(Arrays.copyOfRange(data, 0, 16));
    variableLog.setUnicodeNameLength(LittleEndian.uint64(data, 16));
    variableLog.setVariableDataLength(LittleEndian.uint64(data, 24));
    if (variableLog.getUnicodeNameLength() > (long) ((data.length - 32) / 2)) {
      throw new TdxException("truncated UEFI variable name");
    }
    int dataOffset = 32 + 2 * (int) variableLog.getUnicodeNameLength();
    if (variableLog.getVariableDataLength() > (long) data.length - dataOffset) {
      throw new TdxException("truncated UEFI variable data");
    }

    int[] unicodeName = new int[(int) variableLog.getUnicodeNameLength()];
    for (int i = 0; i < unicodeName.length; i++) {
      unicodeName[i] = (data[32 + i * 2] & 0xff) | ((data[32 + i * 2 + 1] & 0xff) << 8);
    }
    variableLog.setUnicodeName(unicodeName);
    variableLog.setVariableData(
        Arrays.copyOfRange(
            data, dataOffset, dataOffset + (int) variableLog.getVariableDataLength()));
    return variableLog;
  }

  // ------------------------------------------------------------------
  // Facade helpers
  // ------------------------------------------------------------------

  /** Parses and replays the event log to verify RTMR values. */
  public static byte[][] replayEventLog(byte[] eventLogData) {
    TDEventLog tdEventLog;
    try {
      tdEventLog = parse(eventLogData);
    } catch (TdxException e) {
      throw new TdxException("failed to parse TD event log: " + CmaasErrors.message(e), e);
    }
    try {
      return tdEventLog.replay();
    } catch (TdxException e) {
      throw new TdxException("failed to replay TD event log: " + CmaasErrors.message(e), e);
    }
  }

  /** Returns container image measurements from {@code kangaroo/pull-image} AAEL events. */
  public static List<AaelContainerEvent> extractAAELContainerEvents(byte[] data) {
    TDEventLog tdEventLog;
    try {
      tdEventLog = parse(data);
    } catch (TdxException e) {
      throw new TdxException("parse eventlog: " + CmaasErrors.message(e), e);
    }

    List<AaelContainerEvent> events = new ArrayList<>();
    for (TDEventLogEntry entry : tdEventLog.getEntries()) {
      byte[] event = entry.getEvent();
      if (entry.getEventType() != TdxConstants.EV_EVENT_TAG || event == null || event.length < 4) {
        continue;
      }
      if (LittleEndian.uint32(event, 0) != TdxConstants.AAEL_TAG_ID) {
        continue;
      }
      if (event.length < TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE) {
        throw new TdxException("truncated AAEL tagged event");
      }
      long tagSize = LittleEndian.uint32(event, 4);
      if (tagSize != (long) (event.length - TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE)) {
        throw new TdxException("invalid AAEL tagged event size");
      }
      if (entry.getDigests().isEmpty()
          || entry.getDigests().get(0).length != TdxConstants.TDX_RTMR_LENGTH_BY_BYTES) {
        throw new TdxException("invalid AAEL event digest");
      }
      if (!constantTimeEquals(sha384(event), entry.getDigests().get(0))) {
        throw new TdxException("AAEL event digest mismatch");
      }
      byte[] eventData =
          Arrays.copyOfRange(event, TdxConstants.AAEL_TAGGED_EVENT_HEADER_SIZE, event.length);

      String eventString = new String(eventData, StandardCharsets.UTF_8);
      String[] parts = eventString.split(" ", 3);
      if (parts.length < 3) {
        throw new TdxException("malformed AAEL event data");
      }
      if (!parts[0].equals(TdxConstants.AAEL_KANGAROO_DOMAIN)
          || !parts[1].equals(TdxConstants.AAEL_KANGAROO_PULL_IMAGE_OPERATION)) {
        continue;
      }

      AaelContainerEvent ctr;
      try {
        ctr = Json.fromJson(parts[2], AaelContainerEvent.class);
      } catch (Exception e) {
        throw new TdxException("failed to parse AA container event: " + CmaasErrors.message(e), e);
      }
      if (ctr.getReference() == null
          || ctr.getReference().isEmpty()
          || ctr.getDigest() == null
          || ctr.getDigest().isEmpty()) {
        throw new TdxException("AA container event requires reference and digest");
      }
      events.add(ctr);
    }
    return events;
  }

  // ------------------------------------------------------------------
  // Helpers
  // ------------------------------------------------------------------

  static MessageDigest newSha384() {
    try {
      return MessageDigest.getInstance("SHA-384");
    } catch (NoSuchAlgorithmException e) {
      throw new TdxException("SHA-384 unavailable", e);
    }
  }

  static byte[] sha384(byte[] data) {
    return newSha384().digest(data);
  }

  static boolean startsWith(byte[] data, byte[] prefix) {
    if (data.length < prefix.length) {
      return false;
    }
    for (int i = 0; i < prefix.length; i++) {
      if (data[i] != prefix[i]) {
        return false;
      }
    }
    return true;
  }

  static int indexOfByte(byte[] data, byte value) {
    for (int i = 0; i < data.length; i++) {
      if (data[i] == value) {
        return i;
      }
    }
    return -1;
  }

  static boolean byteArrayEquals(byte[] left, byte[] right) {
    if (left.length != right.length) {
      return false;
    }
    for (int i = 0; i < left.length; i++) {
      if (left[i] != right[i]) {
        return false;
      }
    }
    return true;
  }

  static boolean constantTimeEquals(byte[] left, byte[] right) {
    if (left.length != right.length) {
      return false;
    }
    int diff = 0;
    for (int i = 0; i < left.length; i++) {
      diff |= left[i] ^ right[i];
    }
    return diff == 0;
  }
}
