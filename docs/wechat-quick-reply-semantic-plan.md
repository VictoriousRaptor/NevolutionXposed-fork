# 微信通知栏超轻量端侧语义快捷回复调研与实施方案

> **Phase 2A 已实现并通过离线评测与主机单元测试。** 真机 instrumentation、微信运行时加载与 OEM 通知栏交互待验证。
>
> Stage 0 在 200 条合成样本上通过。精确意图召回率 **56.0%**（56/100），已接受正例准确率 **93.3%**（56/60），计入已接受负例后的精确率 **90.3%**（56/62），负例误报率 **2.0%**（2/100）。构建时 float 与 INT8 的平均／最大余弦误差分别为 **4.04724e-5 / 8.68678e-5**，parity 样本的最大意图分数差为 **0.00301433**。内置模型采用中文词表上的 PCA-128 + ABTT（语气词降权 `0.5`，完成体「了」保留 `0.7` 权重），含 18,000 个词元、18 个意图（含 5 个 Sink）和 187 条锚点，原始大小 2,541,805 字节，ZIP 为 2,342,989 字节。
>
> 适用基线：NevolutionXposed `3.10.0`（`versionCode 26`，libxposed API 102，`staticScope=true`，`minSdk 26` / `targetSdk 34` / `compileSdk 37.2`）
> 前序背景：承接「ColorOS 智能快捷回复调研」结论：
> 1. 第一阶段（上下文感知规则 + `A 还是 B` 动态槽位抽取 + 细分问句/状态/礼貌场景）已落地于 `QuickReply.java` 与 `MessagingBuilder.java`。
> 2. 真机只读探测已确认 ColorOS 端侧引擎 `com.oplus.aiunit/.core.AIUnitService` 受 OEM 签名权限 `com.oplus.permission.safe.AUTHENTICATE`（`prot=signature`）保护，微信、本模块与 SystemUI 均无调用权限，且系统内 `cloud_ai_auto_reply` 为云端能力。因此，跨机型、纯本地的语义增强必须走模块独立端侧路线。

---

## 1. 核心问题与调研结论摘要

### 1.1 目标与约束

在 **不自己收集、标注、维护聊天语料** 的前提下，为 `QuickReply` 提供可选的超轻量端侧意图检索。模型就绪时优先识别口语同义表达与隐含意图（例如“地铁还要几站”“那个文档发群里了没”“待会儿有空聊两句吗”），无法判定时交给确定性规则。

1. **零语料维护**：不建设自有标注数据集，不维护训练管线；中文语义知识全部复用开源预训练模型。
2. **固定回复短语**：语义模型只从预设短语池选取回复，低置信度时交给规则。规则也未命中时提供 `{"好的", "收到"}`。
3. **适配 libxposed API 102 注入边界**：
   - 运行在 `com.tencent.mm` 主进程通知热路径，不能阻断通知发布或拖垮宿主稳定性；
   - 微信对模块包通常不可见（`3.5.2` 已验证不可依赖微信查询模块包），不能强依赖跨包 `bindService` / `ContentProvider` 唤醒后台进程；
   - 遵循 `RemotePreferenceStore` 开关门禁、关闭即零加载开销、16 KB 页面对齐要求及日志零明文脱敏红线。

### 1.2 市场与开源现状的坦诚结论

**结论一：市面上目前没有“开箱即用、面向 Android 中文通知栏”的开源 Smart Reply SDK。**

| 现有方案 / 开源库 | 定位 | 为什么不能直接拿来用 |
| :--- | :--- | :--- |
| **Google ML Kit Smart Reply** | 端侧对话回复 SDK | 官方长期**仅支持英文**，中文直接返回 `NOT_SUPPORTED_LANGUAGE`，且模型闭源。 |
| **Android `TextClassifier.suggestConversationActions`** | AOSP 系统框架 API | 内置 `actions_suggestions.universal.model` 对中文口语支持弱；实机探测 ColorOS 默认绑定标准 AOSP `android.ext.services`，无国产化中文回复模型。 |
| **HanLP v1（Portable）** | 纯 Java 中文基础 NLP | 仅提供分词、词性、NER 等基础词法能力，不含预训练中文对话意图/语义模型；若外挂开源中文 Word2Vec（如腾讯/FastText 词向量），词表动辄数百 MB 至数 GB 且缺乏句级语义。 |
| **JFastText / TextCNN / SetFit** | 轻量分类 / 少样本训练框架 | 属于**有监督/少样本训练框架**，必须准备并持续维护标注语料，不符合“不维护语料”的诉求。 |
| **ColorOS `com.oplus.aiunit` / `aiwriter`** | OEM 系统端侧引擎 | 受 `signature` 级权限与包白名单隔离，且回复能力偏云端，无法在当前 `staticScope` 内合法直连。 |

**结论二：但开源社区已有成熟的“零语料维护”上游模型与蒸馏工具链，可以极低成本组装出真正适配本项目的方案。**

关键在于**转换建模范式**：放弃“收集聊天语料训练分类器”，改用 **「预训练中文语义向量 + 声明式意图原型检索（Semantic Router）」**——项目只需维护一份约 100 行的 JSON 意图配置（15–20 个意图 × 每个意图 3–5 句短原型 + 反例吸收槽），完全不需要标注语料或训练模型。

---

## 2. 三大零语料开源范式深度对比

### 2.1 范式全景对照

