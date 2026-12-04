/* Сервер запускает только зашитый k6-сценарий против локального web. Пользователь не задаёт URL или shell. */
import http from 'node:http';
import {spawn,spawnSync} from 'node:child_process';
import fs from 'node:fs';
import readline from 'node:readline';
import {randomUUID} from 'node:crypto';
import path from 'node:path';
const reportDir=process.env.REPORT_DIR||'/reports';fs.mkdirSync(reportDir,{recursive:true});
let run=null, child=null, buckets=new Map(), totalRequests=0;
const clients=new Set();
const quantile=(values,q)=>values.length?values.slice().sort((a,b)=>a-b)[Math.min(values.length-1,Math.floor((values.length-1)*q))]:0;
function snapshot(){if(!run)return null;const now=Math.floor(Date.now()/1000);run.series=[...buckets.entries()].filter(([s])=>s<now||run.status!=='running').map(([s,b])=>({second:s-Math.floor(run.startedAt/1000),rps:b.requests,p95:b.cachedP95??(b.cachedP95=quantile(b.latencies,.95)),errors:b.errors})).sort((a,b)=>a.second-b.second);return run;}
function send(res,status,data){res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store'});res.end(JSON.stringify(data));}
function publish(){const message=`data: ${JSON.stringify(snapshot())}\n\n`;for(const res of clients){if(res.writableLength>1024*1024){res.destroy();clients.delete(res);}else res.write(message);}}
async function body(req){let value='';for await(const chunk of req){value+=chunk;if(value.length>4096)throw new Error('Слишком большой запрос');}return JSON.parse(value||'{}');}
function parsePoint(line){
  // Быстрый фильтр до JSON.parse: timing TCP/TLS и другие метрики панели не нужны.
  if(!/"metric":"(?:http_reqs|http_req_duration|http_req_failed|checks|dropped_iterations)"/.test(line))return;
  try{const p=JSON.parse(line);if(p.type!=='Point')return;const second=Math.floor(Date.parse(p.data.time)/1000);const b=buckets.get(second)||{requests:0,latencies:[],errors:0,cachedP95:null};buckets.set(second,b);if(p.metric==='http_reqs'){b.requests+=p.data.value;totalRequests+=p.data.value;}if(p.metric==='http_req_duration'){b.latencies.push(p.data.value);b.cachedP95=null;}if(p.metric==='http_req_failed'&&p.data.value){b.errors++;run.errors++;}if(p.metric==='checks'&&p.data.value===0)run.checkFailures++;if(p.metric==='dropped_iterations')run.dropped+=p.data.value;}catch{/* k6 diagnostics are sent to stderr, only metric JSON is parsed here. */}
}
function start(config){
  const {rate,duration,vus,scenario}=config;
  if(!Number.isInteger(rate)||rate<1||rate>3000||!Number.isInteger(duration)||duration<5||duration>300||!Number.isInteger(vus)||vus<10||vus>1000||!['catalog','mixed','checkout'].includes(scenario))throw new Error('RPS: 1–3000; время: 5–300 сек; VU: 10–1000; неверный сценарий');
  run={id:randomUUID(),config,startedAt:Date.now(),status:'running',errors:0,checkFailures:0,dropped:0,series:[],logs:[]};buckets=new Map();totalRequests=0;
  const current=run,summaryPath=path.join(reportDir,`${run.id}.k6.json`);
  // Node pipe — Unix socket; Go не может повторно открыть его как /dev/stdout. FIFO даёт настоящий поток.
  const metricsPath=`/tmp/metrics-${run.id}.fifo`;
  if(spawnSync('mkfifo',[metricsPath]).status!==0)throw new Error('Cannot create metrics FIFO');
  const metricStream=fs.createReadStream(metricsPath);
  readline.createInterface({input:metricStream}).on('line',parsePoint);
  metricStream.on('error',error=>current.logs.push(error.message));
  child=spawn('k6',['run','--quiet','--out',`json=${metricsPath}`,'/app/test.js'],{env:{...process.env,RATE:String(rate),DURATION:String(duration),VUS:String(vus),SCENARIO:scenario,RUN_ID:run.id,SUMMARY_PATH:summaryPath,TARGET_URL:process.env.TARGET_URL||'http://web'}});
  child.stdout.on('data',()=>{});
  readline.createInterface({input:child.stderr}).on('line',line=>{current.logs.push(line);current.logs=current.logs.slice(-15);});
  child.on('error',error=>{current.logs.push(error.message);current.status='failed';child=null;publish();});
  child.on('close',code=>{
    metricStream.destroy();fs.rmSync(metricsPath,{force:true});
    current.finishedAt=Date.now();current.exitCode=code;
    if(current.status!=='stopped')current.status=code===0?'passed':'failed';
    let data={};try{data=JSON.parse(fs.readFileSync(summaryPath,'utf8'));}catch{}
    const m=data.metrics||{},value=(name,key)=>m[name]?.values?.[key]??null;
    current.summary={scenario,requestedRps:rate,durationSeconds:duration,requests:value('http_reqs','count')??totalRequests,achievedRps:value('http_reqs','rate'),errorRate:value('http_req_failed','rate'),checkFailures:current.checkFailures,p95Ms:value('http_req_duration','p(95)'),p99Ms:value('http_req_duration','p(99)'),droppedIterations:value('dropped_iterations','count')??current.dropped,thresholdsPassed:code===0,status:current.status,note:'Успех требует ошибок <1%, checks >99%, p95 <250мс, p99 <750мс и dropped=0. Сравните achievedRps с requestedRps.'};
    snapshot();fs.writeFileSync(path.join(reportDir,`${current.id}.json`),JSON.stringify(current,null,2));child=null;publish();
  });
  return snapshot();
}
http.createServer(async(req,res)=>{
  try{
    const url=new URL(req.url,'http://localhost');
    if(req.method==='GET'&&url.pathname==='/stream'){res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache','Connection':'keep-alive'});clients.add(res);res.write(`data: ${JSON.stringify(snapshot())}\n\n`);req.on('close',()=>clients.delete(res));return;}
    if(req.method==='GET'&&url.pathname==='/status')return send(res,200,snapshot());
    if(req.method==='GET'&&url.pathname==='/health')return send(res,200,{status:'UP'});
    if(req.method==='GET'&&url.pathname==='/metrics'){res.writeHead(200,{'Content-Type':'text/plain'});return res.end(`# TYPE foodlab_load_requests_total counter\nfoodlab_load_requests_total ${totalRequests}\n# TYPE foodlab_load_errors_total counter\nfoodlab_load_errors_total ${run?.errors||0}\n# TYPE foodlab_load_target_rps gauge\nfoodlab_load_target_rps ${run?.status==='running'?run.config.rate:0}\n`);}
    if(req.method==='POST'&&url.pathname==='/start'){if(child)return send(res,409,{error:'Тест уже запущен'});return send(res,202,start(await body(req)));}
    if(req.method==='POST'&&url.pathname==='/stop'){if(child){run.status='stopped';child.kill('SIGINT');}return send(res,200,{stopped:true});}
    if(req.method==='GET'&&/^\/report\/[0-9a-f-]{36}$/.test(url.pathname)){const filename=path.join(reportDir,url.pathname.split('/').at(-1)+'.json');if(!fs.existsSync(filename))return send(res,404,{error:'Отчёт ещё не готов'});res.writeHead(200,{'Content-Type':'application/json','Content-Disposition':'attachment; filename="foodlab-report.json"'});return fs.createReadStream(filename).pipe(res);}
    send(res,404,{error:'Unknown route'});
  }catch(error){send(res,400,{error:error.message});}
}).listen(8090,'0.0.0.0');
setInterval(publish,1000).unref();
process.on('SIGTERM',()=>{child?.kill('SIGINT');process.exit(0);});
