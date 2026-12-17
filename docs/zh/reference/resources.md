# 客户端资源

| 访问器 | 生成的 API | 指南 |
| --- | --- | --- |
| `multimodal()` | {{ javadoc("多模态", "resources/multimodal/package-summary.html") }} | [多模态](../guides/multimodal.md) |
| `embeddings()`、`rerank()` | {{ javadoc("向量化", "resources/embeddings/package-summary.html") }}、{{ javadoc("重排", "resources/rerank/package-summary.html") }} | [向量化与重排](../guides/embeddings-rerank.md) |
| `images()`、`videos()` | {{ javadoc("图像", "resources/images/package-summary.html") }}、{{ javadoc("视频", "resources/videos/package-summary.html") }}、{{ javadoc("任务", "resources/jobs/package-summary.html") }} | [图像与视频](../guides/images-videos.md) |
| `files()`、`models()`、`fineTunes()`、`deployments()` | {{ javadoc("文件", "resources/files/package-summary.html") }}、{{ javadoc("模型", "resources/models/package-summary.html") }}、{{ javadoc("微调", "resources/finetunes/package-summary.html") }}、{{ javadoc("部署", "resources/deployments/package-summary.html") }} | [文件与微调](../guides/files-finetunes.md) |
| `apps()`、`decision()` | {{ javadoc("应用", "resources/apps/package-summary.html") }}、{{ javadoc("决策", "resources/decision/package-summary.html") }} | [示例中心](../examples.md) |
| `tokenization()` | {{ javadoc("分词", "resources/tokenization/package-summary.html") }} | [分词器](../guides/tokenization.md) |

其他资源见[对话](chat.md)、[语音](audio.md)及 [AgentStudio](agentstudio.md)。

## 模型目录（`models()`）

- **服务端筛选**：`list(ModelsListParams)` 将全部 12 个筛选条件发送给网关
  （`name`/`model`/`language`/`contextWindow`/`serviceSite`/`provider`/`providers`/
  `inferenceProviders`/`capabilities`/`features`/`supports`/`deploymentMethods`/
  `deploymentPtuServiceTiers`；单数 `provider` 并入 `providers`）；`totalCount` 为筛选后的总数。旧版
  `list(pageNo, pageSize, provider, options)` 重载现在同样走服务端筛选。
- **翻页遍历**：`ModelList` 支持 `hasNextPage()`/`nextPage()`/`iterPages()`；
  `iter(params)` 惰性遍历所有页（默认页大小 100），`listAll(params)` 一次性收集。
- **可用性探测**：`isAvailable(model)` 仅回答客户端自身地域；传输/HTTP 错误会向上抛出，
  不会被读作「不可用」。
- **注入上下文**：每个返回的模型都携带 `servedRegion`（客户端地域）、`workspace`
  （生效工作空间）与 `serviceSite`（查询筛选回显；以 wire 值为准）。
- **只读子资源**：`models().limits()`（`QuotaList`/`ModelQuota`）与
  `models().permissions()`（`PermissionList`/`ModelPermission`），面向当前工作空间。
- **目录缓存**：成功的目录读取按客户端缓存 60 秒；传 `refresh=true` 强制走网络。
  注入 `httpClient` 或额外 `RequestOptions` 头时绕过缓存。
- **跨地域发现**：`RegionRouter`/`AsyncRegionRouter` 聚合显式提供的各地域客户端
  （需 `allowCrossRegion=true` 显式开启），回答 `models().availableRegions(model)`。
  仅做发现——不路由推理请求，无自动回退。
