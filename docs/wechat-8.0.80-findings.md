# 微信 8.0.80 适配记录

样本来自指定真机上已安装的 `com.tencent.mm`。包管理器报告 versionName **8.0.80**、versionCode **3200**。从设备回拉的 base APK SHA-256 为 `2acfe78eab287899c2d7ee77ccdb624e57af5cdb1969e3418fb22daceb9515d3`。样本、DEX、原始描述符和定点 JADX 输出保存在本地忽略目录 `.debug-artifacts/wechat-8.0.80/`。8.0.79 的同号安装包另有独立映射。

下表使用 DEX 原名。`storage` 代表 `com.tencent.mm.storage`，`events` 代表 `com.tencent.mm.autogen.events`。String、Object、Boolean、Runnable、Intent、Context、Bundle、Bitmap、Notification、Cursor 分别使用 Java 或 Android 平台类型。

| 功能 | 本次核对的签名和语义 |
| --- | --- |
| 通知回复 | `com.tencent.mm.plugin.auto.service.MMAutoMessageReplyReceiver.onReceive(Context,Intent): void` 调用静态 `a3.s1.b(Intent): Bundle`，读取 `key_voice_reply_text`，使用 `bu1.a.c()/d()/b(): boolean` 三个静态门禁。沿用接收器 BEFORE、辅助方法和既有车载门禁处理。 |
| 消息身份 | `storage.f9` 继承 `dz0.q3`、`ln.d8`。实例方法 `I0(): long` 读 `field_msgSvrId: long`，`P0(): String` 读 `field_talker: String`，`D0(): int` 读 `field_isSend: int`。本地 ID、创建时间与消息类型仍由 `getMsgId(): long`、`getCreateTime(): long`、`getType(): int` 提供。 |
| 已读与头像 | `public boolean storage.m4.b0(String)` 为本类实例方法，包含 updateUnreadByTalker 分支。BEFORE 捕获当前会话轮次，AFTER 仅在正常返回 true 时提交。头像读取 `public static Bitmap com.tencent.mm.modelavatar.g.a(String)`。 |
| Emoji | `com.tencent.mm.booter.notification.m0.a(storage.f9,long,boolean,boolean,String,int,String,String,Intent,boolean): void` 直接调用 `com.tencent.mm.smiley.g.d(String): String`。两者为实例方法，沿用通知构建范围内的转换处理和调用者取消优化。 |
| 撤回 | `events.RevokeMsgEvent.g: in.hs`，`in.hs.c: storage.f9`。事件直接继承 `com.tencent.mm.sdk.event.IEvent`，沿用 `e(): boolean`。通知入口 `com.tencent.mm.booter.notification.NotificationItem.a(Context): void`，字段 `f: Notification`、`h: String`、`i: long`。 |
| 图片事件 | `dc0.l.l(gh5.z): jh5.b`、`handleDataFromRemote(gh5.z,y61.e): jh5.b`、`handleDataFromFile(gh5.z,rb0.d): jh5.b` AFTER。状态读取 `gh5.z.f(String): Object`。消息对象 `ks3.g` 继承 `ks3.h.d: int`，原始构造器按 localId、svrId、createTime、talker、type、…、isSender 注册字段，对应偏移 0、1、2、3、4、9。使用继承的 `getLong(int): long`、`getString(int): String`、`getInteger(int): int`。普通路径入口为实例方法 `m71.k0.z4(storage.f9,String,boolean): String`。 |
| 图片数据库与下载 | 静态 `fr0.j1.x(): fr0.b0`，唯一实例字段 `fr0.b0.f: lh5.k0`，`lh5.k0.f(String,String[],int): Cursor`。静态 `kj5.n0.c(Class): kj5.m` 解析服务 `pb0.y`，实现 `ob0.e.Kj(): pb0.x`。下载实现 `m71.j.b(long,com.tencent.mm.plugin.msg.MsgIdTalker,int,Object,int,pb0.w,int,boolean): int`，消息对构造器 `(long,String)`。VFS 静态 `com.tencent.mm.vfs.z6.i(String,boolean): String`，特殊解码静态 `com.tencent.mm.plugin.gif.MMWXGFJNI.wxam2PicBuf(byte[],int,int): byte[]`。 |
| 中图 | 静态 `pw5.e0.valueOf(String): pw5.e0` 取 MID_IMAGE，`pw5.x.a(storage.f9,pw5.e0): pw5.x` 创建描述，`pw5.y.g(pw5.x,Boolean,boolean,int,Object): String` 获取路径。沿用消息身份核对，解析失败仅跳过中图路径。 |
| 语音转写 | AFTER 观察服务端 ID getter。文件标识由 `storage.f9.C0(): String` 提供，当前账号由静态 `c61.y1.u(): String` 提供。静态 `w81.w0.Ij(): storage.lb`，继而 `storage.lb.r1(String): storage.kb` 读取缓存的 `field_msgId: long`、`field_content: String`。静态 `w81.w0.Kj(): w81.n1`，`w81.n1.r1(String): w81.d1` 取得音频记录。字段 b/x 为 String，m/e 为 long，g/h/i 为 int，分别为文件名/会话、本地/服务端 ID、已收/总字节数/状态。资源类型 AUDIO，媒体服务 `jq3.u0` 的实现 `pd0.b.kk(pw5.x,String,boolean): String`，VFS 静态 `z6.j(String): boolean`、`z6.k(String): long`。 |
| 语音事件 | `events.ExtTranslateVoiceEvent()` 直接继承 IEvent，g/h 为 `in.z8` / `in.a9`。输入 a/b/g 为 String，c/d/f 为 int，e 为 Runnable；输出 a 为 String、b 为 boolean。沿用原生事件和完成回调。 |

