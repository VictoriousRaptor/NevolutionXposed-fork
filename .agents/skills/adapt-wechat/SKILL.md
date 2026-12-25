---
name: adapt-wechat
description: 在 NevolutionXposed 中适配微信新版本或同名不同 versionCode 的手机、平板构建，核对 APK 和混淆签名，排查升级后的通知或聊天功能失效，维护版本画像、hook 门禁与回归验证。
---

# 适配微信新构建

从仓库根目录执行命令。按 [项目规则](../../../AGENTS.md) 处理签名、设备授权与隐私。只要求评估时交付证据和差异，不改映射。单项故障只追踪相关链路，整版适配逐项给出支持结论。

## 1. 确认目标和样本

- 记录 `com.tencent.mm` 的 versionName、长 versionCode、手机或平板、样本来源。先查目标构建已有的映射和证据，区分同名不同码与不同名同码。
- 每次适配都按功能搜索当前分支的最新参考实现。用 `rg -n 'CANDIDATES|versionName|versionCode' src/main/java -g 'WeChat*.java'` 定位画像和版本判断，沿对应功能入口核实实际启用的精确映射。按版本名各段数值比较新旧，同名时区分手机、平板及各自的构建码。优先参考该功能在同类设备上最新已适配的构建，其他构建仅作对照。
- 用 `rg --files docs -g 'wechat-*-findings.md'` 查找版本记录和功能专题，再按功能名、版本名和构建码检索相关记录、`src/test` 与 `src/androidTest`，确认参考实现的签名和验证范围。某项功能未覆盖最新版本时，单独追溯其最近一次精确适配。参考实现只提供定位线索，新增支持仍须核对目标样本。
- 已有 APK 时在 `.debug-artifacts/` 中离线分析，用 `Get-FileHash -Algorithm SHA256` 记录样本，按需用 JADX 定点反编译并回查原始 DEX 描述符。记录 base、相关 split 和源码位置。
- 从设备采集时用 `adb devices` 确认目标唯一且已授权。执行 `.\tools\collect-device-info.ps1 -ProbeProfile`，需要完整反编译时加 `-Decompile`，需要脚本附带的主机测试时加 `-RunTests`。在 `.debug-artifacts/device/<时间戳>/` 核对 `wechat-package.txt`、`apk-sha256.txt`、`apks/` 和 `probe/`。
- 缺少目标样本时先检查已有证据和未覆盖项。没有证据的能力保持现有门禁，列明缺失的构建或签名，不根据版本号推测兼容。

## 2. 沿调用链核对功能

从 `src/main/java/com/oasisfeng/nevo/` 下的 `xposed/MainHook` 跟到 `decorators/wechat/` 对应实现。逐项记录声明类、继承关系、静态性、原始字段和类型、参数顺序、返回类型、直接调用者、BEFORE/AFTER 及用途。JADX 别名不能作为 hook 名。涉及内联时核对调用者的 deoptimize。

