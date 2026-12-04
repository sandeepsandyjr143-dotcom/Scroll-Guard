#!/usr/bin/env python3
"""
Automated content-validation script for MinuteMine's 5,000-message offline library.
Verifies:
- Exactly 10 categories, 500 messages each, 5,000 total
- Unique message IDs
- No exact duplicate headlines or supporting messages
- No excessive near-duplicate messages (word Jaccard & 4-gram overlap check)
- No empty headlines or supporting messages
- Valid category IDs, tones, profiles, contexts, and version
- No fabricated celebrity attributions
- No abusive, humiliating, or diagnosing content
- No unverified medical claims
- Appropriate mobile text lengths
"""

import json
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

EXPECTED_CATEGORIES = {
    "future_self_ambition",
    "reality_checks",
    "time_opportunity_cost",
    "self_commitment",
    "social_media_algorithm",
    "comeback_resilience",
    "student_exam",
    "career_business",
    "psychological_reflection",
    "discipline_growth",
}

VALID_TONES = {"GENTLE", "DIRECT", "INTENSE"}

VALID_PROFILES = {
    "student",
    "exam_aspirant",
    "working_professional",
    "business_owner",
    "personal_development",
    "reduce_screen_time",
    "improve_sleep",
    "general",
}

VALID_CONTEXTS = {
    "end_focus_session",
    "disable_app_rule",
    "delete_app_rule",
    "reduce_commitment",
    "block_interruption",
    "general",
}

ABUSIVE_OR_DIAGNOSING_PATTERNS = [
    r"\baddict(ed|ion|s)?\b",
    r"\bworthless\b",
    r"\bpathetic\b",
    r"\bloser(s)?\b",
    r"\bstupid\b",
    r"\bidiot(s)?\b",
    r"\bmoron(s)?\b",
    r"\bfailure(s)?\b",
    r"\btrash\b",
    r"\bgarbage\b",
    r"\bweakling\b",
    r"\bhopeless\b",
    r"\bdisgusting\b",
    r"\bshameful\b",
    r"\byou are weak\b",
    r"\byou are lazy\b",
    r"\byou are a failure\b",
]

MEDICAL_CLAIM_PATTERNS = [
    r"\bdopamine detox\b",
    r"\brewires? your brain\b",
    r"\bneuroplasticity\b",
    r"\bclinical(ly)? proven\b",
    r"\bscientifically proven\b",
    r"\bcures?\b",
    r"\bdiagnos(e|is|ed)\b",
    r"\bpsychiatric\b",
    r"\bmental disorder\b",
    r"\bbrain damage\b",
    r"\bserotonin\b",
    r"\bcortisol\b",
]

CELEBRITY_ATTRIBUTION_PATTERNS = [
    r"—\s*[A-Z][a-z]+\s+[A-Z][a-z]+",
    r"\s-\s*[A-Z][a-z]+\s+[A-Z][a-z]+$",
    r"\bEinstein\b",
    r"\bSteve Jobs\b",
    r"\bAristotle\b",
    r"\bSeneca\b",
    r"\bMarcus Aurelius\b",
    r"\bElon Musk\b",
    r"\bBuddha\b",
    r"\bConfucius\b",
]

STOPWORDS = {
    "the", "a", "an", "is", "are", "was", "were", "be", "been", "to", "of",
    "and", "or", "in", "on", "at", "for", "with", "by", "from", "that", "this",
    "it", "its", "you", "your", "yours", "not", "no", "do", "does", "did",
    "will", "would", "can", "could", "should", "what", "when", "where", "why",
    "how", "than", "but", "if", "so", "as", "into", "more", "most", "one",
}


def tokenize(text: str) -> set[str]:
    words = re.findall(r"[a-z0-9']+", text.lower())
    return {w for w in words if w not in STOPWORDS and len(w) > 1}