| 维度 | 范式 A：Model2Vec 无语料静态蒸馏（**推荐优先验证 / Phase 2A**） | 范式 B：4 层上下文 Transformer 端侧检索（**高阶可选 / Phase 2B**） | 范式 C：中文零样本 NLI / Cross-Encoder（**仅作可选灰区复核**） |
| :--- | :--- | :--- | :--- |
| **代表开源模型与库** | 教师：`BAAI/bge-small-zh-v1.5`（MIT）<br>蒸馏：`MinishLab/model2vec`（MIT）<br>词表：`fxsjy/jieba` `dict.txt`（MIT）<br>（备选对照：`static-similarity-mrl-multilingual-v1` 中文裁剪版） | 模型：`BAAI/bge-small-zh-v1.5`（4 层 512d，24M 参数，MIT；或 `Xenova/bge-small-zh-v1.5` INT8 ONNX）<br>运行时：`com.google.ai.edge.litert`（Apache-2.0）或 `onnxruntime-android`（MIT） | `damo/nlp_structbert_zero-shot-classification_chinese-tiny`（4 层 312d，~9M 参数，Apache-2.0）；<br>`Erlangshen-Roberta-110M-NLI` / `GLiClass-multilang`（110M–250M） |
| **语料维护成本** | **零**（Model2Vec 蒸馏完全 data-free；仅需维护 ~100 行意图原型表） | **零**（直接复现预训练权重；仅需维护 ~100 行意图原型表） | **零**（直接传中文假设句，如“这句话在问到了没”） |
| **模型体积（INT8）** | **1.5 ~ 2.6 MB**（15k–20k 词 × 96–128d INT8） | **~25 ~ 32 MB**（权重）+ **~2 MB**（LiteRT `arm64-v8a`）或 **~4–16 MB**（ORT `arm64-v8a`） | `structbert-tiny` **~10 MB**；`Erlangshen` / `GLiClass` **100+ MB**（过大） |
| **原生 `.so` 依赖** | **无（纯 Java 实现）** | 有（需 `libtensorflowlite_jni.so` 或 `libonnxruntime.so`） | 有（同范式 B） |
| **单条消息推理耗时** | **< 0.5 ms**（纯查表累加，同步热路径无感） | **~10 ~ 25 ms**（骁龙 8 系，INT8 CPU 2 线程，`max_len=48`）；中端机 30 ~ 60 ms | 随候选意图数 $N$ 线性放大（15 意图 × 6 ms ≈ 90 ms）；仅单次复核约 5 ~ 10 ms |
| **语义理解能力** | **中高**：同义词/口语泛化强；但属**词袋平均**，对词序与否定反转敏感 | **高**：4 层 Self-Attention，C-MTEB Classification `63.96` / PairClassification `70.41`，能区分词序、人称与否定 | **很高**：交叉注意力精准识别蕴含/矛盾，天然免疫“我吃过了”误判为“你吃了吗” |
| **Xposed 工程风险** | **极低**：零 `.so`、零 16 KB 对齐问题、零跨进程包可见性问题、不占宿主原生堆 | **中**：模型需走 `openRemoteFile` 按需下载；`.so` 在宿主加载有原生堆开销且 `exceptionMode=protective` 无法拦截原生崩溃 | 同范式 B，且若作主分类器延迟过高 |

### 2.2 为什么不直接选用现成多语言静态模型？

调研核实了两个知名的 Hugging Face 现成静态嵌入模型，结论如下：

1. **`minishlab/potion-multilingual-128M`**（基于 `bge-m3` 蒸馏，覆盖 101 种语言）：词表高达 **500,353** 个 token（256 维），FP32 磁盘约 **1 GB**，即便 INT8 量化仍超 **128 MB**，且 95% 以上词表为非中文，完全不适合移动端直接打包。
2. **`sentence-transformers/static-similarity-mrl-multilingual-v1`**（`EmbeddingBag`，0 活跃参数，支持 Matryoshka 截断至 64/128/256 维）：词表 **105,879** 个 token，FP32 约 **415 MiB**。直接打包过大，但可离线裁剪仅保留中文 + 常用标点/ASCII 子词并截断至 128 维 INT8（约 1.8–2.5 MB），在离线评测阶段作为与 Model2Vec-BGE-zh 的 **对照基线**。

### 2.3 为什么 Model2Vec 蒸馏 `BAAI/bge-small-zh-v1.5` 必须传入自定义中文词表？

这是一个关键的中文工程细节：

- `BAAI/bge-small-zh-v1.5` 采用中文 BERT WordPiece 词表（`vocab_size = 21,128`），其中中文几乎全部是**单字**。
- 如果直接对单字词表做静态蒸馏，“马上”“没空”“改天”“发我”“到哪”会被拆成孤立汉字再做平均，词义严重退化。
- **`MinishLab/model2vec` 的 `distill(model_name, vocabulary=...)` 支持无语料传入自定义词表**：离线脚本读取 MIT 协议的 `fxsjy/jieba` 词频表 `dict.txt`，按词频自动截取高频 **15,000 ~ 20,000 个中文整词** + **3,500 个常用简体单字** + 少量高频口语词，直接送入 `BAAI/bge-small-zh-v1.5` 抽取整词静态向量并经 PCA 降维至 96/128 维。
- 整个过程在普通 PC CPU 上 **30 秒内完成，零训练语料、完全可复现**。

### 2.4 关键 NLP 认知：为什么必须做“问句 → 意图原型”匹配，而非“问句 → 回复”匹配？

通用中文语义相似度模型（如 `bge-small-zh-v1.5`、`static-similarity-mrl`）优化的是**对称语义相似（STS）**：

