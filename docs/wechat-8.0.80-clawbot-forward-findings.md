# 微信 8.0.80 的 ClawBot 普通转发

[微信 8.0.81 / 3240 平板核对记录](wechat-8.0.81-findings.md)中，新构建入口为 recent.e0.R7，摘要服务为 cz.a。新版完整签名单列，不复用 3220 的类名。

## 样本与范围

分析使用已归档的 `com.tencent.mm` 8.0.80 `3200`、`3202`、`3220` base APK。样本来源、SHA-256 和构建对应关系见 [8.0.80 适配记录](wechat-8.0.80-findings.md)。原始 DEX 引用和定点 JADX 输出保存在忽略目录 `.debug-artifacts/wechat-8.0.80-forward-investigation/`。本次跟踪普通消息的收件人选择，验证方式为 APK 静态核对。

## 手机构建 3204

[3204 手机样本](wechat-8.0.80-findings.md#手机构建-3204) 的入口、摘要与正文完整签名沿用下表 3202 列。对照两个 base APK，recent.d0.H7 与 chatting.f5.a 分别有 4 个和 1 个资源 ID 常量变化，方法引用、参数和分支保持一致。图片、文件、视频的 hc0.e.L7、mv.z.invokeSuspend、pk0.x0.C 仍调用附发摘要助手。入口和摘要分别校验，正文依赖摘要安装成功。独立转发开关默认关闭，3204 手机语义版 Debug 和 Release 均观察到入口和摘要的 ready 及正文 text_ready，未验证实际投递。

## 微信原生的 ClawBot 转发入口

微信通过内部用户名以 `@weclaw` 结尾识别 ClawBot。`3200` 和 `3202` 的判断为 `com.tencent.mm.storage.z3.O4(String): boolean`，`3220` 为 `com.tencent.mm.storage.z3.N4(String): boolean`。

| 阶段 | 3200 / 3202 | 3220 | 行为 |
| --- | --- | --- | --- |
| 构造转发页 Intent | `ru5.c0.Hj(Context,lp.a,Class,oa3.s): void` | `lt5.c0.Ej(Context,lo.a,Class,j93.s): void` | 转发参数的 `h` 字段为 `false` 时移除 `KEY_IS_SUPPORT_FORWARD_TO_CLAWBOT`。 |
| 显示专用入口 | `com.tencent.mm.ui.mvvm.uic.conversation.recent.d0.H7(lt5.n0,boolean): void`，调用 `om0.p3.Zj(): boolean` | 同包 `d0.J7(fs5.n0,boolean): void`，调用 `jl0.p3.Wj(): boolean` | 同时检查 Intent 标记、`clicfg_android_show_weclaw_bot_forward_entrance` 和可用的本地机器人联系人。 |
| 生成专用候选 | `r90.z0.b(): List` | `o80.z0.b(): List` | 从 ChatBot 服务的账号集合取候选，剔除占位用户名 `@weclaw`，检查本地联系人记录和类型标志。`3202` 的联系人判断为 `com.tencent.mm.contact.s.s2(): boolean`，条件为 `(getType() & 1) != 0`。 |

`clicfg_forward_to_clawbot_contact` 出现在收件人选中后的 `t90.q0.M7(List): void`（3200/3202）或 `q80.q0.O7(List): void`（3220），用于判断聊天记录 ZIP 分支，与入口开关是两个配置。本文只记录该配置的调用位置。

`com.tencent.mm.storage.k4.I(String,String,List): String` 包含查询模式 `@all.contact.without.chatroom.without.openim.without.chatbot`，会追加 `username not like 'wxid_wi_%'`。三个样本的引用来自标签联系人列表和标签组合界面。普通转发页使用下文所列的数据源。

## 普通转发的共同过滤点

普通转发通过 `yh0.q0.Oj(Context,boolean,boolean,boolean): Intent`（3200/3202）或 `vg0.q0.Lj(Context,boolean,boolean,boolean): Intent`（3220）启动 `com.tencent.mm.ui.mvvm.MvvmContactListUI`。页面初始化时，状态构造器先把 Intent 的 `block_contact` 和 `Select_block_List` 加入 `n0.q`，再把 ChatBot 服务返回的整组用户名追加到同一个 `HashSet`。这一步独立于 `KEY_IS_SUPPORT_FORWARD_TO_CLAWBOT`，因此专用入口开启时，普通收件人依然会排除这组账号。加入集合以 ChatBot 服务返回的成员为准。`@weclaw` 是从中识别具体 ClawBot 账号的后缀。

| 位置 | 3200 / 3202 | 3220 |
| --- | --- | --- |
| 构造选人状态并追加机器人用户名 | `rt5.h5.H7(): jh5.a`，写入 `lt5.n0.q: HashSet` | `ls5.h5.J7(): eg5.a`，写入 `fs5.n0.q: HashSet` |
| 取得机器人用户名集合 | `om0.p3.Oj(): Set` | `jl0.p3.Lj(): Set` |
| 最近聊天消费排除集合 | `com.tencent.mm.ui.mvvm.uic.conversation.recent.j.invoke(): Object` 将 `n0.q` 交给 `ft5.w.g: HashSet`，`ft5.w.d(List): List` 跳过集合中的用户名 | 同包 `recent.j.invoke(): Object` 将 `n0.q` 交给 `zr5.w.g: HashSet`，`zr5.w.d(List): List` 执行同一判断 |
| 联系人搜索消费排除集合 | `com.tencent.mm.ui.mvvm.uic.conversation.recent.y0.invoke(Object): Object` 将 `n0.q` 写入 `qa3.u.l`，`com.tencent.mm.plugin.fts.logic.y0.r(qa3.v): void` 用该集合初始化去重集合 | 同包 `recent.y0.invoke(Object): Object` 写入 `l93.u.l`，`com.tencent.mm.plugin.fts.logic.y0.r(l93.v): void` 执行同一判断 |

最近聊天先查询 `rconversation`，按顶层会话、折叠会话等条件取得候选。`ft5.w.d(List)` 再让 `ij5.d.b(List): List` 检查本地 `rcontact`，其中包含 `(verifyFlag & 8) = 0`，最后按 `g.contains(username)` 排除候选。另一个由 `recent.g` 选择的 `ft5.q.onCreate()` / `zr5.q.onCreate()` 分支对包含 `@` 的用户名只保留 `@openim`，在读取同一排除集合前就会丢掉 `@weclaw`。常规 `ForwardFeatureService` 调用上述 Intent 构造器时第二个布尔形参传 `false`，选择的是 `recent.k` 对应的 `w` 分支。

联系人搜索的 FTS 请求使用 `b = 16`、类型 `131072` / `131081`。`SearchContactTask` 从游标读取用户名并调用 `HashSet.add(username)`。机器人用户名已经存在于集合里，`add` 返回 `false`，该行就不会被转换成搜索结果。请求 `b = 32` 的群聊搜索也复用这份排除集合。普通联系人候选仍须先命中 FTS 索引和关键词。

## 普通文本的可行性

普通列表与专用入口最终都能将用户名交给 `t90.q0.M7(List): void` / `q80.q0.O7(List): void`。在普通列表里，提交选中结果走 `t90.b0.invoke(Object): Object` / `q80.b0.invoke(Object): Object`。普通文本对应 `r90.i0.k8(String): void` / `o80.i0.n8(String): void`，检查正文和收件人非空后，调用常规文本发送接口。已核对的文本处理分支允许把真实 `@weclaw` 用户名传给发送接口。机器人接收成功仍需真机验证。

在 `3202` 中继续追到 `ru5.d5.Sj(String,String,int,int): void`。它传入空的原消息会话和 `0` 作为原消息 ID，底层 `Uj(String,String,int,int,long,String,String,String,String): void` 直接把正文和收件人交给文本发送对象。`Uj` 中另外存在针对 `@weclaw` 的原消息摘要转换判断，普通文本这里没有携带触发它所需的原消息引用。

做验证时，入口可落在 `rt5.h5.H7()` / `ls5.h5.J7()` 返回选人状态之后、列表或 FTS 读取 `q` 之前。范围限定为普通文本转发，只恢复本机已绑定、可用并且用户名以 `@weclaw` 结尾的真实账号，保留来自 `block_contact` 和 `Select_block_List` 的显式排除。若目标没有进入最近会话查询或联系人索引，恢复名单后仍需在当前页面的数据源补入该候选。这个方案沿用现有选择、确认和发送流程。验证时分别检查最近聊天、按昵称搜索、单次发送以及机器人端实际收到文本。

以上静态调查确认了两处列表共用的客户端过滤。服务端投递仍待验证。

## 模块实现

「聊天与输入 → 转发到 ClawBot」默认关闭，控制入口、附发摘要和文字正文处理。用户在现有实现中观察到 ClawBot 位于「转发到其他应用」，普通联系人列表仍使用微信的排除规则。文字、图片和媒体走同一套入口逻辑，按转发选人页的操作标记识别页面。合并聊天记录沿用微信原生的选择、确认、打包和发送规则。

| 签名 | 8.0.80 / 3200、3202 | 8.0.80 / 3220 |
| --- | --- | --- |
| 渲染前恢复入口标记 | `com.tencent.mm.ui.mvvm.uic.conversation.recent.d0.H7(lt5.n0,boolean): void` | 同包 `d0.J7(fs5.n0,boolean): void` |
| 取得选人页 Activity | `xp5.o.getActivity(): androidx.appcompat.app.AppCompatActivity` | `ro5.o.getActivity(): androidx.appcompat.app.AppCompatActivity` |
| 转发操作标记 | `key_intent_action_uic_list` 包含 `r90.b0` | 同一键包含 `o80.b0` |
| 入口配置读取 | `ud2.d.Xj(jf5.e,boolean): int` | `rc2.d.Vj(ee5.e,boolean): int` |
| 配置读取的直接调用者 | `om0.p3.Zj(): boolean` | `jl0.p3.Wj(): boolean` |

原始 DEX 对应本篇首节的三份样本。转发标记来自 `ForwardFeatureService` 和 `com.tencent.mm.ui.transmit.MsgRetransmitUI` 注册的操作 UIC，对应单独转发和经旧转发入口进入 MVVM 选人页的路径。模块在页头读取 Intent 之前补上 `KEY_IS_SUPPORT_FORWARD_TO_CLAWBOT`，并仅对传入 `com.tencent.mm.repairer.config.chatbot.RepairerConfigShowWeClawBotEntrance` 的配置读取返回开启值 `1`。微信继续检查已绑定且有效的本地机器人联系人。普通收件人和搜索的排除集合，以及 `clicfg_forward_to_clawbot_contact` 控制的 ZIP 分支，继续使用原生逻辑。

版本门禁、运行时诊断和回归场景见 [微信适配 skill](../.agents/skills/adapt-wechat/SKILL.md)。

## 去掉随原内容附发的文字摘要

单张图片的原生发送链会在图片上传准备阶段另发一条文本。它从原消息取得发送人和创建时间，再用摘要生成时刻、原消息本地 ID 及图片扩展名生成显示文件名。普通文件和视频也通过同一个助手附发文本。图片、文件、视频的原发送任务随后继续。

| 用途 | 8.0.80 / 3200、3202 | 8.0.80 / 3220 |
| --- | --- | --- |
| 附发文本的消息写入和发送 | `oz.a.Kj(String,String,String,long): void` | `ny.a.Hj(String,String,String,long): void` |
| 根据原消息生成并附发摘要 | `oz.a.Lj(String,String,long,String,long): boolean` | `ny.a.Ij(String,String,long,String,long): boolean` |
| 同时被附发和原生文本转换使用的发送助手 | `oz.a.Mj(String,String,long,String): boolean` | `ny.a.Jj(String,String,long,String): boolean` |
| 聊天记录发送准备范围 | `kw.u.C(ob6.l,kotlin.coroutines.Continuation): Object` | `jv.u.H(eb6.l,kotlin.coroutines.Continuation): Object` |
| 旧应用消息发送范围 | 静态 `com.tencent.mm.pluginsdk.model.app.k0.W(com.tencent.mm.pluginsdk.model.app.s0): boolean` | 同左 |
| 旧应用消息收件人 | `s0.b: String` | 同左 |
| 旧应用消息类型读取 | `s0.a: dz0.r`、`dz0.r.i: int` | `s0.a: xx0.r`、`xx0.r.i: int` |
| 旧应用消息是否以摘要替换原消息 | 静态 `ms3.p.c(int): boolean` | 静态 `hr3.p.c(int): boolean` |

证据来自本篇首节的归档 APK 和本地忽略目录中的 `summary-invocations.txt`。3200/3202 的图片、文件和视频调用者分别是 `hc0.e.L7(ub0.a,com.tencent.mm.storage.f9): tb0.l`、`mv.z.invokeSuspend(Object): Object`、`pk0.x0.C(ob6.l,kotlin.coroutines.Continuation): Object`。3220 对应 `eb0.e.N7(ra0.a,com.tencent.mm.storage.f9): qa0.l`、`lu.x.invokeSuspend(Object): Object`、`mj0.x0.H(eb6.l,kotlin.coroutines.Continuation): Object`。这些调用者均忽略附发摘要助手的返回值。

附发文本的 hook 在「转发到 ClawBot」开启时作用于 `@weclaw`。旧应用消息发送先检查独立开关，再从 `s0.b` 检查收件人。仅为命中的调用读取消息类型及判断原生发送策略。聊天记录准备过程保留原生行为，包括其直接调用附发助手的分支。旧应用消息发送仅在原生类型判断会继续发送原内容，而且类型不是合并聊天记录的 `19` 时跳过摘要。只有摘要发送路径的非文字消息及其他收件人继续沿用微信逻辑。

## 文字转发保留正文

逐条转发可能把摘要作为发送正文。已有正文的发送入口和 ClawBot 发送对象构造器也会尝试用摘要替换正文。本模块在这些方法同步运行时识别 ClawBot 目标，并在摘要生成处使用微信的文字类型判断。逐条转发通过原生正文提取方法取得正文和换行。已准备好正文的调用返回空摘要，由微信回退到原发送内容。聊天记录处理和其他收件人继续走原生发送。

| 签名 | 8.0.80 / 3200、3202 | 8.0.80 / 3220 |
| --- | --- | --- |
| 摘要生成 | `oz.a.Hj(com.tencent.mm.storage.f9): String` | `ny.a.Ej(com.tencent.mm.storage.f9): String` |
| 逐条转发范围 | `com.tencent.mm.ui.chatting.f5.a(AppCompatActivity,String,List,String,boolean,com.tencent.mm.storage.z3,boolean,String,ob6.a): void` | 同方法，最后一个参数为 `eb6.a` |
| 已有正文的发送范围 | `ru5.d5.Uj(String,String,int,int,long,String,String,String,String): void` | `lt5.d5.Rj(String,String,int,int,long,String,String,String,String): void` |
| ClawBot 发送对象构造范围 | `g85.f.d(w71.s1): w71.n1`，`w71.s1.b: String` 为收件人 | `b75.f.l(q61.s1): q61.n1`，`q61.s1.b: String` 为收件人 |
| 转发类型与正文 | `f9.b3(): boolean`、`f9.j(): String` | `f9.Z2(): boolean`、`f9.j(): String` |
| 发出方向、原会话与群聊判断 | `ln.d8.D0(): int`、`ln.d8.P0(): String`、静态 `com.tencent.mm.storage.z3.V4(String): boolean` | `lm.d8.A0(): int`、`lm.d8.O0(): String`、静态 `com.tencent.mm.storage.z3.U4(String): boolean` |
| 提取正文 | 静态 `com.tencent.mm.ui.chatting.n3.a(String,int,boolean): String` | 同左 |

`oz.a.Ij(String,String,long): String` 和 `oz.a.Jj(String,com.tencent.mm.storage.f9): String` 是摘要生成的直接调用者，3220 对应 `ny.a.Fj` 和 `ny.a.Gj`。它们和直接调用摘要生成的 `f5.a`、文本发送入口一起取消优化。方法和字段依据首节归档 APK 的原始 DEX 核对，调用链位于忽略目录中的 `summary-invocations.txt`。文字适配在附发摘要 hook 安装成功后继续安装；附发摘要安装失败时不会继续安装文字适配，仅文字适配失败时使用微信原生文字路径，已安装的图片和媒体摘要 hook 可以继续工作。

## 实现验证

397 项主机单测及 Debug、androidTest 构建通过。使用现有 release 证书签名的 Debug 包覆盖安装后，8.0.80 / 3202 真机通过 109 项 framework 回归和 45 项已安装微信描述符检查，主进程记录 `stage=ready`。从文件传输助手逐条转发图片和打开合并转发选人页时，均观察到 `stage=entrance_config_enabled`。这两次操作停在选人页。专用候选的可见性、文字和视频的实机交互以及实际投递仍待验证。

附发摘要改动后，401 项主机单测和 Debug、androidTest 构建通过。现有 release 证书签名的 Debug 包覆盖安装后，3202 真机通过 109 项 framework 回归和 46 项微信描述符检查。微信主进程同时记录入口和摘要 hook 的 `stage=ready`。新版本的实际投递和收件表现仍待验证。

文字正文改动后，403 项主机单测和 Debug、androidTest 构建通过。使用现有 release 证书签名的 Debug 包覆盖安装后，3202 真机通过 109 项 framework 回归和 47 项描述符检查，主进程记录 `stage=text_ready`。文字实际投递仍待验证。

## 参考项目

- WeKit 用 `MicroMsg.SelectConversationUI`、`doClickUser=%s` 定位传统选择页的点击回调。 [WeKit `ConversationAggregation.kt`](https://github.com/Ujhhgtg/WeKit/blob/b51532bf3427348af824d7d704e55081fac9ca55/app/src/main/java/dev/ujhhgtg/wekit/features/items/chat/ConversationAggregation.kt)
- WCX 修改选择页的 `max_limit_num` 处理批量人数限制。它自己的联系人选择器额外按用户名、别名、备注和昵称中的 `clawbot` 纳入候选。 [WCX 人数限制](https://github.com/Johnny520/wcx/blob/99370ada106755c38f4a3fd621f4a6651ee92e1e/app/src/main/java/com/Johnny/wcx/features/items/contacts/RemoveMessageBatchForwardLimit.kt) · [WCX 联系人查询](https://github.com/Johnny520/wcx/blob/99370ada106755c38f4a3fd621f4a6651ee92e1e/app/src/main/java/h/Hchat/hooks/api/contact/WeChatContactApi.java)
