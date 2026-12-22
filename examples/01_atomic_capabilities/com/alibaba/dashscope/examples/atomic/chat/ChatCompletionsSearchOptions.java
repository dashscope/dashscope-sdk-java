// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.atomic.chat;

import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.types.common.ResponseStream;
import com.alibaba.dashscope.types.completions.ChatCompletionChunk;
import com.alibaba.dashscope.types.completions.ChatCompletionCreateParams;
import com.alibaba.dashscope.types.completions.Delta;
import com.alibaba.dashscope.types.completions.SearchInfo;
import com.alibaba.dashscope.types.messages.Message;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Web search with {@code search_options.prepend_search_result}: in streaming mode with {@code
 * enable_source=true}, the first data packet carries only the search sources ({@code search_info}),
 * then content packets follow. The options are a plain map passed through to the server as {@code
 * search_options}; whether they take effect depends on model support (e.g. qwen-plus).
 */
public final class ChatCompletionsSearchOptions {

  public static void main(String[] args) throws Exception {
    String model = System.getenv().getOrDefault("DASHSCOPE_MODEL", "qwen-plus");
    List<Message> messages =
        Arrays.asList(
            Message.system("You are a helpful assistant."), Message.user("今天杭州的天气怎么样？"));

    Map<String, Object> searchOptions = new HashMap<>();
    searchOptions.put("enable_source", true); // required for prepend_search_result
    searchOptions.put("prepend_search_result", true); // first packet = search sources only
    searchOptions.put("forced_search", true); // always search, regardless of the query
    searchOptions.put("enable_search_extension", true); // domain-specific search enhancement

    try (DashScopeClient client = ExampleSupport.client()) {
      try (ResponseStream<ChatCompletionChunk> stream =
          client
              .chat()
              .completions()
              .createStreaming(
                  ChatCompletionCreateParams.builder()
                      .model(model)
                      .messages(messages)
                      .enableSearch(true)
                      .searchOptions(searchOptions)
                      .build())) {
        for (ChatCompletionChunk chunk : stream) {
          SearchInfo searchInfo = chunk.getSearchInfo();
          if (searchInfo != null && searchInfo.getSearchResults() != null) {
            // The prepended first packet: search sources without model content.
            System.out.println("----- search sources (prepended packet) -----");
            for (SearchInfo.SearchResult source : searchInfo.getSearchResults()) {
              System.out.println(
                  "[" + source.getIndex() + "] " + source.getTitle() + " " + source.getUrl());
            }
            continue;
          }
          Delta delta = chunk.delta();
          if (delta != null && delta.getContent() != null) {
            System.out.print(delta.getContent());
            System.out.flush();
          }
        }
      }
      System.out.println();
    }
  }
}