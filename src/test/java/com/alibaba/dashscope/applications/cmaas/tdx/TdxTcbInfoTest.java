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

import static com.alibaba.dashscope.applications.cmaas.tdx.TdxQuoteParseTest.load;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.applications.cmaas.utils.Json;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

public class TdxTcbInfoTest {

  @Test
  public void parsesProductionTcbInfo() {
    TcbInfo tcb = tcbInfo("tdx_tcb_50806F000000.json");
    assertEquals("TDX", tcb.getID());
    assertEquals(3, tcb.getVersion());
    assertEquals("50806F000000", tcb.getFmspc());
    assertEquals("0000", tcb.getPceId());
    assertTrue(tcb.getTcbEvaluationDataNumber() > 0);
    assertNotNull(tcb.getTdxModule());
    assertFalse(tcb.getTdxModuleIdentities().isEmpty());
    for (TcbInfo.TdxModuleIdentity identity : tcb.getTdxModuleIdentities()) {
      assertNotNull(identity.getID());
      assertFalse(identity.getTcbLevels().isEmpty(), identity.getID());
    }

    assertFalse(tcb.getTcbLevels().isEmpty());
    TcbInfo.TcbLevel level = tcb.getTcbLevels().get(0);
    assertEquals("UpToDate", level.getTcbStatus());
    assertNotNull(level.getTcb());
    assertEquals(16, level.getTcb().getSgxTcbComponents().size());
    assertEquals(16, level.getTcb().getTdxTcbComponents().size());
    assertTrue(level.getTcb().getPceSvn() > 0);
  }

  @Test
  public void parsesAlternateFmspcCollateral() {
    assertEquals("90C06F000000", tcbInfo("tdx_tcb_90C06F000000.json").getFmspc());
  }

  @Test
  public void parsesProductionQeIdentity() {
    QeIdentityWithSignature wrapper =
        Json.fromJson(
            new String(load("/cmaas/tdx/collateral/tdx_qe_identity.json"), StandardCharsets.UTF_8),
            QeIdentityWithSignature.class);
    assertNotNull(wrapper.getSignature());
    QeIdentity identity = Json.treeToValue(wrapper.getEnclaveIdentity(), QeIdentity.class);
    assertEquals("TD_QE", identity.getID());
    assertEquals(2, identity.getVersion());
    assertEquals(2, identity.getIsvProdId());
    assertEquals(
        "DC9E2A7C6F948F17474E34A7FC43ED030F7C1563F1BABDDF6340C82E0E54A8C5", identity.getMrSigner());
    assertFalse(identity.getTcbLevels().isEmpty());
    assertTrue(identity.getTcbLevels().get(0).getTcb().getIsvSvn() > 0);
  }

  private static TcbInfo tcbInfo(String fileName) {
    String raw = new String(load("/cmaas/tdx/collateral/" + fileName), StandardCharsets.UTF_8);
    TcbInfoWithSignature wrapper = Json.fromJson(raw, TcbInfoWithSignature.class);
    assertNotNull(wrapper.getSignature());
    return Json.treeToValue(wrapper.getTcbInfo(), TcbInfo.class);
  }
}
