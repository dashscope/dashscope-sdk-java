// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.happyoyster.ActingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.DeleteWorldResult;
import com.alibaba.dashscope.types.happyoyster.EndTravelParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelResult;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.HappyOysterValidation;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.InstructParams;
import com.alibaba.dashscope.types.happyoyster.InstructResult;
import com.alibaba.dashscope.types.happyoyster.TravelArtifacts;
import com.alibaba.dashscope.types.happyoyster.TravelControlResult;
import com.alibaba.dashscope.types.happyoyster.TravelListParams;
import com.alibaba.dashscope.types.happyoyster.TravelPage;
import com.alibaba.dashscope.types.happyoyster.TravelStatus;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import com.alibaba.dashscope.types.happyoyster.WorldDetail;
import com.alibaba.dashscope.types.happyoyster.WorldListParams;
import com.alibaba.dashscope.types.happyoyster.WorldPage;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;

/**
 * Acting mode: the 11 shared endpoints plus pause/resume/instruct (instruct accepts running or
 * paused travels). enterTravel takes the ticket only; no rewind or update-script.
 */
public final class ActingService {
  private final HappyOysterCore core;

  ActingService(HappyOysterCore core) {
    this.core = core;
  }

  public WorldCreateResult createWorld(ActingWorldCreateParams params) {
    return createWorld(params, RequestOptions.NONE);
  }

  public WorldCreateResult createWorld(ActingWorldCreateParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    HappyOysterValidation.requireText(params.getPrompt(), "prompt");
    ImageRef firstFrame =
        HappyOysterValidation.requireImageRef(params.getFirstFrameImage(), "firstFrameImage");
    ObjectNode body = JsonBody.object();
    if (params.getAsync() != null) {
      body.put("async", params.getAsync().booleanValue());
    }
    body.put("prompt", params.getPrompt());
    if (params.getResolution() != null) {
      body.put("resolution", params.getResolution());
    }
    if (params.getAspectRatio() != null) {
      body.put("aspectRatio", params.getAspectRatio());
    }
    if (params.getCreationModel() != null) {
      body.put("creationModel", params.getCreationModel());
    }
    if (params.getUploadMode() != null) {
      body.put("uploadMode", params.getUploadMode());
    }
    if (params.getRefWorldId() != null) {
      body.put("refWorldId", params.getRefWorldId());
    }
    body.set("firstFrameImage", JsonSupportImage.toJson(firstFrame));
    return core.createWorld(body, options);
  }

  public WorldBuildStatus getWorldBuildStatus(String encryptedWorldId) {
    return core.getWorldBuildStatus(encryptedWorldId, RequestOptions.NONE);
  }

  public WorldBuildStatus getWorldBuildStatus(String encryptedWorldId, RequestOptions options) {
    return core.getWorldBuildStatus(encryptedWorldId, options);
  }

  public TravelTicket getTicket(String encryptedWorldId) {
    return core.getTicket(encryptedWorldId, RequestOptions.NONE);
  }

  public TravelTicket getTicket(String encryptedWorldId, RequestOptions options) {
    return core.getTicket(encryptedWorldId, options);
  }

  public EnterTravelResult enterTravel(String ticket) {
    return core.enterTravel(ticket, null, RequestOptions.NONE);
  }

  public EnterTravelResult enterTravel(String ticket, RequestOptions options) {
    return core.enterTravel(ticket, null, options);
  }

  public TravelStatus getTravelStatus(String travelId) {
    return core.getTravelStatus(travelId, null, null, RequestOptions.NONE);
  }

  public TravelStatus getTravelStatus(String travelId, RequestOptions options) {
    return core.getTravelStatus(travelId, null, null, options);
  }

  public TravelStatus getTravelStatus(
      String travelId, String clientStreamStatus, Long clientStreamStatusTimeMs) {
    return core.getTravelStatus(
        travelId, clientStreamStatus, clientStreamStatusTimeMs, RequestOptions.NONE);
  }

  public TravelStatus getTravelStatus(
      String travelId,
      String clientStreamStatus,
      Long clientStreamStatusTimeMs,
      RequestOptions options) {
    return core.getTravelStatus(travelId, clientStreamStatus, clientStreamStatusTimeMs, options);
  }

  public EndTravelResult endTravel(String travelId) {
    return endTravel(EndTravelParams.builder().encryptedTravelId(travelId).build());
  }

