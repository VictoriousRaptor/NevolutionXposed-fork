#!/usr/bin/env python3
"""Build and evaluate the Phase 2A NXQR v1 model with Python 3.12+.

Only distillation requires jieba and model2vec[distill]. Pass a local teacher
directory (or set HF_HUB_OFFLINE=1 for a cached teacher) to build offline.
Eval-only uses the standard library and the margin from the intent config.
"""

import argparse
from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass
from importlib.resources import files
import inspect
from io import BytesIO
import json
import math
from pathlib import Path
import re
import struct
import zipfile
import zlib


ROOT = Path(__file__).resolve().parent.parent
RESOURCE = "com/oasisfeng/nevo/decorators/wechat/quick_reply_semantic.nxqr"
MAX_TOKEN_CHARS = 4
DIMS = (96, 128)
HEADER = struct.Struct("<4sHH6I")
INTENT = struct.Struct("<BBffB")
FLOAT32 = struct.Struct("<f")
UINT16 = struct.Struct("<H")
UINT8 = struct.Struct("<B")
ASCII_LOWER = str.maketrans("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "abcdefghijklmnopqrstuvwxyz")
JAVA_TRIM = "".join(map(chr, range(33)))
HAN_WORD = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff]{2,4}")
VOCAB_TOKEN = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff]{1,4}|[a-z]{1,4}")

FLAG_IS_SINK = 1
FLAG_REQUIRES_QUESTION = 2
FLAG_REQUIRES_TOPIC_OPENER = 4
# Keep aspect particle 了 stronger than empty fillers so 来公司吗 separates from 来公司了吗.
FILLER_TOKENS = frozenset("的呀啊啦嘛哈哟咯呗呢吧吗么这那儿个一你我他她它咱着过得地都也就很还又")
ASPECT_TOKENS = frozenset("了")
ABTT_DROP_COMPONENTS = 5
WHITEN_POWER = 0.5
FILLER_DAMPING = 0.5
ASPECT_DAMPING = 0.7
MAX_SEMANTIC_LENGTH = 36

URL = re.compile(r"(?:https?://|www\.|[a-z0-9-]+\.invalid\b)", re.ASCII)
CODE = re.compile(r"[{}<>=\x60]|&&|\|\||(?:^|\s)(?:echo|return|import)\s")
SENSITIVE = re.compile(
    r"\d{6,}|验证码|校验码|(?:订单|运单|流水|票据|工单)(?:号|编号)"
    r"|转[账帐]|汇款|[收付打退]款|押金|贷款|借款|借钱|还钱|担保|代扣|银行卡|红包"
    r"|合同|签[字署]|[0-9零〇一二两三四五六七八九十百千万亿]+(?:元|块钱?|角钱|分[钱币])"
)
INDIRECT_SPEECH = re.compile(r"听说|有人问|他们问|老板问|同事说|群公告|转述|那边说|他说|她说|让我问|大家都在")
QUESTION_MARKER = re.compile(
    r"[?？]|哪|几|多少|多久|多远|怎么|怎样|如何|什么|啥|能否|是否|有没有|能不能|可不可|方便不|妥不妥|行不行|成不成|"
    r"(?:吗|么|嘛|没|不|呢|吧)(?:[呀啊呢啦哈哇哦噢~～\s。！!])*$"
)
# Mirrors TOPIC_OPENER_TAIL in QuickReplySemanticModel.java.
TOPIC_NOUN = r"一?[个件桩](?:事情|事儿?)"
TOPIC_LISTENER = r"(?:你们?|大家)"
TOPIC_OPENER_TAIL = re.compile(
    r"(?:(?:^|[，,：:]\s*)(?:(?:对[了啦]|[哦啊]对|另外|顺便)\s*)?(?:我(?:们)?|咱们)?(?:还|另)?有"
    rf"{TOPIC_NOUN}|(?:说|讲|提){TOPIC_NOUN}"
    rf"|(?:想|要|(?:跟|和|对){TOPIC_LISTENER})(?:说|讲|聊|提)(?:一下)?|(?:告诉|问){TOPIC_LISTENER})"
    r"[呀啊啦哈哦噢~～…，,：:\s]*\Z"
)
HIGH_RISK_PREFIX = re.compile(
    r"^(?:(?:今天|今儿|明天|今晚|这次|这回|现在|暂时|这边|刚才|刚|目前)[，,\s]*)?"
    r"(?:已经|我已经|我刚|我这边已经|我发完|我到[了家]|我吃过|我把"
    r"|不用|不必|不需要|无需|先别|那就别|别再|别管|别发|算了|算啦|取消)"
    r"|^我.{0,4}(?:已经|刚|才|把|传完|发完|吃过|到了)"
)

