"""Assemble hand-written message batches (msg/cNN*.txt) into app assets with stable IDs.
Authoring line: TONE|headline|support[|Q:question][|P:p1,p2][|C:c1,c2]   (TONE = G|D|I)
Usage: python assemble.py SCRATCH_DIR ASSET_DIR [--check-only]"""
import sys, glob, os, re, collections
scr, out = sys.argv[1], sys.argv[2]
check_only = '--check-only' in sys.argv
CATS = [(1,'future_self'),(2,'reality_check'),(3,'opportunity_cost'),(4,'self_commitment'),(5,'algorithm_awareness'),
        (6,'resilience'),(7,'student'),(8,'career'),(9,'reflection'),(10,'discipline')]
BANNED = ["worthless","pathetic","stupid","idiot","loser","failure as a person","you are weak","addict","addiction","disorder",
          "dopamine","diagnos","clinically","scientifically proven","studies show","kill yourself","hate yourself","shame on you","lazy"]
norm = lambda s: re.sub(r'\s+',' ',re.sub(r'[^a-z0-9 ]','',s.lower())).strip()
allh, alls, swap = {}, {}, {}
problems, total = [], 0
for num, cid in CATS:
    files = sorted(glob.glob(os.path.join(scr,'msg',f'c{num:02d}*.txt')))
    rows = []
    for f in files:
        for ln, raw in enumerate(open(f,encoding='utf-8').read().splitlines(),1):
            if not raw.strip(): continue
            parts = raw.split('|')
            if len(parts) < 3 or parts[0] not in 'GDI' or len(parts[0])!=1:
                problems.append(f'{os.path.basename(f)}:{ln} malformed'); continue
            tone, head, sup = parts[0], parts[1].strip(), parts[2].strip()
            q=p=c=''
            for extra in parts[3:]:
                if extra.startswith('Q:'): q=extra[2:].strip()
                elif extra.startswith('P:'): p=extra[2:].strip()
                elif extra.startswith('C:'): c=extra[2:].strip()
                else: problems.append(f'{os.path.basename(f)}:{ln} extra field {extra!r}')
            rows.append((tone,head,sup,q,p,c,f'{os.path.basename(f)}:{ln}'))
    for tone,head,sup,q,p,c,where in rows:
        if not head or len(head)>80: problems.append(f'{where} headline len {len(head)}')
        if not sup or len(sup)>170: problems.append(f'{where} support len {len(sup)}')
        low=(head+' '+sup+' '+q).lower()
        for b in BANNED:
            if re.search("(?<![a-z])"+re.escape(b), low): problems.append(f"{where} banned {b!r}")
        nh, ns = norm(head), norm(sup)
        if nh in allh: problems.append(f'{where} dup headline of {allh[nh]}')
        allh.setdefault(nh, where)
        if ns in alls: problems.append(f'{where} dup support of {alls[ns]}')
        alls.setdefault(ns, where)
        w=nh.split(' ')
        if len(w)>=4:
            for i in range(len(w)):
                k=' '.join(w[:i]+['*']+w[i+1:])
                if k in swap and swap[k]!=where: problems.append(f'{where} one-word-swap of {swap[k]}')
                swap.setdefault(k, where)
    tones=collections.Counter(r[0] for r in rows)
    print(f'c{num:02d} {cid}: {len(rows)} msgs tones={dict(tones)}')
    total+=len(rows)
    if not check_only and rows:
        os.makedirs(out,exist_ok=True)
        with open(os.path.join(out,f'{num:02d}_{cid}.tsv'),'w',encoding='utf-8',newline='\n') as fh:
            fh.write(f'# MinuteMine commitment messages - original, hand-written. Do not edit IDs.\n#category={cid}\n#version=1\n')
            for i,(tone,head,sup,q,p,c,_) in enumerate(rows,1):
                fields=[f'c{num:02d}-{i:04d}',tone,p or '*',c or '*',head,sup]+([q] if q else [])
                assert all('\t' not in x for x in fields)
                fh.write('\t'.join(fields)+'\n')
print('TOTAL', total)
print(f'{len(problems)} problems'); print('\n'.join(problems[:60]))
