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
import com.alibaba.dashscope.applications.cmaas.HttpResponse;
import com.alibaba.dashscope.applications.cmaas.utils.CmaasHttpClientFactory;
import com.alibaba.dashscope.applications.cmaas.utils.HeaderUtils;
import com.alibaba.dashscope.transport.RequestTags;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Port of {@code pkg/tdx/collateral.go}. Provides collateral data for quote verification with
 * caching and retry mechanisms.
 */
public class CollateralProvider implements CollateralProviderInterface {

  public static final long DEFAULT_COLLATERAL_CACHE_TTL_MS = 3L * 24 * 60 * 60 * 1000;
  public static final long REFRESH_FAILURE_RETRY_DELAY_MS = 5L * 60 * 1000;
  public static final String DEFAULT_PCCS_URL =
      "https://sgx-dcap-server.cn-hangzhou.aliyuncs.com/sgx/certification/v4/";
  public static final String PCCS_URL_ENV = "PCCS_URL";
  public static final String PCCS_EXTRA_HEADERS_ENV = "PCCS_EXTRA_HEADERS";
  public static final int DEFAULT_MAX_CACHE_SIZE = 100;
  public static final int HTTP_TIMEOUT_MS = 30000;

  private static final Pattern VERSION_PATTERN = Pattern.compile("/v[0-9]+/");

  private final String pccsURL;
  private final String extraHeadersConfig;
  private final OkHttpClient httpClient;
  private final Object mutex = new Object();
  private final LinkedHashMap<String, CollateralCacheEntry> cache;
  private final Map<String, CollateralFetch> inflight = new LinkedHashMap<>();
  private int maxCacheSize = DEFAULT_MAX_CACHE_SIZE;
  private long cacheTTL = DEFAULT_COLLATERAL_CACHE_TTL_MS;
  private int retryTimes = 2;
  private long retryDelay = 500L;

  private static final class CollateralFetch {
    boolean done;
    Collateral collateral;
    TdxException error;
  }

  /**
   * Raw collateral body plus its issuer chain header. The body is kept as bytes end to end:
   * round-tripping binary (e.g. Intel's DER root CA CRL) through a UTF-8 String would corrupt it,
   * unlike Go's string which is a lossless byte container.
   */
  private static final class BodyAndChain {
    final byte[] body;
    final String issuerChain;

    BodyAndChain(byte[] body, String issuerChain) {
      this.body = body;
      this.issuerChain = issuerChain;
    }
  }

  public CollateralProvider(String pccsURL) {
    this(pccsURL, CmaasHttpClientFactory.getOkHttpClient());
  }

  /**
   * Fetches collateral over the given transport baseline, with the SDK's 30s timeout layered on.
   */
  public CollateralProvider(String pccsURL, OkHttpClient baseClient) {
    this.pccsURL = resolvePCCSURL(pccsURL);
    this.extraHeadersConfig = System.getenv(PCCS_EXTRA_HEADERS_ENV);
    OkHttpClient effective =
        baseClient != null ? baseClient : CmaasHttpClientFactory.getOkHttpClient();
    this.httpClient =
        effective
            .newBuilder()
            .connectTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build();
    this.cache =
        new LinkedHashMap<String, CollateralCacheEntry>(16, 0.75f, true) {
          private static final long serialVersionUID = 1L;

          @Override
          protected boolean removeEldestEntry(Map.Entry<String, CollateralCacheEntry> eldest) {
            return size() > maxCacheSize;
          }
        };
  }

  /**
   * Resolution order: explicit configuration (Options.pccsUrl) > {@code PCCS_URL} environment
   * variable > {@link #DEFAULT_PCCS_URL}. The host QCNL config file is deliberately NOT read: SDK
   * behavior must not silently depend on machine-local files.
   */
  public static String resolvePCCSURL(String configuredURL) {
    String result = configuredURL == null ? "" : configuredURL.trim();
    if (result.isEmpty()) {
      String env = System.getenv(PCCS_URL_ENV);
      result = env == null ? "" : env.trim();
    }
    if (result.isEmpty()) {
      return DEFAULT_PCCS_URL;
    }
    String baseURL = trimRight(result, "/");
    if (baseURL.endsWith("/sgx/certification/v4")) {
      return baseURL + "/";
    }
    return baseURL + "/sgx/certification/v4/";
  }