## 验证范围

ClawBot 转发专用入口、附发摘要抑制与文字转发保留正文各有独立画像，覆盖 **8.0.80 / 3200、3202、3204、3220**。转发页、入口配置、附发文本及文字正文处理的 DEX 核对、运行时签名及消息处理边界见 [ClawBot 普通转发](wechat-8.0.80-clawbot-forward-findings.md)。

主机单元测试 383 项通过。Debug、androidTest、Release 构建通过，三个 APK 均通过签名校验并匹配既有 release 证书。在指定真机用单独的 app_process 进程运行模块的 WeChatDescriptorChecks，加载已安装微信的类，42 项描述符检查通过。临时检查文件已清理。中图资源路径及图片字段顺序另做了 DEX 核对。

本次没有在微信主进程观察 hook 安装，也没有执行真实回复、应用内已读、收图、撤回、语音转写或通知显示验收。

## 手机构建 3202

样本来自 USB 调试连接的手机。`com.tencent.mm` 由 Google Play 安装，包管理器报告 `8.0.80 / 3202`，ABI 为 arm64-v8a。设备 base APK 的 SHA-256 为 `098fa3574e188a8b36bf85cef67db1fb312675a7fb94992052ebeca413ec4bcd`。APK、采集报告和原始 DEX 描述符保存在本地忽略目录 `.debug-artifacts/wechat-8.0.80-3202/`。

依据 DEX 类定义、字段和方法描述符、指令操作码和引用目标，逐项对比了上表涉及的 49 个类。3202 与 3200 的适配签名相同，代码为两组构建保留各自的精确匹配。下表给出 3202 的原始锚点，完整类型沿用上方 3200 表格。

| 功能 | 3202 的 DEX 锚点 |
| --- | --- |
| 通知回复 | `classes12.dex` 的 `MMAutoMessageReplyReceiver.onReceive(Context,Intent): void` 调用 `a3.s1.b(Intent): Bundle` 并读取 `key_voice_reply_text`。三次门禁调用依次为 `bu1.a.c()/d()/b(): boolean`。 |
| 已读、头像和 Emoji | `classes11.dex` 的 `storage.m4.b0(String): boolean` 保留 updateUnreadByTalker 分支。头像为 `com.tencent.mm.modelavatar.g.a(String): Bitmap`。`classes12.dex` 的 `notification.m0.a` 直接调用 `smiley.g.d(String): String`。 |
| 消息身份与撤回 | `classes11.dex` 的 `storage.f9` 经 `dz0.q3` 继承 `ln.d8`，从 `I0()/P0()/D0()` 读取服务端 ID、会话和发送方向。撤回负载仍为 `in.hs.c: storage.f9`，通知发布入口与字段仍为 `NotificationItem.a(Context): void` 和 `f/h/i`。 |
| 图片 | `dc0.l` 的三个收图入口、`gh5.z` 状态及 `ks3.g` 字段顺序一致，路径仍为 `m71.k0.z4`，普通图下载为 `m71.j.b`，中图资源由 `pw5.e0/x/y` 解析。 |
| 语音 | `c61.y1`、`w81.w0/n1/d1`、`storage.lb/kb`、`pd0.b`、`jq3.u0` 与 `pw5` 布局一致。`ExtTranslateVoiceEvent.g/h` 仍为 `in.z8/in.a9`。 |

