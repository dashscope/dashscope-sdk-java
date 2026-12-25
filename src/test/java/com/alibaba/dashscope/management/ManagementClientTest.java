// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.management.types.ApiKey;
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.GetSubscriptionSeatDetailsParams;
import com.alibaba.dashscope.management.types.ListOrganizationMembersParams;
import com.alibaba.dashscope.management.types.ListWorkspacesParams;
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.management.types.SeatPage;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.TokenPlanAccount;
import com.alibaba.dashscope.management.types.Workspace;
import com.alibaba.dashscope.transport.ResponseEnvelope;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** End-to-end client tests (design §5): parsing, pagination, sync/async symmetry, withOptions. */
class ManagementClientTest {
  private MockWebServer server;
  private ManagementClient client;
  private ManagementAsyncClient asyncClient;

  @BeforeEach
  void setUp() throws IOException {
    server = new MockWebServer();
    server.start();
    client = newClient(true);
    asyncClient =
        ManagementAsyncClient.builder()
            .accessKeyId("ak-test")
            .accessKeySecret("sk-test")
            .endpoint(server.url("/").toString())
            .maxRetries(0)
            .build();
  }

  @AfterEach
  void tearDown() throws IOException {
    client.close();
    asyncClient.close();
    server.shutdown();
  }

  private ManagementClient newClient(boolean raiseOnError) {
    return ManagementClient.builder()
        .accessKeyId("ak-test")
        .accessKeySecret("sk-test")
        .endpoint(server.url("/").toString())
        .maxRetries(0)
        .raiseOnError(raiseOnError)
        .build();
  }

  private static MockResponse okJson(String json) {
    return new MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(json);
  }

  private RecordedRequest takeRequest() throws InterruptedException {
    return server.takeRequest(5, TimeUnit.SECONDS);
  }

