// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.happyoyster;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.happyoyster.AdventureWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelResult;
import com.alibaba.dashscope.types.happyoyster.EnterTravelParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.TravelStatus;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import java.time.Duration;

/**
 * Adventure mode end to end: create a first-person world, wait until ready, fetch a travel
 * credential, enter the travel, read its status and end it.
 *
 * <p>Run: set DASHSCOPE_API_KEY and DASHSCOPE_WORKSPACE (HappyOyster needs a workspace-scoped maas
 * endpoint), then execute this class from the examples module.
 */
public final class HappyOysterAdventureWorld {
  private HappyOysterAdventureWorld() {}

  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      WorldCreateResult world =
          client
              .happyoyster()
              .adventure()
              .createWorld(
                  AdventureWorldCreateParams.builder()
                      .perspective("first_person")
                      .prompt("a quiet valley at dawn")
                      .firstFrameImage(
                          ImageRef.builder().url("https://example.com/first-frame.png").build())
                      .build());
      System.out.println(
          "created world: " + world.getEncryptedWorldId() + " (" + world.getStatus() + ")");

      WorldBuildStatus ready =
          client
              .happyoyster()
              .adventure()
              .waitForWorldReady(
                  world.getEncryptedWorldId(), Duration.ofMillis(200), Duration.ofSeconds(10));
      System.out.println("world ready: " + ready.getStatus());

      TravelTicket ticket = client.happyoyster().adventure().getTicket(world.getEncryptedWorldId());
      System.out.println(
          "travel ticket: " + ticket.getTicket() + " (expires in " + ticket.getExpiresIn() + "s)");

      EnterTravelResult travel =
          client
              .happyoyster()
              .adventure()
              .enterTravel(
                  EnterTravelParams.builder()
                      .ticket(ticket.getTicket())
                      .maxExperienceTimeSec(60)
                      .build());
      System.out.println(
          "entered travel: " + travel.getEncryptedTravelId() + " version=" + travel.getVersion());

      TravelStatus status =
          client.happyoyster().adventure().getTravelStatus(travel.getEncryptedTravelId());
      System.out.println("travel status: " + status.getStatus());

      EndTravelResult ended =
          client.happyoyster().adventure().endTravel(travel.getEncryptedTravelId());
      System.out.println(
          "travel ended: " + ended.getStatus() + " durationSec=" + ended.getDurationSec());
    }
  }
}
