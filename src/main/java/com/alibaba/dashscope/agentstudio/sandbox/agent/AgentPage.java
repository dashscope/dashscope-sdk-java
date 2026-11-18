package com.alibaba.dashscope.agentstudio.sandbox.agent;

import com.alibaba.dashscope.agentstudio.sandbox.internal.Java8;
import com.alibaba.dashscope.agentstudio.sandbox.internal.PlatformHttp;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** One page of resources, newest first. Pass nextCursor to the same list method to continue. */
public final class AgentPage<T> {
    static final int DEFAULT_LIMIT = 50;

    private final List<T> items;
    private final String nextCursor;

    @JsonCreator
    public AgentPage(
            @JsonProperty("items") List<T> items,
            @JsonProperty("nextCursor") String nextCursor) {
        this.items = Java8.immutableList(items);
        this.nextCursor = nextCursor;
    }

    @JsonProperty("items")
    public List<T> items() {
        return items;
    }

    @JsonProperty("nextCursor")
    public String nextCursor() {
        return nextCursor;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AgentPage)) {
            return false;
        }
        AgentPage<?> that = (AgentPage<?>) other;
        return Objects.equals(items, that.items)
                && Objects.equals(nextCursor, that.nextCursor);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hashCode(items);
        hash = 31 * hash + Objects.hashCode(nextCursor);
        return hash;
    }

    @Override
    public String toString() {
        return "AgentPage[items=" + items
                + ", nextCursor=" + nextCursor
                + ']';
    }

    static <T> AgentPage<T> from(JsonNode data, Function<JsonNode, T> read) {
        JsonNode items = data.path("items");
        if (!items.isArray()) {
            throw PlatformHttp.invalid("Missing response array items");
        }
        ArrayList<T> resources = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            resources.add(read.apply(item));
        }
        JsonNode cursor = data.path("next_cursor");
        return new AgentPage<>(
                resources,
                cursor.isMissingNode() || cursor.isNull()
                        ? null
                        : PlatformHttp.string(data, "next_cursor"));
    }
}
