# OSS 上传

`client.oss()` 公开多模态服务内部使用的两步 OSS 上传：取短时效 policy 凭证 → multipart 上传
本地文件到 upload host → 得到 `oss://` 引用，可替代公网 URL 传入视频/图像/多模态参数。

## 上传本地文件

```java
String ref = client.oss().upload("qwen-vl-max", Paths.get("/data/cat.png"));
// ref = oss://<upload_dir>/cat.png —— 传给多模态/视频/图像输入
```

- `upload(model, file)` 每次调用取新凭证；`file` 接受 `Path` 或 `String`。
- 校验先于任何网络 I/O：model 空白、文件 null/不存在/不可读抛 `IllegalArgumentException`。
- 上传非幂等（`x-oss-forbid-overwrite`）：SDK 不重试。

## 多文件复用同一凭证

```java
OssUploader.Certificate cert = client.oss().certificate("qwen-vl-max");
String a = client.oss().uploadWithCertificate(cert, Paths.get("/data/a.png"));
String b = client.oss().uploadWithCertificate(cert, Paths.get("/data/b.png"));
```

凭证有效期由服务端治理；SDK 不缓存。

## 异步

`asyncClient.oss()` 以 `CompletableFuture` 返回孪生全部方法
（`certificate` / `upload` / `uploadWithCertificate`）。

??? example "完整可运行示例：OssUpload.java（自动同步）"
    ```java
    --8<-- "examples/01_atomic_capabilities/com/alibaba/dashscope/examples/atomic/oss/OssUpload.java"
    ```