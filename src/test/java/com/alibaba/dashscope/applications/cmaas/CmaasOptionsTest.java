// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.applications.cmaas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junitpioneer.jupiter.ClearEnvironmentVariable;
import org.junitpioneer.jupiter.ClearSystemProperty;
import org.junitpioneer.jupiter.SetEnvironmentVariable;
import org.junitpioneer.jupiter.SetSystemProperty;

@ClearEnvironmentVariable(key = "DASHSCOPE_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL")
@ClearEnvironmentVariable(key = "DASHSCOPE_WORKSPACE")
@ClearEnvironmentVariable(key = "DASHSCOPE_REGION")
@SetEnvironmentVariable(key = "DASHSCOPE_CONFIG", value = "target/cmaas-absent-config.toml")
@ClearSystemProperty(key = "dashscope.base.url")
@ClearSystemProperty(key = "dashscope.workspace")
@ClearSystemProperty(key = "dashscope.region")
class CmaasOptionsTest {
  @Test
  void defaultGateway() {
    assertEquals("https://dashscope.aliyuncs.com/api/v1/services", new Options().resolveEndpoint());
  }

  @Test
  void attestationFallbackDefaultsToStrictVerification() {
    assertFalse(new Options().isAllowAttestationFallback());
  }

  @Test
  @SetSystemProperty(key = "dashscope.base.url", value = "https://ignored.example/api/v1")
  void explicitEndpointWinsWithoutRewritingOrResolvingRegion() {
    String endpoint = "https://explicit.example/custom/?tag=a%2Fb#fragment";
    Options options =
        new Options()
            .setEndpoint(endpoint)
            .setBaseUrl("https://ignored.example/api/v1")
            .setWorkspace("ignored-workspace")
            .setRegion("invalid-region");
    assertEquals(endpoint, options.resolveEndpoint());
  }

  @Test
  @SetSystemProperty(key = "dashscope.base.url", value = "https://sys.example/api/v1")
  @SetEnvironmentVariable(key = "DASHSCOPE_BASE_URL", value = "https://env.example/api/v1")
  void explicitBaseUrlWins() {
    assertEquals(
        "https://builder.example/api/v1/services",
        new Options().setBaseUrl("https://builder.example/api/v1/").resolveEndpoint());
  }

  @Test
  @SetSystemProperty(key = "dashscope.base.url", value = "https://sys.example/api/v1")
  @SetEnvironmentVariable(key = "DASHSCOPE_BASE_URL", value = "https://env.example/api/v1")
  void systemBaseUrlWinsOverEnvironment() {
    assertEquals("https://sys.example/api/v1/services", new Options().resolveEndpoint());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_BASE_URL", value = "https://env.example/api/v1")
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL", value = "https://old.example/api/v1")
  void environmentBaseUrlWinsOverLegacyName() {
    assertEquals("https://env.example/api/v1/services", new Options().resolveEndpoint());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_HTTP_BASE_URL", value = "https://old.example/api/v1")
  void legacyEnvironmentNameIsResolvedByV3() {
    assertEquals("https://old.example/api/v1/services", new Options().resolveEndpoint());
  }

  @Test
  @SetEnvironmentVariable(key = "DASHSCOPE_WORKSPACE", value = "env-workspace")
  @SetEnvironmentVariable(key = "DASHSCOPE_REGION", value = "ap-southeast-1")
  void environmentWorkspaceAndRegion() {
    assertEquals(
        "https://env-workspace.ap-southeast-1.maas.aliyuncs.com/api/v1/services",
        new Options().resolveEndpoint());
  }

  @Test
  @SetSystemProperty(key = "dashscope.workspace", value = "sys-workspace")
  @SetSystemProperty(key = "dashscope.region", value = "cn-hongkong")
  @SetEnvironmentVariable(key = "DASHSCOPE_WORKSPACE", value = "env-workspace")
  @SetEnvironmentVariable(key = "DASHSCOPE_REGION", value = "ap-southeast-1")
  void explicitWorkspaceAndRegionWin() {
    assertEquals(
        "https://builder-workspace.cn-beijing.maas.aliyuncs.com/api/v1/services",
        new Options().setWorkspace("builder-workspace").setRegion("cn-beijing").resolveEndpoint());
  }

  @Test
  @SetSystemProperty(key = "dashscope.workspace", value = "sys-workspace")
  @SetSystemProperty(key = "dashscope.region", value = "cn-hongkong")
  @SetEnvironmentVariable(key = "DASHSCOPE_WORKSPACE", value = "env-workspace")
  @SetEnvironmentVariable(key = "DASHSCOPE_REGION", value = "ap-southeast-1")
  void systemWorkspaceAndRegionWinOverEnvironment() {
    assertEquals(
        "https://sys-workspace.cn-hongkong.maas.aliyuncs.com/api/v1/services",
        new Options().resolveEndpoint());
  }

  @Test
  void regionSelectsSharedGatewayWithoutWorkspace() {
    assertEquals(
        "https://dashscope-intl.aliyuncs.com/api/v1/services",
        new Options().setRegion("ap-southeast-1").resolveEndpoint());
  }

  @Test
  void servicesPrefixIsNotDuplicatedAndQueryIsPreserved() {
    for (String baseUrl :
        new String[] {
          "https://gateway.example/api/v1/?tag=a%2Fb#fragment",
          "https://gateway.example/api/v1/services/?tag=a%2Fb#fragment"
        }) {
      assertEquals(
          "https://gateway.example/api/v1/services?tag=a%2Fb#fragment",
          new Options().setBaseUrl(baseUrl).resolveEndpoint());
    }
  }

  @Test
  void queryAndFragmentEndingInSlashAreNotTrimmed() {
    for (String suffix : new String[] {"?token=abc/", "#fragment/", "?token=a%2Fb#fragment/"}) {
      assertEquals(
          "https://gateway.example/api/v1/services" + suffix,
          new Options().setBaseUrl("https://gateway.example/api/v1/" + suffix).resolveEndpoint());
    }
  }

  @Test
  void emptyEndpointUsesV3WithoutMutatingOptions() {
    Options options = new Options().setEndpoint("").setBaseUrl("https://gateway.example/api/v1");
    assertEquals("https://gateway.example/api/v1/services", options.resolveEndpoint());
    assertEquals("", options.getEndpoint());
    assertNull(options.getWorkspace());
  }

  @Test
  void invalidBaseUrlIsRejected() {
    for (String baseUrl : new String[] {"relative/path", "ftp://gateway.example/api/v1"}) {
      assertThrows(
          ValidationException.class, () -> new Options().setBaseUrl(baseUrl).resolveEndpoint());
    }
  }

  @Test
  void invalidRegionUsesV3Validation() {
    assertThrows(
        IllegalArgumentException.class, () -> new Options().setRegion("invalid").resolveEndpoint());
  }

  @Test
  void missingApiKeyStillFailsBeforeGatewayResolution() {
    assertThrows(ValidationException.class, () -> Client.create(new Options()));
    assertThrows(ValidationException.class, () -> CmaasEngine.create(new Options()));
  }
}
