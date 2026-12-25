// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.models;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.ModelAvailability;
import com.alibaba.dashscope.RegionRouter;
import com.alibaba.dashscope.examples.ExampleSupport;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Explicit cross-region model discovery. Each region needs its own client (its own credential /
 * workspace / endpoint); the router never guesses another region's configuration. Discovery only:
 * no inference routing, no automatic fallback. Cross-border data compliance is the user's sole
 * responsibility.
 */
public final class ModelsRegionDiscovery {
  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen3.8-max");
    ExampleSupport.requireApiKey();
    try (DashScopeClient beijing = DashScopeClient.builder().region("cn-beijing").build();
        DashScopeClient singapore = DashScopeClient.builder().region("ap-southeast-1").build()) {
      Map<String, DashScopeClient> clients = new LinkedHashMap<>();
      clients.put("cn-beijing", beijing);
      clients.put("ap-southeast-1", singapore);
      RegionRouter router = new RegionRouter(clients, true); // explicit opt-in required
      ModelAvailability availability = router.models().availableRegions(model);
      System.out.println("available in: " + availability.availableIn());
      availability
          .getRegions()
          .forEach(
              (region, info) -> {
                if (info.getError() != null) {
                  System.out.println(region + " query failed: " + info.getError());
                } else {
                  System.out.println(region + " available: " + info.isAvailable());
                }
              });
    }
  }
}
