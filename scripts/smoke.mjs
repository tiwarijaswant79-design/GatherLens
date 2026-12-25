// Run against an isolated staging deployment using an existing test host account.
// Never commit credentials. This script creates/deletes one test event.
import assert from 'node:assert/strict';
const base = process.env.SMOKE_BASE_URL?.replace(/\/$/,'');
const email = process.env.SMOKE_EMAIL, password = process.env.SMOKE_PASSWORD;
if (!base || !email || !password) throw Error('Set SMOKE_BASE_URL, SMOKE_EMAIL and SMOKE_PASSWORD');
let cookie, token, eventId;
const times = [];
async function call(path, body, expected=200) {
  const started=performance.now();
  const r=await fetch(base+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',...(cookie?{Cookie:cookie}:{}),...(token?{Authorization:'Bearer '+token}:{})},...(body===undefined?{}:{body:JSON.stringify(body)})});
  times.push(performance.now()-started);
  assert.equal(r.status,expected, path+' unexpected status');
  if(r.headers.get('set-cookie')) cookie=r.headers.get('set-cookie').split(';')[0];
  return r.json();
}
try {
  await call('/healthz');
  await call('/auth/sign-in/email',{email,password});
  token=(await call('/auth/token')).token;
  const result=await call('/rest/rpc/create_event',{p_name:'Smoke test '+Date.now(),p_host_name:'Test host',p_device_id:'ci',p_start_at:new Date().toISOString(),p_end_at:new Date(Date.now()+3600000).toISOString(),p_retention_days:30,p_download_policy:'none',p_ai_opt_in:false,p_moments:[]});
  eventId=result.event.id;
  const rows=await call('/rest/events?id=eq.'+eventId);
  assert.equal(rows[0].id,eventId);
  await call('/rest/photos?event_id=eq.'+eventId+'&limit=25&offset=0');
  await call('/rest/thumbnails',{paths:['events/'+eventId+'/thumbs/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.jpg']});
} finally {
  if(eventId) await call('/rest/rpc/delete_event',{p_event_id:eventId});
  if(cookie) await call('/auth/sign-out',{});
}
console.log('Staging smoke test passed. Individual latency (ms):',times.map(Math.round));
