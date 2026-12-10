// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * ACS3 signer parity with the official {@code alibabacloud_openapi_util} signer (design §5#1). The
 * expected signatures below are oracle vectors recomputed by that official Alibaba Cloud OpenAPI
 * signing library with the fixed date/nonce injected here, so a drift in canonicalization fails the
 * build.
 */
class Acs3SignerTest {
  private static final String HOST = "modelstudio.cn-beijing.aliyuncs.com";
  private static final String DATE = "2026-12-08T00:00:00Z";
  private static final String NONCE = "0123456789abcdef0123456789abcdef";
  private static final String UA = "dashscope-sdk-java/3.1.0-test";
  private static final ManagementCredential CREDENTIAL =
      new ManagementCredential("ak-test", "sk-test");
  private static final String EMPTY_SHA256 =
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

  private static final Map<String, String> SDK_HEADERS = sdkHeaders();

  private static Map<String, String> sdkHeaders() {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("x-dashscope-sdk-client", "java-sdk/3.1.0-test/management2");
    headers.put("x-dashscope-sdk-session-id", "session-test");
    headers.put("x-dashscope-client-request-id", "req-client-test");
    return headers;
  }

  private final Acs3Signer signer = new Acs3Signer(() -> DATE, () -> NONCE);

  private SignedRequest sign(
      String method,
      String path,
      String action,
      Map<String, ?> query,
      byte[] body,
      ManagementCredential credential,
      Map<String, String> extra) {
    return signer.sign(
        method, "https", HOST, path, action, query, body, credential, UA, SDK_HEADERS, extra);
  }

  private static void assertSignature(SignedRequest signed, String expectedSignature) {
    String authorization = signed.getHeaders().get("authorization");
    assertTrue(
        authorization.endsWith(",Signature=" + expectedSignature),
        "signature drift: " + authorization);
  }

  @Test
  void oracleSpecialCharNextToken() {
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("nextToken", "abc=+/def~ghi jkl");
    query.put("maxResults", 20);
    SignedRequest signed =
        sign("GET", "/modelstudio/workspaces", "ListWorkspaces", query, null, CREDENTIAL, null);
    // Canonical query == wire query: '=' '+' '/' space all encoded identically on both sides.
    assertEquals("maxResults=20&nextToken=abc%3D%2B%2Fdef~ghi%20jkl", signed.getCanonicalQuery());
    assertEquals(
        "https://modelstudio.cn-beijing.aliyuncs.com/modelstudio/workspaces"
            + "?maxResults=20&nextToken=abc%3D%2B%2Fdef~ghi%20jkl",
        signed.getUrl());
    assertSignature(signed, "c92f436a65744d10f3fa307cac6229b1a64322fad2a37ddf3779da6365a17a5e");
  }

  @Test
  void oraclePathEncodedExactlyOnce() {
    SignedRequest signed =
        sign(
            "GET",
            "/modelstudio/apikeys/key id?x#y",
            "GetApiKey",
            new LinkedHashMap<>(),
            null,
            CREDENTIAL,
            null);
    assertEquals("/modelstudio/apikeys/key%20id%3Fx%23y", signed.getEncodedPath());
    assertEquals("", signed.getCanonicalQuery());
    assertSignature(signed, "cbc0c3b9acd031044fc64bf011e31b6855cd2b405a65de086fd528e6c27f7972");
  }

  @Test
  void oracleFlatFilterObject() {
    Map<String, Object> filter = new LinkedHashMap<>();
    filter.put("model", "qwen-max");
    filter.put("enabled", "true");
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("workspaceId", "ws-1");
    query.put("filter", filter);
    query.put("maxResults", 10);
    SignedRequest signed =
        sign(
            "GET",
            "/modelstudio/models/permissions",
            "ListModelPermissions",
            query,
            null,
            CREDENTIAL,
            null);
    assertEquals(
        "filter.enabled=true&filter.model=qwen-max&maxResults=10&workspaceId=ws-1",
        signed.getCanonicalQuery());
    assertSignature(signed, "14f67a3aeb3724b27360d0235621a88b7e7538d4f6ef47d43ac431320a68fca0");
  }

