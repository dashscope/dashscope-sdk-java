// Copyright (c) Alibaba, Inc. and its affiliates.
package com.alibaba.dashscope.examples.scenarios.triage;

import com.alibaba.dashscope.ClientOptions;
import com.alibaba.dashscope.DashScopeClient;
import com.alibaba.dashscope.examples.ExampleSupport;
import com.alibaba.dashscope.resources.batches.BatchesService;
import com.alibaba.dashscope.types.batches.Batch;
import com.alibaba.dashscope.types.batches.BatchCreateParams;
import com.alibaba.dashscope.types.batches.BatchFileUploadParams;
import com.alibaba.dashscope.types.batches.FileContent;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Route synthetic support tickets in bulk, with a manual queue for suspect results. */
public final class BatchTicketTriageHarness {
  private static final ObjectMapper JSON =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final String ENDPOINT = "/v1/chat/completions";
  private static final Set<String> QUEUES =
      new HashSet<>(Arrays.asList("billing", "account", "technical"));

  private BatchTicketTriageHarness() {}

  public static void main(String[] args) throws IOException {
    Map<String, String> tickets = new LinkedHashMap<>();
    tickets.put("ticket-101", "Charged twice for the same invoice.");
    tickets.put("ticket-102", "I can no longer sign in to my account.");
    tickets.put("ticket-103", "The dashboard consistently returns a 500 error.");
    tickets.put("ticket-104", "Can somebody help with this?");
    tickets.put("ticket-105", "Where can I download my receipt?");

    Map<String, String> routes = new LinkedHashMap<>();
    if (args.length == 0) {
      // Completion order is unrelated to input order. Ticket 104 has no result at all.
      String output =
          String.join(
              "\n",
              result("ticket-102", "account"),
              result("ticket-105", "not-a-queue"),
              result("ticket-101", "billing"));
      String errors =
          "{\"custom_id\":\"ticket-103\",\"response\":null,\"error\":{\"code\":\"timeout\"}}";
      merge(output, tickets.keySet(), routes);
      merge(errors, tickets.keySet(), routes);
    } else if ((args.length == 1 && "--submit".equals(args[0]))
        || (args.length == 2 && "--resume".equals(args[0]))) {
      try (DashScopeClient client = ExampleSupport.client()) {
        BatchesService batches = client.batches();
        String id = args.length == 1 ? submit(batches, tickets) : args[1];
        System.out.println("Batch ID: " + id + " (resume with --resume " + id + ")");
        Batch done;
        try (DashScopeClient watcher =
            client.withOptions(ClientOptions.builder().raiseOnError(false).build())) {
          done = watcher.batches().wait(id, Duration.ofMinutes(2));
        }
        if (done.isError()) {
          throw new IllegalStateException("Could not poll batch " + id + ": " + done.getCode());
        }
        // A cancelled or expired batch can still have artifacts for work that already completed.
        System.out.println("Batch status: " + done.getStatus());
        merge(text(batches.downloadOutput(done)), tickets.keySet(), routes);
        merge(text(batches.downloadError(done)), tickets.keySet(), routes);
      }
    } else {
      throw new IllegalArgumentException(
          "Usage: BatchTicketTriageHarness [--submit | --resume <batch-id>]");
    }

    // Reconstruct in input order; never match by JSONL line position or blindly trust model text.
    for (String id : tickets.keySet()) {
      System.out.println(id + " -> " + routes.getOrDefault(id, "manual_review (missing result)"));
    }
  }

  private static String submit(BatchesService batches, Map<String, String> tickets)
      throws IOException {
    List<String> rows = new ArrayList<>();
    for (Map.Entry<String, String> ticket : tickets.entrySet()) {
      ObjectNode row = JSON.createObjectNode();
      row.put("custom_id", ticket.getKey()).put("method", "POST").put("url", ENDPOINT);
      ArrayNode messages = row.putObject("body").put("model", "qwen-plus").putArray("messages");
      messages
          .addObject()
          .put("role", "system")
          .put(
              "content",
              "Classify the ticket as billing, account, or technical. Return only the queue.");
      messages.addObject().put("role", "user").put("content", ticket.getValue());
      rows.add(JSON.writeValueAsString(row));
    }
    Path input = Files.createTempFile("dashscope-triage-", ".jsonl");
    try {
      Files.write(input, rows, StandardCharsets.UTF_8);
      batches.validateInput(input, ENDPOINT);
      String fileId =
          batches.files().upload(BatchFileUploadParams.builder().filePath(input).build()).fileId();
      System.out.println("Input file ID: " + fileId);
      // Create is not idempotent. If its outcome is unknown, look up jobs by input file ID before
      // submitting again. Persist both IDs and the input manifest in a real integration.
      return batches
          .create(BatchCreateParams.builder().inputFileId(fileId).endpoint(ENDPOINT).build())
          .getId();
    } finally {
      Files.deleteIfExists(input);
    }
  }

  private static String text(FileContent content) {
    if (content == null) {
      return ""; // No artifact was produced for this side of the job.
    }
    if (content.isError()) {
      throw new IllegalStateException("Could not download batch artifact: " + content.getCode());
    }
    return content.text();
  }

  private static void merge(String jsonl, Set<String> expected, Map<String, String> routes)
      throws IOException {
    try (BufferedReader reader = new BufferedReader(new StringReader(jsonl))) {
      for (String line; (line = reader.readLine()) != null; ) {
        if (line.trim().isEmpty()) {
          continue;
        }
        JsonNode row = JSON.readTree(line);
        String id = row.path("custom_id").asText();
        if (!expected.contains(id)) {
          throw new IllegalStateException("Unknown or missing custom_id in batch artifacts");
        }
        if (routes.containsKey(id)) {
          throw new IllegalStateException("Repeated custom_id in batch artifacts: " + id);
        }
        JsonNode response = row.path("response");
        int status = response.path("status_code").asInt();
        if (row.hasNonNull("error") || status < 200 || status >= 300) {
          routes.put(id, "manual_review (request failed)");
          continue;
        }
        JsonNode message = response.path("body").path("choices").path(0).path("message");
        String queue = message.path("content").asText().trim().toLowerCase(Locale.ROOT);
        routes.put(id, QUEUES.contains(queue) ? queue : "manual_review (invalid queue)");
      }
    }
  }

  private static String result(String id, String queue) {
    return "{\"custom_id\":\""
        + id
        + "\",\"error\":null,\"response\":{\"status_code\":200,"
        + "\"body\":{\"choices\":[{\"message\":{\"content\":\""
        + queue
        + "\"}}]}}}";
  }
}