| 功能与入口 | 在目标构建上核对什么 | 失败边界与回归 |
| --- | --- | --- |
| [通知回复](../../../docs/wechat-reply-debug.md) · WeChatReplyProfile / WeChatReplyRuntime | 对照 `probe/dex-anchors.txt` 和 `profile-report.md`，从 MMAutoMessageReplyReceiver.onReceive(Context,Intent) 跟到 RemoteInput 静态辅助方法 (Intent) → Bundle、结果键和按调用顺序排列的三个静态无参 boolean 门禁。歧义或缺失时查 `probe/sources/` 与 DEX | 优先 CarExtender、原生自由文本动作。合成入口须有聊天资格、可信 key_username、完整预检与安装成功。拒绝画像时保留原生路径。检查单聊、群聊、@、多语言、非聊天及无目标通知 |
| [图片](../../../docs/wechat-image-large-preview-plan.md) · WeChatImageProfile / Events / Downloader | 从远端、文件和状态事件跟到字段偏移、消息 getter、数据库、下载服务、VFS 与 WXGF。区分 localId、svrId 和下载 ID，核实会话、方向、类型和时间。单独查 MID_IMAGE 枚举、资源包和路径方法名，核对默认参数掩码与参数顺序 | 安装中断时回滚已装句柄，回调保持失效。大图或中图失败保留可用缩略图或占位。检查跨 ID、重复图片、补图晚到、撤回与清除，预览与占位互斥。短期文件诊断仅 Debug 加 `-PimageDiagnostics=true` |
| [撤回](../../../docs/wechat-recall-history.md) · WeChatRecallEvents | 从通知生产者追到 NotificationItem 的通知、会话、服务端 ID，再从 RevokeMsgEvent 跟到 payload、消息 accessor 和 IEvent 发布入口。核实两端同一 ID 及同步、异步覆盖范围 | 两个 hook 均成功才就绪。私聊和群聊 A→B→撤回提示 C→D 只精确裁掉 B/C，缺 ID 保留未知消息。检查同文重放、清空后不复活和空结果 StopPost |
| [轮次与已读](../../../docs/notification-history-policy.md) · WeChatReadEvents | 核对 updateUnreadByTalker 所在实例方法，BEFORE 捕获代次，AFTER 正常返回 true 才提交。通知栏有效发送即结束当前轮次，已移除的应用内发送状态 hook 不再参与 | 分测本机与多端已读、发送失败、连续发送、本人回显及下一条来信。旧回调不得覆盖新卡片，失败复位 UI 且不追加成功行 |
| 头像 · WeChatAvatar | 核实静态 (String) → Bitmap 服务及私聊、群聊资格 | 检查首条等待、超时静默补图、取消与替换，保留群成员 Person |
| [语音](../../../docs/voice-transcription-and-image-audit.md) · WeChatVoiceAdapter | 核对服务端 ID getter、分别核对按文件名查询的音频记录和转写缓存方法（可能不同名）、AUDIO 资源、VFS 类、转写事件 g/h 的实际类型及完成回调 | 分测缓存命中、文件未就绪、超时、跨消息回调，失败保留语音占位 |
| [Emoji](../../../docs/wechat-emoji-notifications.md) · WeChatEmojiHooks | 从转换方法反查通知构建直接调用者，核对其声明类、完整参数（含尾部数组与布尔值）及 deoptimize 目标 | 仅处理通知范围，检查 Unicode、动画表情与普通文本，失败保留原处理 |
| 物理键盘 · WeChatKeyboardHooks | 核对未混淆的 Pre-IME 覆写、声明类和完整签名，无版本白名单 | 检查硬件 Enter、修饰键、软键盘与非聊天输入，签名不符保留微信行为 |
| ClawBot · WeChatClawBotForward / Summary | 分查选人页、转发操作、配置调用者、附发摘要、原生类型判断与正文提取，按构建核对消息、联系人、多选回调及应用消息发送方法 | 分查两个安装结果。验证单图、文件、视频保留原件，逐条文字保留正文，合并记录、仅摘要和普通收件人不受影响 |

检查通知解析的 ticker、计数前缀、媒体标记、车载扩展、通话文案和 id=41。涉及 Android 或 SystemUI 时按 [外观](../../../docs/wechat-notification-appearance.md)、[Markdown](../../../docs/wechat-notification-markdown.md) 和 [输入生命周期](../../../docs/notification-reply-input-lifecycle.md) 核对 framework 签名，不套微信版本表。系统对话通知（`WeChatConversationShortcuts`、`WeChatDecorator.conversation_shortcut`，`minSdk 30`，schema 17 默认开启）仅在微信进程通过公开 `ShortcutManager.pushDynamicShortcut` 与 `Notification.Builder.setShortcutId`/`setLocusId` 工作，不 hook SystemUI 内部类；核对时确认非 bot 私聊/群聊生成 `nevo_conv_` 快捷方式、不驱逐微信自带快捷方式、并在补图/回复/头像/语音二次重建中保留 `shortcutId` 与 `locusId`，关闭开关重启后仅清理 `nevo_conv_` 动态条目。验证 notify/cancel、移除回调、折叠/展开/横幅、Parcel 重建和同 ID 输入中更新。用实际展开 RemoteViews 的 layoutId 核对图片父容器与缩进，系统存在新版资源不代表已选用新版模板。缩进按模板表（`WeChatNotificationAppearance.IMAGE_TEMPLATES`）取该模板消息图标列使用的 framework 尺寸，不加 API 版本门禁；Android 17 的模板与尺寸可能去掉 `2025` 前缀，新增或改名模板须同步模板表和框架回归的已知模板清单，未知模板回归直接失败。分别测量私聊、群聊图片相对卡片根视图的起始坐标，与对应模板正文起始边距比较；FIT_START 只验证图片内部缩放。车载会话无法完整解析时单测原始 on_read 的保留与缺失。点击、划除、全部清除只清匹配代次，listener cancel 不推断已读。

## 3. 更新画像和验证代码