- `"地铁还有几站"` 与 `"你到哪了"` 在向量空间中距离很近（同一意图）；
- 但 `"地铁还有几站"` 与回复 `"马上到"` 并非同义句，在 STS 空间中余弦相似度可能低于 `"我也在坐地铁"`。
- 此外，`BAAI/bge-small-zh-v1.5` 官方明确要求：**对称语义相似度（STS）与分类任务不得拼接 RAG 检索指令前缀**（`为这个句子生成表示以用于检索相关文章：` 仅用于非对称文档检索）。

因此，本方案严格采用 **Semantic Router 架构**：

```text
来信上下文 ──▶ 端侧编码为向量 v ──▶ 与预编码的「意图原型句」向量做点积
                                     ├─ 命中某意图原型（通过双阈值且非反例槽）──▶ 查表输出安全回复短语
                                     └─ 未达标或命中反例槽（ORDINARY_SINK）  ──▶ 回退到 Tier 1 规则
```

---

## 3. 总体架构设计（三级级联 + 安全护栏）

```mermaid
flowchart TD
    A["MessagingBuilder 传入当前轮次 messages + groupChat"] --> B["Tier 0: 检查最后一条消息"]
    B -->|"媒体 / 语音转写 / 空串"| Z["保守回退: ORDINARY {好的, 收到}"]
    B -->|"可用文本"| T["提取末句并保留疑问标记"]
    T --> D{"quick_reply_semantic 开关启用\n且语义模型就绪?"}
    D -->|"否"| C["Tier 1: 选择问 → 状态问 → 结构化问句 → 礼貌寒暄"]
    D -->|"是"| E["Tier 2 前置门禁: 长度、数字、网址、代码及高风险内容"]
    E -->|"拦截"| C
    E -->|"放行"| F["Tier 2 语义检索\nPhase 2A: 纯 Java Model2Vec"]
    F --> G["原型匹配、Sink 竞争、双阈值裁决和疑问信号检查"]
    G -->|"词表覆盖不足、命中 Sink、低分或分差不足、缺疑问信号"| C
    G -->|"高置信度命中意图槽"| R2["输出 SEMANTIC 候选词\n(默认先填入输入框确认，可选直发)"]
    C -->|"命中"| R1["输出 RULE 候选词 (点按直发)"]
    C -->|"未命中"| Z
```

Tier 1 的结构化问句仍可识别「来／过来／去／过去 + 短地点或活动 + 吗／么／嘛」。例如「来南沙么」在语义关闭或未命中时由规则提供「来」「不来」，地点和活动无需登记。规则内部仍先检查状态问。

内置模型将「来南沙么」「明天来南沙么」判为来邀约，将「周末去爬山吗」判为去邀约。「来公司吗」与完成体 Sink 得分接近，回退后由规则提供「来」「不来」。「喝茶还是喝咖啡？」交给选择问规则抽取原句选项。

### 3.1 意图原型表设计（声明式配置，约 100 行，免语料维护）

与阶段一 `QuickReply` 互补，Tier 2 重点承接**规则难以写全、但语义高度聚焦**的高频微信通知场景，并显式引入 **`ORDINARY_SINK` 反例吸收槽** 抑制静态词向量的误报：

| 槽位 ID | 类型 | 典型原型锚点（离线编码） | 回复短语或后续路由 |
| :--- | :---: | :--- | :--- |
| `TRAVEL_PROGRESS` | 动作意图 | `到哪了`、`快到了吗`、`还要多久能到`、`已经出发了吗`、`现在在路上吗` | `{"马上到", "在路上了", "刚出发", "稍等一下"}` |
| `TASK_PROGRESS` | 动作意图 | `弄好了吗`、`改完发我一下`、`进度怎么样`、`文件发了吗`、`大概什么时候好` | `{"好了", "快好了", "马上发", "稍等一下"}` |
| `MEAL_CHECK` | 动作意图 | `吃过饭了吗`、`晚饭吃了吗`、`准备吃什么`、`一起吃饭吗` | `{"吃了", "还没吃", "正准备吃"}` |
| `PRESENCE_FREE` | 动作意图 | `现在有空吗`、`方便接个电话吗`、`忙完没`、`待会有时间聊吗` | `{"在的", "稍等一下", "现在不太方便"}` |
| `CONFIRM_REQUEST` | 动作意图 | `帮我看一下这个`、`麻烦确认一下`、`你看这样行吗`、`这样改可以吗` | `{"好的", "没问题", "我马上看"}` |
| `MEET_SOON` | 动作意图 | `待会儿见`、`一会儿楼下见`、`门口等你`、`我已经在门口了` | `{"好的，马上下来", "一会儿见", "马上到"}` |
| `REMINDER_NOTIFY` | 动作意图 | `记得带东西`、`别忘了开会`、`一会儿要打卡`、`晚上记得吃药` | `{"好的，记住了", "收到，谢谢提醒"}` |
| `CARE_GREETING` | 动作意图 | `路上注意安全`、`到家说一声`、`天冷多穿点`、`早点休息别熬夜` | `{"好的，谢谢", "会的", "收到"}` |
| `THANKS_SOCIAL` | 动作意图 | `太感谢你了`、`多亏有你帮忙`、`帮了大忙`、`辛苦啦` | `{"不客气", "应该的", "小事"}` |
| `APOLOGY_SOCIAL` | 动作意图 | `真不好意思耽误你了`、`实在抱歉久等了`、`刚看到消息抱歉` | `{"没事", "没关系", "不急"}` |
| `COME_INTENT` | 问句意图 | `来么`、`明天来吗`、`来公司么`、`来玩么` | `{"来", "不来"}` |
| `GO_INTENT` | 问句意图 | `去不去`、`过去吗`、`周末去爬山吗`、`去吃火锅吗` | `{"去", "不去"}` |
| `TOPIC_OPENER` | 话题开场 | `还有一件事`、`还有个事`、`还有件事想跟你说` | `{"你说", "什么事？"}` |
| `ORDINARY_SINK_DONE` | 反例吸收槽 | `我已经到了`、`我已经吃过了`、`我刚刚发完了` | 回退规则 |
| `ORDINARY_SINK_NEG` | 反例吸收槽 | `不用发了`、`今天不用来了`、`先别管了` | 回退规则 |
| `ORDINARY_SINK_CHAT` | 反例吸收槽 | `今天天气真不错`、`我先睡了`、`周末打算去公园随便逛逛` | 回退规则 |
| `ORDINARY_SINK_ACK_GREETING` | 反例吸收槽 | `好的`、`收到`、`知道了`、`晚安`、`早安`、`早上好` | 简短确认回退普通短语，早晚问候由寒暄规则处理 |
| `ORDINARY_SINK_RULE_QUESTION` | 反例吸收槽 | `喝茶还是喝咖啡`、`来出差的吗`、`去景区好玩吗`、`来这边了吗` | 回退规则，保留选项抽取与问句判断 |