  private static String trimRight(String value, String cutset) {
    int end = value.length();
    while (end > 0 && cutset.indexOf(value.charAt(end - 1)) >= 0) {
      end--;
    }
    return value.substring(0, end);
  }

  // ------------------------------------------------------------------
  // Configuration
  // ------------------------------------------------------------------

  public void setRetryPolicy(int retryTimes, long retryDelayMs) {
    synchronized (mutex) {
      this.retryTimes = retryTimes;
      this.retryDelay = retryDelayMs;
    }
  }

  public void setCacheTTL(long ttlMs) {
    synchronized (mutex) {
      this.cacheTTL = ttlMs;
    }
  }

  public void setMaxCacheSize(int maxSize) {
    synchronized (mutex) {
      this.maxCacheSize = maxSize;
      while (cache.size() > maxSize) {
        String eldest = cache.keySet().iterator().next();
        cache.remove(eldest);
      }
    }
  }

  // ------------------------------------------------------------------
  // Collateral retrieval
  // ------------------------------------------------------------------

  @Override
  public Collateral getCollateral(TdxEcdsaQuote quote) {
    String cacheKey;
    try {
      cacheKey = generateCacheKey(quote);
    } catch (TdxException e) {
      throw new TdxException("failed to generate cache key: " + CmaasErrors.message(e), e);
    }

    long now = System.currentTimeMillis();
    synchronized (mutex) {
      CollateralCacheEntry entry = cache.get(cacheKey);
      if (entry != null) {
        Collateral cached = entry.getCollateral();
        if (now >= entry.getExpiresAt() && !inflight.containsKey(cacheKey)) {
          inflight.put(cacheKey, new CollateralFetch());
          final TdxEcdsaQuote refreshQuote = quote;
          Thread refresh =
              new Thread(
                  () -> {
                    try {
                      fetchAndCache(cacheKey, refreshQuote);
                    } catch (RuntimeException ignored) {
                      // Collateral refresh failed; cached collateral remains in use.
                    }
                  },
                  "tdx-collateral-refresh");
          refresh.setDaemon(true);
          refresh.start();
        }
        return cached;
      }

      CollateralFetch currentFetch = inflight.get(cacheKey);
      if (currentFetch != null) {
        while (!currentFetch.done) {
          try {
            mutex.wait();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TdxException("interrupted while waiting for collateral", e);
          }
        }
        if (currentFetch.error != null) {
          throw currentFetch.error;
        }
        return currentFetch.collateral;
      }

      inflight.put(cacheKey, new CollateralFetch());
    }

    return fetchAndCache(cacheKey, quote);
  }

  private Collateral fetchAndCache(String cacheKey, TdxEcdsaQuote quote) {
    Collateral collateral = null;
    TdxException error = null;
    try {
      collateral = fetchFreshCollateral(quote);
    } catch (RuntimeException e) {
      error =
          e instanceof TdxException
              ? (TdxException) e
              : new TdxException(CmaasErrors.message(e), e);
    }

    synchronized (mutex) {
      CollateralFetch currentFetch = inflight.get(cacheKey);
      if (error == null) {
        setCachedCollateral(cacheKey, collateral);
      } else {
        CollateralCacheEntry entry = cache.get(cacheKey);
        if (entry != null) {
          entry.setExpiresAt(System.currentTimeMillis() + REFRESH_FAILURE_RETRY_DELAY_MS);
        }
      }
      if (currentFetch != null) {
        currentFetch.collateral = collateral;
        currentFetch.error = error;
        inflight.remove(cacheKey);
        currentFetch.done = true;
        mutex.notifyAll();
      }
    }

    if (error != null) {
      throw error;
    }
    return collateral;
  }

  private void setCachedCollateral(String cacheKey, Collateral collateral) {
    cache.put(
        cacheKey, new CollateralCacheEntry(collateral, System.currentTimeMillis() + cacheTTL));
  }

