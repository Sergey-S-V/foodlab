"""CI измеряет тот же k6-сценарий отдельным процессом Jenkins без тяжёлого raw JSON потока."""
import json,os,sys,uuid,subprocess,pathlib
base=sys.argv[1] if len(sys.argv)>1 else 'http://localhost:8080'
rate=int(sys.argv[2]) if len(sys.argv)>2 else 1000
duration=int(sys.argv[3]) if len(sys.argv)>3 else 30
scenario=sys.argv[4] if len(sys.argv)>4 else 'mixed'
root=pathlib.Path(__file__).resolve().parent.parent
reports=root/'reports';reports.mkdir(exist_ok=True)
def execute(seconds,label):
    result_path=reports/f'k6-{label}.json'
    env={**os.environ,'TARGET_URL':base,'RATE':str(rate),'DURATION':str(seconds),'VUS':'300','SCENARIO':scenario,'RUN_ID':str(uuid.uuid4()),'SUMMARY_PATH':str(result_path)}
    code=subprocess.run(['k6','run','--quiet',str(root/'loadlab/test.js')],env=env,check=False).returncode
    data=json.loads(result_path.read_text(encoding='utf8'))
    metrics=data['metrics']
    def value(name,key):return metrics.get(name,{}).get('values',{}).get(key)
    summary={'scenario':scenario,'requestedRps':rate,'durationSeconds':seconds,'requests':value('http_reqs','count'),'achievedRps':value('http_reqs','rate'),'errorRate':value('http_req_failed','rate'),'checkFailures':value('checks','fails'),'p95Ms':value('http_req_duration','p(95)'),'p99Ms':value('http_req_duration','p(99)'),'droppedIterations':value('dropped_iterations','count') or 0,'thresholdsPassed':code==0,'generator':'k6 process in Jenkins, outside kind pods'}
    return code,summary
if '--warmup' in sys.argv:
    # На 4 CPU новые Java процессы, JIT и полный асинхронный pipeline выходят на steady state не мгновенно.
    # Холодная фаза сохраняется отдельно; финальные thresholds остаются неизменными.
    warm_code,warm_summary=execute(120,'warmup')
    (reports/'warmup-summary.json').write_text(json.dumps(warm_summary,indent=2),encoding='utf8')
code,summary=execute(duration,'measured')
(reports/'performance.json').write_text(json.dumps({'status':'passed' if code==0 else 'failed','summary':summary},indent=2),encoding='utf8')
print(json.dumps(summary,indent=2))
sys.exit(code)
