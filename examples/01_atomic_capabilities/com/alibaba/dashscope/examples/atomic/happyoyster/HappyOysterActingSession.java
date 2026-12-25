// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.happyoyster;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.happyoyster.ActingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.InstructResult;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import java.time.Duration;

/**
 * Acting mode: create a role-play world (server defaults 480p / 9:16), enter the travel, send a
 * live instruction, pause/resume and end the session.
 *
 * <p>Run: set DASHSCOPE_API_KEY and DASHSCOPE_WORKSPACE, then execute this class from the examples
 * module.
 */
public final class HappyOysterActingSession {
  private HappyOysterActingSession() {}

  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      WorldCreateResult world =
          client
              .happyoyster()
              .acting()
              .createWorld(
                  ActingWorldCreateParams.builder()
                      .prompt("a swordsman on a rooftop at dusk")
                      .firstFrameImage(
                          ImageRef.builder().url("https://example.com/first-frame.png").build())
                      .build());
      System.out.println("created world: " + world.getEncryptedWorldId());
      client
          .happyoyster()
          .acting()
          .waitForWorldReady(
              world.getEncryptedWorldId(), Duration.ofMillis(200), Duration.ofSeconds(10));

      TravelTicket ticket = client.happyoyster().acting().getTicket(world.getEncryptedWorldId());
      EnterTravelResult travel = client.happyoyster().acting().enterTravel(ticket.getTicket());
      System.out.println(
          "entered travel: "
              + travel.getEncryptedTravelId()
              + " aspectRatio="
              + travel.getAspectRatio());

      InstructResult instructed =
          client
              .happyoyster()
              .acting()
              .sendInstruct(travel.getEncryptedTravelId(), "draw the sword");
      System.out.println("instruct accepted=" + instructed.getAccepted());

      client.happyoyster().acting().pauseTravel(travel.getEncryptedTravelId());
      client.happyoyster().acting().resumeTravel(travel.getEncryptedTravelId());
      client.happyoyster().acting().endTravel(travel.getEncryptedTravelId());
      System.out.println("session ended");
    }
  }
}