  @Test
  void oracleFlatListExpansion() {
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("StatusList", Arrays.asList("ACTIVE", "EXPIRED"));
    query.put("PageNo", 1);
    query.put("PageSize", 20);
    SignedRequest signed =
        sign(
            "GET",
            "/tokenplan/subscription/seat-detail",
            "GetSubscriptionSeatDetails",
            query,
            null,
            CREDENTIAL,
            null);
    assertEquals(
        "PageNo=1&PageSize=20&StatusList.1=ACTIVE&StatusList.2=EXPIRED",
        signed.getCanonicalQuery());
    assertSignature(signed, "18aa7e4590cf01926e831a4f77d3e6c7f9b291a4afe1d56cabd73d3cb270226e");
  }

  @Test
  void oracleEmptyStringValueKept() {
    // The official signer keeps empty-string values as "key=" (only nulls are dropped), so the
    // wire query carries workspaceName= and it is signed verbatim.
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("workspaceName", "");
    query.put("maxResults", 20);
    SignedRequest signed =
        sign("GET", "/modelstudio/workspaces", "ListWorkspaces", query, null, CREDENTIAL, null);
    assertEquals("maxResults=20&workspaceName=", signed.getCanonicalQuery());
    assertEquals(
        "https://modelstudio.cn-beijing.aliyuncs.com/modelstudio/workspaces"
            + "?maxResults=20&workspaceName=",
        signed.getUrl());
    assertSignature(signed, "f42ef4d3f44513cdb38310147c1cc69a0d45bf86574d01732b4b6bce3f307b61");
  }

  @Test
  void oracleEmptyValueInFlatFilter() {
    Map<String, Object> filter = new LinkedHashMap<>();
    filter.put("model", "");
    filter.put("enabled", "true");
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("workspaceId", "ws-1");
    query.put("filter", filter);
    query.put("maxResults", 10);
    SignedRequest signed =
        sign(
            "GET",
            "/modelstudio/models/permissions",
            "ListModelPermissions",
            query,
            null,
            CREDENTIAL,
            null);
    assertEquals(
        "filter.enabled=true&filter.model=&maxResults=10&workspaceId=ws-1",
        signed.getCanonicalQuery());
    assertSignature(signed, "e1582c582fbadd508163a43faf5cccf4336011b079f21a0f96059a329d392c8b");
  }

  @Test
  void oracleStsProviderAndExtraHeaders() {
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("zeroFilter", "false");
    query.put("groupBy", "[\"ModelName\"]");
    query.put("billMonth", "2026-11");
    ManagementCredential sts =
        new ManagementCredential("ak-test", "sk-test", "sts-token-test", "env");
    Map<String, String> extra = new LinkedHashMap<>();
    extra.put("X-Custom", "v1");
    extra.put("Accept", "application/json");
    SignedRequest signed =
        sign("GET", "/modelstudio/billing/overview", "GetBillingOverview", query, null, sts, extra);
    assertEquals(
        "billMonth=2026-11&groupBy=%5B%22ModelName%22%5D&zeroFilter=false",
        signed.getCanonicalQuery());
    assertEquals("sts-token-test", signed.getHeaders().get("x-acs-security-token"));
    assertEquals("ak-test", signed.getHeaders().get("x-acs-accesskey-id"));
    assertEquals("env", signed.getHeaders().get("x-acs-credentials-provider"));
    assertEquals("v1", signed.getHeaders().get("x-custom"));
    assertSignature(signed, "165a1bfb22f27a3306f97a7ea092de9b3732cd169b2730f11c9d4a89f62ef24a");
  }

  @Test
  void oraclePostWithBody() {
    byte[] body = "{\"name\":\"demo\"}".getBytes(StandardCharsets.UTF_8);
    SignedRequest signed =
        sign("POST", "/modelstudio/workspaces", "CreateWorkspace", null, body, CREDENTIAL, null);
    assertEquals("application/json", signed.getHeaders().get("content-type"));
    assertEquals(
        "d7d234f759ec34fd6298b7e32318614760070aaef9f4e92ced928324b49a0602",
        signed.getHeaders().get("x-acs-content-sha256"));
    assertSignature(signed, "5097c6077c5c43af0f06883ef16d3d6c4112c860194f894a54f5c3a293ec61e9");
  }

