package com.alibaba.dashscope.agentstudio.sandbox.template;

/** 官方镜像的稳定名称；具体 URL 与版本由当前平台环境的官方目录解析。 */
public enum OfficialImage {
    CODE_INTERPRETER("code-interpreter-v1", false),
    BROWSER("browser", false),
    ALL_IN_ONE("all-in-one", false),
    DEEPSEEK_HARNESS("deepseek-harness", true),
    OPENCLAW("openclaw", true);

    private final String imageName;
    private final boolean supportsAgent;

    OfficialImage(String imageName, boolean supportsAgent) {
        this.imageName = imageName;
        this.supportsAgent = supportsAgent;
    }

    public String imageName() {
        return imageName;
    }

    /** 仅 DeepSeek Harness 与 OpenClaw 可通过 Agent 入口启动。 */
    public boolean supportsAgent() {
        return supportsAgent;
    }
}
