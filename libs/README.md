# 构建依赖

内部依赖优先从 Maven Local 解析，缺失时回退到 Appletrain GitHub Packages。工作区 `build-all` 会按依赖顺序发布上游。编译使用 `org.agmas:star_rail_express:5.0.0:dev`、`com.habitrain.core:habitrain_core:2.1.2`、`com.kghua.doubletrain:western_cowboy:3.5.2`。CCA 6.1.3 由 Ladysnake Maven 提供。

本仓需 `wathe-1.3.2.jar` 和 `sre-lib-1.0.3.jar`。Gradle 依次查找 `-PappletrainSharedLibs=<dir>`、`APPLETRAIN_SHARED_LIBS`、`libs/`、`../../shared-libs/`。工作区默认由同步脚本填充 `shared-libs/`，请勿提交依赖 JAR。
