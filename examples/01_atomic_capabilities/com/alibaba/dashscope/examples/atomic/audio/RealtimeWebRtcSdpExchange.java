// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.audio;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;

/**
 * Server-side WebRTC signaling for Qwen-Omni-Realtime: forward the browser's Offer SDP and hand the
 * Answer SDP back verbatim. The long-lived API key stays on this server; RTC connection setup and
 * media/DataChannel handling remain the client SDK's job.
 */
public final class RealtimeWebRtcSdpExchange {
  private static final String OFFER_SDP =
      "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n"
          + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\n";

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen3.8-omni-flash-realtime");
    try (DashScopeClient client = ExampleSupport.client()) {
      String answerSdp = client.audio().realtime().exchangeSdp(model, OFFER_SDP);
      System.out.println("Answer SDP (" + answerSdp.length() + " chars):");
      System.out.println(answerSdp);
    }
  }
}