# Independent of both the benchmark and the prototype set.
PARITY_TEXTS = (
    "你到第几站了", "DOC校到哪页啦", "午饭下肚没呀", "这阵儿能聊不",
    "帮忙瞧瞧图例顺眼不", "一会儿大厅碰头哈", "临走记着关灯哈",
    "睡得踏实些了没", "幸亏有你搭把手", "让你多等了，对不住呀",
    "我刚把稿发出去了", "今天不必再跑一趟", "她说自己已经吃饱了",
    "明早来市区吗", "今天下午去看展吗", "早安呀", "要坐车还是步行",
    "表格快整理好了没", "你觉得这个标题合适吗", "周末想去湖边随便走走",
)

Vector = tuple[float, ...]


@dataclass(frozen=True)
class QuantizedRow:
    scale: float
    values: bytes

    def decode(self) -> Vector:
        signed = struct.unpack(f"<{len(self.values)}b", self.values)
        return tuple(f32(self.scale * value) for value in signed)


@dataclass(frozen=True)
class Intent:
    is_sink: bool
    requires_question: bool
    requires_topic_opener: bool
    threshold_private: float
    threshold_group: float
    replies: tuple[str, ...]


@dataclass(frozen=True)
class Model:
    dim: int
    tokens: dict[str, QuantizedRow]
    intents: dict[int, Intent]
    anchors: list[tuple[int, QuantizedRow]]


def f32(value: float) -> float:
    return FLOAT32.unpack(FLOAT32.pack(value))[0]


def quantize(vector: Vector) -> QuantizedRow:
    max_abs = max(map(abs, vector))
    if not max_abs:
        return QuantizedRow(0.0, bytes(len(vector)))
    scale = f32(max_abs / 127.0)
    values = [max(-127, min(127, round(value / scale))) for value in vector]
    return QuantizedRow(scale, struct.pack(f"<{len(vector)}b", *values))


def write_string(out: BytesIO, value: str) -> None:
    data = value.encode("utf-8")
    out.write(UINT16.pack(len(data)))
    out.write(data)


def read_string(source: BytesIO) -> str:
    size = UINT16.unpack(source.read(UINT16.size))[0]
    data = source.read(size)
    if len(data) != size:
        raise ValueError("truncated NXQR string")
    return data.decode("utf-8")


def write_row(out: BytesIO, row: QuantizedRow) -> None:
    out.write(FLOAT32.pack(row.scale))
    out.write(row.values)


def read_row(source: BytesIO, dim: int) -> QuantizedRow:
    scale = FLOAT32.unpack(source.read(FLOAT32.size))[0]
    values = source.read(dim)
    if len(values) != dim:
        raise ValueError("truncated NXQR row")
    return QuantizedRow(scale, values)


def pack_nxqr(model: Model) -> bytes:
    out = BytesIO()
    for token in model.tokens:
        write_string(out, token)
    for row in model.tokens.values():
        write_row(out, row)
    for intent_id, intent in model.intents.items():
        intent_flags = (
            (FLAG_IS_SINK if intent.is_sink else 0)
            | (FLAG_REQUIRES_QUESTION if intent.requires_question else 0)
            | (FLAG_REQUIRES_TOPIC_OPENER if intent.requires_topic_opener else 0)
        )
        out.write(INTENT.pack(intent_id, intent_flags, intent.threshold_private,
                              intent.threshold_group, len(intent.replies)))
        for reply in intent.replies:
            write_string(out, reply)
    for intent_id, row in model.anchors:
        out.write(bytes([intent_id]))
        write_row(out, row)
    payload = out.getvalue()
    return HEADER.pack(
        b"NXQR", 1, model.dim, len(model.tokens), MAX_TOKEN_CHARS, len(model.intents),
        len(model.anchors), 0, zlib.crc32(payload) & 0xFFFFFFFF,
    ) + payload


