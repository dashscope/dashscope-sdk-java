// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.resources.audio;

import java.util.concurrent.Executor;

/**
 * Async {@code audio} resource group: asr batch transcription and tts-next generation ride the
 * async client; ws duplex surfaces (recognize/tts) stay sync-only. Realtime exposes only the
 * stateless SDP exchange helper.
 */
public final class AudioAsyncService {
  private final AsrAsyncService asr;
  private final AudioGenerationAsyncService generation;
  private final RealtimeAsyncService realtime;

  public AudioAsyncService(AudioService sync, Executor executor) {
    this.asr = new AsrAsyncService(sync.asr(), executor);
    this.generation = new AudioGenerationAsyncService(sync.generation(), executor);
    this.realtime = new RealtimeAsyncService(sync.realtime(), executor);
  }

  public AsrAsyncService asr() {
    return asr;
  }

  public AudioGenerationAsyncService generation() {
    return generation;
  }

  public RealtimeAsyncService realtime() {
    return realtime;
  }
}
