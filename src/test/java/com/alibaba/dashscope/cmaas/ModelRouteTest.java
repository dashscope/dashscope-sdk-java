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

package com.alibaba.dashscope.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Verifies endpoint construction and model routing (port of {@code sdk/routes.go}). */
public class ModelRouteTest {

  private static final ModelRoute TEXT_GEN =
      new ModelRoute(
          ModelRoute.TASK_GROUP_AIGC,
          ModelRoute.TASK_TEXT_GENERATION,
          ModelRoute.FUNCTION_GENERATION);

  @Test
  public void appendsRoutePathPreservingQueryAndFragment() {
    assertEquals(
        "https://host/base/aigc/text-generation/generation?x=1",
        ModelRoute.httpEndpointForRoute("https://host/base?x=1", TEXT_GEN));
    assertEquals(
        "https://host/aigc/text-generation/generation#frag",
        ModelRoute.httpEndpointForRoute("https://host#frag", TEXT_GEN));
  }

  @Test
  public void trimsTrailingSlashOnBasePath() {
    assertEquals(
        "https://host/base/aigc/text-generation/generation",
        ModelRoute.httpEndpointForRoute("https://host/base/", TEXT_GEN));
  }

  @Test
  public void acceptsUppercaseScheme() {
    assertEquals(
        "https://host/aigc/text-generation/generation",
        ModelRoute.httpEndpointForRoute("HTTPS://host", TEXT_GEN));
  }

  @Test
  public void routesGlm53AndDeepSeekV41Flash() {
    // glm-5.3 stays on text-generation; glm-5.3-flash wins by longest match.
    assertTask(ModelRoute.TASK_TEXT_GENERATION, "glm-5.3");
    assertTask(ModelRoute.TASK_TEXT_GENERATION, "cmaas-glm-5.3");
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "glm-5.3-flash");
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "cmaas-glm-5.3-flash-001");
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "GLM-5.3-Flash");

    // deepseek-v4.1-flash is multimodal; bare/pro variants still fall back to text.
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "deepseek-v4.1-flash");
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "cmaas-deepseek-v4.1-flash-001");
    assertTask(ModelRoute.TASK_MULTIMODAL_GENERATION, "DeepSeek-V4.1-Flash");
    assertTask(ModelRoute.TASK_TEXT_GENERATION, "deepseek-v4.1");
    assertTask(ModelRoute.TASK_TEXT_GENERATION, "cmaas-deepseek-v4.1-pro");
    assertTask(ModelRoute.TASK_TEXT_GENERATION, "deepseek-v4-flash");
  }

  @Test
  public void buildsEndpointsForNewRoutes() {
    String endpoint = "https://dashscope.aliyuncs.com/api/v1/services";
    assertEquals(
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation",
        ModelRoute.httpEndpointForRoute(endpoint, ModelRoute.routeForModel("cmaas-glm-5.3")));
    assertEquals(
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
        ModelRoute.httpEndpointForRoute(
            endpoint, ModelRoute.routeForModel("cmaas-glm-5.3-flash")));
    assertEquals(
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation",
        ModelRoute.httpEndpointForRoute(
            endpoint, ModelRoute.routeForModel("cmaas-deepseek-v4.1-flash")));
  }

  @Test
  public void routingIsLocaleIndependent() {
    Locale original = Locale.getDefault();
    try {
      // Turkish dotless-i must not break matching of ASCII model names.
      Locale.setDefault(new Locale("tr", "TR"));
      ModelRoute route = ModelRoute.routeForModel("MINIMAX-M2.5");
      assertEquals(ModelRoute.TASK_MULTIMODAL_GENERATION, route.getTask());
    } finally {
      Locale.setDefault(original);
    }
  }

  private static void assertTask(String expectedTask, String model) {
    assertEquals(expectedTask, ModelRoute.routeForModel(model).getTask(), model);
  }
}
