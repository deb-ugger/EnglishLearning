"""Validate the editorial source and generate equivalent app, JSON, and CSV data."""

import argparse
import csv
import json
import re
from collections import Counter
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[1]
FIELDS = (
    "id", "word", "phonetic", "part_of_speech", "meaning", "category", "subcategory",
    "difficulty", "priority", "example", "example_cn", "collocations", "notes",
)
COUNTS = {
    "矿山冶金与总图": 1800,
    "日常高频英语": 1500,
    "海外出差与旅游": 1000,
    "商务及工程会议": 700,
    "工程文件与技术写作": 600,
    "健身、摄影与个人兴趣": 400,
}


def read_entries(path):
    decks = {}
    seen_ids, seen_words = set(), set()
    for line_no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        if line.startswith("@"):
            prefix, category, topic, expected = line[1:].split("|")
            if prefix in decks:
                raise ValueError(f"Duplicate deck on line {line_no}")
            decks[prefix] = (int(expected), [])
            continue
        fields = [cell.strip() for cell in line.split("\t")]
        if len(fields) not in (8, 9) or not all(fields[:8]):
            raise ValueError(f"Incomplete word entry on line {line_no}")
        entry_id, word, ipa, pos, meaning, example, example_cn, pairs, *notes = fields
        if (not re.fullmatch(prefix + r"_\d{4}", entry_id)
                or entry_id in seen_ids or word.casefold() in seen_words):
            raise ValueError(f"Invalid or duplicate word or ID on line {line_no}: {entry_id}")
        if not (ipa.startswith("/") and ipa.endswith("/")):
            raise ValueError(f"IPA missing delimiters on line {line_no}")
        seen_ids.add(entry_id)
        seen_words.add(word.casefold())
        index = int(entry_id.split("_")[1])
        technical = category == "矿山冶金与总图"
        difficulty = (3 if len(word) >= 24 else 2) if technical else (2 if len(word) >= 16 else 1)
        priority = 1 if index <= 5 else (2 if index <= 14 else 3)
        entries = decks[prefix][1]
        entries.append(dict(zip(FIELDS, (
            entry_id, word, ipa, pos, meaning, category, topic, difficulty, priority,
            example, example_cn, [pair.strip() for pair in pairs.split("｜")], notes[0] if notes else "",
        ))))
    for prefix, (expected, entries) in decks.items():
        if len(entries) != expected:
            raise ValueError(f"{prefix}: expected {expected} entries, found {len(entries)}")
    road_entries = decks.pop("ROAD")[1]
    return road_entries + [entry for _, entries in decks.values() for entry in entries]


def original_lexicon():
    entries = read_entries(PROJECT / "lexicon/core.tsv")
    if len(entries) != 300:
        raise ValueError("The original 300 cards must remain available")
    seen_ids = {item["id"] for item in entries}
    seen_words = {item["word"].casefold() for item in entries}
    expanded_path = PROJECT / "lexicon/expanded.jsonl"
    for number, line in enumerate(expanded_path.read_text(encoding="utf-8").splitlines(), 1):
        item = json.loads(line)
        if set(item) != set(FIELDS):
            raise ValueError(f"Invalid fields on expanded line {number}")
        card_id, word = item["id"], item["word"].casefold()
        if not re.fullmatch(r"[A-Z0-9]+_X_[a-f0-9]{12}", card_id) or card_id in seen_ids or word in seen_words:
            raise ValueError(f"Duplicate or invalid entry on expanded line {number}: {card_id} {word}")
        if not all(item[key] for key in ("word", "meaning", "category", "subcategory")):
            raise ValueError(f"Missing term or classification on expanded line {number}")
        if bool(item["example"]) != bool(item["example_cn"]):
            raise ValueError(f"Non-parallel example on expanded line {number}")
        if item["difficulty"] not in (1, 2, 3) or item["priority"] not in (1, 2, 3):
            raise ValueError(f"Invalid study tags on expanded line {number}")
        seen_ids.add(card_id)
        seen_words.add(word)
        entries.append(item)
    totals = Counter(item["category"] for item in entries)
    if totals != COUNTS:
        raise ValueError(f"Unexpected category totals: {dict(totals)}")
    return entries