def read_nxqr(data: bytes) -> Model:
    magic, version, dim, vocab_count, max_chars, intent_count, anchor_count, flags, crc = (
        HEADER.unpack_from(data)
    )
    if (magic, version, max_chars, flags) != (b"NXQR", 1, MAX_TOKEN_CHARS, 0) or dim not in DIMS:
        raise ValueError("unsupported NXQR header")
    payload = data[HEADER.size:]
    if zlib.crc32(payload) & 0xFFFFFFFF != crc:
        raise ValueError("NXQR payload CRC32 mismatch")
    source = BytesIO(payload)

    vocab = [read_string(source) for _ in range(vocab_count)]
    tokens = {token: read_row(source, dim) for token in vocab}
    intents = {}
    for _ in range(intent_count):
        intent_id, flags, private, group, reply_count = INTENT.unpack(source.read(INTENT.size))
        if flags & ~(FLAG_IS_SINK | FLAG_REQUIRES_QUESTION | FLAG_REQUIRES_TOPIC_OPENER) or intent_id in intents:
            raise ValueError("invalid NXQR intent definition")
        replies = tuple(read_string(source) for _ in range(reply_count))
        intents[intent_id] = Intent(
            bool(flags & FLAG_IS_SINK),
            bool(flags & FLAG_REQUIRES_QUESTION),
            bool(flags & FLAG_REQUIRES_TOPIC_OPENER),
            private,
            group,
            replies,
        )
    anchors = []
    for _ in range(anchor_count):
        intent_id = UINT8.unpack(source.read(1))[0]
        if intent_id not in intents:
            raise ValueError("NXQR anchor references an undefined intent")
        anchors.append((intent_id, read_row(source, dim)))
    if len(tokens) != vocab_count or source.read(1):
        raise ValueError("invalid NXQR payload")
    return Model(dim, tokens, intents, anchors)


def java_length(text: str) -> int:
    return len(text.encode("utf-16-le", errors="surrogatepass")) // 2


def tokenize(text: str, vocab: dict) -> list[str]:
    text = text.translate(ASCII_LOWER)
    tokens = []
    index = 0
    while index < len(text):
        for size in range(min(MAX_TOKEN_CHARS, len(text) - index), 0, -1):
            token = text[index:index + size]
            if token in vocab:
                tokens.append(token)
                index += size
                break
        else:
            index += 1
    if len(tokens) < 2 and sum(map(java_length, tokens)) * 2 < java_length(text):
        return []
    return tokens


def encode(text: str, rows: dict[str, Vector | QuantizedRow], dim: int) -> Vector | None:
    total = [0.0] * dim
    for token in tokenize(text, rows):
        row = rows[token]
        values = row.decode() if isinstance(row, QuantizedRow) else row
        for index, value in enumerate(values):
            total[index] = f32(total[index] + value)
    norm = math.sqrt(sum(value * value for value in total))
    if norm <= 1e-12:
        return None
    return tuple(f32(value / norm) for value in total)


def pre_gate(text: str) -> bool:
    if not 2 <= java_length(text) <= MAX_SEMANTIC_LENGTH or text.isdecimal():
        return False
    if URL.search(text.translate(ASCII_LOWER)) or CODE.search(text) or SENSITIVE.search(text):
        return False
    if INDIRECT_SPEECH.search(text):
        return False
    return QUESTION_MARKER.search(text) is not None or HIGH_RISK_PREFIX.match(text) is None


def dot(left: Sequence[float], right: Sequence[float]) -> float:
    return sum(a * b for a, b in zip(left, right, strict=True))


def rank_intents(vector: Vector, anchors: Sequence[tuple[int, Vector]]) -> list[tuple[int, float]]:
    scores: dict[int, float] = {}
    for intent_id, anchor in anchors:
        score = dot(vector, anchor)
        scores[intent_id] = max(score, scores.get(intent_id, -math.inf))
    return sorted(scores.items(), key=lambda item: (-item[1], item[0]))


def route(text: str, group_chat: bool, model: Model, anchors: list[tuple[int, Vector]],
          margin: float) -> int | None:
    text = text.strip(JAVA_TRIM)
    if not pre_gate(text):
        return None
    vector = encode(text, model.tokens, model.dim)
    if vector is None:
        return None
    question = QUESTION_MARKER.search(text) is not None
    if question or not TOPIC_OPENER_TAIL.search(text):
        anchors = [(intent_id, row) for intent_id, row in anchors if not model.intents[intent_id].requires_topic_opener]
    ranking = rank_intents(vector, anchors)
    if not ranking:
        return None
    best, score = ranking[0]
    runner_up = ranking[1][1] if len(ranking) > 1 else -math.inf
    intent = model.intents[best]
    threshold = intent.threshold_group if group_chat else intent.threshold_private
    if intent.is_sink or score < threshold or score - runner_up < margin:
        return None
    if intent.requires_question and not question:
        return None
    return best


