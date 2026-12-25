// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.happyoyster;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.happyoyster.DirectingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.ScriptList;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptParams;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptResult;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Directing scriptlist mode: create a world from a typed script, enter the travel, pause/resume it,
 * then replace the script with exactly 45 acts via update-script.
 *
 * <p>Run: set DASHSCOPE_API_KEY and DASHSCOPE_WORKSPACE, then execute this class from the examples
 * module.
 */
public final class HappyOysterDirectingScript {
  private HappyOysterDirectingScript() {}

  public static void main(String[] args) {
    try (DashScopeClient client = ExampleSupport.client()) {
      ScriptList script =
          ScriptList.builder()
              .synopsis("a short heist in the rain")
              .videoTitle("Dry Run Film")
              .subjects(
                  Arrays.asList(
                      ScriptList.Subject.builder()
                          .label("[character_1]")
                          .name("Ada")
                          .type("character")
                          .build()))
              .acts(
                  Arrays.asList(
                      ScriptList.Act.builder()
                          .turn(1)
                          .content("opening shot")
                          .cameraType("Static")
                          .shotSize("Wide")
                          .cut("long-take")
                          .build(),
                      ScriptList.Act.builder()
                          .turn(2)
                          .content("the chase")
                          .cameraType("Tracking")
                          .build()))
              .build();
      WorldCreateResult world =
          client
              .happyoyster()
              .directing()
              .createWorld(
                  DirectingWorldCreateParams.builder()
                      .resolution("480p")
                      .creationModel("scriptlist")
                      .firstFrameImage(
                          ImageRef.builder().url("https://example.com/first-frame.png").build())
                      .scriptList(script)
                      .build());
      System.out.println("created world: " + world.getEncryptedWorldId());
      client
          .happyoyster()
          .directing()
          .waitForWorldReady(
              world.getEncryptedWorldId(), Duration.ofMillis(200), Duration.ofSeconds(10));

      TravelTicket ticket = client.happyoyster().directing().getTicket(world.getEncryptedWorldId());
      EnterTravelResult travel = client.happyoyster().directing().enterTravel(ticket.getTicket());
      System.out.println("entered travel: " + travel.getEncryptedTravelId());

      System.out.println(
          "paused: "
              + client
                  .happyoyster()
                  .directing()
                  .pauseTravel(travel.getEncryptedTravelId())
                  .getStatus());
      System.out.println(
          "resumed: "
              + client
                  .happyoyster()
                  .directing()
                  .resumeTravel(travel.getEncryptedTravelId())
                  .getStatus());

      List<ScriptList.Act> acts = new ArrayList<>();
      for (int i = 1; i <= 45; i++) {
        acts.add(ScriptList.Act.builder().turn(i).content("act " + i).build());
      }
      UpdateScriptResult updated =
          client
              .happyoyster()
              .directing()
              .updateScript(
                  UpdateScriptParams.builder()
                      .encryptedTravelId(travel.getEncryptedTravelId())
                      .scriptList(ScriptList.builder().acts(acts).build())
                      .build());
      System.out.println(
          "update-script accepted="
              + updated.getAccepted()
              + " turnCount="
              + updated.getTurnCount());

      client.happyoyster().directing().endTravel(travel.getEncryptedTravelId());
      System.out.println("travel ended");
    }
  }
}
