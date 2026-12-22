# 微信图片通知预览实现总结与性能分析

2026-10-31 图片与占位互斥：只在 render-only `EXTRA_MESSAGES` 副本中清空对应的 incoming `[图片]`/`图片` 行：有正数服务器 ID 时要求该 ID 唯一命中，没有有效 ID 时要求 incoming 图片占位唯一。源 transcript 保持原样；目标不唯一、身份不符或图片字段缺失时保持文本回退。对预览开关开启且含占位的待图 RemoteViews 先核验并设置 `FLAG_REAPPLY_DISALLOWED`，让已缓存该标志的 SystemUI 旧树在下一次补图时 inflate 新树，避免消息行 transient 淡出与图片并存。AOSP `canReapplyRemoteView()` 只检查旧树，因此不能只在 READY 更新设 flag；旧版无 flag 缓存或待图 inflate 被更新取消时，首次转换仍未保证。反射接口或消息模板不可用时不清除占位、不添加图片。图片发布后，后续文字更新刷新同一图片请求唯一的一组主线程重检：取消旧排队回调并使过时回调失效，为最新通知重新保留最多 4 次、每 150ms 的完整窗口，覆盖图片先发布、原微信 notify 后提交的短窗口；不跨通知锁调用 manager。主机调度回归覆盖队列合并、旧回调失效、窗口重置、执行中刷新、请求结束停止和请求隔离。主机身份/调度测试和 framework 合成用例不证明 SystemUI/OEM 真实视觉或跨线程提交顺序。

2026-10-30 重复图片修复：复用通知身份 hook 已核验的会话和服务器消息 ID，在归一化前固定身份，图片选择与后续连续性检查优先精确匹配该消息。相同图片路径、正文和时间均不能合并不同消息或复用旧请求；精确目标未出现/路径未就绪时继续等待该目标，不选另一条图片。缺少核验身份时保持原有窗口和歧义拒选，索引 TTL、等待预算、下载及渲染保持原限制。没有新增 hook、版本映射或设置；本轮仅离线验证和构建，真实重复收图及 SystemUI 显示待设备验收。详见[微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)。

2026-10-30 事件选择补充：真机上重复发送相同图片时，索引曾出现一条带路径事件与多条只有身份的事件，导致 `no_unique_message_event` 回退。Debug 的 `selection_counts` 只在拒选时记录计数，不记录联系人、消息 ID、路径或正文。审查发现按创建时间排除刚观察到的无路径身份事件，可能在微信通知时间滞后时误选另一条消息的图片，因此撤回该筛选；新增主机回归要求新旧身份有歧义时继续拒选。随后用户在同一私聊重复发送相同图片，通知仍显示缩略图；这只验证了该轮实际链路，不代表歧义情况下也能补图。系统转存位图为 `EXTRA_PICTURE_ICON` 的渲染修复及后续图片对齐修复见[通知外观](wechat-notification-appearance.md)。

2026-10-27 布局所有者修复：微信进程中按模块包名构造 RemoteViews 可在图片解码后失败。首次发布与重新挂接现改为从 libxposed 获取模块 ApplicationInfo，通过准确的隐藏构造签名 `RemoteViews(ApplicationInfo, int)` 反射创建，避免微信侧包查询及较新 API 的直接链接；minSdk 26 保持不变。不可用时保留文字通知，不回退到包名查询。fitStart、通知/回复身份、等待与下载策略保持原逻辑。包查询失败回归及设备验证边界见[微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)；本次不安装、不运行真机测试。

2026-10-26 当前实现更新：图片文件等待时长可在设置页输入，默认 1500 毫秒、范围 100–30000；每个请求固定自己的等待值，文件重试、候选画质和普通大图观察共享截止点。恢复独立 ID 语义：下载首参为 `ImgInfo2.id`，`MsgIdTalker` 为 `msglocalid` 与 talker，自 2026-11-20 起基础行缺少本地 ID 时可使用会话、服务端 ID 相同的已选事件本地 ID。本轮保留既有缓存、像素预算、原图禁用和发布身份校验。下文的 1.5 秒性能记录描述默认值及当时实现，不是自定义配置的性能保证；当前精确门禁与验证边界以[微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)为准。