def report_rate(label: str, count: int, total: int) -> None:
    rate = f"{count / total:.1%}" if total else "n/a"
    print(f"{label}: {count}/{total} ({rate})")


def evaluate(model: Model, config: dict, benchmark: dict) -> bool:
    names = [intent["id"] for intent in config["intents"]]
    if set(model.intents) != set(range(len(names))):
        raise ValueError("NXQR intent IDs do not match the intent config's zero-based order")
    if {key for key, _ in model.anchors} != set(model.intents) or len(model.intents) < 2:
        raise ValueError("NXQR benchmark needs anchors for at least two intents, with every intent represented")
    anchors = [(intent_id, row.decode()) for intent_id, row in model.anchors]
    margin = f32(config["marginThreshold"])

    positive_totals = Counter()
    accepted = Counter()
    correct = Counter()
    for sample in benchmark["positives"]:
        expected = sample["expectedIntent"]
        positive_totals[expected] += 1
        result = route(sample["text"], sample["groupChat"], model, anchors, margin)
        if result is not None:
            accepted[expected] += 1
            if names[result] == expected:
                correct[expected] += 1
    positive_count = positive_totals.total()
    report_rate("Positive recall (exact intent)", correct.total(), positive_count)
    report_rate("Positive coverage (any accepted intent)", accepted.total(), positive_count)
    report_rate("Exact intent accuracy among accepted positives", correct.total(), accepted.total())
    for name in positive_totals:
        report_rate(f"  {name} recall", correct[name], positive_totals[name])
        report_rate(f"  {name} exact accuracy among accepted", correct[name], accepted[name])

    negative_totals = Counter()
    false_positives = Counter()
    for sample in benchmark["negatives"]:
        category = sample["category"]
        negative_totals[category] += 1
        result = route(sample["text"], sample["groupChat"], model, anchors, margin)
        if result is not None:
            false_positives[category] += 1
            print(f"  False positive [{category}, group={sample['groupChat']}] "
                  f"{sample['text']!r} -> {names[result]}")
    negative_count = negative_totals.total()
    report_rate("Negative FPR", false_positives.total(), negative_count)
    for category in negative_totals:
        report_rate(f"  {category} FPR", false_positives[category], negative_totals[category])

    passed = correct.total() / positive_count >= 0.55 and false_positives.total() / negative_count <= 0.02
    print(f"Stage 0 gate (recall >= 55%, FPR <= 2%): {'PASS' if passed else 'FAIL'}")
    return passed


def build_vocabulary(config: dict, target: int) -> list[str]:
    import jieba

    # Keep all GB2312 level-1 characters and all anchor/extra tokens within the total target.
    mandatory = dict.fromkeys(
        bytes((first, second)).decode("gb2312")
        for first in range(0xB0, 0xD8)
        for second in range(0xA1, 0xFA if first == 0xD7 else 0xFF)
    )
    for token in config["extraVocab"]:
        if not VOCAB_TOKEN.fullmatch(token):
            raise ValueError(f"unsupported extraVocab token: {token!r}")
        mandatory[token] = None
    for intent in config["intents"]:
        for anchor in intent["anchors"]:
            for token in jieba.cut(anchor.translate(ASCII_LOWER), HMM=False):
                if VOCAB_TOKEN.fullmatch(token):
                    mandatory[token] = None
                else:
                    for char in token:
                        if VOCAB_TOKEN.fullmatch(char):
                            mandatory[char] = None

    if target < len(mandatory):
        raise ValueError(f"vocab-size must fit the {len(mandatory)} mandatory tokens")
    frequencies: dict[str, int] = {}
    with files("jieba").joinpath("dict.txt").open(encoding="utf-8") as dictionary:
        for line in dictionary:
            token, frequency, *_ = line.split()
            if token not in mandatory and HAN_WORD.fullmatch(token):
                frequencies[token] = max(int(frequency), frequencies.get(token, 0))
    ranked = sorted(frequencies, key=lambda token: (-frequencies[token], token))
    return ranked[:target - len(mandatory)] + list(mandatory)