> **设计原则**：
> 1. 所有候选回复短语均为**人工审核的短小中性表达**，避免带强承诺（如“我马上转钱”“我同意签字”）或强情绪词汇。
> 2. **反例吸收槽（Sink Competition）** 与回复意图共同参与排名。例如「我已经吃过了」通常在前置门禁被过滤，其在模型内的相似度也以 `ORDINARY_SINK_DONE` 为最高。

### 3.2 误报防控的四道硬护栏

针对「点按快捷回复直接发给微信好友」的高社交风险，实施四层叠加护栏：

1. **输入前置过滤（Pre-Gate）**：
   - 语义开关启用且模型就绪时，先检查保留问号的末句，长度为 2 至 36 个 UTF-16 单元。媒体占位与 `VoiceNotificationText.PLAIN` 继续使用普通短语。
   - 纯数字、网址、代码、连续六位数字、验证码及订单号等标识符、财务内容和间接引语均被过滤。对断句前文本检查内容类条件，保留被句点拆开的网址等证据。
   - 缺少疑问信号且以「我已经」「我刚」「不用」「别再」「算了」等高风险陈述或否定表达开头时，回退规则。
2. **反例吸收槽竞争**：将 `ORDINARY_SINK_*` 纳入同一余弦打分池，若 Top-1 落入任意 Sink 槽则直接回退。
3. **双阈值裁决（Dual-Threshold）**：
   - 绝对相似度门槛采用模型内的意图阈值，私聊默认 `0.38`，群聊默认 `0.43`。
   - 区分度门槛为 `score(top1) - score(top2_different_intent) >= 0.06`。
   - 行程进度、任务进度、饮食确认、空闲状态和来／去邀约设置 `requiresQuestion`。最高分命中该类意图时还须检测到疑问信号。
   - `TOPIC_OPENER` 设置 `requiresTopicOpener`。只有末句无疑问信号，且以引出事项或准备开口的短语收尾时，该意图才参与排名。私聊与群聊阈值分别为 `0.72` 和 `0.77`。
4. **交互安全门禁（`RemoteInput.setEditChoicesBeforeSending`）**：
   - 现有 `MessagingBuilder.buildReplyAction()` 对规则候选词固定设置 `EDIT_CHOICES_BEFORE_SENDING_DISABLED`（点按直发）。
   - 引入语义层后，将 `QuickReply` 返回结构升级为 `QuickReply.Result(CharSequence[] choices, Source source)`：
     - `Source.RULE` / `Source.ORDINARY`：保持现有行为（点按直发）；
     - `Source.SEMANTIC` 默认使用 `EDIT_CHOICES_BEFORE_SENDING_ENABLED`。Android 10+ 点按候选词先填入回复框，可编辑后发送。「语义建议点按直接发送」默认关闭。

---

## 4. Phase 2A 详细设计：纯 Java Model2Vec 引擎（推荐首选）

### 4.1 离线构建脚本（零语料，一键生成）

在 `tools/` 下新增离线构建脚本（例如 `tools/build_quick_reply_semantic.py`，不进入 Android 构建依赖，仅在开发者更新词表或意图原型时运行一次）：

1. **拉取上游开源资产**：
   - `BAAI/bge-small-zh-v1.5`（MIT）
   - `fxsjy/jieba` 默认词频字典 `dict.txt`（MIT）
   - 仓库内声明式意图配置 `tools/quick-reply-intents.json`（~100 行）
2. **构造精简中文词表（目标 15,000 ~ 20,000 词）**：
   - 取 `jieba/dict.txt` 中 2–4 字高频中文词 Top 15,000；
   - 合并 GB2312 一级常用简体汉字（~3,755 字）作为未登录词（OOV）回退单元；
   - 合并意图原型表与微信高频口语词（确保原型中的核心词完整收录）。
3. **Model2Vec 无语料蒸馏**：
   - 用 `model2vec.distill` 提取完整维度的词向量，再在导出的中文词表上拟合 PCA。ABTT 去除前 5 个主成分并保留后续 128 维，应用软白化与语气词降权。
   - 同步计算 `quick-reply-intents.json` 中每个原型句经同一 Model2Vec 模型编码并 L2 归一化后的向量（与端侧计算路径严格一致，消除离线/在线漂移）。