  @Test
  void workspacesListParsesAndWalksTokenPages() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":true,\"code\":\"200\",\"requestId\":\"r1\","
                + "\"workspaces\":[{\"workspaceId\":\"ws-1\",\"workspaceName\":\"one\"}],"
                + "\"nextToken\":\"t2\",\"maxResults\":1,\"totalCount\":2}"));
    server.enqueue(
        okJson(
            "{\"success\":true,\"code\":\"200\",\"requestId\":\"r2\","
                + "\"workspaces\":[{\"workspaceId\":\"ws-2\"}],\"nextToken\":null}"));

    TokenPage<Workspace> page =
        client.workspaces().list(ListWorkspacesParams.builder().maxResults(1).build());
    assertEquals("ws-1", page.getItems().get(0).getWorkspaceId());
    assertEquals("r1", page.getRequestId());
    assertFalse(page.isError());
    // A healthy code:"200" must never surface as an error code on the model.
    assertNull(page.getCode());
    assertTrue(page.hasNextPage());

    List<String> ids = new ArrayList<>();
    for (TokenPage<Workspace> p : page.iterPages()) {
      for (Workspace ws : p) {
        ids.add(ws.getWorkspaceId());
      }
    }
    assertEquals(java.util.Arrays.asList("ws-1", "ws-2"), ids);

    takeRequest(); // first page
    RecordedRequest second = takeRequest();
    assertTrue(second.getPath().contains("nextToken=t2"));
    assertTrue(second.getPath().contains("maxResults=1"));
  }

  @Test
  void asyncPagesAdvanceAsynchronouslyAndRefuseSyncTraversal() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":true,\"requestId\":\"r1\","
                + "\"workspaces\":[{\"workspaceId\":\"ws-1\"}],\"nextToken\":\"t2\",\"totalCount\":2}"));
    server.enqueue(
        okJson(
            "{\"success\":true,\"requestId\":\"r2\","
                + "\"workspaces\":[{\"workspaceId\":\"ws-2\"}],\"nextToken\":null}"));

    TokenPage<Workspace> page = asyncClient.workspaces().list().get(10, TimeUnit.SECONDS);
    assertTrue(page.hasNextPage());
    IllegalStateException error = assertThrows(IllegalStateException.class, page::nextPage);
    assertTrue(error.getMessage().contains("nextPageAsync"));
    assertThrows(IllegalStateException.class, page::iterPages);

    List<String> ids = new ArrayList<>();
    page.iterPagesAsync(p -> p.forEach(ws -> ids.add(ws.getWorkspaceId())))
        .get(10, TimeUnit.SECONDS);
    assertEquals(java.util.Arrays.asList("ws-1", "ws-2"), ids);
  }

  @Test
  void syncAndAsyncPutTheSameRequestOnTheWire() throws Exception {
    String body = "{\"success\":true,\"workspaces\":[],\"nextToken\":null}";
    server.enqueue(okJson(body));
    server.enqueue(okJson(body));
    ListWorkspacesParams params =
        ListWorkspacesParams.builder().workspaceName("demo").maxResults(5).build();

    client.workspaces().list(params);
    asyncClient.workspaces().list(params).get(10, TimeUnit.SECONDS);

    RecordedRequest sync = takeRequest();
    RecordedRequest async = takeRequest();
    assertEquals(sync.getPath(), async.getPath());
    assertEquals(sync.getHeader("x-acs-action"), async.getHeader("x-acs-action"));
    assertTrue(sync.getHeader("Authorization").contains("Credential=ak-test,"));
    assertTrue(async.getHeader("Authorization").contains("Credential=ak-test,"));
  }

  @Test
  void membersUseRootArrayShapeAndPageDefaults() throws Exception {
    server.enqueue(
        okJson(
            "{\"Success\":true,\"Code\":\"200\",\"RequestId\":\"r1\","
                + "\"Data\":[{\"AccountId\":\"a1\",\"AccountName\":\"alice\"}],"
                + "\"PageNo\":1,\"PageSize\":20,\"Total\":1}"));
    OrgMemberPage page = client.tokenPlan().members().list();
    assertEquals("alice", page.getItems().get(0).getAccountName());
    assertEquals(1, page.getPageNo());
    assertEquals(20, page.getPageSize());
    assertEquals(1, page.getTotalCount());
    assertFalse(page.hasNextPage());
    assertEquals("r1", page.getRequestId());

    RecordedRequest request = takeRequest();
    assertTrue(request.getPath().startsWith("/tokenplan/organization/members?"));
    assertTrue(request.getPath().contains("PageNum=1"));
    assertTrue(request.getPath().contains("PageSize=20"));
  }

  @Test
  void offsetCursorTracksRequestedPageWhenGatewayOmitsIt() throws Exception {
    // Page 2 omits PageNo/PageSize entirely; the requested cursor (2) must still drive page 3.
    server.enqueue(
        okJson(
            "{\"Success\":true,\"Data\":[{\"AccountId\":\"a1\"}],"
                + "\"PageNo\":1,\"PageSize\":1,\"Total\":3}"));
    server.enqueue(okJson("{\"Success\":true,\"Data\":[{\"AccountId\":\"a2\"}],\"Total\":3}"));
    server.enqueue(
        okJson(
            "{\"Success\":true,\"Data\":[{\"AccountId\":\"a3\"}],"
                + "\"PageNo\":3,\"PageSize\":1,\"Total\":3}"));

    OrgMemberPage page =
        client
            .tokenPlan()
            .members()
            .list(ListOrganizationMembersParams.builder().pageSize(1).build());
    assertTrue(page.hasNextPage());
    OrgMemberPage page2 = page.nextPage();
    assertEquals("a2", page2.getItems().get(0).getAccountId());
    assertTrue(page2.hasNextPage());
    OrgMemberPage page3 = page2.nextPage();
    assertEquals("a3", page3.getItems().get(0).getAccountId());
    assertFalse(page3.hasNextPage());
    assertNull(page3.nextPage());

    takeRequest();
    assertTrue(takeRequest().getPath().contains("PageNum=2"));
    assertTrue(takeRequest().getPath().contains("PageNum=3"));
  }

  @Test
  void seatsUseNestedDataItemsShape() throws Exception {
    server.enqueue(
        okJson(
            "{\"Success\":true,\"RequestId\":\"r1\",\"Data\":{\"Items\":[{\"SeatId\":\"seat-1\"}],"
                + "\"PageNo\":1,\"PageSize\":10,\"Total\":1}}"));
    SeatPage page =
        client
            .tokenPlan()
            .seats()
            .list(GetSubscriptionSeatDetailsParams.builder().pageSize(10).build());
    assertEquals("seat-1", page.getItems().get(0).getSeatId());
    assertFalse(page.hasNextPage());
    assertTrue(takeRequest().getPath().startsWith("/tokenplan/subscription/seat-detail?"));
  }

  @Test
  void getApiKeyRidesThePathAndMasksTheValue() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":true,\"requestId\":\"r1\",\"apiKey\":"
                + "{\"apiKeyId\":5,\"apiKeyValue\":\"sk-abcdefgh12345678\"}}"));
    ApiKey key = client.apiKeys().get(5L);
    assertEquals("sk-abcdefgh12345678", key.getApiKeyValue().getValue());
    assertEquals("***5678", key.getApiKeyValue().masked());
    assertEquals("r1", key.getRequestId());
    assertEquals("/modelstudio/apikeys/5", takeRequest().getPath());
  }

  @Test
  void billingOverviewParsesTheDataBag() throws Exception {
    server.enqueue(
        okJson(
            "{\"success\":true,\"code\":\"200\",\"requestId\":\"r1\","
                + "\"data\":{\"currency\":\"CNY\",\"totalAmount\":\"12.34\"}}"));
    BillingOverview overview = client.billing().overview();
    assertEquals("CNY", overview.getCurrency());
    assertEquals("12.34", overview.getTotalAmount());
    assertFalse(overview.isError());
    assertTrue(takeRequest().getPath().startsWith("/modelstudio/billing/overview"));
  }

  @Test
  void tokenPlanAccountParsesPascalCaseData() throws Exception {
    server.enqueue(
        okJson(
            "{\"Success\":true,\"Code\":\"200\",\"RequestId\":\"r1\","
                + "\"Data\":{\"AccountId\":\"acc-1\",\"Name\":\"demo\"}}"));
    TokenPlanAccount account = client.tokenPlan().account().get();
    assertEquals("acc-1", account.getAccountId());
    assertEquals("demo", account.getName());
    assertEquals("r1", account.getRequestId());
    assertEquals("/tokenplan/account", takeRequest().getPath());
  }

  @Test
  void raiseOnErrorFalseReturnsFailedEnvelope() throws Exception {
    ManagementClient lenient = newClient(false);
    try {
      server.enqueue(
          new MockResponse()
              .setResponseCode(403)
              .setHeader("Content-Type", "application/json")
              .setBody(
                  "{\"success\":false,\"code\":\"Forbidden.RAM\",\"message\":\"no\",\"requestId\":\"r9\"}"));
      TokenPage<Workspace> page = lenient.workspaces().list();
      assertTrue(page.isError());
      assertEquals("Forbidden.RAM", page.getCode());
      assertEquals("r9", page.getRequestId());
      assertEquals(403, page.getStatusCode());
      assertTrue(page.getItems().isEmpty());
    } finally {
      lenient.close();
    }
  }

  @Test
  void rawVariantReturnsTheUnparsedEnvelope() throws Exception {
    server.enqueue(okJson("{\"success\":true,\"requestId\":\"r1\",\"workspaces\":[]}"));
    ResponseEnvelope envelope = client.workspaces().listRaw(null, null);
    assertEquals(200, envelope.getStatusCode());
    assertEquals("r1", envelope.getBody().get("requestId").asText());
  }

  @Test
  void withOptionsSharesCredentialAndPool() throws Exception {
    ManagementClient derived =
        client.withOptions(ManagementOptions.builder().maxRetries(5).build());
    try {
      server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
      derived.workspaces().list();
      assertTrue(takeRequest().getHeader("Authorization").contains("Credential=ak-test,"));
    } finally {
      // Closing the derived client must not shut down the parent's shared pool.
      derived.close();
    }
    server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
    client.workspaces().list();
    assertNotNull(takeRequest());
  }

  @Test
  void withOptionsExplicitAkRebindsOverInheritedProvider() throws Exception {
    // A base built on a credentialProvider must honor an explicit AK override, not silently
    // keep signing with the provider's identity.
    ManagementClient providerBase =
        ManagementClient.builder()
            .credentialProvider(() -> new ManagementCredential("ak-provider", "sk-provider"))
            .endpoint(server.url("/").toString())
            .maxRetries(0)
            .build();
    try {
      ManagementClient derived =
          providerBase.withOptions(
              ManagementOptions.builder().accessKeyId("ak-b").accessKeySecret("sk-b").build());
      try {
        server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
        derived.workspaces().list();
        assertTrue(takeRequest().getHeader("Authorization").contains("Credential=ak-b,"));
      } finally {
        derived.close();
      }
    } finally {
      providerBase.close();
    }
  }

  @Test
  void withOptionsRejectsPartialCredentialOverrides() {
    // Override credentials are a whole unit: a lone id/secret/token must never splice onto the
    // base credential (signing B's id with A's secret) — reuse the partial-credential veto.
    assertThrows(
        IllegalArgumentException.class,
        () -> client.withOptions(ManagementOptions.builder().accessKeyId("ak-b").build()));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.withOptions(ManagementOptions.builder().accessKeySecret("sk-b").build()));
    assertThrows(
        IllegalArgumentException.class,
        () -> client.withOptions(ManagementOptions.builder().securityToken("sts-b").build()));
  }

  @Test
  void withOptionsWholeUnitAkDoesNotInheritBaseStsToken() throws Exception {
    ManagementClient stsBase =
        ManagementClient.builder()
            .accessKeyId("ak-test")
            .accessKeySecret("sk-test")
            .securityToken("sts-base")
            .endpoint(server.url("/").toString())
            .maxRetries(0)
            .build();
    try {
      ManagementClient derived =
          stsBase.withOptions(
              ManagementOptions.builder().accessKeyId("ak-b").accessKeySecret("sk-b").build());
      try {
        server.enqueue(okJson("{\"success\":true,\"workspaces\":[]}"));
        derived.workspaces().list();
        RecordedRequest request = takeRequest();
        assertTrue(request.getHeader("Authorization").contains("Credential=ak-b,"));
        assertNull(request.getHeader("x-acs-security-token"));
      } finally {
        derived.close();
      }
    } finally {
      stsBase.close();
    }
  }

  @Test
  void invalidRegionIsRejectedButEndpointOverrideBypassesIt() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ManagementClient.builder().region("Bad_Region").build());
    // Unknown-but-safe regions warn and build; an explicit endpoint skips validation entirely.
    ManagementClient custom =
        ManagementClient.builder()
            .accessKeyId("ak-test")
            .accessKeySecret("sk-test")
            .region("Bad_Region")
            .endpoint(server.url("/").toString())
            .build();
    custom.close();
    ManagementClient unknown =
        ManagementClient.builder()
            .accessKeyId("ak-test")
            .accessKeySecret("sk-test")
            .region("cn-test-1")
            .build();
    assertEquals("cn-test-1", unknown.region());
    unknown.close();
  }

  @Test
  void defaultRegionIsCnBeijing() {
    assertEquals("cn-beijing", client.region());
    assertEquals(
        "modelstudio.cn-beijing.aliyuncs.com",
        ManagementOptions.builder().build().resolveEndpoint());
  }
}
