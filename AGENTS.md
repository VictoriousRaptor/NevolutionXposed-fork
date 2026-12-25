# NevolutionXposed — 项目指南与默认要求

## 仓库简介

- **项目定位**：基于现代 **libxposed API 102** 的单模块 Android Xposed 模块（`namespace` / 包名：`com.oasisfeng.nevo.xposed`），为微信（`com.tencent.mm`）提供通知栏直接回复与通知展示增强。项目仅提供现代 API 102 入口，不再兼容 legacy Xposed API 或 EdXposed。
- **固定作用域与入口**：
  - 模块元数据位于 `src/main/resources/META-INF/xposed/`：
    - `module.prop`：`minApiVersion=102`、`targetApiVersion=102`、`staticScope=true`、`exceptionMode=protective`、`autoHotReload=false`
    - `scope.list`：`com.android.systemui`、`com.tencent.mm`
    - `java_init.list`：`com.oasisfeng.nevo.xposed.MainHook`
- **SDK 与版本基线**：`minSdk 30`、`targetSdk 34`、`compileSdk 37`（minor 2）；模块版本号与 `versionCode` 以 `build.gradle` 为准（当前为 `3.11.0` / `versionCode 29`）。
- **核心能力**：
  - 通知栏直接回复：原生 `PendingIntent` 优先，辅以车载模式门禁绕过（`WeChatReplyRuntime` / `WeChatReplyProfile`，覆盖 `MMAutoMessageReplyReceiver`、`RemoteInput` 辅助方法与三个门禁方法）及合成回复兜底；提交即结束当前会话轮次，并执行本地 UI 确认与本人回复回显。
  - 会话历史与已读/撤回联动：统一文字与媒体占位历史、基于稳定服务端消息 ID 的重复发布去重、撤回历史裁剪，以及受精确版本门禁限制的独立原生已读 observer（`WeChatReadEvents`）。
  - 媒体与展示增强：图片预览与普通大图下载、语音自动转写、Unicode Emoji 保留、通知 Markdown 样式恢复、通知外观与原头像/角标优化。
  - 聊天与输入增强（独立开关）：物理键盘回车交由输入法处理（`WeChatKeyboardHooks`）、微信 8.0.80 ClawBot 转发入口恢复及附发摘要抑制/正文保留（`WeChatClawBotForward`、`WeChatClawBotSummary`）。
  - 配置同步与启动门禁：设置界面通过 `XposedService` 与 `RemotePreferences`（`RemotePreferenceStore`）同步至被注入进程；各进程启动时按 `RemotePreferenceStore.StartupFlags` 跳过关闭功能的类查找、ART `deoptimize` 与 hook 安装，修改设置或模块状态后需重启对应目标进程生效。

## 目录与代码结构

- `src/main/java/com/oasisfeng/nevo/xposed/`：API 102 模块入口（`MainHook`）、模块应用与设置界面（`ModuleApplication`、`MainActivity`、`MainPreference`、`RemotePreferenceStore`）、SystemUI 通知移除联动（`NotificationRemovalHooks`、`NotificationRemovalRead`）。
- `src/main/java/com/oasisfeng/nevo/xposed/compat/`：内部兼容适配层（`XposedBridge`、`XposedHelpers`、`XC_MethodHook`），将原有 before/after 回调语义转接为 API 102 `hook(...).setExceptionMode(PROTECTIVE).intercept(...)`。
- `src/main/java/com/oasisfeng/nevo/sdk/`：通知装饰器抽象与基础支持（`NevoDecoratorService`、`NotificationArchive`、`Decorating`）。
- `src/main/java/com/oasisfeng/nevo/decorators/wechat/`：微信通知核心逻辑（`WeChatDecorator`、`ConversationManager`、`ConversationRound`、`MessagingBuilder`、`WeChatReflect`）及各独立功能画像/hook（回复 `WeChatReplyRuntime`/`WeChatReplyProfile`、图片 `WeChatImageProfile`/`WeChatImageEvents`/`WeChatImageDownloader`、撤回 `WeChatRecallEvents`、已读 `WeChatReadEvents`、语音 `WeChatVoiceAdapter`、头像 `WeChatAvatar`、Emoji `WeChatEmojiHooks`、Markdown `NotificationMarkdownHooks`、外观 `NotificationAppearanceHooks`、键盘 `WeChatKeyboardHooks`、ClawBot 转发 `WeChatClawBotForward`/`WeChatClawBotSummary`、版本选择与缓存 `WeChatProfileSelector` 及其 `sharedPreferencesCache`）。
- `src/main/resources/META-INF/xposed/`：libxposed API 102 模块元数据（`module.prop`、`scope.list`、`java_init.list`）。
- `src/debug/`：Debug 专用测试清单与夹具资源；`build.gradle` 将 `src/androidTest/java` 合入 `debug` sourceSet，以便在同包名下运行自测 runner（`MessageIdentityInstrumentation`）。
- `src/test/`：主机 JVM 单元测试（JUnit 4 + Robolectric 4.14.1）。
- `src/androidTest/`：纯框架 instrumentation 回归与真机已安装微信描述符校验（`MessageIdentityInstrumentation`、`WeChatDescriptorChecks`）。
- `tools/`：只读设备信息采集与微信画像生成/校验 PowerShell 脚本（`collect-device-info.ps1`、`wechat-profile-proposal.ps1`、`test-wechat-profile-proposal.ps1`）。
- `docs/`：各版本反编译核对记录、CI/发布说明及专题设计文档。
- `.debug-artifacts/`（Git 忽略）：本地 release 签名密钥、反编译产物、真机日志、测试 APK 与回滚材料。

