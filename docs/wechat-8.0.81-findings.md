# 微信 8.0.81 平板构建 3240

目标为 Android 16 平板上小米应用商店安装的 arm64-v8a 版本。只含 base APK，SHA-256 为 `9c95d2d2ce0c2d448dd199e061c5f17601a7325d9746e60cfcdc581057dbd1ef`。本地忽略目录 `.debug-artifacts/device/20261222-220844/` 下，`apks/` 保存样本，`probe/dex/base/` 为 18 个 DEX，`probe/sources/sources/` 为回复链路定点 JADX 输出。其余签名按 DEX 定义和调用指令核对。下文 storage、events、notification 分别指 com.tencent.mm.storage、com.tencent.mm.autogen.events、com.tencent.mm.booter.notification。

## 通知链路

以下均为微信主进程。精确匹配要求版本名和构建码同时命中。通知增强和相应子开关控制安装。只有回复、图片、撤回、Emoji 对同名未知码保留完整签名唯一命中的实验性探测，缓存修订号为 4。精确签名失败不借用其他构建。各项独立降级。

| 功能 | DEX 证据及行为 |
| --- | --- |
| 回复 | `com.tencent.mm.plugin.auto.service.MMAutoMessageReplyReceiver.onReceive(Context,Intent):void` 读取 key_voice_reply_text，使用静态 `a3.s1.b(Intent):Bundle` 和静态 `rv1.a.d()/f()/b():boolean`。接收器 BEFORE 及原生动作优先策略不变，画像拒绝时关闭合成路径。探针的接收器单元素数组与源码 RECEIVER_CANDIDATES 等价。 |
| 身份与撤回 | `storage.i9 → oz0.q3 → tm.d8`。实例 G0():long、N0():String、C0():int、B0():String 分别读 field_msgSvrId、field_talker、field_isSend、field_imgPath，另用 getMsgId():long、getCreateTime():long、getType():int。`notification.NotificationItem.a(Context):void` 及 f:Notification、h:String、i:long 对应通知、会话和服务端 ID。`events.RevokeMsgEvent.g:qm.ls`，其 c:storage.i9，经 `com.tencent.mm.sdk.event.IEvent.e():boolean` 发布。两端就绪且 ID 匹配才裁剪。 |
| 已读与头像 | `storage.n4.e0(String):boolean` 为含 updateUnreadByTalker 的公开实例方法，BEFORE 捕获轮次，AFTER 正常返回 true 才提交。头像为静态 `com.tencent.mm.modelavatar.g.a(String):Bitmap`，失败保留原图。 |
| Emoji | 实例 `notification.c0.h(storage.i9,long,boolean,boolean,String,int,String,String,Intent,boolean,int[],boolean):void` 两处直接调用实例 `com.tencent.mm.smiley.g.d(String):String`。去优化 h 并仅在其 BEFORE 到 AFTER 之间保留原字符。失败保留微信转换。 |
| 图片 | `dc0.l.l(zk5.z):cl5.b`、`handleDataFromRemote(zk5.z,k71.e):cl5.b`、`handleDataFromFile(zk5.z,rb0.d):cl5.b` 实例 AFTER，读取 `zk5.z.f(String):Object`。`iv3.g` 继承 iv3.h.d:int，构造器注册 localId、svrId、createTime、talker、type、isSender 偏移 0、1、2、3、4、9，沿用 getLong(int):long、getString(int):String、getInteger(int):int。实例 `y71.k0.z4(storage.i9,String,boolean):String` 和静态 `com.tencent.mm.vfs.d7.i(String,boolean):String` 解析路径。 |
| 大图 | 静态 `jr0.i1.x():jr0.a0`，字段 f:el5.k0，实例 `el5.k0.f(String,String[],int):Cursor`。静态 `dn5.n0.c(Class):dn5.m` 解析 pb0.y，由 ob0.e.Yj():pb0.x 返回接口。实例 `y71.j.b(long,com.tencent.mm.plugin.msg.MsgIdTalker,int,Object,int,pb0.w,int,boolean):int`，消息对构造参数 long、String。静态 `com.tencent.mm.plugin.gif.MMWXGFJNI.wxam2PicBuf(byte[],int,int):byte[]`。 |
| 中图 | 仅精确命中时用静态 `i06.e0.valueOf(String):i06.e0` 取 MID_IMAGE，`i06.x.a(storage.i9,i06.e0):i06.x` 和 `i06.y.h(i06.x,Boolean,boolean,int,Object):String`，默认参数掩码 3。失败保留缩略图或占位。 |
| 语音 | AFTER 观察 G0。静态 o61.z1.u():String 取账号。静态 j91.w0.Sj():storage.tb，实例 storage.tb.x1(String):storage.sb 读 field_msgId:long、field_content:String。静态 j91.w0.Yj():j91.n1，实例 j91.n1.E1(String):j91.d1 按 FileName 查询，b/x:String、m/e:long、g/h/i:int。AUDIO 资源经 et3.u0 实现 pd0.b.Ak(i06.x,String,boolean):String 获取，VFS d7.j(String):boolean、k(String):long。events.ExtTranslateVoiceEvent() 继承 IEvent，g:qm.b9 的 a/b/g:String、c/d/f:int、e:Runnable，h:qm.c9 的 a:String、b:boolean。失败保留占位。 |

