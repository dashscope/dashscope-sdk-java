// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.batches;

import com.alibaba.dashscope.errors.Errors;
import com.alibaba.dashscope.errors.SdkErrorCode;
import com.alibaba.dashscope.types.common.ResponseBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Raw file-content download (spec §3.4): the body is JSONL bytes, not a JSON envelope. Under
 * raiseOnError(false) a failed download keeps the gateway error bytes; {@link #isError()} keys off
 * the HTTP status (only 2xx counts as success — redirects are disabled, so a 3xx would otherwise
 * masquerade as a file body) so callers can check before decoding.
 */
public final class FileContent extends ResponseBase {
  private final byte[] body;

  public FileContent(byte[] body) {
    this.body = body == null ? new byte[0] : body;
  }

  public byte[] getBody() {
    return body;
  }

  /** UTF-8 decode of the raw bytes. */
  public String text() {
    return new String(body, StandardCharsets.UTF_8);
  }

  @Override
  public boolean isError() {
    return getStatusCode() < 200 || getStatusCode() >= 300;
  }

  /** Writes the bytes to {@code target}, creating parent directories as needed. */
  public void writeToFile(Path target) {
    try {
      if (target.getParent() != null) {
        Files.createDirectories(target.getParent());
      }
      Files.write(target, body);
    } catch (IOException e) {
      throw Errors.io(SdkErrorCode.SDK_IO_ERROR, "write file content to " + target, e);
    }
  }
}