## 开发环境、构建与测试

- **工具链要求**：JDK 17、Android SDK Platform 37.2（`platforms;android-37.2`）、Android SDK Build Tools 36.0.0、Android Gradle Plugin 9.1.1、Gradle 9.3.1（Wrapper 带 SHA-256 校验）。
- **常用 PowerShell 命令**：
  - 需要将 Gradle 缓存隔离在仓库内时，可先执行：`$env:GRADLE_USER_HOME = Join-Path $PWD '.gradle'`
  - 默认完整校验构建（单测 + Debug APK + androidTest APK）：
    `.\gradlew.bat -PrequireReleaseSigning=true testDebugUnitTest assembleDebug assembleDebugAndroidTest --console=plain`（离线依赖齐全时可追加 `--offline`）
  - 仅运行主机 JVM 单元测试：
    `.\gradlew.bat testDebugUnitTest --console=plain`（单类或单测可追加 `--tests '<完全限定类名>'`）
  - Release APK 构建：
    `.\gradlew.bat -PrequireReleaseSigning=true assembleRelease --console=plain`
  - 可选图片诊断开关：Debug 构建可追加 `-PimageDiagnostics=true` 开启最多 120 秒文件探针（默认关闭，Release 始终关闭）。
  - 画像生成脚本自检：`.\tools\test-wechat-profile-proposal.ps1`
  - 只读设备信息采集：`.\tools\collect-device-info.ps1`（支持 `-Decompile`、`-ProbeProfile`、`-RunTests`，输出写入 `.debug-artifacts/device/<timestamp>/`，不修改设备状态）
- **产物输出路径**：
  - Debug APK：`build/outputs/apk/debug/NevolutionXposed-debug.apk`
  - Instrumentation 测试 APK：`build/outputs/apk/androidTest/debug/`
  - Release APK：`build/outputs/apk/release/`
- **CI 与发布流程**（`.github/workflows/android.yml`）：
  - PR 触发 `build` 任务，未注入签名密钥，产出使用默认 debug 密钥签名的 `debug-apk` 并运行 `testDebugUnitTest`。
  - `master`、`fix/**`、`codex/**` 推送及手动触发运行 release 签名的 `debug-apk-release-signed` 构建并使用 `apksigner` 验签。
  - `master` 推送与手动触发在 `build` 通过后自动执行 `release` 任务，打包签名 Release APK、生成 `SHA256SUMS.txt`，并按 `v<versionName>-build.<run_number>` 创建 GitHub Release。升级应用版本前须手动递增 `build.gradle` 中的 `versionCode` 与 `versionName`（详见 `docs/ci-release.md`）。

## Debug 构建与签名

