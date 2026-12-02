# Errors

{{ javadoc("DashScopeException", "errors/DashScopeException.html") }} is the unchecked base class for the 3.x client. Use the {{ javadoc("errors package", "errors/package-summary.html") }} to find typed authentication, rate limit, timeout, transport, and SDK exceptions.

For `CompletableFuture` calls, inspect the cause of `CompletionException`. For recovery and diagnostics, see [errors and diagnosis](../guides/errors.md).
