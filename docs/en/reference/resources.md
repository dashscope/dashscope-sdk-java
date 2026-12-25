# Client resources

| Accessor | Generated API | Guide |
| --- | --- | --- |
| `multimodal()` | {{ javadoc("Multimodal", "resources/multimodal/package-summary.html") }} | [Multimodal](../guides/multimodal.md) |
| `embeddings()`, `rerank()` | {{ javadoc("Embeddings", "resources/embeddings/package-summary.html") }}, {{ javadoc("rerank", "resources/rerank/package-summary.html") }} | [Embeddings and rerank](../guides/embeddings-rerank.md) |
| `images()`, `videos()` | {{ javadoc("Images", "resources/images/package-summary.html") }}, {{ javadoc("videos", "resources/videos/package-summary.html") }}, {{ javadoc("jobs", "resources/jobs/package-summary.html") }} | [Images and videos](../guides/images-videos.md) |
| `files()`, `models()`, `fineTunes()`, `deployments()` | {{ javadoc("Files", "resources/files/package-summary.html") }}, {{ javadoc("models", "resources/models/package-summary.html") }}, {{ javadoc("fine-tuning", "resources/finetunes/package-summary.html") }}, {{ javadoc("deployments", "resources/deployments/package-summary.html") }} | [Files and fine-tuning](../guides/files-finetunes.md) |
| `apps()`, `decision()` | {{ javadoc("Apps", "resources/apps/package-summary.html") }}, {{ javadoc("decision", "resources/decision/package-summary.html") }} | [Examples](../examples.md) |
| `tokenization()` | {{ javadoc("Tokenization", "resources/tokenization/package-summary.html") }} | [Tokenization](../guides/tokenization.md) |

For chat, audio, and managed agents, see [chat](chat.md), [audio](audio.md), and [AgentStudio](agentstudio.md).

## Model catalog (`models()`)

- **Server-side filtering**: `list(ModelsListParams)` sends all 12 filters to the gateway
  (`name`/`model`/`language`/`contextWindow`/`serviceSite`/`provider`/`providers`/
  `inferenceProviders`/`capabilities`/`features`/`supports`/`deploymentMethods`/
  `deploymentPtuServiceTiers`; singular `provider` merges into `providers`); `totalCount` is the
  filtered total. The legacy
  `list(pageNo, pageSize, provider, options)` overload now filters server-side too.
- **Traversal**: `ModelList` supports `hasNextPage()`/`nextPage()`/`iterPages()`;
  `iter(params)` walks every page lazily (default page size 100), `listAll(params)` collects eagerly.
- **Availability**: `isAvailable(model)` answers for the client's own region only; transport/HTTP
  errors propagate instead of reading as "unavailable".
- **Injected context**: every returned model carries `servedRegion` (client region), `workspace`
  (effective workspace) and `serviceSite` (query filter echo; wire values win).
- **Read-only sub-resources**: `models().limits()` (`QuotaList`/`ModelQuota`) and
  `models().permissions()` (`PermissionList`/`ModelPermission`) for the current workspace.
- **Catalog cache**: successful catalog reads are cached per client for 60 s; pass `refresh=true`
  to force a network read. Injected `httpClient` or extra `RequestOptions` headers bypass the cache.
- **Cross-region discovery**: `RegionRouter`/`AsyncRegionRouter` aggregate explicit per-region
  clients (`allowCrossRegion=true` opt-in) and answer `models().availableRegions(model)`.
  Discovery only — no inference routing, no automatic fallback.