2026-10-24 审查更新：旧 Zoom 动作与接收器已删除，当前图片展示仍使用下述 fitStart 链路。120 秒文件路径探针改为默认关闭，只有 Debug 构建显式传入 `-PimageDiagnostics=true` 才启用，取消/替换/连续性拒绝停止旧探针。WXGF 输入采用单次有界分配和精确长度读取，转换缓存、1.5 秒等待与发布身份校验保留。本轮主机/构建验证不代表新的真实微信图片或 OEM UI 验收。

2026-10-21 展示更新：生产图片首次发布及重新挂接已改为固定 160 dp 图片区域内的 `fitStart`（完整等比、左上对齐），采用模块资源包的自定义展开布局与 `DecoratedCustomViewStyle`，保留标准通知头、回复动作及消息身份。撤回清理同时删除展开图片布局；收起/正常横幅正文及 1.5 秒取图等待策略不变。49 项真机框架测试通过，包含跨微信资源上下文、布局定位、Parcel、回复和清理；尚不代表真实微信收图 UI 全场景验收，详见[微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)。真机测试 APK 在执行后必须卸载，规则见项目 AGENTS.md。

2026-10-20 更新：图片候选重试与普通大图下载观察共用的总等待窗口已从 5 秒缩短为 1.5 秒，从通知图片请求开始计时。提前就绪即发布，到期使用最佳有效图片，无图片则保留原通知；不保证网络下载或最终呈现一定在 1.5 秒内完成，已提交的微信任务可能继续。本文历史日志中的 5 秒保留为当时事实；当前规则以本段及[微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)为准。

2026-10-16 适配范围更新：当前独立图片画像覆盖 8.0.72/3085、8.0.77/3141、3160 和 8.0.79/3182。
新版完整签名和分层验证见 [8.0.79 记录](wechat-8.0.79-findings.md)；本文历史收图性能和行为结果
仅适用于当时的 8.0.72 设备测试，不沿用为新版本验收。

日期：2026-09-16
分支：`codex/wechat-image-preview-clarity`
基线：`0077b3d`（本地 `master`）
目标版本：微信 8.0.72 / 3085

## 1. 当前状态

本轮已经实现并完成一次真机端到端验证：

- 通知在收到图片后主动查询 `ImgInfo2` 基础行，并请求微信的普通压缩大图。
- 真机在 253ms 内得到 `277×513` 普通大图，在请求开始后约 460ms 发布通知。
- 日志确认没有跟随 `reserved1` 指向的原图行。
- 实际展开通知中的图片文字清晰可读。

当前仍未完成：

- 最新源码构建出的 APK 尚未重新安装到真机。
- 开关关闭、连续多图、多会话、通知清除、断网、慢网、WXGF/HEVC 等回归场景。

## 2. 分支修改总览

### 2.1 设置与安装入口

- 保留 `WeChatDecorator.image_preview` 总开关。
- 新增 `WeChatDecorator.image_preview_large`，默认 `false`。
- 只有图片预览总开关和普通大图开关同时开启时，才安装 `WeChatImageDownloader`。
- 设置 schema 从 3 升级到 4，旧用户迁移后默认关闭普通大图请求。
- 设置说明明确标注最多等待 1.5 秒、不请求原图，以及提交后微信任务可能继续在后台完成。

相关文件：

- `src/main/java/com/oasisfeng/nevo/decorators/wechat/WeChatDecorator.java`
- `src/main/java/com/oasisfeng/nevo/xposed/RemotePreferenceStore.java`
- `src/main/res/xml/main_preference.xml`
- `src/main/res/values*/strings.xml`

### 2.2 图片事件和消息身份

