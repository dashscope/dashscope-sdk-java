// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.responses;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Container for the five parameterless server-tool markers of the Responses API. Each nested tool
 * serializes to a single {@code type} field; declare {@link WebExtractorTool} together with {@link
 * WebSearchTool}.
 */
public final class ResponseTools {
  private ResponseTools() {}

  /**
   * Server-side web search tool; declare together with {@link WebExtractorTool} when extracting.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static final class WebSearchTool {
    private final String type = "web_search";

    public static Builder builder() {
      return new Builder();
    }

    public String getType() {
      return type;
    }

    public static final class Builder {
      public WebSearchTool build() {
        return new WebSearchTool();
      }
    }
  }

  /** Web page extraction tool; must be declared together with {@link WebSearchTool}. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static final class WebExtractorTool {
    private final String type = "web_extractor";

    public static Builder builder() {
      return new Builder();
    }

    public String getType() {
      return type;
    }

    public static final class Builder {
      public WebExtractorTool build() {
        return new WebExtractorTool();
      }
    }
  }

  /** Server-side Python code interpreter tool. */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static final class CodeInterpreterTool {
    private final String type = "code_interpreter";

    public static Builder builder() {
      return new Builder();
    }

    public String getType() {
      return type;
    }

    public static final class Builder {
      public CodeInterpreterTool build() {
        return new CodeInterpreterTool();
      }
    }
  }

  /** Text-to-image web search tool (searches images by text query). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static final class WebSearchImageTool {
    private final String type = "web_search_image";

    public static Builder builder() {
      return new Builder();
    }

    public String getType() {
      return type;
    }

    public static final class Builder {
      public WebSearchImageTool build() {
        return new WebSearchImageTool();
      }
    }
  }

  /** Image-to-image web search tool (searches by input image). */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public static final class ImageSearchTool {
    private final String type = "image_search";

    public static Builder builder() {
      return new Builder();
    }

    public String getType() {
      return type;
    }

    public static final class Builder {
      public ImageSearchTool build() {
        return new ImageSearchTool();
      }
    }
  }
}