  @Test
  void oracleNoQueryNoBody() {
    SignedRequest signed =
        sign(
            "GET", "/tokenplan/account", "GetTokenPlanAccountDetail", null, null, CREDENTIAL, null);
    assertEquals("", signed.getCanonicalQuery());
    assertEquals("https://modelstudio.cn-beijing.aliyuncs.com/tokenplan/account", signed.getUrl());
    assertEquals(EMPTY_SHA256, signed.getHeaders().get("x-acs-content-sha256"));
    assertNull(signed.getHeaders().get("content-type"));
    assertSignature(signed, "2ce6dcf87fd1314912561454b08a0bd77ecdb66816f31528a84c7d297b7a080e");
  }

  @Test
  void signedHeaderSetEqualsSentSetMinusAuthorization() {
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("maxResults", 5);
    SignedRequest signed =
        sign("GET", "/modelstudio/workspaces", "ListWorkspaces", query, null, CREDENTIAL, null);
    String authorization = signed.getHeaders().get("authorization");
    String signedHeaders =
        authorization.substring(
            authorization.indexOf("SignedHeaders=") + "SignedHeaders=".length(),
            authorization.indexOf(",Signature="));
    TreeSet<String> sent = new TreeSet<>(signed.getHeaders().keySet());
    sent.remove("authorization");
    assertEquals(String.join(";", sent), signedHeaders);
  }

  @Test
  void nestedBooleansFlattenLowercase() {
    // Design §2.2: booleans render lowercase even inside a flat filter object (Java's
    // String.valueOf(boolean) already yields lowercase true/false).
    Map<String, Object> filter = new LinkedHashMap<>();
    filter.put("enabled", Boolean.TRUE);
    filter.put("disabled", Boolean.FALSE);
    Map<String, Object> query = new LinkedHashMap<>();
    query.put("filter", filter);
    query.put("zeroFilter", Boolean.FALSE);
    Map<String, String> flat = Acs3Signer.flattenQuery(query);
    assertEquals("true", flat.get("filter.enabled"));
    assertEquals("false", flat.get("filter.disabled"));
    assertEquals("false", flat.get("zeroFilter"));
  }

  @Test
  void extraHeadersLowercasedAndCallerWins() {
    Map<String, String> extra = new LinkedHashMap<>();
    extra.put("X-Acs-Action", "Overridden");
    extra.put("USER-AGENT", "custom-agent");
    SignedRequest signed =
        sign(
            "GET",
            "/tokenplan/account",
            "GetTokenPlanAccountDetail",
            null,
            null,
            CREDENTIAL,
            extra);
    assertEquals("Overridden", signed.getHeaders().get("x-acs-action"));
    assertEquals("custom-agent", signed.getHeaders().get("user-agent"));
    assertFalse(signed.getHeaders().containsKey("X-Acs-Action"));
    // The overridden values are what got signed — signed set still equals sent set.
    String authorization = signed.getHeaders().get("authorization");
    assertTrue(authorization.contains("x-acs-action"));
  }

  @Test
  void fixedHeadersPresent() {
    SignedRequest signed =
        sign(
            "GET", "/tokenplan/account", "GetTokenPlanAccountDetail", null, null, CREDENTIAL, null);
    assertEquals(HOST, signed.getHeaders().get("host"));
    assertEquals("2026-02-10", signed.getHeaders().get("x-acs-version"));
    assertEquals("GetTokenPlanAccountDetail", signed.getHeaders().get("x-acs-action"));
    assertEquals(DATE, signed.getHeaders().get("x-acs-date"));
    assertEquals(NONCE, signed.getHeaders().get("x-acs-signature-nonce"));
    assertEquals("application/json", signed.getHeaders().get("accept"));
    assertEquals(UA, signed.getHeaders().get("user-agent"));
    assertEquals(
        "java-sdk/3.1.0-test/management2", signed.getHeaders().get("x-dashscope-sdk-client"));
  }
}