- 本项目编译、交付供用户使用的 Debug APK，默认必须使用现有 release 密钥签名，以便与 release 版本相互覆盖切换。除非用户明确要求，否则不得改用 Android 默认 debug 密钥。
- 构建时传入 `-PrequireReleaseSigning=true`，确保缺少 release 签名配置时直接失败，不静默回退到 debug 签名。
- 本机 release 密钥路径：`<仓库根目录>\.debug-artifacts\signing\nevolutionxposed-release.jks`（使用当前仓库下既有的本地密钥）。
- 使用现有本地签名配置，通过 Gradle 属性或进程环境变量（如 `ORG_GRADLE_PROJECT_RELEASE_*`）提供 `RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`。不得将密码、私钥或密钥文件内容写入项目文档、代码、日志或提交到 Git。
- 交付前使用 `apksigner verify --verbose --print-certs <apk>` 验证 APK 签名证书与现有 release 证书一致，并说明验证结果。签名配置不可用时明确报告阻塞，不用不同签名的 APK 替代交付。
- 默认构建命令：`.\gradlew.bat -PrequireReleaseSigning=true testDebugUnitTest assembleDebug assembleDebugAndroidTest --console=plain`。离线依赖齐全时可追加 `--offline`。
- 构建和签名不代表授权安装、推送或发布；这些操作按用户当次指令执行。

## 真机测试与 APK 清理

- **四层验证边界（不可互相替代）**：
  1. 主机 JVM 单元测试（`testDebugUnitTest`）；
  2. 真机框架 instrumentation 回归（`MessageIdentityInstrumentation`）与设备已安装微信描述符校验（`verify_wechat_profiles=true`）；
  3. 微信 / SystemUI 进程实际 hook 安装与 `ready` 诊断日志；
  4. 真实消息收发、通知交互与 OEM 显示验收。
- **真机测试 APK 清理要求**：
  - 在实体机安装、执行测试 APK 后，流程结束时必须卸载测试 APK；成功、失败或中途异常均须在清理阶段执行，并核验测试包已从设备移除。
  - 卸载前核对精确包名及 instrumentation 目标，只清理测试包（如 `com.oasisfeng.nevo.xposed.test`），不得误卸载正式模块或微信。交付正式版本时，用 Release 覆盖模块中的临时 Debug 测试入口。
  - 测试脚本必须使用 `try/finally` 等可靠清理机制；卸载或核验失败要明确报告，不得声称清理完成。本地测试 APK、日志和回滚材料继续保存在忽略目录。

## 编码与架构约定

- **独立画像与签名门禁**：回复、图片/中图/大图、独立已读、撤回、Emoji、头像、语音、键盘与 ClawBot 转发各自独立判定；精确匹配要求 `versionName` 与 `versionCode` 同时命中。仅回复、图片、撤回和 Emoji 支持经 `WeChatProfileSelector` 做同版本名、唯一完整签名命中的实验性探测，其余功能（如独立已读、头像、语音、中图资源及 ClawBot 转发）无同名回退；键盘放行基于未混淆覆写与严格签名校验，无版本白名单。
- **异常边界与保守回退**：捕获 `Throwable` 时必须调用 `XposedBridge.rethrowFrameworkError(...)`，避免吞掉 `XposedFrameworkError`。任何 hook 安装、签名校验或反射解析失败都必须保守降级，不得阻断微信或 SystemUI 主流程。Hook Android Framework 私有或可能被内联的方法时，按需调用 `deoptimize` 防止 boot image 内联绕过。
- **资源可见性与配置迁移**：微信进程内展示的通知固定文案（回复按钮、输入框、本人名称、渠道名称）使用代码内固定中文常量，避免依赖微信查询模块包；修改 `RemotePreferenceStore` 配置项时，须同步递增 `CURRENT_SCHEMA_VERSION`（当前为 `17`）、清理废弃键并补齐迁移单元测试。
- **日志与性能**：热路径调试日志仅在 `BuildConfig.DEBUG` 下输出；诊断日志只记录结构化阶段、匹配类型与计数，严禁记录消息正文、联系人、账号或 talker。

## Hook、版本限定与适配 skill 同步

