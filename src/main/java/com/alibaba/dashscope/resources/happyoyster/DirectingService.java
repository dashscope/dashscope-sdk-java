// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.happyoyster;

import com.alibaba.dashscope.RequestOptions;
import com.alibaba.dashscope.types.happyoyster.DeleteWorldResult;
import com.alibaba.dashscope.types.happyoyster.DirectingWorldCreateParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelParams;
import com.alibaba.dashscope.types.happyoyster.EndTravelResult;
import com.alibaba.dashscope.types.happyoyster.EnterTravelResult;
import com.alibaba.dashscope.types.happyoyster.HappyOysterValidation;
import com.alibaba.dashscope.types.happyoyster.ImageRef;
import com.alibaba.dashscope.types.happyoyster.InstructParams;
import com.alibaba.dashscope.types.happyoyster.InstructResult;
import com.alibaba.dashscope.types.happyoyster.RewindParams;
import com.alibaba.dashscope.types.happyoyster.RewindResult;
import com.alibaba.dashscope.types.happyoyster.ScriptList;
import com.alibaba.dashscope.types.happyoyster.TravelArtifacts;
import com.alibaba.dashscope.types.happyoyster.TravelControlResult;
import com.alibaba.dashscope.types.happyoyster.TravelListParams;
import com.alibaba.dashscope.types.happyoyster.TravelPage;
import com.alibaba.dashscope.types.happyoyster.TravelStatus;
import com.alibaba.dashscope.types.happyoyster.TravelTicket;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptParams;
import com.alibaba.dashscope.types.happyoyster.UpdateScriptResult;
import com.alibaba.dashscope.types.happyoyster.WorldBuildStatus;
import com.alibaba.dashscope.types.happyoyster.WorldCreateResult;
import com.alibaba.dashscope.types.happyoyster.WorldDetail;
import com.alibaba.dashscope.types.happyoyster.WorldListParams;
import com.alibaba.dashscope.types.happyoyster.WorldPage;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;

/**
 * Directing mode: the 11 shared endpoints, simple/scriptlist world creation and the five travel
 * controls (pause/resume/rewind/instruct/update-script). enterTravel takes the ticket only.
 */
public final class DirectingService {
  private final HappyOysterCore core;

  DirectingService(HappyOysterCore core) {
    this.core = core;
  }

  public WorldCreateResult createWorld(DirectingWorldCreateParams params) {
    return createWorld(params, RequestOptions.NONE);
  }

  public WorldCreateResult createWorld(DirectingWorldCreateParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    HappyOysterValidation.requireText(params.getResolution(), "resolution");
    ObjectNode body = JsonBody.object();
    body.put("resolution", params.getResolution());
    if (params.getCreationModel() != null) {
      body.put("creationModel", params.getCreationModel());
    }
    if (params.getRefWorldId() != null) {
      body.put("refWorldId", params.getRefWorldId());
    }
    if ("scriptlist".equals(params.getCreationModel())) {
      ImageRef firstFrame =
          HappyOysterValidation.requireImageRef(params.getFirstFrameImage(), "firstFrameImage");
      ScriptList script = params.getScriptList();
      if (script == null) {
        throw new IllegalArgumentException("scriptList must be set");
      }
      HappyOysterValidation.requireText(script.getSynopsis(), "scriptList.synopsis");
      if (script.getActs() == null || script.getActs().isEmpty()) {
        throw new IllegalArgumentException("scriptList.acts must be set");
      }
      body.set("firstFrameImage", JsonSupportImage.toJson(firstFrame));
      body.set("scriptList", JsonSupportScript.toJson(script));
    } else {
      HappyOysterValidation.requireText(params.getPrompt(), "prompt");
      body.put("prompt", params.getPrompt());
      if (params.getEventStyle() != null) {
        body.put("eventStyle", params.getEventStyle());
      }
      if (params.getLayout() != null) {
        body.put("layout", params.getLayout());
      }
      if (params.getNarrative() != null) {
        body.put("narrative", params.getNarrative());
      }
      if (params.getFirstFrameImage() != null) {
        HappyOysterValidation.checkImageRef(params.getFirstFrameImage(), "firstFrameImage");
        body.set("firstFrameImage", JsonSupportImage.toJson(params.getFirstFrameImage()));
      }
      if (params.getInputImages() != null && !params.getInputImages().isEmpty()) {
        ArrayNode images = body.putArray("inputImages");
        for (ImageRef ref : params.getInputImages()) {
          HappyOysterValidation.checkImageRef(ref, "inputImages");
          images.add(JsonSupportImage.toJson(ref));
        }
      }
    }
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

  public RewindResult rewindTravel(RewindParams params) {
    return rewindTravel(params, RequestOptions.NONE);
  }

  public RewindResult rewindTravel(RewindParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    ObjectNode body = travelBody(params.getEncryptedTravelId());
    if (params.getRewindToSec() == null) {
      throw new IllegalArgumentException("rewindToSec must be set");
    }
    body.put("rewindToSec", params.getRewindToSec().doubleValue());
    if (params.getUserAgent() != null) {
      body.put("userAgent", params.getUserAgent());
    }
    return core.post("/travels/rewind", body, RewindResult.class, options);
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

  public UpdateScriptResult updateScript(UpdateScriptParams params) {
    return updateScript(params, RequestOptions.NONE);
  }

  public UpdateScriptResult updateScript(UpdateScriptParams params, RequestOptions options) {
    if (params == null) {
      throw new IllegalArgumentException("params must be set");
    }
    ObjectNode body = travelBody(params.getEncryptedTravelId());
    ScriptList script = params.getScriptList();
    if (script == null) {
      throw new IllegalArgumentException("scriptList must be set");
    }
    if (script.getActs() == null || script.getActs().isEmpty()) {
      throw new IllegalArgumentException("scriptList.acts must be set");
    }
    body.set("scriptList", JsonSupportScript.toJson(script));
    if (params.getUserAgent() != null) {
      body.put("userAgent", params.getUserAgent());
    }
    return core.post("/travels/update-script", body, UpdateScriptResult.class, options);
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