def full_lexicon():
    originals = original_lexicon()
    entries = {item["id"]: item for item in originals}
    fronts = {item["word"].casefold(): item["id"] for item in originals}
    received_ids = set()
    supplement = PROJECT / "lexicon/received-supplement.jsonl"
    for line_number, line in enumerate(supplement.read_text(encoding="utf-8").splitlines(), 1):
        item = json.loads(line)
        if set(item) != set(FIELDS):
            raise ValueError(f"Invalid fields on supplement line {line_number}")
        card_id, word = item["id"], item["word"].casefold()
        if (not re.fullmatch(r"[A-Za-z0-9_.:-]{1,80}", card_id) or card_id in received_ids
                or fronts.get(word, card_id) != card_id):
            raise ValueError(f"Duplicate or conflicting card ID on supplement line {line_number}")
        if card_id in entries and entries[card_id]["word"].casefold() != word:
            raise ValueError(f"Card ID reused for a different word on supplement line {line_number}")
        if not all(item[key] for key in ("word", "meaning", "category", "subcategory")):
            raise ValueError(f"Missing card content on supplement line {line_number}")
        if bool(item["example"]) != bool(item["example_cn"]):
            raise ValueError(f"Non-parallel example on supplement line {line_number}")
        if item["difficulty"] not in (1, 2, 3) or item["priority"] not in (1, 2, 3):
            raise ValueError(f"Invalid study tags on supplement line {line_number}")
        received_ids.add(card_id)
        fronts[word] = card_id
        entries[card_id] = item
    if len(received_ids) != 6000:
        raise ValueError(f"Expected 6000 supplemented cards, got {len(received_ids)}")
    if set(Counter(item["category"] for item in entries.values())) != set(COUNTS):
        raise ValueError("The merged catalog must use the original six categories")
    seen_sources = set()
    for line in (PROJECT / "lexicon/v3.jsonl").read_text(encoding="utf-8").splitlines():
        item = json.loads(line)
        source = item["source_id"]
        key = item["word"].lower()
        if not source or source in seen_sources or fronts.get(key, item["id"]) != item["id"]:
            raise ValueError(f"Duplicate V3 card: {source}")
        if item["id"] in entries and entries[item["id"]]["word"].lower() != key:
            raise ValueError(f"V3 ID conflict: {source}")
        seen_sources.add(source)
        fronts[key] = item["id"]
        entries[item["id"]] = item
    if len(seen_sources) != 5500:
        raise ValueError("Expected 5000 words and 500 phrases in V3")
    return list(entries.values())


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("--output", type=Path, required=True)
    options = cli.parse_args()
    entries = full_lexicon()
    options.output.mkdir(parents=True, exist_ok=True)
    body = "[\n" + ",\n".join(json.dumps(item, ensure_ascii=False, separators=(",", ":")) for item in entries) + "\n]\n"
    (options.output / "矿山工程英语词库.json").write_text(body, encoding="utf-8")
    with (options.output / "矿山工程英语词库.csv").open("w", encoding="utf-8-sig", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=(*FIELDS, "source_id"))
        writer.writeheader()
        for item in entries:
            writer.writerow({**item, "collocations": "｜".join(item["collocations"])})
    lexicon = PROJECT / "lexicon"
    credits = (lexicon / "sources.txt").read_text(encoding="utf-8")
    for notice in ("ECDICT.txt", "CMU.txt"):
        credits += "\n\n" + (lexicon / "licenses" / notice).read_text(encoding="utf-8")
    (options.output / "矿山工程英语词库来源与许可.txt").write_text(credits, encoding="utf-8")
    print(dict(Counter(item["category"] for item in entries)))
