"""Тот же сквозной smoke, но переносимый для Linux Jenkins. Никаких внешних зависимостей."""
import json,sys,time,uuid,urllib.request,urllib.error
base=sys.argv[1] if len(sys.argv)>1 else 'http://localhost:8080'
def request(path,body=None,key=None):
    headers={'Content-Type':'application/json'}
    if key: headers['Idempotency-Key']=key
    req=urllib.request.Request(base+path,None if body is None else json.dumps(body).encode(),headers)
    with urllib.request.urlopen(req,timeout=10) as res: return json.load(res)
# Rollout завершает readiness pod раньше синхронизации Service endpoints/keepalive proxy.
# Ждём реальный HTTP API, затем выполняем строгий бизнес-сценарий без повторной оплаты новым ключом.
for attempt in range(120):
    try:
        if request('/actuator/health')['status']=='UP' and len(request('/api/menu'))==6:break
    except (urllib.error.HTTPError,urllib.error.URLError,TimeoutError):pass
    time.sleep(1)
else:raise RuntimeError('API did not become healthy after rollout')
body={'items':[{'dishId':'pizza','quantity':1}],'address':'CI smoke test'}
key=str(uuid.uuid4());order=request('/api/orders/fake-checkout',body,key)
assert order['id']==request('/api/orders/fake-checkout',body,key)['id']
for attempt in range(90):
    try:
        view=request('/api/orders/'+order['id'])
        if view['status']=='DELIVERED':
            assert view['courier']['progress']==100
            print('PASS: full delivery workflow',order['id']);break
    except urllib.error.HTTPError as e:
        if e.code!=404: raise
    time.sleep(1)
else: raise RuntimeError('Order not delivered in 90 seconds')
