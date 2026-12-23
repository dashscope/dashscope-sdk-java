// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope;

import com.alibaba.dashscope.transport.ws.TaskChannel;
import com.alibaba.dashscope.transport.ws.WsConnection;
import java.lang.reflect.Field;

/** Test-only access to the real handle and physical socket behind an SDK audio lease. */
final class AudioTestChannels {
  private AudioTestChannels() {}

  static TaskChannel channel(Object session) throws Exception {
    return (TaskChannel) field(session, "channel");
  }

  static WsConnection physical(Object session) throws Exception {
    return physical(channel(session));
  }

  static WsConnection physical(TaskChannel lease) throws Exception {
    return (WsConnection) field(lease, "connection");
  }

  static Object handle(TaskChannel lease) throws Exception {
    return field(lease, "handle");
  }

  static Object field(Object target, String name) throws Exception {
    Field field = target.getClass().getDeclaredField(name);
    field.setAccessible(true);
    return field.get(target);
  }
}