- `ImageEventIndex` 从仅保存路径升级为保存“路径 + 质量等级 + `msgSvrId`”。
- 同一消息的重复事件会按路径合并，质量取较高值，排序后最多保留 4 个候选。
- 新增 `putIdentity()`，允许先保存 `msgSvrId`，随后再补充图片路径。
- `WeChatImageEvents` 从图片消息对象及父类读取 `field_msgSvrId`。
- 新增对 `com.tencent.mm.storage.f9.I0(): long` 的 hook，用于在图片管线事件之外尽早获得稳定消息身份。
- 图片路径按高清缩略图和普通缩略图标记质量，不再依赖路径到达顺序决定候选优先级。
- revision 更新为 `image-events-9`。

相关文件：

- `src/main/java/com/oasisfeng/nevo/decorators/wechat/ImageEventIndex.java`
- `src/main/java/com/oasisfeng/nevo/decorators/wechat/WeChatImageEvents.java`

### 2.3 候选选择、等待和解码

- 提取 `ImagePreviewPolicy`，集中处理候选评分、目标覆盖、1.5 秒等待、尺寸适配和采样率。
- 候选评分和下载判断使用系统 `notification_big_picture_max_width/height`，缺失时回退到屏幕宽度和半屏高度；解码分辨率独立于这个显示范围。
- 2026-11-17：借用上游固定提交 `3ffd549` 的静态图尺寸策略，解码输出宽度不超过 1200 px、总像素不超过 4,000,000，不放大小图，不按通知高度缩小。沿用 `BitmapFactory`、`ARGB_8888` 和带过滤的最终等比缩放，兼容 API 26；文件与 WXGF 转换后的字节流共用同一预算。单张输出像素数据最多约 15.26 MiB，总预览缓存仍限制为 16 MiB、最多 4 张、30 秒 TTL，不随单图预算增大。二次幂采样的中间位图及缩放时的并存内存不包含在最终输出/缓存预算中。
- 本轮仅提高解码分辨率；通知布局、文件选择、下载档位和等待时长保持原逻辑，未引入上游 URI/SystemUI 解码或缩放拖动视图。解码尺寸不等于系统最终显示尺寸，真实通知清晰度与传输结果仍需设备验收。
- 验证：379 项主机测试通过，包括 API 26、28 的文件/转换字节流解码回归；Debug、androidTest 构建和既有 release 证书及 16 KB 对齐核验通过。165 个源码/构建输入哈希一致的隔离副本 lintDebug 为 0 errors、37 warnings；原目录长时间无输出的 lint 已停止，日志保留在忽略目录。未安装设备或执行真实图片验收。
- 候选按实际解码尺寸和来源质量比较，不因路径顺序或先落盘而停止寻找更优候选。
- 普通大图完成且已有 HD 候选后，不再为了等待“覆盖通知目标”而空等剩余时间。
- 增加 `publishing` 状态，阻止同一请求被并发调度时重复解码和重复发布。
- WXGF 文件只在 Android 解码器无法识别时调用微信 `MMWXGFJNI` 解码。

相关文件：

- `src/main/java/com/oasisfeng/nevo/decorators/wechat/ImagePreviewPolicy.java`
- `src/main/java/com/oasisfeng/nevo/decorators/wechat/ImagePreviewLoader.java`

### 2.4 普通大图下载

`WeChatImageDownloader` 只支持微信 8.0.72 / 3085，所有映射在安装时验证：

- `msgSvrId` 通过固定参数化 SQL 查询 `ImgInfo2`。
- 查询只读取基础行自身字段，绝不根据 `reserved1` 查询或下载原图行。
- 单行结果直接作为基础行；多行结果只接受唯一一个指向其他行的基础行；歧义时失败关闭。
- 下载服务链：`w85.n0.c(n70.y.class) -> m70.e.Bh() -> n70.x/l11.j`。
- 下载方法：`l11.j.b(long, MsgIdTalker, int, Object, int, n70.w, int, boolean): int`。
- 返回码大于等于 0 才视为提交成功。
- 最多 4 个并发下载任务，同一 `msgSvrId` 去重。
- 首个轮询在 50ms，之后每 100ms 检查基础行的 `offset`、`totalLen` 和文件状态。
- 请求 token 变化或通知请求失效时取消模块侧观察。

