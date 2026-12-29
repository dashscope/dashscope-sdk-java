// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.happyoyster;

import java.util.List;

/**
 * Scriptlist-mode world script: synopsis is required, acts carry 1-45 turns at creation and exactly
 * 45 on update-script (server owns the caps). Also the world-detail echo type.
 */
public final class ScriptList {
  private String synopsis;
  private String videoTitle;
  private String scene;
  private String style;
  private String speed;
  private String language;
  private String setting;
  private String soundtrack;
  private String prologue;
  private List<String> videoTags;
  private List<Subject> subjects;
  private List<Act> acts;

  private ScriptList() {}

  private ScriptList(Builder b) {
    this.synopsis = b.synopsis;
    this.videoTitle = b.videoTitle;
    this.scene = b.scene;
    this.style = b.style;
    this.speed = b.speed;
    this.language = b.language;
    this.setting = b.setting;
    this.soundtrack = b.soundtrack;
    this.prologue = b.prologue;
    this.videoTags = b.videoTags;
    this.subjects = b.subjects;
    this.acts = b.acts;
  }

  public static Builder builder() {
    return new Builder();
  }

  public String getSynopsis() {
    return synopsis;
  }

  public String getVideoTitle() {
    return videoTitle;
  }

  public String getScene() {
    return scene;
  }

  public String getStyle() {
    return style;
  }

  public String getSpeed() {
    return speed;
  }

  public String getLanguage() {
    return language;
  }

  public String getSetting() {
    return setting;
  }

  public String getSoundtrack() {
    return soundtrack;
  }

  public String getPrologue() {
    return prologue;
  }

  public List<String> getVideoTags() {
    return videoTags;
  }

  public List<Subject> getSubjects() {
    return subjects;
  }

  public List<Act> getActs() {
    return acts;
  }

  /** A script subject (character/animal/creature/narrator); refImage is an ImageRef. */
  public static final class Subject {
    private String label;
    private String name;
    private String type;
    private ImageRef refImage;
    private String gender;
    private String position;
    private String ethnicity;
    private String age;
    private String appearance;
    private String voice;

    private Subject() {}

    private Subject(Builder b) {
      this.label = b.label;
      this.name = b.name;
      this.type = b.type;
      this.refImage = b.refImage;
      this.gender = b.gender;
      this.position = b.position;
      this.ethnicity = b.ethnicity;
      this.age = b.age;
      this.appearance = b.appearance;
      this.voice = b.voice;
    }

    public static Builder builder() {
      return new Builder();
    }

    public String getLabel() {
      return label;
    }

    public String getName() {
      return name;
    }

    public String getType() {
      return type;
    }

    public ImageRef getRefImage() {
      return refImage;
    }

    public String getGender() {
      return gender;
    }

    public String getPosition() {
      return position;
    }

    public String getEthnicity() {
      return ethnicity;
    }

    public String getAge() {
      return age;
    }

    public String getAppearance() {
      return appearance;
    }

    public String getVoice() {
      return voice;
    }

    public static final class Builder {
      private String label;
      private String name;
      private String type;
      private ImageRef refImage;
      private String gender;
      private String position;
      private String ethnicity;
      private String age;
      private String appearance;
      private String voice;

      private Builder() {}

      public Builder label(String label) {
        this.label = label;
        return this;
      }

      public Builder name(String name) {
        this.name = name;
        return this;
      }

      public Builder type(String type) {
        this.type = type;
        return this;
      }

      public Builder refImage(ImageRef refImage) {
        this.refImage = refImage;
        return this;
      }

      public Builder gender(String gender) {
        this.gender = gender;
        return this;
      }

      public Builder position(String position) {
        this.position = position;
        return this;
      }

      public Builder ethnicity(String ethnicity) {
        this.ethnicity = ethnicity;
        return this;
      }

      public Builder age(String age) {
        this.age = age;
        return this;
      }

      public Builder appearance(String appearance) {
        this.appearance = appearance;
        return this;
      }

      public Builder voice(String voice) {
        this.voice = voice;
        return this;
      }

      public Subject build() {
        return new Subject(this);
      }
    }
  }

  /** One script act: turn 1-45 (optional at creation, unique), content required. */
  public static final class Act {
    private Integer turn;
    private String content;
    private String cameraType;
    private String shotSize;
    private String cut;

    private Act() {}

    private Act(Builder b) {
      this.turn = b.turn;
      this.content = b.content;
      this.cameraType = b.cameraType;
      this.shotSize = b.shotSize;
      this.cut = b.cut;
    }

    public static Builder builder() {
      return new Builder();
    }

    public Integer getTurn() {
      return turn;
    }

    public String getContent() {
      return content;
    }

    public String getCameraType() {
      return cameraType;
    }

    public String getShotSize() {
      return shotSize;
    }

    public String getCut() {
      return cut;
    }

    public static final class Builder {
      private Integer turn;
      private String content;
      private String cameraType;
      private String shotSize;
      private String cut;

      private Builder() {}

      public Builder turn(Integer turn) {
        this.turn = turn;
        return this;
      }

      public Builder content(String content) {
        this.content = content;
        return this;
      }

      public Builder cameraType(String cameraType) {
        this.cameraType = cameraType;
        return this;
      }

      public Builder shotSize(String shotSize) {
        this.shotSize = shotSize;
        return this;
      }

      public Builder cut(String cut) {
        this.cut = cut;
        return this;
      }

      public Act build() {
        return new Act(this);
      }
    }
  }

  public static final class Builder {
    private String synopsis;
    private String videoTitle;
    private String scene;
    private String style;
    private String speed;
    private String language;
    private String setting;
    private String soundtrack;
    private String prologue;
    private List<String> videoTags;
    private List<Subject> subjects;
    private List<Act> acts;

    private Builder() {}

    public Builder synopsis(String synopsis) {
      this.synopsis = synopsis;
      return this;
    }

    public Builder videoTitle(String videoTitle) {
      this.videoTitle = videoTitle;
      return this;
    }

    public Builder scene(String scene) {
      this.scene = scene;
      return this;
    }

    public Builder style(String style) {
      this.style = style;
      return this;
    }

    public Builder speed(String speed) {
      this.speed = speed;
      return this;
    }

    public Builder language(String language) {
      this.language = language;
      return this;
    }

    public Builder setting(String setting) {
      this.setting = setting;
      return this;
    }

    public Builder soundtrack(String soundtrack) {
      this.soundtrack = soundtrack;
      return this;
    }

    public Builder prologue(String prologue) {
      this.prologue = prologue;
      return this;
    }

    public Builder videoTags(List<String> videoTags) {
      this.videoTags = videoTags;
      return this;
    }

    public Builder subjects(List<Subject> subjects) {
      this.subjects = subjects;
      return this;
    }

    public Builder acts(List<Act> acts) {
      this.acts = acts;
      return this;
    }

    public ScriptList build() {
      return new ScriptList(this);
    }
  }
}
