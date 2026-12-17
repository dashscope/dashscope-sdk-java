// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.images;

import com.alibaba.dashscope.transport.JsonSupport;
import com.alibaba.dashscope.types.images.ImageGenerateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;

/** Wire mapping for the image protocols. */
final class ImagesSupport {
  private ImagesSupport() {}

  /** Legacy text2image async-task endpoint (wan2.5 and below). */
  static final String SYNTHESIS_PATH = "/services/aigc/text2image/image-synthesis";

  /** Multimodal-protocol one-shot sync endpoint. */
  static final String MULTIMODAL_SYNC_PATH = "/services/aigc/multimodal-generation/generation";

  /** Multimodal-protocol async-task endpoint. */
  static final String MULTIMODAL_TASK_PATH = "/services/aigc/image-generation/generation";

  /** image2image task endpoint (edit / translate / erase families). */
  static final String IMAGE2IMAGE_PATH = "/services/aigc/image2image/image-synthesis";

  /** Functional-area tag for x-dashscope-sdk-client (matches 2.x "aigc"). */
  static final String MODULE = "aigc";

  static String taskPath(String model) {
    if (ImageGenerateParams.usesMultimodalProtocol(model)) {
      return MULTIMODAL_TASK_PATH;
    }
    if (ImageGenerateParams.usesImage2ImageRoute(model)) {
      return IMAGE2IMAGE_PATH;
    }
    return SYNTHESIS_PATH;
  }

  /** Legacy body: prompt input, negative_prompt in input. */
  static ObjectNode buildLegacyBody(
      ImageGenerateParams params, List<String> imageUrls, Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    input.put("prompt", params.getPrompt());
    if (params.getNegativePrompt() != null) {
      input.put("negative_prompt", params.getNegativePrompt());
    }
    mergeExtraInput(input, extraInput);
    if (params.getFunction() != null) {
      input.put("function", params.getFunction());
    }
    ObjectNode parameters = namedParameters(params, false);
    if (parameters != null) {
      root.set("parameters", parameters);
    }
    return root;
  }

  /** Multimodal body: messages input, negative_prompt in parameters. */
  static ObjectNode buildMultimodalBody(
      ImageGenerateParams params, List<String> imageUrls, Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    ArrayNode messages = input.putArray("messages");
    ObjectNode message = messages.addObject();
    message.put("role", "user");
    ArrayNode content = message.putArray("content");
    content.addObject().put("text", params.getPrompt());
    if (imageUrls != null) {
      for (String url : imageUrls) {
        content.addObject().put("image", url);
      }
    }
    mergeExtraInput(input, extraInput);
    if (params.getFunction() != null) {
      input.put("function", params.getFunction());
    }
    ObjectNode parameters = namedParameters(params, true);
    if (parameters != null) {
      root.set("parameters", parameters);
    }
    return root;
  }

  /** image2image body: per-family input fields; named knobs only on their owning family. */
  static ObjectNode buildImage2ImageBody(
      ImageGenerateParams params,
      String imageUrl,
      String baseImageUrl,
      String maskImageUrl,
      String maskUrl,
      String foregroundUrl,
      List<String> imageUrls,
      Map<String, Object> extraInput) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode root = mapper.createObjectNode();
    root.put("model", params.getModel());
    ObjectNode input = root.putObject("input");
    ObjectNode parameters = mapper.createObjectNode();
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> parameters.set(k, mapper.valueToTree(v)));
    }
    String model = params.getModel();
    if (model.startsWith("qwen-mt-image")) {
      input.put("image_url", imageUrl);
      input.put("source_lang", params.getSourceLang());
      input.put("target_lang", params.getTargetLang());
    } else if (model.startsWith("wan2.5-i2i")) {
      input.put("prompt", params.getPrompt());
      ArrayNode images = input.putArray("images");
      for (String url : imageUrls) {
        images.add(url);
      }
      if (params.getNegativePrompt() != null) {
        input.put("negative_prompt", params.getNegativePrompt());
      }
      if (params.getSize() != null) {
        parameters.put("size", normalizeSize(params.getSize()));
      }
      putIfNotNull(parameters, "n", params.getN());
      putIfNotNull(parameters, "watermark", params.getWatermark());
      putIfNotNull(parameters, "prompt_extend", params.getPromptExtend());
      putIfNotNull(parameters, "seed", params.getSeed());
    } else if (model.startsWith("wanx2.1-imageedit")) {
      input.put("prompt", params.getPrompt());
      input.put("function", params.getFunction());
      input.put("base_image_url", baseImageUrl);
      if (maskImageUrl != null) {
        input.put("mask_image_url", maskImageUrl);
      }
      putIfNotNull(parameters, "n", params.getN());
      putIfNotNull(parameters, "seed", params.getSeed());
      putIfNotNull(parameters, "watermark", params.getWatermark());
    } else {
      input.put("image_url", imageUrl);
      input.put("mask_url", maskUrl);
      if (foregroundUrl != null) {
        input.put("foreground_url", foregroundUrl);
      }
    }
    mergeExtraInput(input, extraInput);
    if (!parameters.isEmpty()) {
      root.set("parameters", parameters);
    }
    return root;
  }

  private static void mergeExtraInput(ObjectNode input, Map<String, Object> extraInput) {
    if (extraInput != null && !extraInput.isEmpty()) {
      ObjectMapper mapper = JsonSupport.mapper();
      extraInput.forEach((k, v) -> input.set(k, mapper.valueToTree(v)));
    }
  }

  /** Named kwargs merged over {@code parameters} (named wins); null when the merge is empty. */
  private static ObjectNode namedParameters(
      ImageGenerateParams params, boolean negativePromptInParameters) {
    ObjectMapper mapper = JsonSupport.mapper();
    ObjectNode merged = mapper.createObjectNode();
    if (params.getParameters() != null) {
      params.getParameters().forEach((k, v) -> merged.set(k, mapper.valueToTree(v)));
    }
    if (negativePromptInParameters && params.getNegativePrompt() != null) {
      merged.put("negative_prompt", params.getNegativePrompt());
    }
    putIfNotNull(merged, "n", params.getN());
    if (params.getSize() != null) {
      merged.put("size", normalizeSize(params.getSize()));
    }
    putIfNotNull(merged, "seed", params.getSeed());
    putIfNotNull(merged, "style", params.getStyle());
    putIfNotNull(merged, "prompt_extend", params.getPromptExtend());
    putIfNotNull(merged, "watermark", params.getWatermark());
    if (negativePromptInParameters) {
      putIfNotNull(merged, "response_format", params.getResponseFormat());
      putIfNotNull(merged, "prompt_extend_mode", params.getPromptExtendMode());
      putIfNotNull(merged, "enable_thinking", params.getEnableThinking());
    }
    return merged.isEmpty() ? null : merged;
  }

  /** Accept {@code 1024x1024} as well as the wire form {@code 1024*1024}. */
  static String normalizeSize(String size) {
    return size.replace('x', '*').replace('X', '*');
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