  private String generateCacheKey(TdxEcdsaQuote quote) {
    EcdsaCertChain certChain;
    try {
      certChain = SgxCertUtils.parseCertificateChainFromQuote(quote);
    } catch (TdxException e) {
      throw new TdxException("failed to parse certificate chain: " + CmaasErrors.message(e), e);
    }
    byte[] fmspc;
    try {
      fmspc = SgxCertUtils.extractSgxExtensions(certChain.getPCKCert())[0];
    } catch (TdxException e) {
      throw new TdxException("failed to extract FMSPC: " + CmaasErrors.message(e), e);
    }
    return "fmspc:"
        + TdxParser.toHex(fmspc)
        + "|tee:"
        + quote.getHeader().getTeeType()
        + "|issuer:"
        + SgxCertUtils.commonName(certChain.getPCKCert().getIssuerX500Principal().getName());
  }

  // ------------------------------------------------------------------
  // Fresh collateral fetch
  // ------------------------------------------------------------------

  private Collateral fetchFreshCollateral(TdxEcdsaQuote quote) {
    EcdsaCertChain certChain;
    try {
      certChain = SgxCertUtils.parseCertificateChainFromQuote(quote);
    } catch (TdxException e) {
      throw new TdxException(
          "failed to parse certificate chain from quote: " + CmaasErrors.message(e), e);
    }

    byte[] fmspc;
    try {
      fmspc = SgxCertUtils.extractSgxExtensions(certChain.getPCKCert())[0];
    } catch (TdxException e) {
      throw new TdxException(
          "failed to extract FMSPC from PCK certificate: " + CmaasErrors.message(e), e);
    }

    Collateral collateral = new Collateral();
    collateral.setTeeType(quote.getHeader().getTeeType());
    collateral.setRetrievedAt(System.currentTimeMillis());

    collateral.setVersion(getQcnlVersion());

    if (certChain.getTopMostCert() == null) {
      throw new TdxException("no top-most certificate found in chain");
    }
    String issuerCN =
        SgxCertUtils.commonName(certChain.getTopMostCert().getIssuerX500Principal().getName());
    String ca;
    if (issuerCN.contains("Processor")) {
      ca = "processor";
    } else if (issuerCN.contains("Platform")) {
      ca = "platform";
    } else {
      throw new TdxException("invalid ca name in certificate: " + issuerCN);
    }

    BodyAndChain pckCrl;
    try {
      pckCrl = getPckCrl(ca);
    } catch (TdxException e) {
      throw new TdxException("failed to get PCK CRL: " + CmaasErrors.message(e), e);
    }
    collateral.setPckCrl(pckCrl.body);
    collateral.setPckCrlIssuerChain(pckCrl.issuerChain.getBytes(StandardCharsets.UTF_8));

    byte[] rootCaCrl;
    try {
      rootCaCrl = getRootCaCrl(pckCrl.issuerChain);
    } catch (TdxException e) {
      throw new TdxException("failed to get root CA CRL: " + CmaasErrors.message(e), e);
    }
    collateral.setRootCaCrl(rootCaCrl);

    BodyAndChain tcbInfo;
    try {
      tcbInfo = getTcbInfo(fmspc, quote.getHeader().getTeeType());
    } catch (TdxException e) {
      throw new TdxException("failed to get TCB info: " + CmaasErrors.message(e), e);
    }
    collateral.setTcbInfo(tcbInfo.body);
    collateral.setTcbInfoIssuerChain(tcbInfo.issuerChain.getBytes(StandardCharsets.UTF_8));

    BodyAndChain qeIdentity;
    try {
      qeIdentity = getQeIdentity(quote.getHeader().getTeeType());
    } catch (TdxException e) {
      throw new TdxException("failed to get QE identity: " + CmaasErrors.message(e), e);
    }
    collateral.setQeIdentity(qeIdentity.body);
    collateral.setQeIdentityIssuerChain(qeIdentity.issuerChain.getBytes(StandardCharsets.UTF_8));

    return collateral;
  }