相关文件：

- `src/main/java/com/oasisfeng/nevo/decorators/wechat/WeChatImageDownloader.java`

### 2.5 通知连续性和诊断

- `ImageNotificationIdentity` 要求活动通知令牌、会话、唯一图片事件、消息前缀和图片数量全部一致。
- 后到的文字消息可以保留同一图片和回复 action；通知被移除、替换或出现歧义时失败关闭。
- `MainHook` 增加 `notify_before`、`notify_decorated`、`notify_outgoing` 三个 Debug 追踪点。
- Debug 日志只记录阶段、匿名请求 ID、尺寸、质量和布尔结果，不记录消息正文、talker 或完整私有路径。
- 诊断 revision 为 `image-diag-2`。

相关文件：

- `src/main/java/com/oasisfeng/nevo/decorators/wechat/ImageNotificationIdentity.java`
- `src/main/java/com/oasisfeng/nevo/xposed/MainHook.java`

### 2.6 测试

- `ImageEventIndexTest`：路径质量合并、`msgSvrId` 保留和身份合并。
- `ImagePreviewPolicyTest`：候选比较、等待策略、普通大图完成后的立即发布、像素预算和采样。
- `ImageNotificationIdentityTest`：通知令牌、事件、消息前缀和多图歧义。
- `WeChatImageDownloaderTest`：基础行选择、原图行禁止、talker 不符和完成条件。
- 当前 Debug 单测共 47 项、9 个测试套件，失败和错误均为 0。

## 3. 图片通知完整加载流程

### 3.1 模块启动

1. LSPosed 将 `MainHook` 注入微信主进程。
2. `WeChatDecorator.Local.onCreate()` 读取图片预览总开关和普通大图开关。
3. 图片预览关闭时直接跳过所有图片 hook。
4. 图片预览开启时安装 `WeChatImageEvents`。
5. 普通大图开关也开启时安装 `WeChatImageDownloader`。

真机启动标记：

```text
NX_IMAGE stage=process_init revision=image-events-9
NX_IMAGE stage=events_ready profile=8.0.72/3085 revision=image-events-9 scans=0 base=g.d
NX_IMAGE stage=large_ready profile=8.0.72/3085 revision=image-large-1 base_row_only=true
```

### 3.2 接收图片并记录事件

1. 微信图片管线经过 `b80.m` 的初始化、远端数据或本地文件回调。
2. `WeChatImageEvents` 在回调后读取 `key_msg_info`，确认类型是图片且不是自己发送。
3. 从 `v65.z.d(...)` 读取最多 4 个图片路径：
   - `key_write_hd_thumb_path`
   - `key_hd_thumb_path`
   - `key_write_thumb_path`
   - `key_thumb_path`
4. 高清字段标记为 `QUALITY_HD`，普通字段标记为 `QUALITY_THUMBNAIL`。
5. 同时通过 `I0()` 和消息父类字段记录 `msgSvrId`。
6. `ImageEventIndex` 使用 `talker + messageId` 作为事件 key，合并同一消息的重复事件。

### 3.3 通知请求与事件关联

1. 微信发出图片通知，`WeChatDecorator` 识别文本以 `[图片]` 结尾。
2. `ImagePreviewLoader.request()` 创建请求 token，并写入通知 extras。
3. 请求进入单线程 `NX-image-preview` worker，初始状态允许等待 talker 异步解析。
4. worker 根据 talker、通知时间和观察时间从 `ImageEventIndex` 选择唯一图片事件。
5. 同一会话若同时匹配多个图片事件，则安全放弃，不猜测具体消息。

### 3.4 本地候选扫描

