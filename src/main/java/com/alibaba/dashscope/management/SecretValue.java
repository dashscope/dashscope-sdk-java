// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

/**
 * A masking wrapper for credential values returned by management read ops (design §3.3). Even
 * {@code ListApiKeys} / {@code GetApiKey} answer with the plaintext key, so the typed models hold
 * it here: {@link #toString()} and Jackson serialization emit the mask ({@code ***} plus the last 4
 * chars), and the plaintext is only reachable through the explicit {@link #getValue()}.
 */
public final class SecretValue {
  private final String value;

  private SecretValue(String value) {
    this.value = value;
  }

  /** Jackson deserialization entry point; null stays null (absent wire field). */
  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  public static SecretValue of(String value) {
    return value == null ? null : new SecretValue(value);
  }

  /** The plaintext secret. Callers must keep it out of logs, caches and persisted state. */
  public String getValue() {
    return value;
  }

  /** Log-safe rendering; also what Jackson writes, so a dumped model never leaks the key. */
  @JsonValue
  public String masked() {
    return Redaction.maskSecret(value);
  }

  @Override
  public String toString() {
    return masked();
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof SecretValue)) {
      return false;
    }
    return Objects.equals(value, ((SecretValue) o).value);
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(value);
  }
}