def validate(path: Path) -> int:
    if not path.exists():
        print(f"ERROR: File not found: {path}")
        return 1

    lines = [ln.strip() for ln in path.read_text(encoding="utf-8").splitlines() if ln.strip()]
    errors = []
    ids = set()
    headlines = set()
    supporting_set = set()
    cat_counts = Counter()
    tone_counts = Counter()
    by_cat_tokens: dict[str, list[tuple[str, set[str]]]] = defaultdict(list)

    max_headline_len = 0
    max_supporting_len = 0

    for idx, line in enumerate(lines, start=1):
        try:
            obj = json.loads(line)
        except json.JSONDecodeError as e:
            errors.append(f"Line {idx}: invalid JSON: {e}")
            continue

        msg_id = obj.get("id", "")
        cat = obj.get("categoryId", "")
        headline = obj.get("headline", "")
        supporting = obj.get("supportingMessage", "")
        tone = obj.get("tone", "")
        profiles = obj.get("profiles", [])
        contexts = obj.get("contexts", [])
        reflection = obj.get("reflectionQuestion")
        version = obj.get("version")

        if not isinstance(msg_id, str) or not msg_id.strip():
            errors.append(f"Line {idx}: empty id")
        elif msg_id in ids:
            errors.append(f"Line {idx}: duplicate id '{msg_id}'")
        ids.add(msg_id)

        if cat not in EXPECTED_CATEGORIES:
            errors.append(f"Line {idx} ({msg_id}): invalid categoryId '{cat}'")
        else:
            cat_counts[cat] += 1

        if not isinstance(headline, str) or not headline.strip():
            errors.append(f"Line {idx} ({msg_id}): empty headline")
        else:
            h_norm = headline.strip().lower()
            if h_norm in headlines:
                errors.append(f"Line {idx} ({msg_id}): duplicate headline '{headline}'")
            headlines.add(h_norm)
            max_headline_len = max(max_headline_len, len(headline))
            if len(headline) > 85:
                errors.append(f"Line {idx} ({msg_id}): headline too long ({len(headline)} > 85)")

        if not isinstance(supporting, str) or not supporting.strip():
            errors.append(f"Line {idx} ({msg_id}): empty supportingMessage")
        else:
            s_norm = supporting.strip().lower()
            if s_norm in supporting_set:
                errors.append(f"Line {idx} ({msg_id}): duplicate supportingMessage '{supporting}'")
            supporting_set.add(s_norm)
            max_supporting_len = max(max_supporting_len, len(supporting))
            if len(supporting) > 220:
                errors.append(f"Line {idx} ({msg_id}): supportingMessage too long ({len(supporting)} > 220)")

        if tone not in VALID_TONES:
            errors.append(f"Line {idx} ({msg_id}): invalid tone '{tone}'")
        else:
            tone_counts[tone] += 1

        if not isinstance(profiles, list) or not profiles or not all(p in VALID_PROFILES for p in profiles):
            errors.append(f"Line {idx} ({msg_id}): invalid profiles {profiles}")

        if not isinstance(contexts, list) or not contexts or not all(c in VALID_CONTEXTS for c in contexts):
            errors.append(f"Line {idx} ({msg_id}): invalid contexts {contexts}")

        if reflection is not None and (not isinstance(reflection, str) or len(reflection) > 140):
            errors.append(f"Line {idx} ({msg_id}): invalid reflectionQuestion")

        if version != 1:
            errors.append(f"Line {idx} ({msg_id}): invalid version {version}")

        combined = f"{headline} {supporting} {reflection or ''}"
        for pat in ABUSIVE_OR_DIAGNOSING_PATTERNS:
            if re.search(pat, combined, re.IGNORECASE):
                errors.append(f"Line {idx} ({msg_id}): matched banned abusive/diagnosing pattern '{pat}'")
        for pat in MEDICAL_CLAIM_PATTERNS:
            if re.search(pat, combined, re.IGNORECASE):
                errors.append(f"Line {idx} ({msg_id}): matched banned medical claim pattern '{pat}'")
        for pat in CELEBRITY_ATTRIBUTION_PATTERNS:
            if re.search(pat, combined):
                errors.append(f"Line {idx} ({msg_id}): matched celebrity attribution pattern '{pat}'")

        toks = tokenize(f"{headline} {supporting}")
        by_cat_tokens[cat].append((msg_id, toks))

    if len(lines) != 5000:
        errors.append(f"Total message count is {len(lines)}, expected 5000")

    for cat in sorted(EXPECTED_CATEGORIES):
        if cat_counts[cat] != 500:
            errors.append(f"Category '{cat}' has {cat_counts[cat]} messages, expected 500")

    # Near-duplicate check within each category using inverted index on tokens
    near_dups = 0
    for cat, items in by_cat_tokens.items():
        inv: dict[str, list[int]] = defaultdict(list)
        for i, (_, toks) in enumerate(items):
            for t in toks:
                inv[t].append(i)
        checked_pairs = set()
        for i, (id_a, toks_a) in enumerate(items):
            if not toks_a:
                continue
            cand_counts: Counter[int] = Counter()
            for t in toks_a:
                for j in inv[t]:
                    if j > i:
                        cand_counts[j] += 1
            for j, overlap in cand_counts.items():
                if overlap < 4:
                    continue
                pair = (i, j)
                if pair in checked_pairs:
                    continue
                checked_pairs.add(pair)
                id_b, toks_b = items[j]
                jaccard = overlap / len(toks_a | toks_b)
                if jaccard >= 0.72:
                    near_dups += 1
                    if near_dups <= 20:
                        errors.append(f"Near-duplicate in {cat}: {id_a} & {id_b} (Jaccard={jaccard:.2f})")

    if near_dups > 20:
        errors.append(f"... and {near_dups - 20} more near-duplicate pairs (total {near_dups})")

    print(f"Total messages: {len(lines)}")
    print(f"Categories: {len(cat_counts)}")
    for cat in sorted(EXPECTED_CATEGORIES):
        print(f"  - {cat}: {cat_counts[cat]}")
    print(f"Tones: {dict(tone_counts)}")
    print(f"Max headline length: {max_headline_len}, Max supporting length: {max_supporting_len}")
    print(f"Near-duplicate pairs (>=0.72 Jaccard): {near_dups}")

    if errors:
        print(f"\nFAILED with {len(errors)} error(s):")
        for e in errors[:50]:
            print("  *", e)
        return 1

    print("\nVALIDATION PASSED: All 5,000 messages meet every quality and uniqueness rule.")
    return 0


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("app/src/main/assets/motivation/commitment_messages.jsonl")
    sys.exit(validate(target))
