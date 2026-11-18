package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.AgentHttp;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Submit further prompts on the same handle to continue the conversation. */
public final class SessionHandle {
    private final AgentHttp http;
    private final String id;
    private final String path;

    SessionHandle(AgentHttp http, String id) {
        this.http = http;
        this.id = id;
        path = "/sessions/" + PlatformHttp.id(id) + "/turns";
    }

    public String id() {
        return id;
    }

    /** Returns the first page of turns belonging to this session. */
    public AgentPage<AgentTurnInfo> listTurns() {
        return listTurns(AgentPage.DEFAULT_LIMIT, null);
    }

    public AgentPage<AgentTurnInfo> listTurns(int limit, String cursor) {
        return AgentPage.from(http.getPage(path, limit, cursor), AgentTurnInfo::from);
    }

    public TurnHandle submit(String text) {
        return submit(text, null);
    }

    public TurnHandle submit(String text, Duration deadline) {
        return submitWithFiles(text, Collections.emptyList(), deadline);
    }

    public TurnHandle submitWithFiles(String text, List<UploadedFile> files) {
        return submitWithFiles(text, files, null);
    }

    /**
     * References files by platform ID; the platform checks ownership and resolves their Sandbox
     * paths.
     */
    public TurnHandle submitWithFiles(String text, List<UploadedFile> files, Duration deadline) {
        Objects.requireNonNull(files, "files");
        if (files.size() > 16) {
            throw new IllegalArgumentException("A prompt can reference at most 16 files");
        }
        ObjectNode body = PlatformHttp.JSON.createObjectNode();
        body.putArray("input")
                .addObject()
                .put("type", "text")
                .put("text", PlatformHttp.required(text, "text"));
        if (!files.isEmpty()) {
            ArrayNode identifiers = body.putArray("attachment_ids");
            HashSet<String> unique = new HashSet<>();
            for (UploadedFile file : files) {
                if (file == null || !unique.add(file.id())) {
                    throw new IllegalArgumentException("files must contain unique uploaded files");
                }
                identifiers.add(file.id());
            }
        }
        if (deadline != null) {
            body.put("deadline_seconds", PlatformHttp.wholeSeconds(deadline, "deadline"));
        }
        JsonNode data = http.write("POST", path, body);
        return new TurnHandle(http, PlatformHttp.string(data, "turn_id"));
    }
}
