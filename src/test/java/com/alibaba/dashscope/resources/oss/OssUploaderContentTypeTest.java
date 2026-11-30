// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Content-type resolution for OSS uploads. The OS probe ({@code Files.probeContentType}) is
 * host-dependent: some MIME databases return the generic {@code application/octet-stream} for known
 * media extensions, which the multimodal-embedding service rejects with 400 "wrong content type".
 * The extension fallback table must therefore also apply when the probe returns the generic binary
 * type, not only when it returns null.
 */
class OssUploaderContentTypeTest {
  @Test
  void genericOctetStreamProbeFallsBackToExtensionTable() {
    assertEquals("audio/wav", OssUploader.resolveContentType("application/octet-stream", "v.wav"));
    assertEquals("audio/mp3", OssUploader.resolveContentType("application/octet-stream", "v.mp3"));
    assertEquals(
        "audio/flac", OssUploader.resolveContentType("application/octet-stream", "v.flac"));
    assertEquals("audio/mp4", OssUploader.resolveContentType("application/octet-stream", "v.m4a"));
    assertEquals("image/png", OssUploader.resolveContentType("application/octet-stream", "v.png"));
    assertEquals(
        "image/jpeg", OssUploader.resolveContentType("application/octet-stream", "v.jpeg"));
  }

  @Test
  void genericOctetStreamProbeWithUpperCaseExtensionStillResolves() {
    assertEquals("audio/wav", OssUploader.resolveContentType("application/octet-stream", "V.WAV"));
  }

  @Test
  void genericOctetStreamProbeWithUnknownExtensionStaysGeneric() {
    assertEquals(
        "application/octet-stream",
        OssUploader.resolveContentType("application/octet-stream", "data.bin"));
  }

  @Test
  void nullProbeUsesExtensionTable() {
    assertEquals("audio/wav", OssUploader.resolveContentType(null, "v.wav"));
    assertEquals("image/png", OssUploader.resolveContentType(null, "v.png"));
    assertEquals("application/octet-stream", OssUploader.resolveContentType(null, "data.bin"));
  }

  @Test
  void specificProbeResultIsKeptAsIs() {
    assertEquals("audio/wav", OssUploader.resolveContentType("audio/wav", "v.wav"));
    // Non-generic probe values pass through untouched, even alternative spellings.
    assertEquals("audio/x-wav", OssUploader.resolveContentType("audio/x-wav", "v.wav"));
    assertEquals("video/mp4", OssUploader.resolveContentType("video/mp4", "v.mp4"));
  }
}
