import http from 'k6/http';
import {check} from 'k6';
import exec from 'k6/execution';

// Один HTTP-запрос на iteration: заданная arrival rate соответствует целевым RPS.
const rate=Number(__ENV.RATE||1000), duration=Number(__ENV.DURATION||30), vus=Number(__ENV.VUS||300);
export const options={
  // Не сериализуем URL/IP/protocol в каждой из десятков тысяч metric points — для панели нужны эти теги.
  systemTags:['status','name','check'],
  scenarios:{load:{executor:'constant-arrival-rate',rate,timeUnit:'1s',duration:`${duration}s`,preAllocatedVUs:vus,maxVUs:vus,gracefulStop:'10s'}},
  thresholds:{http_req_failed:['rate<0.01'],checks:['rate>0.99'],http_req_duration:['p(95)<250','p(99)<750'],dropped_iterations:['count==0']},
  summaryTrendStats:['avg','min','max','p(50)','p(95)','p(99)'],
};
export default function(){
  const n=exec.scenario.iterationInTest;
  const base=__ENV.TARGET_URL, scenario=__ENV.SCENARIO||'catalog';
  let res;
  if(scenario==='checkout'||(scenario==='mixed'&&n%10===8)){
    res=http.post(`${base}/api/orders/fake-checkout`,JSON.stringify({items:[{dishId:'pizza',quantity:1}],address:'Нагрузочный тест, условный адрес'}),{headers:{'Content-Type':'application/json','Idempotency-Key':`${__ENV.RUN_ID}-${n}`},tags:{name:'checkout'},timeout:'5s'});
    check(res,{'accepted':r=>r.status===202&&Boolean(r.json('id'))});
  }else if(scenario==='mixed'&&n%10===9){
    res=http.get(`${base}/api/orders`,{tags:{name:'orders'},timeout:'5s'});check(res,{'orders ok':r=>r.status===200});
  }else{
    res=http.get(`${base}/api/menu`,{tags:{name:'menu'},timeout:'5s'});check(res,{'menu ok':r=>r.status===200&&r.json().length===6});
  }
}
export function handleSummary(data){return {[__ENV.SUMMARY_PATH||'/tmp/summary.json']:JSON.stringify(data)};}
