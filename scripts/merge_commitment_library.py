"""Merge hand-written c01-c08 (scripts/commitment_sources/msg) with c09-c10 from an existing JSONL. Usage: python -I scripts/merge_commitment_library.py SRC.jsonl OUT.jsonl"""
import json, sys, glob, re
src_jsonl, out = sys.argv[1], sys.argv[2]
CAT = {1:'future_self_ambition',2:'reality_checks',3:'time_opportunity_cost',4:'self_commitment',
       5:'social_media_algorithm',6:'comeback_resilience',7:'student_exam',8:'career_business'}
TONE = {'G':'GENTLE','D':'DIRECT','I':'INTENSE'}
PROF = {'student':'student','exam':'exam_aspirant','professional':'working_professional','business':'business_owner',
        'growth':'personal_development','screen_time':'reduce_screen_time','sleep':'improve_sleep'}
CTX = {'end_session':'end_focus_session','disable_rule':'disable_app_rule','loosen_rule':'reduce_commitment','remove_app':'reduce_commitment'}
rows = []
for n in range(1, 9):
    k = 0
    for f in sorted(glob.glob(str(__import__('pathlib').Path(__file__).parent / 'commitment_sources' / 'msg' / f'c{n:02d}*.txt'))):
        for line in open(f, encoding='utf8').read().split('\n'):
            if not line.strip(): continue
            parts = line.split('|'); tone, head, sup = parts[0], parts[1], parts[2]
            q = None; prof = []; ctx = []
            for extra in parts[3:]:
                if extra.startswith('Q:'): q = extra[2:]
                elif extra.startswith('P:'): prof = [PROF[p] for p in extra[2:].split(',')]
                elif extra.startswith('C:'): ctx = sorted({CTX[c] for c in extra[2:].split(',')})
            k += 1
            rows.append({"id": f"mm-c{n:02d}-{k:04d}", "categoryId": CAT[n], "headline": head, "supportingMessage": sup,
                         "tone": TONE[tone], "profiles": prof or ["general"], "contexts": ctx or ["general"],
                         "reflectionQuestion": q, "version": 1})
    assert k == 500, (n, k)
keep = {'psychological_reflection', 'discipline_growth'}
for l in open(src_jsonl, encoding='utf8'):
    r = json.loads(l)
    if r['categoryId'] in keep: rows.append(r)
assert len(rows) == 5000, len(rows)
with open(out, 'w', encoding='utf8', newline='\n') as f:
    for r in rows: f.write(json.dumps(r, ensure_ascii=False) + '\n')
print('wrote', len(rows))
