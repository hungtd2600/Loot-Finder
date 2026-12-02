"""Bounded foreground-session checks for development; no scheduled automation."""
import argparse, json, re, time
import tablet_probe as p

parser=argparse.ArgumentParser()
parser.add_argument('--seconds',type=int,default=50)
parser.add_argument('--back-during-deploy',action='store_true')
args=parser.parse_args()
assert 1<=args.seconds<=3600
deadline=time.monotonic()+args.seconds
initial_log=p.private('files/diagnostics/script/session.log').decode('utf-8')
last_report=time.monotonic()
while time.monotonic()<deadline:
    session=p.prefs('script_session')
    data={'time':time.time(),'phase':session.get('phase'),'complete':session.get('complete'),'used':session.get('used'),'running':session.get('running')}
    mem=p.adb('shell','dumpsys','meminfo','io.github.lootfinder').decode(errors='replace')
    match=re.search(r'TOTAL PSS:\s+(\d+)',mem)
    data['pss_kb']=int(match.group(1)) if match else None
    with (p.OUT/'metrics.jsonl').open('a',encoding='utf-8') as out: out.write(json.dumps(data)+'\n')
    if time.monotonic()-last_report>=50:
        print('PROGRESS',json.dumps(data),flush=True)
        last_report=time.monotonic()
    if args.back_during_deploy and session.get('phase')=='VERIFY' and session.get('unit')=='0' and int(session.get('used','0'))>=1 and not (p.OUT/'back-injected.flag').exists():
        p.adb('shell','input','keyevent','4')
        (p.OUT/'back-injected.flag').write_text(str(time.time()))
        print('Injected Back during deployment',flush=True)
        time.sleep(.5);p.snapshot('unknown-back-dialog')
    time.sleep(min(5,max(0,deadline-time.monotonic())))
log=p.private('files/diagnostics/script/session.log').decode('utf-8')
(p.OUT/'latest-session.log').write_text(log,encoding='utf-8')
new=log[len(initial_log):] if log.startswith(initial_log) else log
print(new[-5500:])
print('METRICS',json.dumps(data))