1. 对事件中的路径逐个调用微信 VFS resolver。
2. 去重解析后的路径，检查文件存在、可读、大小和修改时间。
3. 使用 `BitmapFactory.inJustDecodeBounds` 读取尺寸和 MIME，不立即加载全图。
4. WXGF 无法被 Android 识别时，读取文件并调用微信 JNI 转换成普通图片字节。
5. 按目标覆盖、来源质量和实际像素数选择最佳候选。
6. 候选未达到目标或仍非 HD 时，在 1.5 秒等待窗口内按 100ms 到 500ms 的节奏重试。
7. 当前最佳候选满足要求，或大图请求已完成且已有 HD 候选时，进入解码。

### 3.5 普通大图获取

只有同时满足以下条件才会主动请求：

- 总图片预览开关开启。
- 普通大图开关开启。
- 事件带有有效 `msgSvrId`。
- 当前本地候选为空，或未达到目标显示要求。

后续步骤：

1. 按 `msgSvrId` 查询 `ImgInfo2` 基础行；首次没有命中时，每 200ms 在 1.5 秒等待窗口内重查。
2. 基础行已完整且有可读路径时，直接加入候选扫描，不发网络请求。
3. 基础行不完整时，使用基础行 `id` 和 talker 构造 `MsgIdTalker`。
4. 调用微信普通大图下载方法，按返回码 `>= 0` 判断提交成功。
5. `WeChatImageDownloader` 独立 worker 每 100ms 查询同一基础行。
6. 只有 `id` 相同、`totalLen > 0`、`offset >= totalLen` 且至少一个路径非空时才算完成。
7. 下载完成回调重新调度图片解析 worker，扫描新文件。
8. 若 1.5 秒等待窗口内没有达到完成条件，继续使用当前最佳本地候选。

### 3.6 解码与发布

1. 图片解析 worker 按宽度 1200 px 和总像素 4,000,000 计算解码尺寸及 `inSampleSize`，与通知显示高度分离。
2. 普通格式直接 `decodeFile`；WXGF 使用 JNI 返回的普通字节解码。
3. 解码前后再次检查文件长度和修改时间，避免发布写入中的文件。
4. 位图按解码宽度及总像素预算做最终等比缩放，不主动放大；显示阶段仍使用现有通知布局。
5. `publishing` 阻止同一请求重复解码和重复发布。
6. 主线程重新查找活动通知，校验 token 和 pending 请求实例。
7. 使用 `Notification.Builder.recoverBuilder()` 保留原始 action 和 intent，替换成 `BigPictureStyle`。
8. 调用 `NotificationManager.notify()` 更新通知，并缓存位图 30 秒。
9. 后续文字消息通过 `keepPreview()` 重新挂载图片；通知 token 不连续时拒绝重挂。
10. 请求完成、超时、取消或发布失败时移除 pending，并取消对应大图观察任务。

## 4. 性能分析

### 4.1 线程模型

- `NX-image-preview`：单线程，负责路径解析、候选扫描、解码调度和重试。
- `NX-image-download`：两个线程，负责大图提交、数据库轮询和 WXGF 解码。
- 通知发布、重新挂载和位图缓存清理在主线程执行。
- 请求上限为 8，图片 worker 队列阈值为 16，大图任务上限为 4。
- 单线程 worker 避免多个高分辨率图片同时解码，限制内存峰值，但也意味着多个会话同时收图时会串行处理。

### 4.2 数据库与轮询

- `ImgInfo2` 查询带参数并使用固定列，正常情况下成本较低。
- `queryBaseRow()` 在 `databaseLock` 内执行，多个大图任务不会同时访问数据库。
- 每个任务每 100ms 查询一次，观察到请求开始后的 1.5 秒截止点，单任务最多约 15 次查询。
- 4 个任务并发时，最坏情况接近每秒 40 次数据库查询，存在 WAL、锁竞争或耗电风险。
- 这是当前最值得真实 profiling 的模块内热点；如果批量收图耗时升高，可先评估将轮询退避从固定 100ms 改为 100/200/500ms。

### 4.3 文件与图片解码

