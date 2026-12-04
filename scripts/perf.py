"""Запускает тот же k6 runner, сохраняет отчёт в workspace Jenkins и применяет gate."""
import json,sys,time,urllib.request,pathlib
base=sys.argv[1] if len(sys.argv)>1 else 'http://localhost:8080'
rate=int(sys.argv[2]) if len(sys.argv)>2 else 1000
duration=int(sys.argv[3]) if len(sys.argv)>3 else 30
scenario=sys.argv[4] if len(sys.argv)>4 else 'mixed'
def request(path,body=None):
    req=urllib.request.Request(base+path,None if body is None else json.dumps(body).encode(),{'Content-Type':'application/json'})
    with urllib.request.urlopen(req,timeout=10) as res:return json.load(res)
if '--warmup' in sys.argv:
    # JIT + steady business event traffic прогреваются при той же интенсивности, отдельно от финального SLO.
    request('/load/start',{'rate':rate,'duration':30,'scenario':scenario,'vus':300})
    for attempt in range(90):
        time.sleep(1)
        if request('/load/status')['status']!='running':break
    else:raise RuntimeError('Warmup timed out')
run=request('/load/start',{'rate':rate,'duration':duration,'scenario':scenario,'vus':300})
for attempt in range(duration+60):
    time.sleep(1);run=request('/load/status')
    if run['status']!='running':break
else:raise RuntimeError('Load test timed out')
pathlib.Path('reports').mkdir(exist_ok=True)
pathlib.Path('reports/performance.json').write_text(json.dumps(run,ensure_ascii=False,indent=2),encoding='utf8')
print(json.dumps(run.get('summary'),ensure_ascii=False,indent=2))
assert run['status']=='passed','Performance gate failed'
