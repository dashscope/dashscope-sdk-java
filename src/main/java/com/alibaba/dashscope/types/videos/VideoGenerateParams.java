// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.videos;

import java.util.List;
import java.util.Map;

/**
 * Parameters for {@code videos().generate} / {@code videos().jobs().create} (design §3). One
 * service, two input protocols, selected by model family: legacy models take {@code img_url}
 * first-frame input (the public name is {@code imageUrl}; {@code prompt}-only works too);
 * media-protocol models take a {@code media} list of typed assets ({@code first_frame} / {@code
 * last_frame} / {@code driving_audio} / {@code first_clip}), with {@code imageUrl} accepted as
 * shorthand for one model-specific image asset. HappyHorse i2v variants ({@code happyhorse-1.1-i2v}
 * / {@code happyhorse-1.0-i2v}) take exactly one {@code first_frame} asset; {@code ratio} is not
 * supported there (the aspect follows the first frame).
 *
 * <p>Media items are wire-shaped maps ({@code {type, url}} plus any per-model extras); local paths
 * and {@code file://}/{@code oss://} values anywhere in the inputs are uploaded/resolved before the
 * call.
 */
public final class VideoGenerateParams {
  // Retain the public array constant and its binary signature.
  /**
   * Models that only answer on the media-based input protocol (prefix match, so dated variants
   * route the same way).
   */
  @SuppressWarnings("MutablePublicArray")
  public static final String[] MEDIA_MODEL_PREFIXES = {
    "wan2.7-i2v", "happyhorse-1.1-i2v", "happyhorse-1.0-i2v", "happywan", "wan3.0-video"
  };

  /** Models served by the legacy image2video task endpoint (prefix match). */
  @SuppressWarnings("MutablePublicArray")
  public static final String[] IMAGE2VIDEO_MODEL_PREFIXES = {
    "wan2.2-animate-", "wan2.2-s2v", "videoretalk", "wan2.1-kf2v", "wan2.2-kf2v", "wanx2.1-kf2v"
  };

  private final String model;
  private final String prompt;
  private final String imageUrl;
  private final String videoUrl;
  private final String audioUrl;
  private final String refImageUrl;
  private final String mode;
  private final List<Map<String, Object>> media;
  private final Map<String, Object> extraInput;
  private final String function;
  private final Integer seed;
  private final String size;
  private final Integer duration;
  private final String resolution;
  private final String ratio;
  private final Boolean promptExtend;
  private final Boolean watermark;
  private final Map<String, Object> parameters;

  private VideoGenerateParams(Builder b) {
    this.model = b.model;
    this.prompt = b.prompt;
    this.imageUrl = b.imageUrl;
    this.videoUrl = b.videoUrl;
    this.audioUrl = b.audioUrl;
    this.refImageUrl = b.refImageUrl;
    this.mode = b.mode;
    this.media = b.media;
    this.extraInput = b.extraInput;
    this.function = b.function;
    this.seed = b.seed;
    this.size = b.size;
    this.duration = b.duration;
    this.resolution = b.resolution;
    this.ratio = b.ratio;
    this.promptExtend = b.promptExtend;
    this.watermark = b.watermark;
    this.parameters = b.parameters;
  }

  public static Builder builder() {
    return new Builder();
  }

  /** true when {@code model} routes to the media-based input protocol. */
  public static boolean usesMediaProtocol(String model) {
    return mediaImageType(model) != null;
  }

  /** Media item type for the {@code imageUrl} shorthand, or null for non-media models. */
  public static String mediaImageType(String model) {
    if (model == null) {
      return null;
    }
    switch (model) {
      case "vidu/viduq2-pro-fast_img2video":
        return "image";
      case "pixverse/pixverse-v6-it2v":
      case "pixverse/pixverse-v6-r2v":
        return "image_url";
      case "pixverse/pixverse-v6-kf2v":
        return "first_frame";
      default:
        break;
    }
    for (String prefix : MEDIA_MODEL_PREFIXES) {
      if (model.startsWith(prefix)) {
        return "first_frame";
      }
    }
    return null;
  }

  /** true when {@code model} uses the legacy flat first/last-frame fields. */
  public static boolean usesLegacyKeyframes(String model) {
    return model != null
        && (model.startsWith("wan2.1-kf2v")
            || model.startsWith("wan2.2-kf2v")
            || model.startsWith("wanx2.1-kf2v"));
  }

  private static boolean usesOptionalMedia(String model) {
    return model.startsWith("happywan") || model.startsWith("wan3.0-video");
  }