- 模块不扫描账户目录，每个请求只处理事件关联的最多 4 个路径。
- 每次重试都会重新做 VFS resolve、文件 stat 和 `inJustDecodeBounds`。
- 单个请求在 1.5 秒等待窗口内可能对同一组文件重复读取十余次图片头信息，但不会重复解码完整位图。
- WXGF 路径需要同时持有压缩源字节和解码字节，单次额外内存上限约 2 × 20 MiB。
- 单张最终位图像素数据上限约 15.26 MiB；发布缓存最多 4 张，仍独立限制为 16 MiB，中间解码位图和缩放并存内存另计。
- 如果未来出现低端设备或超大 WXGF，JNI 解码前的字节数组分配是首要内存风险。

### 4.4 事件 hook

- 图片管线 hook 是 after hook，会增加微信原线程少量执行时间。
- 每个图片事件最多进行 4 次路径反射读取、若干消息 accessor 调用和一次小索引写入。
- `f9.I0()` 的 hook 负责捕获 `msgSvrId`，但该方法可能被高频调用；每次调用会先检查返回值，之后对图片消息调用 type、sender、talker 和 id accessor。
- 当前没有证据显示 hook 是主要瓶颈，但如果聊天列表滚动或批量同步时出现卡顿，应优先 profiling `I0` hook 的调用次数。
- Debug 配置下每个路径字段都会输出日志，路径探针还会每 2 秒运行 120 秒；这些诊断在 Release 中不会执行。

### 4.5 主线程和通知构建

- 最终 `recoverBuilder()`、`BigPictureStyle` 构建和 `NotificationManager.notify()` 在主线程执行。
- 发布前会遍历活动通知以校验 token，活动通知很多时存在额外成本。
- 当前每张图只发布一次，且成功路径大约在 500ms 内完成，常规场景不应形成主线程持续负载。
- 如果后续出现通知很多时的卡顿，可优先检查 `getActiveNotifications()`、通知重建和连续多图发布频率。

### 4.6 正确性优先于极限性能的设计

- 同一会话同时匹配多个图片事件时直接失败关闭，避免串图，但会降低连续多图命中率。
- `msgSvrId`、通知 token、talker、事件 key 和消息前缀共同校验，带来少量 map 和字符串比较成本。
- 图片完成后的立即发布避免空等 5 秒，是本次修复的重要性能改进。
- `publishing` 防止重复解码，减少一次不必要的约 568 KiB 位图分配和一次被丢弃的发布。

## 5. 真机验证记录

设备：PJZ110，微信 8.0.72 / 3085（设备序列号已脱敏）。

最新源码完整 lint 结果：

- `lintDebug` 成功，`0 errors / 60 warnings`。
- 新增图片链路文件没有任何 lint 项。
- 60 条均为仓库既有警告，集中在 SDK 版本死代码、未使用资源、布局可访问性、依赖更新和旧静态字段检查。
- 详细分类和报告位置见下一节的 lint 记录。

已安装并完成端到端验证的 APK：

- SHA-256：`8B5E7B9FC28D5A65F6DAF49D0DE6B91877ED70FFEFCDF8ACD5D6F6192F221196`
- 该构建包含立即发布和重复解码修复。
- 之后只做了纯策略提取和测试补充；最新本地 APK SHA-256 为 `5A5B45F7B4A36CAE66803FB6F57ED6884A6B16F5B2B8849F412FA7F4D4EF3741`，尚未重装。

关键日志：

```text
01:54:38.390 large_lookup request=11610862700875 row=true originalRowFollowed=false
01:54:38.392 large_submitted request=11610862700875 return=0
01:54:38.644 large_ready elapsedMs=253
01:54:38.746 candidate quality=2 exists=true bytes=22828 source=277x513 mime=image/jpeg
01:54:38.748 decoded sourceSize=277x513 sample=1 output=277x513 bytes=568404 elapsedMs=460
01:54:38.755 published style=BigPicture actions=1 picture=277x513
```

本次日志只出现一次 `decoded` 和一次 `published`，证明重复解码和空等 5 秒问题已修复。

