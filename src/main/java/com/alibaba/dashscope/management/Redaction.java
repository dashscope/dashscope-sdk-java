// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Secret redaction for the management surface (design §3.3). Read ops here are not secret-free:
 * {@code ListApiKeys} / {@code GetApiKey} return the plaintext {@code apiKeyValue}. The typed
 * models hold it in a {@link SecretValue}, but two paths bypass that field type — the raw error
 * body attached to an exception, and log records formatted from a response map. This class scrubs
 * both so a key value never reaches a log line, a stack trace or {@code exception.getBody()}.
 */
public final class Redaction {
  private Redaction() {}

  public static final String REDACTED = "***";

  // Lowercased wire keys whose values are credentials. Matched case-insensitively so both the
  // modelstudio ("apiKeyValue") and the aliyun gateway ("AccessKeySecret") spellings are caught.
  private static final Set<String> SECRET_KEYS =
      new HashSet<>(
          Arrays.asList(
              "apikeyvalue",
              "accesskeysecret",
              "accesskeyid",
              "securitytoken",
              "bearertoken",
              "password",
              "secret"));

  // Word-bounded so keys adjacent to '=' or embedded in JSON are caught without touching
  // lookalikes such as "task-123". {5,} keeps the token-length > 7 threshold.
  private static final Pattern SK_TOKEN = Pattern.compile("\\bsk-[A-Za-z0-9_-]{5,}");

  /**
   * A log-safe rendering of a secret: {@code ***} plus its last 4 chars. The tail is enough to tell
   * two keys apart in a support ticket without exposing the credential. Anything shorter than 8
   * chars is fully masked — a short secret has no safe suffix to show.
   */
  public static String maskSecret(String secret) {
    if (secret == null || secret.length() < 8) {
      return REDACTED;
    }
    return REDACTED + secret.substring(secret.length() - 4);
  }

  /**
   * Copy and scrub credential fields and their echoes in free text (Maps/Lists/scalars, as produced
   * by {@code JsonSupport.toPlainValue}). Also masks recognizable {@code sk-} API keys when there
   * is no dedicated credential field. The original payload stays intact for successful typed reads.
   */
  public static Object redactBody(Object body) {
    Set<String> values = new HashSet<>();
    collectSecretValues(body, values);
    Pattern echo = null;
    if (!values.isEmpty()) {
      List<String> sorted = new ArrayList<>(values);
      sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
      StringBuilder alternation = new StringBuilder();
      for (String value : sorted) {
        if (alternation.length() > 0) {
          alternation.append('|');
        }
        alternation.append(Pattern.quote(value));
      }
      echo = Pattern.compile(alternation.toString());
    }
    return redact(body, echo);
  }

  /** Mask {@code sk-} tokens in free text (exception messages, log lines, diagnostics). */
  public static String redactText(String text) {
    if (text == null || !text.contains("sk-")) {
      return text;
    }
    Matcher matcher = SK_TOKEN.matcher(text);
    StringBuffer out = new StringBuffer();
    while (matcher.find()) {
      matcher.appendReplacement(out, Matcher.quoteReplacement(maskSecret(matcher.group())));
    }
    matcher.appendTail(out);
    return out.toString();
  }

  private static void collectSecretValues(Object value, Set<String> out) {
    if (value instanceof Map) {
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        String key = String.valueOf(entry.getKey()).toLowerCase(java.util.Locale.ROOT);
        Object item = entry.getValue();
        if (SECRET_KEYS.contains(key)) {
          if (item instanceof String && !((String) item).isEmpty()) {
            out.add((String) item);
          }
        } else {
          collectSecretValues(item, out);
        }
      }
    } else if (value instanceof List) {
      for (Object item : (List<?>) value) {
        collectSecretValues(item, out);
      }
    }
  }

  private static Object redact(Object value, Pattern echo) {
    if (value instanceof Map) {
      Map<Object, Object> out = new LinkedHashMap<>();
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        String key = String.valueOf(entry.getKey()).toLowerCase(java.util.Locale.ROOT);
        out.put(
            entry.getKey(), SECRET_KEYS.contains(key) ? REDACTED : redact(entry.getValue(), echo));
      }
      return out;
    }
    if (value instanceof List) {
      List<Object> out = new ArrayList<>();
      for (Object item : (List<?>) value) {
        out.add(redact(item, echo));
      }
      return out;
    }
    if (value instanceof String) {
      String text = (String) value;
      if (echo != null) {
        text = echo.matcher(text).replaceAll(REDACTED);
      }
      return redactText(text);
    }
    return value;
  }
}