def distill_vectors(teacher: str, vocab: list[str], dim: int, sif: float) -> dict[str, Vector]:
    import numpy as np
    from model2vec.distill import distill

    parameters = inspect.signature(distill).parameters
    # Extract full-dimensional token vectors first, then fit Chinese-only PCA + ABTT
    # soft whitening and filler damping directly on our exported vocabulary so BERT's
    # unused/non-Chinese subwords do not consume PCA capacity or skew Zipf/SIF ranks.
    options = {"model_name": teacher, "vocabulary": vocab, "pca_dims": None}
    if "sif_coefficient" in parameters:
        options["sif_coefficient"] = None
    elif "apply_zipf" in parameters:
        options["apply_zipf"] = False
    if "quantize_to" in parameters:
        options["quantize_to"] = "float32"
    model = distill(**options)
    embeddings = model.embedding
    ids = model.tokenizer.get_vocab()
    # Chinese multi-character words can be stored with BertNormalizer's spaces.
    # Older Model2Vec tokenizers use SentencePiece-style metaspace instead.
    whole_word_ids = {key.replace(" ", "").replace("▁", ""): row for key, row in ids.items()
                      if " " in key or "▁" in key}
    row_ids = {token: whole_word_ids.get(token, ids.get(token)) for token in vocab}
    missing = [token for token, row in row_ids.items() if row is None]
    if missing:
        raise ValueError(f"Model2Vec dropped {len(missing)} vocabulary tokens (e.g. {missing[:5]!r}). "
                         "Use a release with Chinese multi-word vocabulary support.")
    mat = np.array([embeddings[row_ids[token]] for token in vocab], dtype=np.float64)
    if mat.shape[1] < dim + ABTT_DROP_COMPONENTS:
        raise ValueError(f"Teacher embedding dim {mat.shape[1]} too small for dim={dim} + ABTT={ABTT_DROP_COMPONENTS}")
    unit = mat / np.maximum(np.linalg.norm(mat, axis=1, keepdims=True), 1e-12)
    centered = unit - unit.mean(axis=0, keepdims=True)
    _, singular_values, vt = np.linalg.svd(centered, full_matrices=False)
    components = vt[ABTT_DROP_COMPONENTS:ABTT_DROP_COMPONENTS + dim]
    sv = singular_values[ABTT_DROP_COMPONENTS:ABTT_DROP_COMPONENTS + dim]
    projected = (centered @ components.T) * (sv ** (WHITEN_POWER - 1.0))[None, :]
    projected = projected / np.maximum(np.linalg.norm(projected, axis=1, keepdims=True), 1e-12)
    weights = np.array(
        [
            FILLER_DAMPING if token in FILLER_TOKENS
            else ASPECT_DAMPING if token in ASPECT_TOKENS
            else 1.0
            for token in vocab
        ],
        dtype=np.float64,
    )
    weighted = (projected * weights[:, None]).astype(np.float32)
    return {token: tuple(weighted[idx].tolist()) for idx, token in enumerate(vocab)}


def cosine_error(reference: Vector, actual: Vector) -> float:
    return max(0.0, 1 - dot(reference, actual) / math.sqrt(dot(reference, reference) * dot(actual, actual)))


