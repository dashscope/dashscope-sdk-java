// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.types.images.ImageGenerateParams;
import com.alibaba.dashscope.types.videos.VideoGenerateParams;
import org.junit.jupiter.api.Test;

/** Prefix routing tables pinned: image multimodal / async-only and video media protocols. */
class ModelRoutingTest {
  @Test
  void imageMultimodalPrefixes() {
    String[] multimodal = {
      "wan2.6-t2i",
      "wan2.6-image",
      "wan2.6-t2i-preview",
      "qwen-image-3.0-pro",
      "qwen-image-3.0",
      "qwen-image-2.1-pro",
      "qwen-image-2.1-turbo",
      "vidu/vidu-image_reference2image",
      "vidu/viduq3.1-fast_reference2image"
    };
    for (String model : multimodal) {
      assertTrue(ImageGenerateParams.usesMultimodalProtocol(model), model);
    }
    assertFalse(ImageGenerateParams.usesMultimodalProtocol("wanx2.1-t2i-turbo"));
    assertFalse(ImageGenerateParams.usesMultimodalProtocol(null));
  }

  @Test
  void imageAsyncOnlyPrefixes() {
    assertTrue(ImageGenerateParams.isAsyncOnly("vidu/viduq2-pro_reference2image"));
    assertTrue(ImageGenerateParams.isAsyncOnly("vidu/vidu-i2.5-fos_reference2image"));
    assertFalse(ImageGenerateParams.isAsyncOnly("qwen-image-3.0-pro"));
    assertFalse(ImageGenerateParams.isAsyncOnly("wan2.6-t2i"));
    assertFalse(ImageGenerateParams.isAsyncOnly(null));
  }

  @Test
  void videoMediaPrefixes() {
    assertTrue(VideoGenerateParams.usesMediaProtocol("wan2.7-i2v"));
    assertTrue(VideoGenerateParams.usesMediaProtocol("happyhorse-1.1-i2v"));
    assertTrue(VideoGenerateParams.usesMediaProtocol("happyhorse-1.0-i2v"));
    assertFalse(VideoGenerateParams.usesMediaProtocol("happyhorse-1.1-t2v"));
    assertFalse(VideoGenerateParams.usesMediaProtocol("happyhorse-1.0-r2v"));
    assertFalse(VideoGenerateParams.usesMediaProtocol("wan3.0-i2v"));
    assertFalse(VideoGenerateParams.usesMediaProtocol(null));
  }

  @Test
  void videoImage2VideoPrefixes() {
    assertTrue(VideoGenerateParams.usesImage2VideoRoute("wan2.2-animate-move"));
    assertTrue(VideoGenerateParams.usesImage2VideoRoute("wan2.2-animate-mix"));
    assertTrue(VideoGenerateParams.usesImage2VideoRoute("wan2.2-s2v"));
    assertTrue(VideoGenerateParams.usesImage2VideoRoute("videoretalk"));
    assertFalse(VideoGenerateParams.usesImage2VideoRoute("wan2.7-i2v"));
    assertFalse(VideoGenerateParams.usesImage2VideoRoute("wanx2.1-t2v-turbo"));
    assertFalse(VideoGenerateParams.usesImage2VideoRoute(null));
    // The image2video route does not change the media-protocol table.
    assertFalse(VideoGenerateParams.usesMediaProtocol("wan2.2-animate-move"));
  }

  @Test
  void image2imagePrefixes() {
    assertTrue(ImageGenerateParams.usesImage2ImageRoute("qwen-mt-image"));
    assertTrue(ImageGenerateParams.usesImage2ImageRoute("qwen-mt-image-2.0"));
    assertTrue(ImageGenerateParams.usesImage2ImageRoute("wan2.5-i2i-preview"));
    assertTrue(ImageGenerateParams.usesImage2ImageRoute("wanx2.1-imageedit"));
    assertTrue(ImageGenerateParams.usesImage2ImageRoute("image-erase-completion"));
    assertFalse(ImageGenerateParams.usesImage2ImageRoute("wanx2.1-t2i-turbo"));
    assertFalse(ImageGenerateParams.usesImage2ImageRoute("qwen-image"));
    assertFalse(ImageGenerateParams.usesImage2ImageRoute(null));
    // Only the 2.0 prefix answers synchronously; 1.x stays async-only.
    assertTrue(ImageGenerateParams.isMtImageSync("qwen-mt-image-2.0"));
    assertFalse(ImageGenerateParams.isMtImageSync("qwen-mt-image"));
    assertFalse(ImageGenerateParams.isMtImageSync("qwen-mt-image-1.0"));
    assertFalse(ImageGenerateParams.isMtImageSync(null));
    // The image2image route does not change the multimodal table.
    assertFalse(ImageGenerateParams.usesMultimodalProtocol("wan2.5-i2i-preview"));
  }
}
