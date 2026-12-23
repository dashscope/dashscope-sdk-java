// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.config;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.shared.EnvNames;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/**
 * Configuration resolution (design §2). Priority per key: explicit builder arg &gt; JVM system
 * property &gt; environment variable &gt; {@code ~/.dashscope/config.toml} &gt; built-in default.
 * No mutable global facade — 2.x {@code Constants} global state is a documented historical burden
 * and 3.0 does not repeat it.
 */
@Slf4j
public final class ConfigResolver {
  private ConfigResolver() {}

  private static final AtomicBoolean LEGACY_HTTP_WARNED = new AtomicBoolean(false);
  private static final AtomicBoolean LEGACY_WS_WARNED = new AtomicBoolean(false);
  private static final AtomicBoolean UNKNOWN_REGION_WARNED = new AtomicBoolean(false);

  static final String SYSPROP_BASE_URL = "dashscope.base.url";
  static final String SYSPROP_WS_BASE_URL = "dashscope.ws.base.url";
  static final String SYSPROP_WORKSPACE = "dashscope.workspace";
  static final String SYSPROP_REGION = "dashscope.region";
  static final String SYSPROP_TIMEOUT = "dashscope.timeout";
  static final String SYSPROP_MAX_RETRIES = "dashscope.max.retries";
  static final String SYSPROP_WS_PING_INTERVAL = "dashscope.ws.ping.interval";

