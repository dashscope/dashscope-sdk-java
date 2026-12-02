# API overview

The API reference is **generated automatically from source Javadoc** on every docs build
(`maven-javadoc-plugin` + Lombok delombok, so builder and getter members are included). It covers
every public package shipped in the jar — the 3.0 resources, types, transport, errors, config,
tokenization, AgentStudio, and the frozen `legacy_2x` facades.

{{ javadoc("Open the full Javadoc") }}

!!! note "Local preview"
    Run `bash docs/serve.sh` to generate the Javadoc bundle and serve the site locally; the
    reference is then available at `/api/` on the preview server too.

## API by capability

The links below group Java's generated Javadoc by the same tasks as the learning guides. For runnable code, start in the [examples hub](examples.md).

| Category | Start here |
| --- | --- |
| [Client & configuration](reference/client.md) | Client entry points, options and configuration |
| [Chat](reference/chat.md) | Completions and streaming |
| [Audio](reference/audio.md) | Speech services and session APIs |
| [Protocols and transport](reference/protocols.md) | Native chat, HTTP/SSE, and WebSocket |
| [Client resources](reference/resources.md) | Retrieval, generation, files and other services |
| [AgentStudio](reference/agentstudio.md) | Hosted agents, workflows and events |
| [Types](reference/types.md) | Messages, results and shared types |
| [Errors](reference/errors.md) and [devkit](reference/devkit.md) | Typed errors, mock debugging and engineering utilities |
| [Legacy API](legacy.md) | Frozen 2.x surface and migration paths |

## Entry points

Start with {{ javadoc("DashScopeClient", "DashScopeClient.html") }} or {{ javadoc("DashScopeAsyncClient", "DashScopeAsyncClient.html") }}. See [client & configuration](reference/client.md) for options.

## Requests & responses

See [types](reference/types.md) for request builders, response models and shared streams.

## Errors

See [errors](reference/errors.md) for the unchecked exception hierarchy.

## Resources & infrastructure

See [client resources](reference/resources.md) for service entry points. The generated {{ javadoc("transport package", "transport/package-summary.html") }} and {{ javadoc("local tokenizer", "tokenization/package-summary.html") }} cover lower-level APIs.