1. 精确映射要求 `versionName && versionCode`。每个功能独立加入已证实的组合，保留旧构建。探针的 `profile-proposal.java` 和补丁只作候选，当前回复映射写入 `WeChatReplyProfile.CANDIDATES`，不要直接粘贴生成的旧式 if。探针报告已有匹配时仍核对实际调用链。
2. 仅回复、图片、撤回、Emoji 使用 `WeChatProfileSelector`。精确签名失败直接 NO_MATCH。无精确组合时仅在同名候选中按 probeGroup 去重，完整签名唯一命中才为 EXPERIMENTAL。复用同名构建的 probeGroup 前，比对 DEX 继承、字段、方法、调用目标和常量操作数，区分资源 ID 变化与字段偏移、默认参数掩码变化。为新构建保留独立标签，测试精确命中和未知码去重。歧义或零命中关闭该能力。独立已读、头像、语音、ClawBot 仅精确启用，中图还要求 resourcePackage 非空。
3. 复查候选或签名改变对适配器修订号的影响。微信私有 `nevo_wechat_profile_cache` 只缓存候选 ID，按功能、版本名、长版本码、更新时间和修订号隔离。新进程重新验签，失效项清除后再探测。
4. 核对 StartupFlags。通知增强关闭时两进程跳过相关查类、去优化与安装，子开关分别控制对应能力。键盘与 ClawBot 转发独立，全部关闭时微信跳过 Application.onCreate hook。失败只降级相关功能，捕获 Throwable 时遵守项目框架异常规则。
5. 补对应画像单测和 `WeChatDescriptorChecks`，覆盖新旧映射、名称与代码交叉、错误签名、未知构建、歧义、缓存重验及关闭开关。整版适配时，确认描述符测试不会因缺失可选画像而跳过已声明支持的功能。按改动补充 framework 场景。同步目标 findings 和受影响专题，按构建记录证据、进程、开关、门禁、回退、诊断及待验项。通用步骤或 hook 合约变化直接更新本 skill，不在这里追加逐版日志。

## 4. 分层验证并交付

**主机与构建**。改动探针或使用生成逻辑时运行 `.\tools\test-wechat-profile-proposal.ps1`。完整适配执行

```powershell
.\gradlew.bat -PrequireReleaseSigning=true testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug --console=plain
apksigner verify --verbose --print-certs .\build\outputs\apk\debug\NevolutionXposed-debug.apk
```

核对现有 release 证书。缺签名时报告交付阻塞。保留上一版同签名 APK。只有用户授权安装测试才用 `adb -s '<设备序列号>' install -r <APK路径>` 原地覆盖，失败检查版本与证书，不自动卸载模块或重启整机。

**设备 framework 与描述符**。先备份原模块，使用签名 Debug 内同包 runner，核对 `pm list instrumentation` 的组件和 target。以下在授权范围内执行

```powershell
$serial = '<设备序列号>'
$runner = 'com.oasisfeng.nevo.xposed/com.oasisfeng.nevo.decorators.wechat.MessageIdentityInstrumentation'
adb -s $serial shell am instrument --no-hidden-api-checks -w -r $runner
adb -s $serial shell am instrument --no-hidden-api-checks -w -r -e verify_wechat_profiles true $runner
```

核对通过、跳过、失败计数和 `INSTRUMENTATION_CODE: -1`，不能只看 adb 退出码。用 try/finally 恢复原模块或按交付要求覆盖 Release，核验临时 runner 已移除。若另装测试包，核对精确包名与目标后仅卸载测试包并验证，清理失败单列。

**进程安装**。在授权范围内重启受影响目标进程，核对 LSPosed 作用域、实际 APK、启动开关和本次日志。分别检查 `NX_REPLY profile_ready/profile_rejected`、`events_ready` 的 match 与 midPath、`read_hook_ready`、Debug `recall_ready`、`keyboard_hook_ready`、ClawBot 两个 stage 及相关 SystemUI 入口。缺日志先查进程和构建类型，拒绝时回查签名或候选歧义。

**真实交互**。逐项执行上表场景。输入时收到同 ID 媒体或动画表情后检查草稿、焦点、单一回复入口和仅向最新目标投递一次。验证快捷选项与手输、通知刷新、未读数、真实收发及 OEM 显示。`native_pending_intent_callback resultCode=0` 或合成调用正常返回只证明本地回调或派发，不能证明送达。

按功能汇报构建组合、离线结论、主机结果、设备测试、hook 安装、真实交互、未验证项和回滚状态。原始日志、通知 dump 与 APK 留在忽略目录，公开记录只写脱敏阶段、匹配类型、计数与必要签名。
