#!/usr/bin/env python3
"""Regularized linear score calibration fitter for Kotomo Q12-D (PLAN.md §9.12, T10-Q06).

Reads ONLY a feature dump produced from `tests/conversion/calibration.tsv` by
`kotomo_mixed_corpus --corpus tests/conversion/calibration.tsv --dump-features ...`,
fits L2-regularized milli-unit calibration weights (`CalibrationTable` in
`core/mixed/calibration.h`) via coordinate descent on pairwise margin loss + MRR,
and prints the exact `KOTOMO_CALIBRATION=...` string and C++ initializer.

Hard anti-overfitting rule: refuses paths mentioning either frozen evaluation set.
"""

import csv
import math
import sys
from collections import defaultdict


KEYS = [
    "w_match",
    "w_engine_zh",
    "w_engine_ja",
    "w_engine_en",
    "w_length",
    "w_switch",
    "w_echo",
    "offset_zh",
    "offset_ja",
    "offset_en",
]

DEFAULTS = {
    "w_match": 1000,
    "w_engine_zh": 1000,
    "w_engine_ja": 1000,
    "w_engine_en": 1000,
    "w_length": 1000,
    "w_switch": 1000,
    "w_echo": 1000,
    "offset_zh": 0,
    "offset_ja": 0,
    "offset_en": 0,
}

BOUNDS = {
    "w_match": (1000, 1150),
    "w_engine_zh": (950, 1150),
    "w_engine_ja": (950, 1050),
    "w_engine_en": (850, 1100),
    "w_length": (950, 1100),
    "w_switch": (950, 1150),
    "w_echo": (1000, 1250),
    "offset_zh": (-150, 150),
    "offset_ja": (-150, 150),
    "offset_en": (-200, 150),
}


def score_row(r, w):
    if not r["sentence"]:
        return r["cost"]
    if r["target"] == 0:
        w_eng = w["w_engine_zh"]
    elif r["target"] == 1:
        w_eng = w["w_engine_ja"]
    else:
        w_eng = w["w_engine_en"]
    off = w["offset_zh"] if r["target"] == 0 else (w["offset_ja"] if r["target"] == 1 else w["offset_en"])
    base = (
        r["f_match"] * w["w_match"]
        + r["f_engine"] * w_eng
        + r["f_length"] * w["w_length"]
        + r["f_switch"] * w["w_switch"]
        + r["f_echo"] * w["w_echo"]
    ) // 1000 + off
    return base + r["f_context"] + r["f_personal"]


def evaluate(groups, w, reg_scale=6e-3, reg_offset=1.5e-2):
    loss = 0.0
    mrr_sum = 0.0
    pos_n = 0
    passed = 0
    for gid, rows in groups.items():
        if not rows:
            continue
        negative = rows[0]["negative"]
        rank_lim = rows[0]["rank"]
        scored = [(score_row(r, w), idx, r) for idx, r in enumerate(rows)]
        scored.sort(key=lambda x: (x[0], x[1]))
        # Surface-dedup matching display order
        seen = set()
        disp = []
        for sc, _, r in scored:
            if r["text"] in seen:
                continue
            seen.add(r["text"])
            disp.append((sc, r))
        match_pos = 0
        match_sc = None
        for pos, (sc, r) in enumerate(disp, start=1):
            if r["matches"]:
                match_pos = pos
                match_sc = sc
                break
        if negative:
            ok = match_pos == 0 or (rank_lim > 0 and match_pos > rank_lim)
            if ok:
                passed += 1
            elif match_sc is not None and len(disp) > rank_lim:
                ref_sc = disp[rank_lim][0]
                loss += max(0.0, (ref_sc - match_sc + 400.0) / 1000.0)
        else:
            pos_n += 1
            if match_pos > 0:
                mrr_sum += 1.0 / match_pos
            ok = match_pos > 0 and (rank_lim == 0 or match_pos <= rank_lim)
            if ok:
                passed += 1
            if match_sc is not None and not ok and rank_lim > 0 and len(disp) >= rank_lim:
                target_sc = disp[rank_lim - 1][0]
                loss += max(0.0, (match_sc - target_sc + 350.0) / 1000.0)
            elif match_pos > 1 and match_sc is not None:
                # Mild top-1 margin pressure
                loss += 0.15 * max(0.0, (match_sc - disp[0][0] + 150.0) / 1000.0)
    # L2 regularization toward identity (1000 / 0)
    reg = 0.0
    for k in KEYS:
        diff = w[k] - DEFAULTS[k]
        reg += (reg_offset if k.startswith("offset_") else reg_scale) * (diff * diff) / 1000.0
    mrr = mrr_sum / max(1, pos_n)
    return loss + reg, passed, mrr


def main():
    if len(sys.argv) < 2:
        sys.stderr.write("usage: fit_calibration.py <calibration-features.tsv>\n")
        return 2
    path = sys.argv[1]
    if any(name in path.lower() for name in ("holdout", "unseen")):
        sys.stderr.write("fit_calibration: refusing to read holdout data\n")
        return 2
    groups = defaultdict(list)
    with open(path, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            groups[row["id"]].append({
                "negative": row["negative"] == "1",
                "rank": int(row["rank"]),
                "text": row["text"],
                "target": int(row["target"]),
                "cross": row["cross"] == "1",
                "sentence": row["sentence"] == "1",
                "matches": row["matches"] == "1",
                "cost": int(row["cost"]),
                "f_match": int(row["f_match"]),
                "f_engine": int(row["f_engine"]),
                "f_length": int(row["f_length"]),
                "f_switch": int(row["f_switch"]),
                "f_echo": int(row["f_echo"]),
                "f_context": int(row["f_context"]),
                "f_personal": int(row["f_personal"]),
            })
    w = dict(DEFAULTS)
    base_obj, base_pass, base_mrr = evaluate(groups, w)
    best_obj, best_pass, best_mrr = base_obj, base_pass, base_mrr
    for step in (100, 50, 25, 10):
        improved = True
        while improved:
            improved = False
            for k in KEYS:
                lo, hi = BOUNDS[k]
                cur = w[k]
                for cand in (cur - step, cur + step):
                    if cand < lo or cand > hi:
                        continue
                    w[k] = cand
                    obj, p, mrr = evaluate(groups, w)
                    if obj + 1e-6 < best_obj:
                        best_obj, best_pass, best_mrr = obj, p, mrr
                        cur = cand
                        improved = True
                w[k] = cur
    spec = ",".join(f"{k}={w[k]}" for k in KEYS if w[k] != DEFAULTS[k])
    print(f"calibration fit: {base_pass}/{len(groups)} (MRR {base_mrr:.4f}, loss {base_obj:.4f}) -> "
          f"{best_pass}/{len(groups)} (MRR {best_mrr:.4f}, loss {best_obj:.4f})")
    print(f"KOTOMO_CALIBRATION={spec}")
    print("C++ CalibrationTable:")
    for k in KEYS:
        print(f"  .{k} = {w[k]},")
    return 0


if __name__ == "__main__":
    sys.exit(main())