4. **INT8 对称按行量化 + 打包为自定义二进制文件 `quick_reply_semantic.nxqr`**：
   - 导出时对每个词向量 $w \in \mathbb{R}^{D}$ 计算 `scale = max(|w|) / 127.0f`，权重存为 `int8[D]`，`scale` 存为 `float32`（每词占 `D + 4` 字节）。
   - 内置模型采用 `18,000` 词 × `128` 维，INT8 向量及量化比例共占 2,376,000 字节，其余部分为词表、文件头、意图记录及锚点。
   - 预编码原型为 187 条，每条占 133 字节（意图 ID、量化比例及 128 维 INT8 权重）。

### 4.2 二进制格式规范（`NXQR` v1）

设计零依赖、可 `ByteBuffer` 顺序/内存映射读取的扁平二进制格式，避免引入 JSON/Protobuf/Gson 等额外依赖：

```text
Header (32 bytes, Little-Endian):
  [0..3]   magic           = "NXQR" (0x5251584E)
  [4..5]   formatVersion   = 1 (uint16)
  [6..7]   dim             = 96 or 128 (uint16)
  [8..11]  vocabCount      = V (uint32)
  [12..15] maxTokenChars   = 4 (uint32)
  [16..19] intentCount     = I (uint32)
  [20..23] anchorCount     = A (uint32)
  [24..27] reservedFlags   = 0 (uint32)
  [28..31] payloadCrc32    = CRC32 of bytes [32..EOF] (uint32)

Section 1 — Vocabulary Table (V entries):
  uint16 utf8ByteLen + byte[utf8ByteLen] tokenUtf8

Section 2 — Quantized Token Embeddings (V rows, weights already folded into vectors):
  float32 rowScale + int8[dim] quantizedVector

Section 3 — Intent Definitions (I entries):
  uint8  intentId
  uint8  flags             (bit 0: isSink, bit 1: requiresQuestion, bit 2: requiresTopicOpener)
  float32 thresholdPrivate (τ_abs, default 0.38f)
  float32 thresholdGroup   (τ_abs_group, default 0.43f)
  uint8  replyCount + repeated (uint16 utf8ByteLen + byte[utf8ByteLen] replyUtf8)

Section 4 — Prototype Anchors (A entries):
  uint8  intentId
  float32 rowScale + int8[dim] quantizedUnitVector
```

### 4.3 纯 Java 端侧推理算法（零 `.so`）

新建包内核心类 `QuickReplySemanticModel.java`（**纯 JDK 17，零 Android API 依赖**，可直接在主机 JVM JUnit 中完成全量正确性与性能基准测试）：

1. **轻量中文最大正向匹配分词（FMM）**：
   - 将词表加载为 `HashMap<String, Integer>`（或紧凑开放寻址哈希表以减少对象分配与 GC 压力），并记录首字符最大词长表 `byte[65536]`（单数组仅 64 KB，可 O(1) 跳过不可能成词的前缀）。
   - 对通过前置门禁的末句执行 ASCII 小写转换，再用首字符词长表从长到短尝试查表。未匹配时跳过当前字符。
   - 若命中词数 `hitTokens < 2` 且字符覆盖率 `< 0.5`，视为 OOV 过多，直接放弃推断并返回 `null`。
2. **向量池化与归一化**：
   - 分配局部 `float[dim]` 累加器（`dim = 128` 仅 512 字节）：
     $$\mathbf{v}[j] = \sum_{t \in \text{tokens}} (\text{rowScale}_t \cdot q_{t,j})$$
   - 计算 L2 范数并归一化得到单位向量 $\hat{\mathbf{v}}$（若范数接近 0 则直接回退）。
3. **原型竞争与双阈值裁决**：
   - 根据末句的疑问信号和结尾判断话题开场意图是否参与排序，再遍历适用的内置原型锚点，计算点积 $s_a = \hat{\mathbf{v}} \cdot \hat{\mathbf{u}}_a$；
   - 按 `intentId` 聚合每个意图的最高分（Max-Pooling over anchors per intent，比类中心均值更适合同意图多表达形态）；
   - 找出最高分意图 `best` 与次高分意图 `second`，并列时优先较小的意图 ID。
     - 若 `best.isSink()` → 返回 `null`（吸收为 `ORDINARY`）；
     - 若 `bestScore < (groupChat ? best.thresholdGroup : best.thresholdPrivate)` → 返回 `null`；
     - 若 `bestScore - secondScore < MARGIN_THRESHOLD`（如 `0.06f`）→ 返回 `null`；
     - 若 `best.requiresQuestion()` 且末句缺少疑问信号 → 返回 `null`；
     - 否则返回 `best.replies`。

### 4.4 模型分发与加载方式（避免包可见性坑）

结合 `NevolutionXposed` 现有架构，提供两种互补加载路径：

- **默认内置路径（Phase 2A 推荐）**：
  - `src/main/resources/com/oasisfeng/nevo/decorators/wechat/quick_reply_semantic.nxqr` 使用类路径资源打包机制，ZIP 大小约 2.34 MB。
  - 在微信进程内直接通过 **`QuickReplySemanticModel.class.getClassLoader().getResourceAsStream(...)`** 读取——完全不依赖微信查询模块包，与 `commit 3b81c8b` 确立的“不依赖模块 Context”原则 100% 一致。
  - 通知增强、`quick_reply` 和 `quick_reply_semantic` 同时开启时，后台预加载一次。任一开关关闭时跳过模型 I/O 与解析。加载期间继续使用规则与普通短语。
- **可选外置覆盖（libxposed API 102 `openRemoteFile`）**：
  - 微信进程启动时先通过 `XposedModule.openRemoteFile("quick_reply_semantic.nxqr")` 尝试读取只读文件描述符。缺失、读取失败或格式校验失败时读取内置资源。覆盖随微信进程重启生效。设置页提供两个功能开关。

