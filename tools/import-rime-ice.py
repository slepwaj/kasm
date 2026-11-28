"""把 rime-ice 的 GPL 词库并进 KASM 的普通话与各罗马字方案词库。

只做三件事：
1. `cn_dicts/base.dict.yaml` / `ext.dict.yaml` / `8105.dict.yaml` 的新词与词频并进
   `assets/lexicon/dict.tsv`；新词的读音用 KASM 自己的 `tones.tsv` 补声调。
2. 用 rime-ice 的词频校正各方案词库里**已有词**的词频（不新增方案读音，避免多音字
   猜错）；覆盖通字、GCR、tupa、上古音、unt、Xina、Xina 切拼、吴语、粤拼。
3. `en_dicts/en.dict.yaml` / `en_ext.dict.yaml` 的新英文词补进 `english.tsv`。

来源：`rime-ice-main`（GPL-3.0，本仓库也是 GPL-3.0）。原词典文件不复制进随包数据，
只生成本仓库格式；运行前请确认 `rime-ice-main` 在仓库根目录。
"""

from pathlib import Path

import re

ROOT = Path(r"D:\kasm")
ICE = ROOT / "rime-ice-main"
DICT = ROOT / "assets/lexicon/dict.tsv"
TONES = ROOT / "crates/kasm-core/data/tones.tsv"
ENGLISH = ROOT / "assets/lexicon/english.tsv"

# 方案词库：只改已有词的词频。
SCHEMES = [
    "tungdzih",
    "gcr",
    "tupa",
    "shanggu",
    "unt",
    "xina",
    "xina-qiepin",
    "wugniu",
    "jyutping",
]

# 新词至少要有这个权重才并入，避免 ext 里大量低频长词把主词库撑得过大。
NEW_WORD_MIN_WEIGHT = 1000
# 英文词表的缺省词频（english.tsv 是 wordfreq 的 Zipf 频率 ×1000）。
ENGLISH_DEFAULT = 1000


def yaml_entries(path: Path, columns: int):
    """读 `.dict.yaml` 的 `...` 之后的 tab 分隔词条。"""
    started = False
    for line in path.read_text(encoding="utf-8").splitlines():
        if not started:
            if line.strip() == "...":
                started = True
            continue
        if not line or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) < columns:
            continue
        yield fields


def load_tones():
    table = {}
    for line in TONES.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) < 2:
            continue
        entries = []
        for item in fields[1].split():
            match = re.fullmatch(r"([a-zü]+)([1-5])", item)
            if match:
                entries.append((match.group(1), int(match.group(2))))
        table[fields[0][0]] = entries
    return table


def tone_reading(reading: str, word: str, tones) -> str | None:
    syllables = reading.split()
    characters = list(word)
    if len(characters) != len(syllables):
        return None
    output = []
    for character, syllable in zip(characters, syllables):
        candidates = tones.get(character, [])
        matching = [tone for base, tone in candidates if base == syllable]
        if not matching:
            return None
        output.append(f"{syllable}{matching[0]}")
    return " ".join(output)


def load_dict():
    rows = []
    for line in DICT.read_text(encoding="utf-8").splitlines():
        if not line.startswith("#") and line:
            fields = line.split("\t")
            if len(fields) >= 3:
                rows.append([fields[0], fields[1], int(fields[2])])
    return rows


def ice_words():
    words = {}
    for name in ("base.dict.yaml", "ext.dict.yaml", "8105.dict.yaml"):
        path = ICE / "cn_dicts" / name
        for word, reading, weight in yaml_entries(path, 3):
            word = word.strip()
            reading = reading.strip()
            if not word or not reading or not all("\u3400" <= c <= "\u9fff" for c in word):
                continue
            try:
                value = int(weight)
            except ValueError:
                continue
            key = (word, reading)
            words[key] = max(words.get(key, 0), value)
    return words


def merge_pinyin():
    tones = load_tones()
    rows = load_dict()
    seen = {(word, reading) for word, reading, _ in rows}
    frequency = {(word, reading): value for word, reading, value in rows}
    readings_by_word = {}
    for word, reading, _ in rows:
        readings_by_word.setdefault(word, []).append(reading)
    added = 0
    for (word, reading), value in ice_words().items():
        if (word, reading) in seen:
            frequency[(word, reading)] = max(frequency[(word, reading)], value)
            continue
        # 同一个词已经有调型不同、但音节底子相同的读法时，更新已有读法，
        # 不要按 `tones.tsv` 的第一读再添一条（例如 商量 不该添 liang5）。
        same_base = [
            existing
            for existing in readings_by_word.get(word, [])
            if " ".join(part.rstrip("12345") for part in existing.split())
            == reading
        ]
        if same_base:
            for existing in same_base:
                frequency[(word, existing)] = max(frequency[(word, existing)], value)
            continue
        if value < NEW_WORD_MIN_WEIGHT:
            continue
        toned = tone_reading(reading, word, tones)
        if not toned or (word, toned) in seen:
            continue
        rows.append([word, toned, value])
        seen.add((word, toned))
        readings_by_word.setdefault(word, []).append(toned)
        added += 1
    for row in rows:
        row[2] = frequency.get((row[0], row[1]), row[2])
    header = []
    for line in DICT.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            header.append(line)
        else:
            break
    with DICT.open("w", encoding="utf-8", newline="\n") as output:
        for line in header:
            output.write(line + "\n")
        for word, reading, value in rows:
            output.write(f"{word}\t{reading}\t{value}\n")
    print("pinyin rows", len(rows), "added", added)


def merge_schemes(words):
    for name in SCHEMES:
        path = ROOT / "assets/lexicon" / f"{name}.tsv"
        if not path.is_file():
            continue
        lines = path.read_text(encoding="utf-8").splitlines()
        changed = 0
        output = []
        for line in lines:
            if not line or line.startswith("#"):
                output.append(line)
                continue
            fields = line.split("\t")
            if len(fields) >= 3 and fields[0] in words:
                try:
                    current = int(fields[2])
                except ValueError:
                    current = 0
                weight = words[fields[0]]
                if weight > current:
                    fields[2] = str(weight)
                    changed += 1
            output.append("\t".join(fields))
        path.write_text("\n".join(output) + "\n", encoding="utf-8")
        print(name, "changed", changed)


def merge_english():
    existing = set()
    for line in ENGLISH.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        fields = line.split("\t")
        if fields:
            existing.add(fields[0])
    added = []
    for name in ("en.dict.yaml", "en_ext.dict.yaml"):
        path = ICE / "en_dicts" / name
        for fields in yaml_entries(path, 2):
            word = fields[0].strip()
            code = fields[1].strip()
            if not word or not code or word in existing:
                continue
            existing.add(word)
            added.append((word, code))
    with ENGLISH.open("a", encoding="utf-8", newline="\n") as output:
        for word, code in added:
            output.write(f"{word}\t{code}\t{ENGLISH_DEFAULT}\n")
    print("english added", len(added))


def main():
    words = {}
    for (word, _reading), value in ice_words().items():
        words[word] = max(words.get(word, 0), value)
    merge_pinyin()
    merge_schemes(words)
    merge_english()


if __name__ == "__main__":
    main()