回复接收器另以 JADX `--rename-flags none --single-class` 核对，输出保存在本地 `reply-receiver.java`。3.6.1 的 385 项主机单测通过。Debug、androidTest 和 Release 均使用既有 release 证书并通过 16 KB 对齐检查。手机在 Android 17 上通过 109 项 framework 回归（0 跳过）和 42 项已安装微信描述符检查。

Debug 重启微信后，从主进程日志确认通知回复精确匹配及车载门禁、独立已读、撤回、Emoji、头像及取消观察、图片事件和普通大图、语音 adapter 均就绪。图片事件记录 `midPath=true`。测试后已覆盖安装正式 3.6.1，测试 runner 和独立测试包均不在设备上。正式包重启微信后复核回复、车载门禁、Emoji、语音和头像就绪。真实消息收发、撤回触发、图片下载、语音转写完成和 OEM 通知显示仍待交互验收。

## 平板构建 3220

样本来自已连接平板的已安装包 `com.tencent.mm`，版本为 8.0.80 / 3220，ABI 为 arm64-v8a。base APK SHA-256 为 `024c53bfc192c463d56b66a676d9133f6d5b1cdcd435601d02d4f6632a333152`。APK 与原始 DEX 描述符解析结果保存在本地忽略目录 `.debug-artifacts/wechat-8.0.80-3220/`。以下使用与 3200 表相同的包名前缀和平台类型缩写。

| 功能 | 3220 的 DEX 签名与核对结果 |
| --- | --- |
| 通知回复 | 同一接收器的 `onReceive(Context,Intent): void` 调用静态 `z2.s1.b(Intent): Bundle` 及 `ys1.a.c()/d()/b(): boolean`。 |
| 消息身份与已读 | `storage.f9` 经 `xx0.q3` 继承 `lm.d8`。实例方法 `G0(): long`、`O0(): String`、`A0(): int` 分别读取 field_msgSvrId、field_talker、field_isSend。`storage.m4.b0(String): boolean` 含 updateUnreadByTalker 分支。 |
| 撤回、头像与 Emoji | `events.RevokeMsgEvent.g: im.hs`，`im.hs.c: storage.f9`。NotificationItem 字段及入口、头像入口与上表相同。通知构建方法 `m0.a` 仍直接调用 `smiley.g.d(String): String`。 |
| 图片事件与路径 | `ab0.l.l(bg5.z): eg5.b`、`handleDataFromRemote(bg5.z,s51.e): eg5.b`、`handleDataFromFile(bg5.z,oa0.d): eg5.b`。状态由 `bg5.z.f(String): Object` 读取。`fr3.g` 继承 `fr3.h`，其构造器中 localId、svrId、createTime、talker、type、isSender 的字段位置为 0、1、2、3、4、9。普通路径为 `g61.k0.i4(storage.f9,String,boolean): String`。 |
| 图片下载与中图 | 静态 `zp0.j1.x(): zp0.b0`、`zp0.b0.f: gg5.k0`、`gg5.k0.f(String,String[],int): Cursor`。静态 `fi5.n0.c(Class): fi5.m` 解析 ma0.y，`la0.e.Hj(): ma0.x` 返回下载接口。`g61.j.b(long,com.tencent.mm.plugin.msg.MsgIdTalker,int,Object,int,ma0.w,int,boolean): int`。中图使用 `jv5.e0.valueOf(String): jv5.e0`、`jv5.x.a(storage.f9,jv5.e0): jv5.x`、`jv5.y.g(jv5.x,Boolean,boolean,int,Object): String`。 |
| 语音 | `storage.f9.z0(): String` 取文件标识，静态 `w41.z1.u(): String` 取账号。静态 `q71.w0.Fj(): storage.lb` 与 `storage.lb.E1(String): storage.kb` 读取转写缓存；静态 `q71.w0.Hj(): q71.n1` 与 `q71.n1.E1(String): q71.d1` 读取音频记录。字段名与类型同 3200 表。媒体服务 ep3.u0 的实现 `mc0.b.hk(jv5.x,String,boolean): String` 含 getVoiceFullPath 分支。ExtTranslateVoiceEvent 的 g/h 分别为 im.z8 / im.a9，输入与完成回调字段同上表。 |

