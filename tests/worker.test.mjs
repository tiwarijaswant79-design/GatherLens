import test from 'node:test';
import assert from 'node:assert/strict';
import worker from '../worker/index.js';
const env = {
  DATABASE_URL: 'postgresql://test:test@localhost/test', AUTH_SECRET: 'x'.repeat(64),
  AUTH_LIMIT: { limit: async () => ({ success: true }) },
  API_LIMIT: { limit: async () => ({ success: true }) },
};
const ctx = { waitUntil() {} };
const request = (path, options) => new Request('https://gatherlens.example' + path, options);
test('health endpoint reports storage deferred without exposing configuration', async () => {
  const r = await worker.fetch(request('/healthz'), env, ctx);
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { status:'configured', storage:'pending', storage_provider:'r2' });
});
test('missing backend configuration fails safely', async () => {
  assert.equal((await worker.fetch(request('/auth/token'), {}, ctx)).status, 503);
});
test('private gallery rejects unauthenticated access', async () => {
  assert.equal((await worker.fetch(request('/rest/photos'), env, ctx)).status, 401);
});
test('email verification endpoint explicitly disabled', async () => {
  assert.equal((await worker.fetch(request('/auth/verify?t=abc'), env, ctx)).status, 410);
});
test('rate limiter rejects request before database access', async () => {
  const r = await worker.fetch(request('/auth/token'), {...env, AUTH_LIMIT: {limit:async()=>({success:false})}}, ctx);
  assert.equal(r.status,429);
});
test('rejects cross-origin login', async () => {
  const r = await worker.fetch(request('/auth/sign-in/email',{method:'POST',headers:{Origin:'https://other.example'}}),env,ctx);
  assert.equal(r.status,403);
});
test('invalid input rejected before database access', async () => {
  const r = await worker.fetch(request('/auth/sign-up/email',{method:'POST',body:JSON.stringify({email:'bad',password:'short'})}),env,ctx);
  assert.equal(r.status,400);
});
test('missing R2 binding does not crash scheduled job', async () => {
  let promise;
  await worker.scheduled(null,env,{waitUntil(p){promise=p;}});
  await promise;
});

test('health reports the native R2 binding without exposing the bucket or secrets', async () => {
  const r = await worker.fetch(request('/healthz'), {
    ...env,
    PHOTO_BUCKET: { get() {}, put() {}, delete() {} }
  }, ctx);
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { status:'configured', storage:'configured', storage_provider:'r2' });
});
