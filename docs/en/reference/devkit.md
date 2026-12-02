# Devkit

Java uses configuration and transport injection rather than a separate `devkit` package. Point the builder at a test endpoint or supply your own OkHttp client via {{ javadoc("ClientOptions", "ClientOptions.html") }}. Set request-level options via {{ javadoc("RequestOptions", "RequestOptions.html") }}.

See [local mock debugging](../guides/local-mock.md) for a loopback mock and [examples](../examples.md) for the Maven dry-run suite. For typed error fields and logging, see [errors and diagnosis](../guides/errors.md).
