package com.alibaba.dashscope.agentstudio.sandbox.internal;

/** Daemon workers for SDK tasks that block on process or response streams. */
public final class SdkThreads {
    private SdkThreads() {}

    public static void startDaemon(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }
}