## 独立聊天开关

键盘无版本白名单。com.tencent.mm.ui.widget.MMEditText 与同包 cedit.api.MMCustomEditText 均声明 onKeyPreIme(int,KeyEvent):boolean。后者的 getInputExtras(boolean):Bundle 由解析器校验。

ClawBot 精确启用，入口、附发摘要和文字正文分别解析。选人页 `com.tencent.mm.ui.mvvm.uic.conversation.recent.e0.R7(bx5.n0,boolean):void` 检查 r90.b0 转发动作和入口标记，调用 rm0.p3.pk():boolean。该方法调用 mf2.d.nk(aj5.e,boolean):int 读取 RepairerConfigShowWeClawBotEntrance，去优化 pk，保留原联系人资格检查。

- uv.z.C(tg6.l,kotlin.coroutines.Continuation):Object 调用 cz.a.Zj(String,String,long,String,long):boolean 和 Yj(String,String,String,long):void。com.tencent.mm.pluginsdk.model.app.k0 的静态 Z(同包 s0):boolean 调用 cz.a.ak(String,String,long,String):boolean 与静态 kv3.r.c(int):boolean。s0.b:String、a:oz0.r、oz0.r.i:int。保留合并记录及仅摘要路径。
- cz.a.Rj(storage.i9)、Sj(String,String,long)、Tj(String,storage.i9) 均返回 String。调用者包括 iy5.c5.ik(String,String,int,int,long,String,String,String,String):void、tb5.f.b(i81.s1):i81.n1，i81.s1.b:String。多选入口为 com.tencent.mm.ui.chatting.g5.a(androidx.appcompat.app.AppCompatActivity,String,List,String,boolean,storage.a4,boolean,String,tg6.a):void。正文用 storage.i9.c3():boolean、j():String、tm.d8.C0/N0、静态 storage.a4.Y4(String):boolean 和静态 com.tencent.mm.ui.chatting.n3.c(String,int,boolean):String。解析失败保留原生路径。

## 验证

主机 449 项通过。真机 Debug 同包 runner 的框架回归 109/109 通过，0 跳过，已安装微信描述符 14 组通过，包括中图和 ClawBot。签名 Release 覆盖后已移除临时 runner。Debug 微信主进程出现 profile_ready、car_mode_bypass_ready、read_hook_ready、recall_ready、emoji_hook_ready、events_ready（midPath=true）、large_ready、adapter_ready、lookup_ready 和 keyboard_hook_ready。未观察到 ClawBot 安装日志。未重启 SystemUI，未做真实消息收发、下载、转写、转发或通知交互验收。