本地截图：

- `build/nx-notification.png`

截图中普通大图已经清晰显示，主要标题和说明文字可辨认。

## 6. 待完成事项

1. 对最新源码运行完整 `lintDebug`，记录最终错误和警告数量。
2. 安装最新源码构建的 APK，重新校验设备 APK SHA-256 和启动标记。
3. 验证普通大图开关关闭时没有主动下载。
4. 验证文字消息、图片后紧跟文字、连续多图、两个会话同时收图和通知清除。
5. 验证断网、慢网、下载超时、基础行延迟落库和进程退出。
6. 验证 WXGF/HEVC 图片路径和 WXGF 解码失败回退。
7. 检查原图行在测试前后没有被模块读取或下载。
8. 最终确认 APK v2 签名、版本号、文件大小和 SHA-256。

lint 最终状态：

- 最新源码完整 lint 已通过，结果为 0 错误、60 条警告。
- HTML、文本和 XML 报告位于 `build/reports/lint-results-debug.*`。
- 当前没有 error；warning 清理由后续独立重构处理，避免混入本次图片链路修复。

## 7. lint 报告分类

### 7.1 ObsoleteSdkInt，18 条

项目 `minSdk` 为 26，因此部分 `SDK_INT >= O`、`SDK_INT >= N` 或 `SDK_INT < 26` 判断永远不会走低版本分支。主要位于：

- `MessagingBuilder.java`
- `WeChatDecorator.java`
- `VoiceCall.java`
- `MainPreference.java`

这类警告属于死代码清理，不是当前运行错误。新增图片链路没有引入此类判断。

### 7.2 UnusedResources，17 条

包括 2 个颜色资源和 15 个字符串资源，主要来自早期 decorator 功能或已废弃文案。新增的普通大图开关字符串不在未使用列表中。

清理前需要确认资源没有被动态名称查找、其他模块或外部入口引用。

### 7.3 ContentDescription，14 条

集中在媒体通知自定义布局中的 `ImageView`。这些图片多为装饰或通知内容本身，需要逐个决定是添加有意义的描述，还是明确标记为不可访问，不能机械地全部加空字符串。

### 7.4 UnusedAttribute，4 条

`outlineAmbientShadowColor` 只支持 API 28 及以上，而项目最低支持 API 26。可以移入 `values-v28`/布局限定目录，或在确认视觉要求后移除。

### 7.5 GradleDependency，3 条

`androidx.core`、`androidx.annotation` 和 `androidx.appcompat` 有更新版本。升级可能引入 API 和行为变化，不应作为图片预览修复的附带改动。

### 7.6 StaticFieldLeak，2 条

分别指向 `NevoDecoratorService` 的静态 application/package context 和 `SystemUIDecorator` 的静态 service 引用。Application context 通常是有意长期持有，但 service 引用需要结合生命周期确认；不能仅根据 lint 文本直接删除。

2026-10-20 结构清理复核：上文描述的是当时的诊断结果。SystemUI 的 listener 弱引用原来有实际写入，虽然仓库内没有读取或取消调用方，仍保留 `setNLS()`、`getNLS()`、字符串取消接口和构造回调中的保存操作，供同进程调试使用；仅继续删除没有写入调用的 SystemUI 归档。Application/package Context 和微信本地归档保留。本轮图片预览只从 `Preview.request.token` 读取原有 final token，并将下载提交返回值收回同步调用栈，不改变下载目标、完成条件、回调时序或过期策略。源码核对及构建不代表 listener 运行时状态或真机取消行为已经验证。

### 7.7 其他，2 条

- `OldTargetApi`：`targetSdk` 为 34，会触发最新版本兼容性提示。提高目标版本会影响运行时行为，应单独评估。
- `SdCardPath`：`MessagingBuilder.java:800` 在无法获得数据目录时回退到硬编码 `/data/data/com.tencent.mm`。该路径主要用于读取头像，可考虑失败关闭，但与本轮图片通知链路无关。