---

## 5. Phase 2B 进阶设计：4 层上下文 Transformer（按需升级路径）

> **触发条件**：仅当离线 Golden Benchmark 或灰度实测证明 Phase 2A（静态词向量）在词序/否定/隐含语境上的**有效召回率偏低**或**误报率 > 2%** 时，再启动 Phase 2B；若 Phase 2A 已满足日常体验，则无需引入任何 `.so` 依赖。

### 5.1 推荐模型与运行时选型

- **模型**：`BAAI/bge-small-zh-v1.5`（MIT，4 层、512d、24M 参数，WordPiece 词表 `21,128`）。
- **运行时首选：`com.google.ai.edge.litert`（LiteRT / 原 TFLite）**：
  - 通过 `litert-torch` + `ai-edge-quantizer`（`dynamic_wi8_afp32()`）将 `bge-small-zh-v1.5`（固定 `max_seq_len = 48`）离线转换为约 **~25 MB** 的 `bge_small_zh_int8.tflite`。
  - 相比预编译 `onnxruntime-android`（`arm64-v8a` `libonnxruntime.so` 约 16 MB），LiteRT 的 `arm64-v8a` `libtensorflowlite_jni.so` 仅 **~1.8 ~ 2.5 MB**，且 XNNPACK CPU 加速成熟、支持最新 16 KB ELF 对齐。
  - 备选运行时：若需直接复用社区现成 `Xenova/bge-small-zh-v1.5` INT8 ONNX，则采用 `onnxruntime-android` + `abiFilters 'arm64-v8a'`（或算子裁剪自定义编译至 ~4 MB）。
- **可选灰区复核器（Phase 2B+）**：
  - ModelScope `damo/nlp_structbert_zero-shot-classification_chinese-tiny`（Apache-2.0，4 层 312d，~9M 参数，INT8 ~10 MB）。
  - 仅在 `bge-small-zh-v1.5` Top-1 相似度落入灰区 `[0.65, 0.78]` 时执行 **1 次** Cross-Encoder NLI 验证（耗时 ~5–10 ms），判断消息与该意图中文假设句是否构成“蕴含（Entailment）”，彻底杜绝复杂否定误判。

### 5.2 Xposed 跨进程与模型分发策略

1. **模型绝不打入主 APK**：
   - 主 APK 保持轻量（仅含可选 LiteRT 运行时或拆分为独立 flavor）；
   - 用户在模块设置页开启“高级上下文语义模型”时，由 `MainActivity` 从 GitHub Release / 镜像下载 `bge_small_zh_int8.tflite`（~25 MB），核验内置硬编码的 **SHA-256 摘要**后，经 `XposedService.openRemoteFile("bge_small_zh_int8.tflite")` 写入 libxposed 远程文件目录。
   - 微信进程通过 `XposedModule.openRemoteFile(...)` 拿到只读 `ParcelFileDescriptor`，经 `FileChannel.map(READ_ONLY)` 直接 `mmap` 给 LiteRT `Interpreter`（无需额外拷贝到微信私有目录）。
2. **宿主进程加载 vs 模块独立 `:semantic` 进程的架构权衡**：
   - **方案 B1（异步后台线程 + 宿主进程加载 `.so`，参考现有 `VoiceTranscriptionQueue`）**：
     - 通过 `XposedBridge.getModuleApplicationInfo().nativeLibraryDir` 加载 `libtensorflowlite_jni.so`（严格校验 ABI 与 16 KB 对齐）。
     - 优点：完全绕开 Android 11+ 包可见性拦截与 ColorOS 关联启动/墓碑查杀，延迟稳定在 15–30 ms。
     - 风险与缓解：原生层崩溃无法被 `exceptionMode=protective` 捕获，且会增加微信进程 ~40–60 MB RSS。缓解措施：**默认关闭（opt-in）**；在 `nevo-wechat-bg` 单线程排队推理（2 线程 XNNPACK）；空闲 3 分钟自动 `interpreter.close()` 释放内存；启动自检失败写熔断标记并永久降级回规则层。
   - **方案 B2（模块独立 `:semantic` Service 进程 IPC）**：
     - 优点：原生崩溃与内存完全隔离于微信之外。
     - 风险：在 Android 11+ 与 ColorOS 上，`com.tencent.mm` 默认无法看到或拉起已停止的 `com.oasisfeng.nevo.xposed` 后台进程，需用户手动授予模块“允许自启动/允许关联启动”并解决包可见性问题，整体稳定性不如方案 B1。
3. **异步静默刷新通知闭环（复刻现有语音转写刷新模式）**：
   - 通知到达时先由 Tier 1 规则同步出卡（0 延迟）；
   - 若 Tier 1 回退 `ORDINARY`，向有界队列提交一次语义推理任务（携带 `tag`、`id`、`roundToken`、`peerId`、`serverId`）；
   - 20–50 ms 后推理完成，在 `synchronized (WeChatDecorator.Local.this)` 内复用与 `finishVoice()` 相同的合法性校验（`mActive`、`round.retains(token)`、`PEER_ID` 一致、未被撤回、仍是当前活跃通知），仅在推理产出非 `ORDINARY` 建议时克隆通知、更新 `RemoteInput.choices` 并通过 `setOnlyAlertOnce(true)` + `bypassingPost` 静默更新通知。

---

## 6. NevolutionXposed 代码改动蓝图

