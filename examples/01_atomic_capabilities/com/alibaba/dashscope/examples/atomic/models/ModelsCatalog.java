// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.models;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.models.Model;
import com.alibaba.dashscope.types.models.ModelsListParams;
import com.alibaba.dashscope.types.models.QuotaList;

/**
 * Model catalog deep dive: lazy iteration across pages, availability probe, rich metadata and
 * read-only limits. Run with DASHSCOPE_API_KEY set.
 */
public final class ModelsCatalog {
  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen3.8-max");
    try (DashScopeClient client = ExampleSupport.client()) {
      // Lazy iteration: pages are fetched on demand, filters kept across pages
      System.out.println("----- iter (TG models, first 5) -----");
      java.util.Iterator<Model> it =
          client
              .models()
              .iter(
                  ModelsListParams.builder()
                      .capabilities(java.util.Collections.singletonList("TG"))
                      .build());
      int shown = 0;
      while (it.hasNext() && shown < 5) {
        Model m = it.next();
        System.out.println(
            "model: "
                + m.getModel()
                + ", name: "
                + m.getName()
                + ", servedRegion: "
                + m.getServedRegion());
        shown++;
      }

      // Availability probe: answers for the client's own region only
      System.out.println("----- isAvailable -----");
      System.out.println(model + " available: " + client.models().isAvailable(model));

      // Rich metadata: prices stay strings (no float precision loss)
      System.out.println("----- get with metadata -----");
      Model item = client.models().get(model);
      if (item.getModelInfo() != null) {
        System.out.println("contextWindow: " + item.getModelInfo().getContextWindow());
      }
      item.getPrices()
          .forEach(
              range ->
                  range
                      .getPrices()
                      .forEach(
                          p ->
                              System.out.println(
                                  "price: " + p.getPrice() + " " + p.getPriceUnit())));

      // Read-only limits for the current workspace
      System.out.println("----- limits -----");
      QuotaList quotas = client.models().limits().list(null, model, 1, 20);
      quotas
          .getQuotas()
          .forEach(
              q ->
                  System.out.println(
                      "quota: " + q.getModel() + ", workspace: " + q.getWorkspaceId()));
    }
  }
}