  private BodyAndChain getPckCrl(String ca) {
    String requestURL = pccsURL + "pckcrl?ca=" + trimRight(ca, "\u0000");
    HttpResponse response;
    try {
      response = httpGetWithRetry(requestURL);
    } catch (TdxException e) {
      throw new TdxException("failed to fetch PCK CRL: " + CmaasErrors.message(e), e);
    }
    if (response.getStatusCode() != 200) {
      throw new TdxException(
          "PCCS server returned status " + response.getStatusCode() + " for PCK CRL");
    }
    String chain = decodeIssuerChain(response.getHeader("SGX-PCK-CRL-Issuer-Chain"));
    if (chain == null || chain.isEmpty()) {
      throw new TdxException("not found SGX-PCK-CRL-Issuer-Chain");
    }
    return new BodyAndChain(response.getBody(), chain);
  }

  private byte[] getRootCaCrl(String pckCrlIssuerChain) {
    String baseURL = pccsURL;
    String requestURL = baseURL + "rootcacrl";
    try {
      URI uri = new URI(baseURL);
      if (uri.getHost() != null
          && uri.getHost().equalsIgnoreCase("api.trustedservices.intel.com")) {
        EcdsaCertChain issuerChain =
            SgxCertUtils.parseCertChain(pckCrlIssuerChain.getBytes(StandardCharsets.UTF_8));
        if (issuerChain.getRootCA() == null) {
          throw new TdxException("root CA certificate has no CRL distribution point");
        }
        String crlURL = SgxCertUtils.firstCrlDistributionPoint(issuerChain.getRootCA());
        if (crlURL == null) {
          throw new TdxException("root CA certificate has no CRL distribution point");
        }
        URI parsed;
        try {
          parsed = new URI(crlURL);
        } catch (Exception e) {
          throw new TdxException("root CA certificate has invalid CRL distribution point");
        }
        if (!"https".equalsIgnoreCase(parsed.getScheme())
            || parsed.getHost() == null
            || parsed.getHost().isEmpty()) {
          throw new TdxException("root CA certificate has invalid CRL distribution point");
        }
        requestURL = crlURL;
      }
    } catch (java.net.URISyntaxException e) {
      // Keep the default request URL, matching Go's behavior.
    }

    HttpResponse response;
    try {
      response = httpGetWithRetry(requestURL);
    } catch (TdxException e) {
      throw new TdxException("failed to fetch root CA CRL: " + CmaasErrors.message(e), e);
    }
    if (response.getStatusCode() != 200) {
      throw new TdxException(
          "collateral server returned status " + response.getStatusCode() + " for root CA CRL");
    }
    return response.getBody();
  }

  private BodyAndChain getTcbInfo(byte[] fmspc, long teeType) {
    String baseURL = pccsURL;
    String subURL;
    String certChainName;
    if (teeType == TdxConstants.TEE_TYPE_SGX) {
      subURL = "/sgx/";
      certChainName = "SGX-TCB-Info-Issuer-Chain";
    } else if (teeType == TdxConstants.TEE_TYPE_TDX) {
      subURL = "/tdx/";
      certChainName = "TCB-Info-Issuer-Chain";
    } else {
      throw new TdxException("unknown TEE type: " + teeType);
    }

    String requestURL = baseURL.replace("/sgx/", subURL) + "tcb?fmspc=" + TdxParser.toHex(fmspc);
    HttpResponse response;
    try {
      response = httpGetWithRetry(requestURL);
    } catch (TdxException e) {
      throw new TdxException("failed to fetch TCB info: " + CmaasErrors.message(e), e);
    }
    if (response.getStatusCode() != 200) {
      throw new TdxException(
          "PCCS server returned status " + response.getStatusCode() + " for TCB info");
    }
    String chain = decodeIssuerChain(response.getHeader(certChainName));
    if (chain == null || chain.isEmpty()) {
      throw new TdxException("missing " + certChainName + " header");
    }
    return new BodyAndChain(response.getBody(), chain);
  }

