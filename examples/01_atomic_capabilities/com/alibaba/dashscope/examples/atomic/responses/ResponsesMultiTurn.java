// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.responses;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.responses.InputItem;
import com.alibaba.dashscope.types.responses.InputItemList;
import com.alibaba.dashscope.types.responses.ResponseCreateParams;
import com.alibaba.dashscope.types.responses.StoredResponse;

/** Multi-turn via previousResponseId: history lives on the server (7-day retention). */
public final class ResponsesMultiTurn {
  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      StoredResponse first =
          client
              .responses()
              .create(
                  ResponseCreateParams.builder()
                      .model("qwen-plus")
                      .input("My name is Kevin.")
                      .build());
      System.out.println("turn1: " + first.outputText());
      StoredResponse second =
          client
              .responses()
              .create(
                  ResponseCreateParams.builder()
                      .model("qwen-plus")
                      .input("What is my name?")
                      .previousResponseId(first.getId())
                      .build());
      System.out.println("turn2: " + second.outputText());
      System.out.println("status: " + client.responses().get(second.getId()).getStatus());
      InputItemList items = client.responses().inputItems().list(second.getId());
      for (InputItem item : items) {
        System.out.println("input item: " + item.getId() + " " + item.getType());
      }
      System.out.println("deleted: " + client.responses().delete(second.getId()).isDeleted());
    }
  }
}