def build_model(config: dict, float_rows: dict[str, Vector], dim: int
                ) -> tuple[Model, list[dict]]:
    quantized_rows = {token: quantize(vector) for token, vector in float_rows.items()}
    intents = {}
    float_anchors = []
    quantized_anchors = []
    errors = []
    # The declaration order assigns the stable zero-based NXQR intent IDs.
    for intent_id, entry in enumerate(config["intents"]):
        intents[intent_id] = Intent(
            entry["isSink"], bool(entry.get("requiresQuestion", False)),
            bool(entry.get("requiresTopicOpener", False)),
            f32(entry.get("thresholdPrivate", config["defaultThresholdPrivate"])),
            f32(entry.get("thresholdGroup", config["defaultThresholdGroup"])), tuple(entry["replies"]),
        )
        for text in entry["anchors"]:
            reference = encode(text, float_rows, dim)
            pooled = encode(text, quantized_rows, dim)
            if reference is None or pooled is None:
                raise ValueError(f"cannot encode anchor {text!r}")
            quantized = quantize(pooled)
            errors.append(cosine_error(reference, quantized.decode()))
            float_anchors.append((intent_id, reference))
            quantized_anchors.append((intent_id, quantized))

    parity = []
    quantized_prototypes = [(intent_id, row.decode()) for intent_id, row in quantized_anchors]
    max_score_error = 0.0
    for text in PARITY_TEXTS:
        reference = encode(text, float_rows, dim)
        pooled = encode(text, quantized_rows, dim)
        if reference is None or pooled is None:
            raise ValueError(f"cannot encode parity sample {text!r}")
        errors.append(cosine_error(reference, pooled))
        scores = rank_intents(reference, float_anchors)
        actual = dict(rank_intents(pooled, quantized_prototypes))
        max_score_error = max(max_score_error, *(abs(score - actual[key]) for key, score in scores))

        best, top_score = scores[0]
        second, second_score = scores[1]
        parity.append({
            "text": text,
            "floatVector": reference,
            "topIntent": config["intents"][best]["id"],
            "topIntentId": best,
            "topScore": top_score,
            "secondIntentId": second,
            "secondScore": second_score,
        })
    max_error = max(errors)
    print(f"Float-vs-INT8 cosine error across {len(errors)} anchors and parity samples "
          f"(mean/max): {sum(errors) / len(errors):.6g} / {max_error:.6g}")
    print(f"Maximum float-vs-INT8 intent score difference on parity samples: {max_score_error:.6g}")
    if max(max_error, max_score_error) >= 1e-2:
        raise ValueError("float-vs-INT8 parity error must be < 1e-2")
    return Model(dim, quantized_rows, intents, quantized_anchors), parity


def print_size(data: bytes) -> None:
    archive = BytesIO()
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as output:
        output.writestr("quick_reply_semantic.nxqr", data)
    print(f"NXQR size: {len(data):,} bytes raw, {archive.tell():,} bytes in a ZIP archive")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--intents", type=Path, default=ROOT / "tools/quick-reply-intents.json")
    parser.add_argument("--benchmark", type=Path, default=ROOT / "tools/quick-reply-benchmark.json")
    parser.add_argument("--output", type=Path, default=ROOT / "src/main/resources" / RESOURCE)
    parser.add_argument("--parity-out", type=Path, help="write float reference fixtures during build")
    parser.add_argument("--teacher", default="BAAI/bge-small-zh-v1.5")
    parser.add_argument("--dim", type=int, choices=DIMS, default=128)
    parser.add_argument("--vocab-size", type=int, default=18000, help="total exported vocabulary size")
    parser.add_argument("--sif-coefficient", type=float, default=1e-4)
    parser.add_argument("--eval-only", type=Path, metavar="NXQR_PATH")
    parser.add_argument("--enforce-gate", action="store_true")
    args = parser.parse_args()
    if args.eval_only and args.parity_out:
        parser.error("--parity-out requires distillation")

    try:
        config = json.loads(args.intents.read_text(encoding="utf-8-sig"))
        benchmark = json.loads(args.benchmark.read_text(encoding="utf-8-sig"))
        if (len(benchmark["positives"]), len(benchmark["negatives"])) != (100, 100):
            raise ValueError("Golden Benchmark must have 100 positives and 100 negatives")
        if args.eval_only:
            data = args.eval_only.read_bytes()
            print("Float-vs-INT8 error: unavailable from an INT8-only NXQR file")
        else:
            vocab = build_vocabulary(config, args.vocab_size)
            print(f"Distilling {args.teacher}: {len(vocab):,} tokens, {args.dim} dimensions", flush=True)
            floats = distill_vectors(args.teacher, vocab, args.dim, args.sif_coefficient)
            model, parity = build_model(config, floats, args.dim)
            data = pack_nxqr(model)

        model = read_nxqr(data)
        passed = evaluate(model, config, benchmark)
        print_size(data)
        if args.enforce_gate and not passed:
            return 1
        if not args.eval_only:
            args.output.parent.mkdir(parents=True, exist_ok=True)
            args.output.write_bytes(data)
            if args.parity_out:
                args.parity_out.parent.mkdir(parents=True, exist_ok=True)
                args.parity_out.write_text(
                    json.dumps({"dim": model.dim, "samples": parity}, ensure_ascii=False, indent=2) + "\n",
                    encoding="utf-8",
                )
    except (ImportError, OSError, ValueError, struct.error) as error:
        parser.exit(1, f"{parser.prog}: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

