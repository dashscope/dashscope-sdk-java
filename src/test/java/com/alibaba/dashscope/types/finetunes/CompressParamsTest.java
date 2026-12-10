// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.types.finetunes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.Test;

/** Local validation matrix for compress parameter builders (spec §2.2/§2.3). */
class CompressParamsTest {
  private static CompressJobCreateParams.Builder base() {
    return CompressJobCreateParams.builder().model("m").templateId("t");
  }

  @Test
  void createRequiresModelAndTemplateId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> CompressJobCreateParams.builder().templateId("t").build());
    assertThrows(
        IllegalArgumentException.class, () -> CompressJobCreateParams.builder().model("m").build());
  }

  @Test
  void jobNameLengthBoundary() {
    String fifty = String.join("", Collections.nCopies(50, "a"));
    assertEquals(fifty, base().jobName(fifty).build().getJobName());
    assertThrows(IllegalArgumentException.class, () -> base().jobName(fifty + "a").build());
  }

  @Test
  void jobDescriptionLengthBoundary() {
    String twoHundred = String.join("", Collections.nCopies(200, "a"));
    assertEquals(twoHundred, base().jobDescription(twoHundred).build().getJobDescription());
    assertThrows(
        IllegalArgumentException.class, () -> base().jobDescription(twoHundred + "a").build());
  }

  @Test
  void suffixAcceptsLowercaseDigitsUpToEight() {
    assertEquals("abc123", base().outputModelSuffix("abc123").build().getOutputModelSuffix());
    base().outputModelSuffix("a").build();
    base().outputModelSuffix("12345678").build();
  }

  @Test
  void suffixRejectsEmptyNineUppercaseAndDash() {
    for (String bad : Arrays.asList("", "abcdefghi", "ABC", "ab-cd", "ab_cd")) {
      assertThrows(
          IllegalArgumentException.class,
          () -> base().outputModelSuffix(bad).build(),
          "suffix=" + bad);
    }
  }

  @Test
  void singleCalibrationIdIsWrappedIntoList() {
    CompressJobCreateParams p = base().customCalibrationFileIds("file-1").build();
    assertEquals(Collections.singletonList("file-1"), p.getCustomCalibrationFileIds());
  }

  @Test
  void listParamsDefaultsAndNullFilters() {
    CompressJobListParams p = CompressJobListParams.builder().build();
    assertEquals(1, p.getPageNo());
    assertEquals(10, p.getPageSize());
    assertNull(p.getStatus());
    assertNull(p.getSortOrder());
  }

  @Test
  void listParamsToBuilderCopiesEverything() {
    CompressJobListParams p =
        CompressJobListParams.builder()
            .pageNo(3)
            .pageSize(20)
            .status("RUNNING")
            .model("m")
            .templateId("t")
            .quantSpec("int8")
            .quantMethod("gptq")
            .startTime("s")
            .endTime("e")
            .jobName("n")
            .jobId("j")
            .searchKey("sk")
            .selectKey("sel")
            .sortBy("create_time")
            .sortOrder("desc")
            .build();
    CompressJobListParams copy = p.toBuilder().pageNo(4).build();
    assertEquals(4, copy.getPageNo());
    assertEquals(20, copy.getPageSize());
    assertEquals("gptq", copy.getQuantMethod());
    assertEquals("desc", copy.getSortOrder());
  }
}