- 新增、修改或移除 hook 目标、完整签名、回调时机、作用进程、功能开关，或调整版本映射、门禁和兼容回退时，使用 `$adapt-wechat`，在同一次变更中同步更新 `.agents/skills/adapt-wechat/SKILL.md` 中受影响的步骤和检查项。该要求也适用于 Android/SystemUI hook 及其与微信通知链路的交互。
- 在 skill、对应版本 findings 和相关专题中分别维护通用流程、版本证据和功能细节，覆盖受影响版本、实际匹配语义（版本名与版本号是同时匹配还是任一匹配）、运行时签名校验、启用条件、失败时行为、诊断日志和必要的回归场景。回复、图片、独立已读、撤回、Emoji、头像、语音、键盘与 ClawBot 转发等功能的门禁须分别说明，不得推断一个功能适配即代表其他功能适配。
- 涉及微信混淆布局时，同时更新对应 `docs/wechat-<版本>-findings.md`；已有专题文档也应保持一致。记录 APK 来源与 SHA-256、反编译位置、运行时原始类/字段/方法名及完整类型，不能把反编译器生成的别名当作 hook 名称。
- 明确区分离线源码核对、自动化测试/构建、运行时 hook 安装和真实设备行为验证。构建通过或出现 ready 日志不能写成真机回归通过；未验证项和保守回退必须保留。
- 本原则及项目代码事实保存在本项目的规则和文档中，后续修改前查阅并继续维护。

## 隐私与提交前检查

- 绝不向 Git 提交或向 GitHub 上传真实设备序列号、IMEI、Android ID、MAC 地址、账号 ID、私人邮箱/手机号、联系人、消息正文、通知原文、可识别用户的本机绝对路径，以及密码、令牌、私钥、签名密钥或其密码。此规则覆盖源码、测试、文档、提交消息、分支/标签、PR、Release 说明及附件。
- 示例必须使用明确占位符或合成数据；本机路径使用仓库相对路径、环境变量或 `<user>` 等占位符，设备命令使用 `<设备序列号>`。不得把真实值复制进“脱敏示例”、测试夹具、截图、文件名或公开清理报告。
- APK、原始日志、通知 dump、UI 树、设备信息、反编译产物、签名材料、历史清理备份及包含真实值的替换规则，只能保存在本地忽略目录（如 `.debug-artifacts/`），不得加入 Git 或公开附件。不得因文件已被忽略就省略暂存区检查。
- 每次提交前逐项审查 `git diff --cached`、文件名和提交元数据；推送前审查全部待推送提交，检查真实标识、本机用户路径和凭据模式。作者/提交者使用 GitHub noreply 邮箱。未确认脱敏完成时禁止提交或推送，不以构建成功替代隐私检查。
- 发布前检查实际源码 ZIP/TAR.GZ 及其他拟上传附件；不得只检查当前工作区而忽略标签对应的旧源码。发现历史泄露时，不得仅增加删除敏感值的新提交就声称清理完成；须覆盖相关历史分支与标签，并分别核验 GitHub PR 内部引用、旧 SHA 缓存及 Release 源码包的残留。无法自行清除的 GitHub 缓存必须明确记录，并按 GitHub 官方流程申请清理。

## 关键文档索引

- 项目总览与近期变更：[README.md](README.md)
- 适配微信新构建或排查升级回归时使用 [微信适配 skill](.agents/skills/adapt-wechat/SKILL.md)（`$adapt-wechat`）
- 各版本反编译核对记录：`docs/wechat-<版本>-findings.md`（如 `8.0.72`、`8.0.77`、`8.0.78`、`8.0.79`、`8.0.80`）及 [docs/wechat-8.0.80-clawbot-forward-findings.md](docs/wechat-8.0.80-clawbot-forward-findings.md)
- CI 与签名发布配置：[docs/ci-release.md](docs/ci-release.md)
- 通知历史与轮次策略：[docs/notification-history-policy.md](docs/notification-history-policy.md)
- 回复链路调试规范：[docs/wechat-reply-debug.md](docs/wechat-reply-debug.md)
- 通知外观、Markdown 与 Emoji 专题：[docs/wechat-notification-appearance.md](docs/wechat-notification-appearance.md)、[docs/wechat-notification-markdown.md](docs/wechat-notification-markdown.md)、[docs/wechat-emoji-notifications.md](docs/wechat-emoji-notifications.md)