  public static final String DEFAULT_REGION = "cn-beijing";
  public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);
  public static final int DEFAULT_MAX_RETRIES = 2;
  public static final int DEFAULT_MAX_REQUESTS = 100;
  public static final int DEFAULT_MAX_REQUESTS_PER_HOST = 20;
  public static final Duration DEFAULT_KEEP_ALIVE = Duration.ofSeconds(5);

  private static final String NATIVE_API_PATH = "/api/v1";
  private static final String WS_INFERENCE_PATH = "/api-ws/v1/inference";

  private static final Pattern SAFE_LABEL = Pattern.compile("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$");

  /** RFC1123 DNS label: lowercase alphanumerics and inner hyphens, 1–63 chars. */
  public static boolean isSafeRegionLabel(String label) {
    return label != null && SAFE_LABEL.matcher(label).matches();
  }

  // Test seam for the unknown-region warning sink (production always uses log::warn).
  static volatile Consumer<String> regionWarner = log::warn;

  /**
   * Legacy shared gateways (2.x endpoints), per region; used only as the no-workspace fallback so
   * an apiKey-only quickstart keeps working. Regions without a dedicated shared gateway use the
   * international one.
   */
  private static final Map<String, String> LEGACY_GATEWAY_HOSTS;

  private static final Map<String, String> LEGACY_WS_GATEWAY_HOSTS;

  static {
    Map<String, String> http = new HashMap<>();
    http.put("cn-beijing", "https://dashscope.aliyuncs.com");
    http.put("ap-southeast-1", "https://dashscope-intl.aliyuncs.com");
    http.put("cn-hongkong", "https://cn-hongkong.dashscope.aliyuncs.com");
    http.put("us-east-1", "https://dashscope-intl.aliyuncs.com");
    http.put("eu-central-1", "https://dashscope-intl.aliyuncs.com");
    http.put("ap-northeast-1", "https://dashscope-intl.aliyuncs.com");
    LEGACY_GATEWAY_HOSTS = Collections.unmodifiableMap(http);

    Map<String, String> ws = new HashMap<>();
    ws.put("cn-beijing", "wss://dashscope.aliyuncs.com");
    ws.put("ap-southeast-1", "wss://dashscope-intl.aliyuncs.com");
    ws.put("cn-hongkong", "wss://cn-hongkong.dashscope.aliyuncs.com");
    ws.put("us-east-1", "wss://dashscope-intl.aliyuncs.com");
    ws.put("eu-central-1", "wss://dashscope-intl.aliyuncs.com");
    ws.put("ap-northeast-1", "wss://dashscope-intl.aliyuncs.com");
    LEGACY_WS_GATEWAY_HOSTS = Collections.unmodifiableMap(ws);
  }

  /** Whether a legacy shared-gateway mapping exists for the region (no-workspace fallback). */
  public static boolean isValidRegion(String region) {
    return region != null && LEGACY_GATEWAY_HOSTS.containsKey(region);
  }

  public static ResolvedConfig resolve(ClientOptions options) {
    Map<String, String> file = ConfigFile.load(ConfigFile.defaultPath());

    String region =
        firstNonBlank(
            options.getRegion(),
            System.getProperty(SYSPROP_REGION),
            System.getenv(EnvNames.DASHSCOPE_REGION),
            file.get(ConfigFile.KEY_REGION));
    region = region == null ? DEFAULT_REGION : region;
    if (!isSafeRegionLabel(region)) {
      throw new IllegalArgumentException(
          "invalid region '"
              + region
              + "': expected a lowercase DNS label (letters, digits, hyphens), e.g. 'cn-beijing'");
    }

    String workspace =
        firstNonBlank(
            options.getWorkspace(),
            System.getProperty(SYSPROP_WORKSPACE),
            System.getenv(EnvNames.DASHSCOPE_WORKSPACE),
            file.get(ConfigFile.KEY_WORKSPACE));
    if (workspace != null && !isSafeRegionLabel(workspace)) {
      throw new IllegalArgumentException(
          "invalid workspace '" + workspace + "': expected a lowercase DNS label");
    }

    String baseUrl =
        firstNonBlank(
            options.getBaseUrl(),
            System.getProperty(SYSPROP_BASE_URL),
            System.getenv(EnvNames.DASHSCOPE_BASE_URL),
            // 2.x env name, honored as fallback so existing setups keep working
            System.getenv(EnvNames.DASHSCOPE_HTTP_BASE_URL),
            file.get(ConfigFile.KEY_BASE_URL));
    boolean configuredBaseUrl = baseUrl != null;
    if (baseUrl == null) {
      if (workspace != null) {
        baseUrl =
            String.format("https://%s.%s.maas.aliyuncs.com", workspace, region) + NATIVE_API_PATH;
        if (!LEGACY_GATEWAY_HOSTS.containsKey(region)) {
          warnUnknownRegionOnce(region);
        }
      } else {
        String host = LEGACY_GATEWAY_HOSTS.get(region);
        if (host == null) {
          throw new IllegalArgumentException(
              "region '"
                  + region
                  + "' has no shared gateway; configure a workspace or an explicit baseUrl");
        }
        baseUrl = host + NATIVE_API_PATH;
        warnLegacyOnce(LEGACY_HTTP_WARNED, baseUrl);
      }
    }

    String wsBaseUrl =
        firstNonBlank(
            options.getWsBaseUrl(),
            System.getProperty(SYSPROP_WS_BASE_URL),
            System.getenv(EnvNames.DASHSCOPE_WEBSOCKET_BASE_URL));
    boolean wsBaseUrlExplicit = wsBaseUrl != null;
    if (wsBaseUrl == null) {
      if (workspace != null) {
        wsBaseUrl =
            String.format("wss://%s.%s.maas.aliyuncs.com", workspace, region) + WS_INFERENCE_PATH;
        if (!LEGACY_WS_GATEWAY_HOSTS.containsKey(region)) {
          warnUnknownRegionOnce(region);
        }
      } else {
        String host = LEGACY_WS_GATEWAY_HOSTS.get(region);
        if (host == null) {
          throw new IllegalArgumentException(
              "region '"
                  + region
                  + "' has no shared gateway; configure a workspace or an explicit wsBaseUrl");
        }
        wsBaseUrl = host + WS_INFERENCE_PATH;
        warnLegacyOnce(LEGACY_WS_WARNED, wsBaseUrl);
      }
    }

    Duration timeout =
        firstDuration(
            options.getTimeout(),
            System.getProperty(SYSPROP_TIMEOUT),
            System.getenv(EnvNames.DASHSCOPE_TIMEOUT),
            file.get(ConfigFile.KEY_TIMEOUT),
            DEFAULT_TIMEOUT);

    int maxRetries =
        firstInt(
            options.getMaxRetries(),
            System.getProperty(SYSPROP_MAX_RETRIES),
            System.getenv(EnvNames.DASHSCOPE_MAX_RETRIES),
            file.get(ConfigFile.KEY_MAX_RETRIES),
            DEFAULT_MAX_RETRIES);

    Duration wsPingInterval =
        firstDuration(
            options.getWsPingInterval(),
            System.getProperty(SYSPROP_WS_PING_INTERVAL),
            System.getenv(EnvNames.DASHSCOPE_WS_PING_INTERVAL),
            file.get(ConfigFile.KEY_WS_PING_INTERVAL),
            Duration.ZERO);

    int maxRequests = envInt(EnvNames.DASHSCOPE_HTTP_MAX_CONNECTIONS, DEFAULT_MAX_REQUESTS);
    // Per-host concurrency (dispatcher) and idle keep-alive pool size are separate knobs:
    // conflating them meant raising the pool size silently raised per-host concurrency too.
    int maxRequestsPerHost =
        envInt(EnvNames.DASHSCOPE_HTTP_MAX_REQUESTS_PER_HOST, DEFAULT_MAX_REQUESTS_PER_HOST);
    int maxIdleConnections =
        envInt(EnvNames.DASHSCOPE_HTTP_MAX_KEEPALIVE_CONNECTIONS, DEFAULT_MAX_REQUESTS_PER_HOST);
    long keepAliveSeconds =
        envLong(EnvNames.DASHSCOPE_HTTP_KEEPALIVE_EXPIRY, DEFAULT_KEEP_ALIVE.toMillis() / 1000);

    String apiKey = ApiKeyResolver.resolve(options.getApiKey(), file);

    String networkLoggingLevel = resolveNetworkLoggingLevel();

    log.debug(
        "Resolved config: baseUrl={}, wsBaseUrl={} (explicit={}), workspace={}, region={}",
        baseUrl,
        wsBaseUrl,
        wsBaseUrlExplicit,
        workspace,
        region);
    return new ResolvedConfig(
        apiKey,
        stripTrailingSlash(baseUrl),
        configuredBaseUrl,
        stripTrailingSlash(wsBaseUrl),
        wsBaseUrlExplicit,
        workspace,
        region,
        timeout,
        maxRetries,
        options.getRaiseOnError() == null || options.getRaiseOnError(),
        options.getHttpClient(),
        maxRequests,
        maxRequestsPerHost,
        maxIdleConnections,
        Duration.ofSeconds(keepAliveSeconds),
        wsPingInterval,
        networkLoggingLevel,
        options.getOnClose());
  }

  /** 2.x-parity network log knob: NONE/BASIC/HEADERS/BODY; invalid values fall back to NONE. */
  private static String resolveNetworkLoggingLevel() {
    String raw = System.getenv(EnvNames.DASHSCOPE_NETWORK_LOGGING_LEVEL);
    if ("BASIC".equals(raw) || "HEADERS".equals(raw) || "BODY".equals(raw)) {
      return raw;
    }
    return "NONE";
  }

  private static void warnUnknownRegionOnce(String region) {
    if (UNKNOWN_REGION_WARNED.compareAndSet(false, true)) {
      regionWarner.accept(
          "region '"
              + region
              + "' is not a known DashScope region; verify the workspace and API key belong to "
              + "it. New regions work without an SDK upgrade when a workspace is configured.");
    }
  }

  private static void warnLegacyOnce(AtomicBoolean flag, String url) {
    if (flag.compareAndSet(false, true)) {
      log.warn(
          "no workspace configured: falling back to the legacy shared gateway ({}). "
              + "For better performance and stability, configure a workspace via "
              + "DASHSCOPE_WORKSPACE, builder.workspace(...), or config.toml.",
          url);
    }
  }

  private static String stripTrailingSlash(String url) {
    return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
  }

  private static String firstNonBlank(String... values) {
    return ApiKeyResolver.firstNonBlank(values);
  }

  private static Duration firstDuration(
      Duration explicit, String sysprop, String env, String fileValue, Duration fallback) {
    if (explicit != null) {
      return explicit;
    }
    for (String raw : new String[] {sysprop, env, fileValue}) {
      if (raw != null && !raw.trim().isEmpty()) {
        try {
          double seconds = Double.parseDouble(raw.trim());
          if (seconds < 0) {
            throw new IllegalArgumentException(
                "duration value must be >= 0 seconds: '" + raw + "'");
          }
          return Duration.ofMillis((long) (seconds * 1000));
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException("invalid timeout value: '" + raw + "'", e);
        }
      }
    }
    return fallback;
  }

  private static int firstInt(
      Integer explicit, String sysprop, String env, String fileValue, int fallback) {
    if (explicit != null) {
      return explicit;
    }
    for (String raw : new String[] {sysprop, env, fileValue}) {
      if (raw != null && !raw.trim().isEmpty()) {
        try {
          int value = Integer.parseInt(raw.trim());
          if (value < 0) {
            throw new IllegalArgumentException("integer value must be >= 0: '" + raw + "'");
          }
          return value;
        } catch (NumberFormatException e) {
          throw new IllegalArgumentException("invalid integer value: '" + raw + "'", e);
        }
      }
    }
    return fallback;
  }

  private static int envInt(String name, int fallback) {
    String raw = System.getenv(name);
    if (raw == null || raw.trim().isEmpty()) {
      return fallback;
    }
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private static long envLong(String name, long fallback) {
    String raw = System.getenv(name);
    if (raw == null || raw.trim().isEmpty()) {
      return fallback;
    }
    try {
      return Long.parseLong(raw.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }
}
