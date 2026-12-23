# CheeseRolePack

StarRailExpress 的附加职业包（Fabric / Minecraft 1.21.1）。

## 角色接入

三份角色定义位于 `data/cheeserolepack/sre_roles/`。`RoleProvider` 在 `sre:role_bootstrap` 绑定角色行为，`CheeseAudioBootstrap` 在 `sre:role_client_bootstrap` 绑定房间内的疯狂模式状态。`better_gangster.json` 的 `voice_and_audio_rule` 决定需要静音的环境音。

## 依赖

| 依赖 | 版本 | 说明 |
|---|---|---|
| StarRailExpress | ≥ 5.1.0 | 角色 API v3 |
| sre_resource（`sre-lib`） | 1.0.3 | 资源库 |
| Fabric Loader | ≥ 0.18.2 | |
| Fabric API | 0.116.13+1.21.1 | |
| Cardinal Components API | 6.1.3 | SRE 的组件依赖 |
| habitrain_core | ≥ 2.2.0 | 角色行为与目标保护 |
| western_cowboy（可选） | ≥ 3.5.0 | 肥宅「巨化」修饰符 |

## 构建

```bash
./gradlew build --no-daemon
```

产物：`build/libs/CheeseRolePack-1.1.0.jar`

先在工作区根目录执行 `./sync.sh` 和 `./build-all.sh`。Windows PowerShell 使用 `.\sync.ps1` 和 `.\build-all.ps1`。内部依赖通过 Maven 解析，第三方文件见 [依赖说明](libs/README.md)。 构建时同步发布包到工作区 `dist/`。

## 开发环境运行

```bash
./gradlew runClient --no-daemon
```

需要 `runtime_mods/` 里有 SRE 的整套运行期前置（cloth-config、
simple-voice-chat、architectury、exposure、ratatouille、veil、midnightlib、
ForgeConfigAPIPort、datasync 等），详见 `runtime_mods/README.md`。