  private BodyAndChain getQeIdentity(long teeType) {
    String baseURL = pccsURL;
    String subURL;
    if (teeType == TdxConstants.TEE_TYPE_SGX) {
      subURL = "/sgx/";
    } else if (teeType == TdxConstants.TEE_TYPE_TDX) {
      subURL = "/tdx/";
    } else {
      throw new TdxException("unknown TEE type: " + teeType);
    }

    String requestURL = baseURL.replace("/sgx/", subURL) + "qe/identity";
    HttpResponse response;
    try {
      response = httpGetWithRetry(requestURL);
    } catch (TdxException e) {
      throw new TdxException("failed to fetch QE identity: " + CmaasErrors.message(e), e);
    }
    if (response.getStatusCode() != 200) {
      throw new TdxException(
          "PCCS server returned status " + response.getStatusCode() + " for QE identity");
    }
    String chain = decodeIssuerChain(response.getHeader("SGX-Enclave-Identity-Issuer-Chain"));
    if (chain == null || chain.isEmpty()) {
      throw new TdxException("not found SGX-Enclave-Identity-Issuer-Chain");
    }
    return new BodyAndChain(response.getBody(), chain);
  }

  private static String decodeIssuerChain(String header) {
    if (header == null) {
      return null;
    }
    try {
      return URLDecoder.decode(header, "UTF-8");
    } catch (Exception e) {
      throw new TdxException("failed to decode issuer chain: " + CmaasErrors.message(e), e);
    }
  }

  private int getQcnlVersion() {
    Matcher matcher = VERSION_PATTERN.matcher(pccsURL);
    if (!matcher.find()) {
      throw new TdxException("failed to extract QCNL version from URL: " + pccsURL);
    }
    String token = trimRight(matcher.group(), "/");
    token = trimLeft(token, "/");
    if (token.length() < 2) {
      throw new TdxException("failed to extract QCNL version from URL: " + pccsURL);
    }
    try {
      return Integer.parseInt(token.substring(1));
    } catch (NumberFormatException e) {
      throw new TdxException("failed to extract QCNL version from URL: " + pccsURL, e);
    }
  }

  private static String trimLeft(String value, String cutset) {
    int start = 0;
    while (start < value.length() && cutset.indexOf(value.charAt(start)) >= 0) {
      start++;
    }
    return value.substring(start);
  }

  // ------------------------------------------------------------------
  // HTTP
  // ------------------------------------------------------------------

  private HttpResponse httpGetWithRetry(String url) {
    Headers extraHeaders;
    try {
      extraHeaders = HeaderUtils.parseExtraHeaders(extraHeadersConfig);
    } catch (IllegalArgumentException e) {
      throw new TdxException(
          "invalid " + PCCS_EXTRA_HEADERS_ENV + ": " + CmaasErrors.message(e), e);
    }

    int attempts;
    long delay;
    synchronized (mutex) {
      attempts = retryTimes;
      delay = retryDelay;
    }

    HttpResponse lastResponse = null;
    Exception lastError = null;

    for (int attempt = 0; attempt <= attempts; attempt++) {
      if (attempt > 0) {
        try {
          Thread.sleep(delay);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new TdxException("interrupted during PCCS retry", e);
        }
      }

      HttpResponse response;
      try {
        response = doGet(url, extraHeaders);
      } catch (IOException e) {
        lastError = e;
        if (attempt == attempts) {
          break;
        }
        continue;
      }

      if (response.getStatusCode() >= 200 && response.getStatusCode() < 300) {
        return response;
      }

      lastResponse = response;

      if (response.getStatusCode() >= 500 && response.getStatusCode() < 600) {
        lastError = new IOException("server error: status " + response.getStatusCode());
        if (attempt == attempts) {
          break;
        }
        continue;
      }

      // 4xx or other non-5xx error - don't retry.
      return response;
    }

    if (lastResponse != null) {
      return lastResponse;
    }
    throw new TdxException(
        "HTTP request failed after "
            + attempts
            + " retries: "
            + (lastError == null ? "unknown error" : CmaasErrors.message(lastError)),
        lastError);
  }

  private HttpResponse doGet(String url, Headers extraHeaders) throws IOException {
    Request request =
        new Request.Builder()
            .url(url)
            .get()
            .headers(extraHeaders)
            .tag(RequestTags.NoRetry.class, RequestTags.NoRetry.INSTANCE)
            .build();
    try (Response response = httpClient.newCall(request).execute()) {
      byte[] body = response.body() != null ? response.body().bytes() : new byte[0];
      return new HttpResponse(response.code(), response.headers().toMultimap(), body);
    }
  }
}
