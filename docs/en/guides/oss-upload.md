# OSS Upload

`client.oss()` exposes the two-step OSS upload the multimodal services use internally: fetch a
short-lived policy certificate, multipart the local file to the upload host, and receive an
`oss://` reference that video/image/multimodal parameters accept in place of a public URL.

## Upload a local file

```java
String ref = client.oss().upload("qwen-vl-max", Paths.get("/data/cat.png"));
// ref = oss://<upload_dir>/cat.png — pass it to multimodal/video/image inputs
```

- `upload(model, file)` fetches a fresh certificate per call; `file` accepts `Path` or `String`.
- Validation runs before any network I/O: blank model, null/missing/unreadable file raise
  `IllegalArgumentException`.
- Uploads are not idempotent (`x-oss-forbid-overwrite`): the SDK never retries them.

## Reuse one certificate for several files

```java
OssUploader.Certificate cert = client.oss().certificate("qwen-vl-max");
String a = client.oss().uploadWithCertificate(cert, Paths.get("/data/a.png"));
String b = client.oss().uploadWithCertificate(cert, Paths.get("/data/b.png"));
```

Certificate validity is governed server-side; the SDK does not cache it.

## Async

`asyncClient.oss()` mirrors every method with `CompletableFuture` returns
(`certificate` / `upload` / `uploadWithCertificate`).

??? example "Full runnable example: OssUpload.java (auto-synced)"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/oss/OssUpload.java"
    ```