  /** true when {@code model} routes to the legacy image2video task endpoint. */
  public static boolean usesImage2VideoRoute(String model) {
    if (model == null) {
      return false;
    }
    for (String prefix : IMAGE2VIDEO_MODEL_PREFIXES) {
      if (model.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }

  public String getModel() {
    return model;
  }

  public String getPrompt() {
    return prompt;
  }

  public String getImageUrl() {
    return imageUrl;
  }

  /** Reference video (animate / videoretalk); uploaded/resolved when local. */
  public String getVideoUrl() {
    return videoUrl;
  }

  /** Driving audio (s2v / videoretalk); uploaded/resolved when local. */
  public String getAudioUrl() {
    return audioUrl;
  }

  /** Optional face reference image (videoretalk, multi-face videos). */
  public String getRefImageUrl() {
    return refImageUrl;
  }

  /** Service mode of the animate families: {@code wan-std} or {@code wan-pro}. */
  public String getMode() {
    return mode;
  }

  public List<Map<String, Object>> getMedia() {
    return media;
  }

  public Map<String, Object> getExtraInput() {
    return extraInput;
  }

  public String getFunction() {
    return function;
  }

  public Integer getSeed() {
    return seed;
  }

  public String getSize() {
    return size;
  }

  public Integer getDuration() {
    return duration;
  }

  public String getResolution() {
    return resolution;
  }

  public String getRatio() {
    return ratio;
  }

  public Boolean getPromptExtend() {
    return promptExtend;
  }

  public Boolean getWatermark() {
    return watermark;
  }

  public Map<String, Object> getParameters() {
    return parameters;
  }

  public static final class Builder {
    private String model;
    private String prompt;
    private String imageUrl;
    private String videoUrl;
    private String audioUrl;
    private String refImageUrl;
    private String mode;
    private List<Map<String, Object>> media;
    private Map<String, Object> extraInput;
    private String function;
    private Integer seed;
    private String size;
    private Integer duration;
    private String resolution;
    private String ratio;
    private Boolean promptExtend;
    private Boolean watermark;
    private Map<String, Object> parameters;

    private Builder() {}

    public Builder model(String model) {
      this.model = model;
      return this;
    }

    public Builder prompt(String prompt) {
      this.prompt = prompt;
      return this;
    }

    public Builder imageUrl(String imageUrl) {
      this.imageUrl = imageUrl;
      return this;
    }

    public Builder videoUrl(String videoUrl) {
      this.videoUrl = videoUrl;
      return this;
    }

    public Builder audioUrl(String audioUrl) {
      this.audioUrl = audioUrl;
      return this;
    }

    public Builder refImageUrl(String refImageUrl) {
      this.refImageUrl = refImageUrl;
      return this;
    }

    public Builder mode(String mode) {
      this.mode = mode;
      return this;
    }

    public Builder media(List<Map<String, Object>> media) {
      this.media = media;
      return this;
    }

    public Builder extraInput(Map<String, Object> extraInput) {
      this.extraInput = extraInput;
      return this;
    }

    public Builder function(String function) {
      this.function = function;
      return this;
    }

    public Builder seed(Integer seed) {
      this.seed = seed;
      return this;
    }

    public Builder size(String size) {
      this.size = size;
      return this;
    }

    public Builder duration(Integer duration) {
      this.duration = duration;
      return this;
    }

    public Builder resolution(String resolution) {
      this.resolution = resolution;
      return this;
    }

    public Builder ratio(String ratio) {
      this.ratio = ratio;
      return this;
    }

    public Builder promptExtend(Boolean promptExtend) {
      this.promptExtend = promptExtend;
      return this;
    }

    public Builder watermark(Boolean watermark) {
      this.watermark = watermark;
      return this;
    }

    public Builder parameters(Map<String, Object> parameters) {
      this.parameters = parameters;
      return this;
    }

    public VideoGenerateParams build() {
      if (model == null || model.isEmpty()) {
        throw new IllegalArgumentException("model is required");
      }
      if (usesImage2VideoRoute(model)) {
        if (media != null && !media.isEmpty()) {
          throw new IllegalArgumentException("image2video models do not take media: " + model);
        }
        if (model.startsWith("wan2.2-animate-")) {
          if (imageUrl == null || imageUrl.isEmpty()) {
            throw new IllegalArgumentException("image_url is required with " + model);
          }
          if (videoUrl == null || videoUrl.isEmpty()) {
            throw new IllegalArgumentException("video_url is required with " + model);
          }
          if (!"wan-std".equals(mode) && !"wan-pro".equals(mode)) {
            throw new IllegalArgumentException("mode must be wan-std or wan-pro with " + model);
          }
        } else if (model.startsWith("wan2.2-s2v")) {
          if (imageUrl == null || imageUrl.isEmpty()) {
            throw new IllegalArgumentException("image_url is required with " + model);
          }
          if (audioUrl == null || audioUrl.isEmpty()) {
            throw new IllegalArgumentException("audio_url is required with " + model);
          }
        } else if (!usesLegacyKeyframes(model)) {
          if (videoUrl == null || videoUrl.isEmpty()) {
            throw new IllegalArgumentException("video_url is required with " + model);
          }
          if (audioUrl == null || audioUrl.isEmpty()) {
            throw new IllegalArgumentException("audio_url is required with " + model);
          }
        }
        return new VideoGenerateParams(this);
      }
      if (usesMediaProtocol(model)) {
        String imageType = mediaImageType(model);
        boolean hasImageItem = false;
        if (media != null) {
          for (Map<String, Object> item : media) {
            if (item != null && imageType.equals(item.get("type"))) {
              hasImageItem = true;
              break;
            }
          }
        }
        if (imageUrl != null && hasImageItem) {
          throw new IllegalArgumentException("image_url duplicates media item type " + imageType);
        }
        if (imageUrl == null
            && (media == null || media.isEmpty())
            && !(usesOptionalMedia(model) && prompt != null)) {
          throw new IllegalArgumentException(
              "videos.generate requires media or image_url with " + model);
        }
      } else if (prompt == null
          && imageUrl == null
          && (media == null || media.isEmpty())
          && (extraInput == null || extraInput.isEmpty())
          && function == null) {
        throw new IllegalArgumentException("videos.generate requires prompt or image_url");
      }
      return new VideoGenerateParams(this);
    }
  }
}
