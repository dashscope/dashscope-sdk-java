# Developer guide

## Set up a checkout

Use Maven and JDK 8+ for SDK development. The SDK targets Java 8; on newer JDKs the build validates the Java 8 API surface. Use JDK 17 for full Javadoc generation.

## Format and test

```bash
bash lint.sh              # applies google-java-format to SDK and test sources
mvn clean test
mvn install -DskipTests -Dgpg.skip=true -Dmaven.javadoc.skip=true
mvn -f examples/pom.xml clean test
```

The full SDK suite includes Qwen tokenizer tests. To run them offline, provision the vocabulary before `mvn clean test` and point `DASHSCOPE_QWEN_VOCAB` at it. See [tokenization](guides/tokenization.md).

Install the SDK from the same checkout before testing the separately built examples. See [examples](examples.md) for individual commands and dry-run boundaries.

## Type granularity

File granularity for `types.*` data classes follows these rules (applies to new modules from v3.1 on):

- Subordinate data classes consumed by a single host only (usage details, content parts, error bodies) are nested as `public static` classes of that host, e.g. `ResponseUsage.InputTokensDetails`, `StoredResponse.Error`, `ConversationItem.ContentPart`.
- Types consumed by multiple services or packages stay in their own top-level files, e.g. `CursorListParams`; parameter classes always carry a nested `Builder`.
- Parameterless marker tools are grouped in a container class, e.g. `ResponseTools.WebSearchTool`.
- Released packages are frozen: types shipped in v3.0.0 (e.g. `types.models.Model`, `types.models.ModelList`) keep their top-level form and are not retrofitted with nesting, to avoid breaking existing users' import paths; types first added in v3.1 follow the nesting rules above even inside those packages. The two granularity styles coexisting is an intentional release boundary, not an oversight.

## Preview the docs

```bash
python3 -m venv .venv-docs
source .venv-docs/bin/activate
python -m pip install -r requirements-doc.txt
python -m mkdocs build --strict
JDK17=/path/to/jdk17 bash docs/serve.sh  # preview with generated Javadoc
```

Update English and Simplified Chinese together. See the [maintenance guide](https://github.com/dashscope/dashscope-sdk-java/blob/main/docs/README.md) and [shared site template](https://github.com/dashscope/dashscope-sdk-java/blob/main/DOCS_TEMPLATE.md).
