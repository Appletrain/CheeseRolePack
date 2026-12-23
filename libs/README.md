# 构建依赖

内部依赖优先从 Maven Local 解析，缺失时回退到 Appletrain GitHub Packages。工作区 `build-all` 会按依赖顺序发布上游。编译使用 SRE 的 `:api`、`:role-api` 和 Core 的 `:api`，版本见 `gradle.properties`。牛仔为可选运行时联动，服务端启动后按 ID 查询巨化。CCA 由 Ladysnake Maven 提供。

本仓需 `wathe-1.3.2.jar` 和 `sre-lib-1.0.3.jar`。Gradle 依次查找 `-PappletrainSharedLibs=<dir>`、`APPLETRAIN_SHARED_LIBS`、`libs/`、`../../shared-libs/`。工作区默认由同步脚本填充 `shared-libs/`，请勿提交依赖 JAR。
