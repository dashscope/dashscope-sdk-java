// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.management;

import com.alibaba.dashscope.management.ManagementAsyncClient;
import com.alibaba.dashscope.management.ManagementClient;
import com.alibaba.dashscope.management.types.ApiKey;
import com.alibaba.dashscope.management.types.BillingOverview;
import com.alibaba.dashscope.management.types.ManagementModel;
import com.alibaba.dashscope.management.types.OrgMember;
import com.alibaba.dashscope.management.types.OrgMemberPage;
import com.alibaba.dashscope.management.types.Seat;
import com.alibaba.dashscope.management.types.SeatPage;
import com.alibaba.dashscope.management.types.TokenPage;
import com.alibaba.dashscope.management.types.TokenPlanAccount;
import com.alibaba.dashscope.management.types.Workspace;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Read-only RAM management plane: workspaces, model catalog, API keys, billing and token plan.
 * Unlike the inference clients, {@link ManagementClient} authenticates with Alibaba Cloud AK/SK
 * (ACS3-HMAC-SHA256), not a DashScope API key: set {@code ALIBABA_CLOUD_ACCESS_KEY_ID} / {@code
 * ALIBABA_CLOUD_ACCESS_KEY_SECRET} (optionally {@code ALIBABA_CLOUD_SECURITY_TOKEN} for STS).
 *
 * <p>Optional knobs: {@code DASHSCOPE_MANAGEMENT_REGION} (default cn-beijing) and {@code
 * DASHSCOPE_MANAGEMENT_ENDPOINT} (explicit gateway host, bypasses the region-derived endpoint —
 * used by the dry-run to point at a mock).
 */
public final class ManagementReadOnly {

  public static void main(String[] args) throws Exception {
    requireAccessKey();
    String region = System.getenv().getOrDefault("DASHSCOPE_MANAGEMENT_REGION", "cn-beijing");
    String endpoint = System.getenv("DASHSCOPE_MANAGEMENT_ENDPOINT");

    try (ManagementClient client =
        configure(ManagementClient.builder(), region, endpoint).build()) {
      // Walk every workspace page via nextToken pagination.
      System.out.println("----- list workspaces -----");
      int workspaces = 0;
      for (TokenPage<Workspace> page : client.workspaces().list().iterPages()) {
        for (Workspace ws : page) {
          System.out.println(
              "workspace: " + ws.getWorkspaceId() + " (" + ws.getWorkspaceName() + ")");
          workspaces++;
        }
      }
      System.out.println("total workspaces: " + workspaces);

      // Model catalog visible to this credential (first page only).
      System.out.println("----- list models -----");
      for (ManagementModel model : client.workspaces().models().list()) {
        System.out.println("model: " + model.getModel());
      }

      // API keys: values are SecretValue — printing masks them automatically.
      System.out.println("----- list api keys -----");
      TokenPage<ApiKey> keys = client.apiKeys().list();
      for (ApiKey key : keys) {
        System.out.println("apiKey: " + key.getApiKeyId() + " value=" + key.getApiKeyValue());
      }
      if (!keys.getItems().isEmpty()) {
        ApiKey key = client.apiKeys().get(keys.getItems().get(0).getApiKeyId());
        System.out.println(
            "get apiKey: " + key.getApiKeyId() + " value=" + key.getApiKeyValue().masked());
      }

      // Billing overview for the current month.
      System.out.println("----- billing overview -----");
      BillingOverview overview = client.billing().overview();
      System.out.println("total: " + overview.getTotalAmount() + " " + overview.getCurrency());

      // Token plan: account, organization members and subscription seats (offset pagination).
      System.out.println("----- token plan -----");
      TokenPlanAccount account = client.tokenPlan().account().get();
      System.out.println("account: " + account.getAccountId() + " (" + account.getName() + ")");
      OrgMemberPage members = client.tokenPlan().members().list();
      for (OrgMember member : members) {
        System.out.println("member: " + member.getAccountName());
      }
      SeatPage seats = client.tokenPlan().seats().list();
      for (Seat seat : seats) {
        System.out.println("seat: " + seat.getSeatId());
      }
    }

    // Async twin: same wire requests, pages advance on the client's executor.
    System.out.println("----- async workspaces -----");
    try (ManagementAsyncClient async =
        configure(ManagementAsyncClient.builder(), region, endpoint).build()) {
      AtomicInteger count = new AtomicInteger();
      TokenPage<Workspace> first = async.workspaces().list().get();
      first.iterPagesAsync(page -> count.addAndGet(page.getItems().size())).get();
      System.out.println("async total workspaces: " + count.get());
    }
  }

  private static ManagementClient.Builder configure(
      ManagementClient.Builder builder, String region, String endpoint) {
    return endpoint != null && !endpoint.isEmpty()
        ? builder.endpoint(endpoint)
        : builder.region(region);
  }

  private static ManagementAsyncClient.Builder configure(
      ManagementAsyncClient.Builder builder, String region, String endpoint) {
    return endpoint != null && !endpoint.isEmpty()
        ? builder.endpoint(endpoint)
        : builder.region(region);
  }

  private static void requireAccessKey() {
    String id = System.getenv("ALIBABA_CLOUD_ACCESS_KEY_ID");
    String secret = System.getenv("ALIBABA_CLOUD_ACCESS_KEY_SECRET");
    if (id == null || id.isEmpty() || secret == null || secret.isEmpty()) {
      System.err.println(
          "error: no Alibaba Cloud credential. Set ALIBABA_CLOUD_ACCESS_KEY_ID and "
              + "ALIBABA_CLOUD_ACCESS_KEY_SECRET (RAM user with ModelStudio read permissions); "
              + "see https://www.alibabacloud.com/help/en/ram/user-guide/create-an-accesskey-pair");
      System.exit(1);
    }
  }
}
