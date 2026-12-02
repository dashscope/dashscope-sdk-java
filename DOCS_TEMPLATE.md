# DashScope SDK documentation template

Use this template for both the Python and Java sites. Keep the shared navigation,
reader tasks, and section order consistent. Write code, commands, behavior and
prerequisites for the actual SDK. A missing API is a documented difference, not
a reason to invent an equivalent. Keep existing public paths when relabeling
or moving pages in the menu. Every new reader-facing page ships in English and
Simplified Chinese with links to the same-language guides and reference.

| Menu | Shared page structure |
| --- | --- |
| Home | Explain what the SDK does; show version and minimum runtime; link Quickstart, Examples and API key; show capability highlights and a short usage flow. |
| Features | Use the same capability → SDK entry point → guide table: chat, multimodal, embeddings/rerank, media generation, audio/meetings, files/models/fine-tuning, AgentStudio, tokenization, apps/decision. Follow with sync/async, streaming, protocols, configuration, errors, local development, SDK-specific capabilities, and legacy compatibility. |
| Learn | Quickstart (prerequisites, install, configure, first request, streaming, async, errors, next steps) → Migration → Guides. Start Guides with Capability recipes (short calls by task and links to runnable source), then Chat and Streaming, Async Client, Multimodal, Embeddings and Rerank, Images and Videos, Audio, Files and Fine-tuning, AgentStudio, Tokenization, Local Mock Debugging, Errors and Diagnosis, Configuration. Put extra guides after the common group. |
| Reference | API Overview → Client & Configuration, Chat, Audio, Protocols and transport, Client Resources, AgentStudio, Types, Errors, Devkit, Legacy API. Describe the actual wire protocols and transports for each SDK. Put SDK-only APIs after shared categories. Link to generated signatures instead of duplicating them by hand. |
| Resources | Examples → Developer Guide → Help & Issues. The examples hub starts with offline and live run paths, then maps tasks to source and guides, then explains engineering, agent and scenario patterns. The developer guide covers setup, checks, and docs preview. |
| About | Project and links → License → Compatibility and versioning → Getting help. Add SDK-specific implementation details where useful. |
| Release Notes | Identify the version of the source used to build the docs, link published releases, show recent releases, then stable major-version highlights and legacy policy. Never label historical highlights with a floating version. |

## Topic guide template

1. **Choose the API:** state the task and how to select the right resource.
2. **Run a minimal workflow:** show a small code example or direct runnable
   command; list inputs, credentials and any cloud or hardware requirements.
3. **Explain the result and boundaries:** show what to read, how to handle
   failures or task IDs, and note sync-only or other SDK-specific behavior.
4. **Keep exploring:** link to the maintained example source and generated API
   reference. Embed existing source with checked snippets when useful.

Before merging: build both locales in strict mode; verify new example paths
and run offline smoke examples if their instructions changed. Change this
template and its peer copy together when the shared structure changes.
