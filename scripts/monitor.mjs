// Synthetic availability/latency check, suitable for scheduled CI. Measures health endpoint only.
const base=process.env.SMOKE_BASE_URL?.replace(/\/$/,'');
if(!base) throw Error('Set SMOKE_BASE_URL');
const max=Number(process.env.P95_MAX_MS || 1000), times=[];
for(let i=0;i<10;i++){
  const start=performance.now();
  const res=await fetch(base+'/healthz',{signal:AbortSignal.timeout(10000)});
  if(!res.ok) throw Error('Health failed: '+res.status);
  await res.json(); times.push(performance.now()-start);
}
times.sort((a,b)=>a-b);
const p95=times[Math.ceil(times.length*.95)-1];
console.log(JSON.stringify({metric:'synthetic_health_p95_ms',p95,max,samples:times.length}));
if(p95>max) process.exitCode=1;
