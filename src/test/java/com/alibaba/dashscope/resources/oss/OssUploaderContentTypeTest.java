// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.oss;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Content-type resolution for OSS uploads. The OS probe ({@code Files.probeContentType}) is
 * host-dependent: Linux MIME databases return {@code audio/x-wav} for .wav and some return the
 * generic {@code application/octet-stream} for known media extensions, which the
 * multimodal-embedding service rejects with 400 "wrong content type". Known media extensions must
 * therefore always resolve to the canonical extension-table type, whatever the probe says.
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
    // Extensions outside the media table trust the probe untouched.
    assertEquals("video/mp4", OssUploader.resolveContentType("video/mp4", "v.mp4"));
    assertEquals("text/plain", OssUploader.resolveContentType("text/plain", "notes.txt"));
  }

  @Test
  void hostProbeVariantsForKnownMediaExtensionsNormalizeToCanonicalTypes() {
    // Regression for the Linux CI failure: the GIO MIME database probes .wav as audio/x-wav
    // (and .flac as audio/x-flac), so a probe-first policy leaks OS-dependent types onto the
    // wire. Known media extensions must always upload with the canonical table type.
    assertEquals("audio/wav", OssUploader.resolveContentType("audio/x-wav", "v.wav"));
    assertEquals("audio/wav", OssUploader.resolveContentType("audio/vnd.wave", "v.wav"));
    assertEquals("audio/flac", OssUploader.resolveContentType("audio/x-flac", "v.flac"));
    assertEquals("audio/mp3", OssUploader.resolveContentType("audio/mpeg", "v.mp3"));
    assertEquals("image/png", OssUploader.resolveContentType("image/x-png", "v.png"));
  }
}
