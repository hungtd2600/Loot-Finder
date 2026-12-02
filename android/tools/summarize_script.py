"""Summarize actual tablet logs; never synthesizes passing test results."""
import collections, json, re, time
import tablet_probe as p

log=p.private('files/diagnostics/script/session.log').decode('utf-8')
(p.OUT/'latest-session.log').write_text(log,encoding='utf-8')
sessions=collections.defaultdict(lambda:dict(returns=[],deployments=[],resources=[],next_confirmed=0,popups_closed=0,recoveries=[]))
for line in log.splitlines():
    match=re.search(r'session=(\S+)',line);session=match.group(1) if match else 'legacy'
    entry=sessions[session]
    stamp=int(line.split()[0]) if line and line.split()[0].isdigit() else 0
    if 'Đã về làng; hoàn tất' in line:
        n=re.search(r'hoàn tất (\d+)/',line)
        if n:entry['returns'].append(dict(time=stamp,completed=int(n.group(1))))
    n=re.search(r'Hoàn tất (.*?): (\d+)/(\d+)$',line)
    if n:entry['deployments'].append(dict(time=stamp,name=n.group(1),used=int(n.group(2)),goal=int(n.group(3))))
    n=re.search(r'Tài nguyên đầy đủ=\[([\d, ]+)\]',line)
    if n:entry['resources'].append(dict(time=stamp,values=[int(v) for v in n.group(1).split(',')]))
    if 'Đã xác nhận nhà mới:' in line:entry['next_confirmed']+=1
    if 'Đã xác nhận popup' in line and 'đóng' in line:entry['popups_closed']+=1
    if 'Phục hồi:' in line:entry['recoveries'].append(dict(time=stamp,detail=line.split('Phục hồi:',1)[1].strip()))
metrics=[]
path=p.OUT/'metrics.jsonl'
if path.exists():
    for row in path.read_text(encoding='utf-8').splitlines():
        try:metrics.append(json.loads(row))
        except ValueError:pass
summary=dict(collected=time.time(),sessions=sessions,metric_samples=len(metrics),
    pss_min_kb=min((m['pss_kb'] for m in metrics if m.get('pss_kb')),default=None),
    pss_max_kb=max((m['pss_kb'] for m in metrics if m.get('pss_kb')),default=None))
(p.OUT/'summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps({k:dict(completed=max((r['completed'] for r in v['returns']),default=0),deployments=len(v['deployments']),
    houses_read=len(v['resources']),next_confirmed=v['next_confirmed'],popups_closed=v['popups_closed'],recoveries=len(v['recoveries'])) for k,v in sessions.items()},ensure_ascii=False))
print('Memory PSS KB',summary['pss_min_kb'],summary['pss_max_kb'],'samples',len(metrics))
