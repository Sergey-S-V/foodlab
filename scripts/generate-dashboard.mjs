// Provisioning JSON хранится в Git. Генератор помогает добавлять PromQL панели без копирования UI.
import fs from 'node:fs';
const specs=[
 ['HTTP RPS','sum(rate(http_server_requests_seconds_count{uri=~"/api/.*"}[1m]))','reqps'],
 ['HTTP p95','histogram_quantile(0.95,sum by(le)(rate(http_server_requests_seconds_bucket{uri=~"/api/.*"}[1m])))','s'],
 ['HTTP 5xx / s','sum(rate(http_server_requests_seconds_count{status=~"5.."}[1m]))','reqps'],
 ['CPU JVM','process_cpu_usage','percentunit'],
 ['Heap JVM','sum by(application)(jvm_memory_used_bytes{area="heap"})','bytes'],
 ['Outbox pending','foodlab_outbox_pending','short'],
 ['RabbitMQ queued','rabbitmq_queue_messages_ready','short'],
 ['RabbitMQ unacked','rabbitmq_queue_messages_unacked','short'],
 ['Redis commands / s','rate(redis_commands_processed_total[1m])','ops'],
 ['PostgreSQL connections','pg_stat_database_numbackends{datname="foodlab"}','short'],
 ['Hikari active connections','hikaricp_connections_active','short'],
 ['k6 target RPS','foodlab_load_target_rps','reqps'],
 ['Container memory','container_memory_working_set_bytes{name=~".*foodlab.*"}','bytes'],
 ['Outbox retries','rate(foodlab_outbox_retries_total[1m])','ops'],
];
const dashboard={uid:'foodlab',title:'FoodLab',schemaVersion:39,version:1,refresh:'5s',time:{from:'now-15m',to:'now'},tags:['foodlab','local'],panels:specs.map(([title,expr,unit],i)=>({id:i+1,title,type:'timeseries',datasource:{type:'prometheus',uid:'prometheus'},gridPos:{x:(i%2)*12,y:Math.floor(i/2)*8,w:12,h:8},targets:[{refId:'A',expr,legendFormat:'{{application}} {{instance}}'}],fieldConfig:{defaults:{unit},overrides:[]},options:{legend:{displayMode:'list',placement:'bottom'}}}))};
fs.writeFileSync(new URL('../infra/grafana/dashboards/foodlab.json',import.meta.url),JSON.stringify(dashboard,null,2));