以下模块边界与现有仓库架构完全对齐，优先对应 **Phase 2A**（Phase 2B 在同一抽象接口后扩展，不破坏调用方）：

| 文件 / 组件 | 变更类型 | 核心职责与接口设计 |
| :--- | :---: | :--- |
| `tools/quick-reply-intents.json` | 新增 | 声明式中文意图原型表与反例吸收槽（~100 行，仓库唯一需维护的业务配置）。 |
| `tools/build_quick_reply_semantic.py` | 新增 | 离线无语料构建脚本（Model2Vec 蒸馏 + `jieba` 词表 + INT8 量化打包 `NXQR` + Golden Benchmark 自动验收）。 |
| `src/main/resources/.../quick_reply_semantic.nxqr` | 新增 | 离线生成的二进制模型文件（ZIP 约 2.34 MB，意图锚点使用合成文本）。 |
| `src/main/java/.../wechat/QuickReplySemanticModel.java` | 新增 | 纯 Java 无 Android 依赖推理核心：解析 `NXQR`、校验 CRC32、FMM 分词、INT8 向量累加、L2 归一化、原型检索与双阈值裁决。 |
| `src/main/java/.../wechat/QuickReplyModelStore.java` | 新增 | 懒加载与生命周期管理：后台线程加载内置资源或 `openRemoteFile`，封装失败静默降级、并发安全原子发布与结构化状态日志。 |
| `src/main/java/.../wechat/QuickReply.java` | 修改 | `choices(Message)` 和 `choices(List<Message>, boolean)` 继续使用规则。 `evaluate(...)` 经前置门禁先尝试语义匹配，未获得建议时执行 Tier 1 规则，最后回退 `ORDINARY`。 |
| `src/main/java/.../wechat/MessagingBuilder.java` | 修改 | 1. 调用 `QuickReply.evaluate(...)` 获取 `Result`；<br>2. 在 `buildReplyAction()` 中按 `Source` 控制 `RemoteInput.setEditChoicesBeforeSending(...)`（`SEMANTIC` 默认 `ENABLED` 先确认再发，`RULE` 保持 `DISABLED`）。 |
| `src/main/java/.../xposed/RemotePreferenceStore.java` | 修改 | 1. 新增 `KEY_QUICK_REPLY_SEMANTIC = "WeChatDecorator.quick_reply_semantic"`（初期默认 `false`，灰度稳定后可评估默认开启）与可选 `KEY_QUICK_REPLY_SEMANTIC_DIRECT_SEND`（默认 `false`）；<br>2. `CURRENT_SCHEMA_VERSION` 从 `16` 递增至 `17`，补齐迁移单测；<br>3. `StartupFlags` 暴露 `quickReplySemantic()`，关闭时完全跳过模型加载。 |
| `res/xml/main_preference.xml` 与中英文 `strings.xml` | 修改 | 增加「语义快捷回复（实验性）」与「语义建议点按直接发送」开关，提示修改后重启微信进程。 |
| `src/main/java/.../wechat/WeChatDecorator.java` | 修改 | 在 `onCreate(SharedPreferences)` 读取开关，仅当启用时在 `bgExecutor` 异步触发 `QuickReplyModelStore.preloadAsync()`，并将只读 matcher 注入 `MessagingBuilder`。 |
| `docs/wechat-version-adaptation-playbook.md` | 同步更新 | 落地代码时按项目规范同步记录新开关、schema 17、失败回退、诊断日志格式及验证边界。 |

---

## 7. 性能、资源与隐私红线预算

### 7.1 量化预算表

| 指标 | Phase 2A（纯 Java Model2Vec） | Phase 2B（LiteRT `bge-small-zh-v1.5` INT8） |
| :--- | :--- | :--- |
| **模型及运行时打包大小** | 内置模型 ZIP 约 `2.34 MB` | 运行时 `+2.0 ~ 2.5 MB`（`arm64-v8a`）；模型 ~25 MB 按需外置下载 |
| **冷启动加载耗时** | `15 ~ 40 ms`（后台线程懒加载，不阻塞 `Application.onCreate` 与首条通知） | `80 ~ 180 ms`（`mmap` + XNNPACK 初始化，后台线程按需加载） |
| **单条消息推理耗时** | `< 0.5 ms`（同步热路径可接受，上限保护 `< 2 ms`） | `10 ~ 25 ms`（旗舰）/ `30 ~ 60 ms`（中端），走异步静默刷新 |
| **内存占用（PSS/RSS）** | 约 `3 ~ 6 MB`（紧凑原始数组存储 `byte[]` + `float[]`；开关关闭时 `0 B`） | 活跃期约 `45 ~ 65 MB`；空闲 3 分钟卸载后降至 `< 1 MB` |
| **对现有规则链路影响** | 模型就绪时语义优先。语义关闭、模型不可用或匹配失败时走 Tier 1 规则 | 计划按本节上方的 Phase 2B 异步刷新流程执行 |

### 7.2 隐私与日志脱敏红线

严格遵守项目隐私约定：

- **100% 离线推理**：不发起任何网络请求传递消息文本（Phase 2B 若有模型下载，仅在模块 UI 主动下载静态公开权重文件并校验 SHA-256）。
- **结构化脱敏诊断日志**：
  - 初始化阶段输出 `WeChat.QuickReply stage=semantic_ready format=nxqr_v1 source=<remote|bundled> vocab=<V> dim=<D> intents=<I> loadMs=<ms>` 或 `stage=semantic_unavailable reason=<enum>`，每次加载一条。
  - 热路径仅在 `BuildConfig.DEBUG` 下输出 `stage=semantic_eval group=<bool> hit=<bool> sink=<bool> intentId=<int> scoreBucket=<bucket> marginBucket=<bucket> latencyUs=<us>`。分数和分差以 0.1 为间隔分桶。
  - **严禁记录**消息正文、分词结果、原型文本、联系人名称、talker 或账号 ID。

