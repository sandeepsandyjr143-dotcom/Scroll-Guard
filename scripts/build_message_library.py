#!/usr/bin/env python3
"""Builds app/src/main/assets/motivation/commitment_messages.jsonl (5,000 messages)."""

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))

from msg_bank.cat_01_05 import (
    cat_01_future_self,
    cat_02_reality_checks,
    cat_03_time_opportunity,
    cat_04_self_commitment,
    cat_05_social_media_algorithm,
)
from msg_bank.cat_06_10 import (
    cat_06_comeback_resilience,
    cat_07_student_exam,
    cat_08_career_business,
    cat_09_psychological_reflection,
    cat_10_discipline_growth,
)


def main() -> int:
    builders = [
        cat_01_future_self,
        cat_02_reality_checks,
        cat_03_time_opportunity,
        cat_04_self_commitment,
        cat_05_social_media_algorithm,
        cat_06_comeback_resilience,
        cat_07_student_exam,
        cat_08_career_business,
        cat_09_psychological_reflection,
        cat_10_discipline_growth,
    ]
    all_msgs = []
    for b in builders:
        all_msgs.extend(b())

    out_path = ROOT / "app" / "src" / "main" / "assets" / "motivation" / "commitment_messages.jsonl"
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("w", encoding="utf-8", newline="\n") as f:
        for m in all_msgs:
            f.write(json.dumps(m, ensure_ascii=False) + "\n")

    print(f"Wrote {len(all_msgs)} messages to {out_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
