// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.videos;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/** Wire mapping for the video-synthesis service. */
final class VideosSupport {
  private VideosSupport() {}

  static final String PATH = "/services/aigc/video-generation/video-synthesis";

  static final String IMAGE2VIDEO_PATH = "/services/aigc/image2video/video-synthesis";

  static final String FACE_DETECT_PATH = "/services/aigc/image2video/face-detect";

  static String taskPath(String model) {
    return VideoGenerateParams.usesImage2VideoRoute(model) ? IMAGE2VIDEO_PATH : PATH;
  }

  /** Functional-area tag for x-dashscope-sdk-client (matches 2.x "aigc"). */
  static final String MODULE = "aigc";

  static ObjectNode buildBody(
      VideoGenerateParams params,
      String imageUrl,
      String videoUrl,
      String audioUrl,
      String refImageUrl,
      List<Map<String, Object>> media,
      Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    if (VideoGenerateParams.usesImage2VideoRoute(params.getModel())) {
      root.set(
          "input",
          buildImage2VideoInput(params, imageUrl, videoUrl, audioUrl, refImageUrl, extraInput));
      ObjectNode parameters = image2VideoParameters(params);
      if (parameters != null) {
        root.set("parameters", parameters);
      }
      return root;
    }
    root.set("input", buildInput(params, imageUrl, media, extraInput));
    ObjectNode parameters = namedParameters(params);
    if (parameters != null) {
      root.set("parameters", parameters);
    }
    return root;
  }

  private static ObjectNode buildImage2VideoInput(
      VideoGenerateParams params,
      String imageUrl,
      String videoUrl,
      String audioUrl,
      String refImageUrl,
      Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode input = mapper.createObjectNode();
    if (params.getPrompt() != null) {
      input.put("prompt", params.getPrompt());
    }
    if (imageUrl != null) {
      String imageField = "image_url";
      if (VideoGenerateParams.usesLegacyKeyframes(params.getModel())) {
        imageField = "first_frame_url";
      } else if (params.getModel().startsWith("videoretalk")) {
        imageField = "ref_image_url";
      }
      input.put(imageField, imageUrl);
    }
    if (videoUrl != null) {
      input.put("video_url", videoUrl);
    }
    if (audioUrl != null) {
      input.put("audio_url", audioUrl);
    }
    if (refImageUrl != null) {
      input.put("ref_image_url", refImageUrl);
    }
    // animate documents watermark in the input section; other families keep parameters.
    if (params.getWatermark() != null && params.getModel().startsWith("wan2.2-animate-")) {
      input.put("watermark", params.getWatermark());
    }
    if (extraInput != null && !extraInput.isEmpty()) {
      extraInput.forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    return input;
  }

  /** image2video route: common named knobs plus mode/passthrough; named wins. */
  private static ObjectNode image2VideoParameters(VideoGenerateParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode merged = mapper.createObjectNode();
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> merged.set(k, mapper.valueToTree(v)));
    }
    putIfNotNull(merged, "seed", params.getSeed());
    putIfNotNull(merged, "size", params.getSize());
    putIfNotNull(merged, "duration", params.getDuration());
    putIfNotNull(merged, "resolution", params.getResolution());
    putIfNotNull(merged, "ratio", params.getRatio());
    putIfNotNull(merged, "prompt_extend", params.getPromptExtend());
    putIfNotNull(merged, "mode", params.getMode());
    if (params.getWatermark() != null && !params.getModel().startsWith("wan2.2-animate-")) {
      merged.put("watermark", params.getWatermark());
    }
    return merged.isEmpty() ? null : merged;
  }

  private static ObjectNode buildInput(
      VideoGenerateParams params,
      String imageUrl,
      List<Map<String, Object>> media,
      Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode input = mapper.createObjectNode();
    if (params.getPrompt() != null) {
      input.put("prompt", params.getPrompt());
    }
    if (VideoGenerateParams.usesMediaProtocol(params.getModel())) {
      if (imageUrl != null || (media != null && !media.isEmpty())) {
        ArrayNode items = input.putArray("media");
        if (imageUrl != null) {
          // image_url is shorthand for one model-specific image asset.
          items
              .addObject()
              .put("type", VideoGenerateParams.mediaImageType(params.getModel()))
              .put("url", imageUrl);
        }
        if (media != null) {
          for (Map<String, Object> item : media) {
            items.add(mapper.valueToTree(item));
          }
        }
      }
    } else {
      if (media != null && !media.isEmpty()) {
        ArrayNode items = input.putArray("media");
        for (Map<String, Object> item : media) {
          items.add(mapper.valueToTree(item));
        }
      }
      if (imageUrl != null) {
        // Wire spelling; the public name is imageUrl.
        input.put("img_url", imageUrl);
      }
    }
    if (extraInput != null && !extraInput.isEmpty()) {
      extraInput.forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
    if (params.getFunction() != null) {
      input.put("function", params.getFunction());
    }
    return input;
  }

  /** Named kwargs merged over {@code parameters} (named wins); null when the merge is empty. */
  private static ObjectNode namedParameters(VideoGenerateParams params) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode merged = mapper.createObjectNode();
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> merged.set(k, mapper.valueToTree(v)));
    }
    putIfNotNull(merged, "seed", params.getSeed());
    putIfNotNull(merged, "size", params.getSize());
    putIfNotNull(merged, "duration", params.getDuration());
    putIfNotNull(merged, "resolution", params.getResolution());
    putIfNotNull(merged, "ratio", params.getRatio());
    putIfNotNull(merged, "prompt_extend", params.getPromptExtend());
    putIfNotNull(merged, "watermark", params.getWatermark());
    return merged.isEmpty() ? null : merged;
  }

  private static void putIfNotNull(ObjectNode node, String key, Integer value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, String value) {
    if (value != null) {
      node.put(key, value);
    }
  }

  private static void putIfNotNull(ObjectNode node, String key, Boolean value) {
    if (value != null) {
      node.put(key, value);
    }
  }
}