此前验证：383 项主机单元测试通过，Debug 和 androidTest APK 构建成功，Debug APK 的签名证书与项目现有 release 证书一致。平板独立 app_process 加载已安装微信，42 项描述符检查通过，临时文件已清理。3.6.1 的主机测试覆盖了 3220 的精确版本门禁。本轮仅连接 3202 手机，3220 的进程内 hook 安装、真实收发及通知交互仍待验证。

## 手机构建 3204

Google Play 安装的 arm64-v8a 手机样本，包管理器报告 `com.tencent.mm` **8.0.80 / 3204**。base APK 的 SHA-256 为 `0139420a0a3157ba0ee12aebafe14171b3b86d9bb8b291615196db060e28a719`。本地忽略目录 `.debug-artifacts/device/20261223-222838/` 下，`apks/` 保存 base 和 5 个 split，`apk-sha256.txt` 记录各包摘要，`probe/dex/` 与 `probe/sources/` 保存 DEX 和定点 JADX 输出。下列目标均在 base 中。

对照 3202 与 3204 的 81 个类，父类、接口、字段和方法描述符一致。比对指令、引用和操作数后，差异限于 ClawBot 两处资源 ID 与 MMEditText.setFilters 的字符串指令宽度和跳转距离。完整类型、静态性与回调时机沿用本文 3200 手机表及 [ClawBot 专题](wechat-8.0.80-clawbot-forward-findings.md#手机构建-3204)。

| 功能 | 3204 核对结果 |
| --- | --- |
| 回复 | classes12.dex 的接收器调用 a3.s1.b，取 key_voice_reply_text，门禁依次为 bu1.a.c、d、b。验签失败仍保留原生回复。 |
| 图片 | dc0.l 的三个入口、ks3.g 的 0/1/2/3/4/9 偏移、m71.k0.z4、ob0.e.Kj、m71.j.b、pw5.y.g 的参数与掩码一致。中图失败保留缩略图或占位。 |
| 撤回、已读、头像 | NotificationItem 与 in.hs.c 使用 storage.f9.I0/P0 对应的服务端 ID 和会话。storage.m4.b0 仍含 updateUnreadByTalker，头像服务为 modelavatar.g.a。 |
| Emoji、语音 | notification.m0.a 直接调用 smiley.g.d。语音仍用 w81.w0.Ij/Kj、两处 r1、pw5 的 AUDIO 与 in.z8/a9 回调。失败保留原转换或语音占位。 |
| 键盘、ClawBot | MMEditText 和 MMCustomEditText 均声明 onKeyPreIme(int,android.view.KeyEvent): boolean，保持无版本白名单。转发入口 recent.d0.H7、摘要 oz.a.Kj/Lj/Mj 及正文路径按手机画像校验。 |

微信主进程按版本名和长版本码同时匹配。通知增强及子开关、键盘和 ClawBot 独立控制。回复、图片、撤回使用独立 3204 标签并与 3200、3202 共用探测分组，Emoji 复用同名签名。缓存修订号升至 5。精确验签失败停用对应增强，独立已读、头像、语音和 ClawBot 不探测未知码。

探针自检及 450 项主机单测通过，Debug、androidTest、Release 均通过现有 release 证书验签。语义回复分支 badcadb 加本次适配后的 513 项主机单测通过。手机 Android 17 同签名语义版 Debug 实测 framework 109/109、跳过 0 项，微信描述符 14 项通过，两次均返回 INSTRUMENTATION_CODE -1。Debug 确认 read_hook_ready、recall_ready、events_ready（midPath=true）、large_ready 均精确命中。覆盖语义版 Release 后确认测试入口已移除，微信主进程 profile_ready 精确命中 3204，车载门禁、Emoji、头像、语音、键盘与 ClawBot 入口、摘要和正文均就绪。SystemUI 重启后确认 Markdown、头像、折叠、紧凑和通知头部 hook 就绪。未验证真实收发、语义建议展示、撤回、转写、转发及通知交互。