  public EndTravelResult endTravel(String travelId, RequestOptions options) {
    return endTravel(EndTravelParams.builder().encryptedTravelId(travelId).build(), options);
  }

  public EndTravelResult endTravel(EndTravelParams params) {
    return core.endTravel(params, RequestOptions.NONE);
  }

  public EndTravelResult endTravel(EndTravelParams params, RequestOptions options) {
    return core.endTravel(params, options);
  }

  public WorldDetail getWorld(String encryptedWorldId) {
    return core.getWorld(encryptedWorldId, RequestOptions.NONE);
  }

  public WorldDetail getWorld(String encryptedWorldId, RequestOptions options) {
    return core.getWorld(encryptedWorldId, options);
  }

  public WorldPage listWorlds(WorldListParams params) {
    return core.listWorlds(params, RequestOptions.NONE);
  }

  public WorldPage listWorlds(WorldListParams params, RequestOptions options) {
    return core.listWorlds(params, options);
  }

  public DeleteWorldResult deleteWorld(String encryptedWorldId) {
    return core.deleteWorld(encryptedWorldId, RequestOptions.NONE);
  }

  public DeleteWorldResult deleteWorld(String encryptedWorldId, RequestOptions options) {
    return core.deleteWorld(encryptedWorldId, options);
  }

  public TravelPage listTravels(TravelListParams params) {
    return core.listTravels(params, RequestOptions.NONE);
  }

  public TravelPage listTravels(TravelListParams params, RequestOptions options) {
    return core.listTravels(params, options);
  }

  public TravelArtifacts getTravelArtifacts(String travelId) {
    return core.getTravelArtifacts(travelId, RequestOptions.NONE);
  }

  public TravelArtifacts getTravelArtifacts(String travelId, RequestOptions options) {
    return core.getTravelArtifacts(travelId, options);
  }

  public TravelControlResult pauseTravel(String travelId) {
    return pauseTravel(travelId, RequestOptions.NONE);
  }

  public TravelControlResult pauseTravel(String travelId, RequestOptions options) {
    return core.post("/travels/pause", travelBody(travelId), TravelControlResult.class, options);
  }

  public TravelControlResult resumeTravel(String travelId) {
    return resumeTravel(travelId, RequestOptions.NONE);
  }

  public TravelControlResult resumeTravel(String travelId, RequestOptions options) {
    return core.post("/travels/resume", travelBody(travelId), TravelControlResult.class, options);
  }

  public InstructResult sendInstruct(String travelId, String content) {
    return sendInstruct(travelId, content, RequestOptions.NONE);
  }

  public InstructResult sendInstruct(String travelId, String content, RequestOptions options) {
    return sendInstruct(
        InstructParams.builder().encryptedTravelId(travelId).content(content).build(), options);
  }

  public InstructResult sendInstruct(InstructParams params) {
    return sendInstruct(params, RequestOptions.NONE);
  }

  public InstructResult sendInstruct(InstructParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    ObjectNode body = travelBody(params.getEncryptedTravelId());
    body.put("content", HappyOysterValidation.requireText(params.getContent(), "content"));
    if (params.getClientRequestId() != null) {
      body.put("clientRequestId", params.getClientRequestId());
    }
    if (params.getUserAgent() != null) {
      body.put("userAgent", params.getUserAgent());
    }
    return core.post("/travels/instruct", body, InstructResult.class, options);
  }

  public WorldBuildStatus waitForWorldReady(String encryptedWorldId) {
    return core.waitForWorldReady(encryptedWorldId, null, null, RequestOptions.NONE);
  }

  public WorldBuildStatus waitForWorldReady(String encryptedWorldId, RequestOptions options) {
    return core.waitForWorldReady(encryptedWorldId, null, null, options);
  }

  public WorldBuildStatus waitForWorldReady(
      String encryptedWorldId, Duration interval, Duration timeout) {
    return core.waitForWorldReady(encryptedWorldId, interval, timeout, RequestOptions.NONE);
  }

  public WorldBuildStatus waitForWorldReady(
      String encryptedWorldId, Duration interval, Duration timeout, RequestOptions options) {
    return core.waitForWorldReady(encryptedWorldId, interval, timeout, options);
  }

  private static ObjectNode travelBody(String travelId) {
    String id = HappyOysterValidation.requireId(travelId, "encryptedTravelId");
    ObjectNode body = JsonBody.object();
    body.put("encryptedTravelId", id);
    return body;
  }
}
