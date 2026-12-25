// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Op registry tests (design §5#1): wire mapping, serialization kinds, pre-flight validation. */
class ManagementOpsTest {
  @Test
  void scalarQueryMapsJavaNamesToWire() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("nextToken", "t1");
    values.put("maxResults", 20);
    values.put("workspaceName", "demo");
    values.put("workspaceId", null); // nulls are omitted, never sent as "null"
    ManagementOps.OpRequest request = ManagementOps.build("ListWorkspaces", values);
    assertEquals("GET", request.getMethod());
    assertEquals("/modelstudio/workspaces", request.getPath());
    assertEquals("t1", request.getQuery().get("nextToken"));
    assertEquals(20, request.getQuery().get("maxResults"));
    assertEquals("demo", request.getQuery().get("workspaceName"));
    assertFalse(request.getQuery().containsKey("workspaceId"));
  }

  @Test
  void arrayFiltersSerializeAsCompactJson() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("providers", Arrays.asList("qwen", "deepseek"));
    ManagementOps.OpRequest request = ManagementOps.build("ListModels", values);
    assertEquals("[\"qwen\",\"deepseek\"]", request.getQuery().get("providers"));
  }

  @Test
  void booleansSerializeLowercase() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("zeroFilter", true);
    assertEquals(
        "true", ManagementOps.build("GetBillingOverview", values).getQuery().get("zeroFilter"));
    values.put("zeroFilter", false);
    assertEquals(
        "false", ManagementOps.build("GetBillingOverview", values).getQuery().get("zeroFilter"));
  }

  @Test
  void flatParamsPassThroughForSignerExpansion() {
    Map<String, Object> filter = new LinkedHashMap<>();
    filter.put("model", "qwen-max");
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("workspaceId", "ws-1");
    values.put("filter", filter);
    ManagementOps.OpRequest request = ManagementOps.build("ListModelPermissions", values);
    // FLAT stays a Map here; the signer expands it to filter.model=... on the wire.
    assertSame(filter, request.getQuery().get("filter"));

    Map<String, Object> seats = new LinkedHashMap<>();
    seats.put("statusList", Arrays.asList("ACTIVE", "EXPIRED"));
    assertSame(
        seats.get("statusList"),
        ManagementOps.build("GetSubscriptionSeatDetails", seats).getQuery().get("StatusList"));
  }

  @Test
  void pathParamSubstitutesIntoRoute() {
    ManagementOps.OpRequest request =
        ManagementOps.build("GetApiKey", java.util.Collections.singletonMap("apiKeyId", 123L));
    assertEquals("/modelstudio/apikeys/123", request.getPath());
    assertTrue(request.getQuery().isEmpty());
  }

  @Test
  void tokenplanParamsUsePascalCaseWireNames() {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("pageNum", 2);
    values.put("pageSize", 20);
    values.put("hasSeat", true);
    ManagementOps.OpRequest request = ManagementOps.build("ListOrganizationMembers", values);
    assertEquals(2, request.getQuery().get("PageNum"));
    assertEquals(20, request.getQuery().get("PageSize"));
    assertEquals("true", request.getQuery().get("HasSeat"));
    assertFalse(request.getQuery().containsKey("pageNum"));
  }

  @Test
  void unknownParamFailsLoudly() {
    IllegalArgumentException error =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                ManagementOps.build(
                    "ListWorkspaces", java.util.Collections.singletonMap("workspaceNam", "typo")));
    assertTrue(error.getMessage().contains("workspaceNam"));
  }

  @Test
  void missingRequiredParamIsRejected() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ManagementOps.build("ListModelPermissions", java.util.Collections.emptyMap()));
    assertThrows(
        IllegalArgumentException.class,
        () -> ManagementOps.build("GetApiKey", java.util.Collections.emptyMap()));
  }

  @Test
  void slashBearingPathIdIsRejectedPreFlight() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ManagementOps.build(
                "GetApiKey", java.util.Collections.singletonMap("apiKeyId", "1/../../billing")));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ManagementOps.build("GetApiKey", java.util.Collections.singletonMap("apiKeyId", "  ")));
  }

  @Test
  void unknownActionIsRejected() {
    assertThrows(
        IllegalArgumentException.class,
        () -> ManagementOps.build("DeleteApiKey", java.util.Collections.emptyMap()));
  }

  @Test
  void registryHoldsExactlyTheFourteenReadOps() {
    assertEquals(14, ManagementOps.readOps().size());
    assertFalse(ManagementOps.readOps().containsKey("CreateApiKey"));
    assertFalse(ManagementOps.readOps().containsKey("DeleteWorkspace"));
  }
}
