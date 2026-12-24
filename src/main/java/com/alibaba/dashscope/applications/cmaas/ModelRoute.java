/*
 * Copyright (c) 2026 Alibaba Group and its affiliates
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.dashscope.applications.cmaas;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** DashScope model routing (port of {@code sdk/routes.go}). */
final class ModelRoute {

  public static final String TASK_GROUP_AIGC = "aigc";
  public static final String TASK_TEXT_GENERATION = "text-generation";
  public static final String TASK_MULTIMODAL_GENERATION = "multimodal-generation";
  public static final String FUNCTION_GENERATION = "generation";

  private static final List<String[]> MODEL_PREFIX_ROUTES =
      Arrays.asList(
          // Text generation
          new String[] {"qwen3-max", TASK_TEXT_GENERATION},
          new String[] {"qwen3.7-max", TASK_TEXT_GENERATION},
          new String[] {"glm-5.1", TASK_TEXT_GENERATION},
          new String[] {"glm-5.2", TASK_TEXT_GENERATION},
          new String[] {"glm-5.3", TASK_TEXT_GENERATION},
          new String[] {"deepseek-v3", TASK_TEXT_GENERATION},
          new String[] {"deepseek-v3.2", TASK_TEXT_GENERATION},
          new String[] {"deepseek-v4-pro", TASK_TEXT_GENERATION},
          new String[] {"deepseek-v4-flash", TASK_TEXT_GENERATION},
          // Multimodal generation
          new String[] {"qwen3.5", TASK_MULTIMODAL_GENERATION},
          new String[] {"qwen3.6", TASK_MULTIMODAL_GENERATION},
          new String[] {"qwen3.7", TASK_MULTIMODAL_GENERATION},
          new String[] {"kimi-k2.6", TASK_MULTIMODAL_GENERATION},
          new String[] {"minimax-m2.5", TASK_MULTIMODAL_GENERATION},
          new String[] {"glm-5.3-flash", TASK_MULTIMODAL_GENERATION},
          new String[] {"deepseek-v4.1-flash", TASK_MULTIMODAL_GENERATION});

  private final String taskGroup;
  private final String task;
  private final String function;

  public ModelRoute(String taskGroup, String task, String function) {
    this.taskGroup = taskGroup;
    this.task = task;
    this.function = function;
  }

  public String getTaskGroup() {
    return taskGroup;
  }

  public String getTask() {
    return task;
  }

  public String getFunction() {
    return function;
  }

  /**
   * Returns the DashScope routing tuple for the given model name. Matching is case-insensitive and
   * longest-substring-wins; unknown models fall back to text-generation.
   */
  public static ModelRoute routeForModel(String model) {
    String lower = model == null ? "" : model.toLowerCase(Locale.ROOT);
    String bestTask = TASK_TEXT_GENERATION;
    int bestLength = -1;
    for (String[] route : MODEL_PREFIX_ROUTES) {
      if (route[0].length() > bestLength && lower.contains(route[0])) {
        bestTask = route[1];
        bestLength = route[0].length();
      }
    }
    return new ModelRoute(TASK_GROUP_AIGC, bestTask, FUNCTION_GENERATION);
  }

  /**
   * Builds the HTTP inference endpoint for a route from the gateway base endpoint. The route path
   * is appended to the endpoint's existing path while preserving any query string and fragment
   * (mirrors Go's {@code httpEndpointForRoute}).
   */
  public static String httpEndpointForRoute(String endpoint, ModelRoute route) {
    URI uri;
    try {
      uri = new URI(endpoint);
    } catch (URISyntaxException e) {
      throw new ValidationException(
          "HTTP endpoint must be an absolute HTTP(S) URL, got \"" + endpoint + "\"");
    }
    String scheme = uri.getScheme();
    if (scheme == null
        || uri.getHost() == null
        || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
      throw new ValidationException(
          "HTTP endpoint must be an absolute HTTP(S) URL, got \"" + endpoint + "\"");
    }

    String escapedPath = uri.getRawPath() == null ? "" : uri.getRawPath();
    while (escapedPath.endsWith("/")) {
      escapedPath = escapedPath.substring(0, escapedPath.length() - 1);
    }
    String rawPath =
        escapedPath
            + "/"
            + route.getTaskGroup()
            + "/"
            + route.getTask()
            + "/"
            + route.getFunction();

    StringBuilder out = new StringBuilder();
    out.append(scheme.toLowerCase(Locale.ROOT)).append("://").append(uri.getRawAuthority());
    out.append(rawPath);
    if (uri.getRawQuery() != null) {
      out.append('?').append(uri.getRawQuery());
    }
    if (uri.getRawFragment() != null) {
      out.append('#').append(uri.getRawFragment());
    }
    return out.toString();
  }

  public static boolean isHttpEndpoint(String endpoint) {
    return endpoint != null && (endpoint.startsWith("http://") || endpoint.startsWith("https://"));
  }
}