---

## 8. 离线评测门禁与分阶段实施路线

### 8.1 阶段 0（必须先做）：离线评测实验（Decision Gate）

在写任何 Android Java 代码之前，先用 Python 离线脚本（半天内可完成）完成三组候选模型的横向量化对比：

1. **候选 1**：`Model2Vec(BAAI/bge-small-zh-v1.5, vocab=jieba_top20k + cjk_chars, pca_dims=128, int8)`
2. **候选 2**：`static-similarity-mrl-multilingual-v1`（裁剪中文词表 + MRL 128d + int8）
3. **候选 3（上限参照）**：`BAAI/bge-small-zh-v1.5` 原始 4 层 Transformer（INT8 ONNX/LiteRT）

**构建一套 200 条合成评测集（不收集真实用户聊天记录，仅作为自动化验收基准）**：
- **正向泛化集（100 条）**：Tier 1 规则无法命中、但人类明确期待快捷回复的口语变体（如“地铁还要几站”“那个PPT改完发群里了吗”“待会楼下等你”“晚上记得早点休息”）。
- **高危对抗负例集（100 条）**：必须回退 `ORDINARY` 的陷阱句（陈述句“我已经吃过了”、否定句“今天不用发了”、间接转述“老板问你改完了没”、反问/讽刺、长段工作汇报、群聊无关闲聊、含金额/转账敏感句）。

**放行门禁指标**：
- **高危负例假阳性率（FPR）≤ 2%**（核心底线，宁可漏召回也不误推荐）；
- **Tier 1 漏网正向句的有效召回率 ≥ 55%**；
- 若候选 1（Model2Vec-BGE-zh）达标 → 直接推进 **Phase 2A（纯 Java 落地）**；
- 若候选 1 在对抗负例上 FPR 无法压到 2% 以下且候选 3 显著胜出 → 直接跳过静态向量，按 **Phase 2B（LiteRT + `openRemoteFile` 异步刷新）** 落地。

### 8.2 四层验证计划（代码落地时执行）

严格遵循项目四层验证边界，彼此不可替代：

1. **第一层（主机 JVM 单元测试）**：
   - `QuickReplySemanticModelTest`：二进制头/CRC32 损坏容错、FMM 分词边界、INT8 反量化精度误差（对比 Python 浮点参考向量余弦误差 `< 1e-2`）、Sink 竞争拦截、双阈值边界、群聊加严阈值、OOV 回退。
   - `QuickReplyTest` 覆盖语义优先、前置门禁和匹配失败时的规则回退、内置模型的来／去邀约与 Sink，以及三种 `Source` 对应的回复动作编辑模式。
   - `RemotePreferenceStoreTest` & `MainHookStartupGateTest`：schema 16 → 17 迁移、新开关默认值与关闭态零加载验证。
   - `MessagingBuilder` Robolectric 测试：验证 `Source.SEMANTIC` 默认启用 `EDIT_CHOICES_BEFORE_SENDING_ENABLED`，开启直发开关后切换为 `DISABLED`。
2. **第二层（框架 instrumentation 回归）**：
   - 保持 `MessageIdentityInstrumentation` 既有回归全绿；按规范安装测试 APK、执行并在 `try/finally` 中卸载并核验清除。
3. **第三层（微信进程运行时日志核验）**：
   - 启用与关闭 `quick_reply_semantic` 分别重启微信，确认关闭时零模型加载日志、开启时输出 `stage=semantic_ready` 且无主线程卡顿或异常。
4. **第四层（真实微信消息与通知栏验收）**：
   - 覆盖私聊/群聊、口语泛化句、否定陈述陷阱句、连续拆句、撤回后刷新、图片/语音消息隔离，以及点击语义芯片“先填入输入框再发送”的 OEM 通知栏实际表现。

---

## 9. 开源组件与许可合规清单

| 开源项目 / 模型 | 来源 | 协议 | 用途 |
| :--- | :--- | :---: | :--- |
| `BAAI/bge-small-zh-v1.5` | Hugging Face / ModelScope | **MIT** | 中文语义教师模型（Phase 2A 离线蒸馏源 / Phase 2B 端侧模型） |
| `MinishLab/model2vec` | GitHub / PyPI | **MIT** | 离线无语料静态词向量蒸馏工具（仅构建期使用，不打入 APK） |
| `fxsjy/jieba`（`dict.txt`） | GitHub | **MIT** | 离线构建期中文高频词表来源（仅截取高频词条做词表初始化） |
| `sentence-transformers/static-similarity-mrl-multilingual-v1` | Hugging Face | **Apache-2.0** | 离线评测对比基线（可选中文子表裁剪方案） |
| `com.google.ai.edge.litert` | Google AI Edge / Maven | **Apache-2.0** | Phase 2B 可选端侧推理运行时 |
| `onnxruntime-android` | Microsoft / Maven | **MIT** | Phase 2B 备选端侧推理运行时 |
| `damo/nlp_structbert_zero-shot-classification_chinese-tiny` | ModelScope | **Apache-2.0** | Phase 2B+ 可选灰区 NLI 复核模型 |

> 以上所有候选模型与工具均为 MIT 或 Apache-2.0 宽松开源协议，无 GPL 传染风险；若采用相应模型权重或词表派生文件，需在仓库许可证/致谢文档中保留上游版权声明。
