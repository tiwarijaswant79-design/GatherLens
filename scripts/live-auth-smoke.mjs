// First-run and opt-in live test. Creates one synthetic guest (no email is sent).
// No credentials, cookies, tokens or response bodies are printed.
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';

const base = process.env.CLOUDFLARE_BACKEND_URL?.trim().replace(/\/$/, '');
if (!base || new URL(base).protocol !== 'https:' || new URL(base).origin !== base) {
  throw new Error('Set CLOUDFLARE_BACKEND_URL to the existing HTTPS Worker origin.');
}
const email = 'gatherlens-smoke-' + randomBytes(8).toString('hex') + '@example.invalid';
const password = randomBytes(32).toString('hex');
let cookie, token;

async function call(path, body, expected = 200, auth = false) {
  const res = await fetch(base + path, {
    method: body === undefined ? 'GET' : 'POST',
    redirect: 'error',
    signal: AbortSignal.timeout(30000),
    headers: { 'Content-Type': 'application/json', Origin: base,
      ...(cookie && path.startsWith('/auth/') ? { Cookie: cookie } : {}),
      ...(auth ? { Authorization: 'Bearer ' + token } : {}) },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  assert.equal(res.status, expected, path + ' HTTP status');
  const header = res.headers.get('set-cookie');
  if (header) cookie = header.split(';')[0] || undefined;
  return res.json();
}
async function session() {
  assert.match(cookie || '', /^gl_session=[a-f0-9]{64}$/);
  token = (await call('/auth/token')).token;
  assert.ok(token && token.split('.').length === 3, 'Expected Worker token');
}
async function signOut() {
  await call('/auth/sign-out', {});
  cookie = undefined;
  token = undefined;
}
try {
  const health = await call('/healthz');
  assert.equal(health.status, 'configured');
  console.log('Worker health configured; storage:', health.storage);
  const created = await call('/auth/sign-up/email', { email, password, name: 'GatherLens smoke test' });
  assert.ok(created.user?.id, 'Expected user id');
  console.log('Registration succeeded without email verification or API key.');
  await session();
  await call('/rest/rpc/register_account', { p_account_type: 'guest' }, 200, true);
  await signOut();
  const loggedIn = await call('/auth/sign-in/email', { email, password });
  assert.equal(loggedIn.user?.id, created.user.id);
  await session();
  const profiles = await call('/rest/profiles?select=account_type&limit=1', undefined, 200, true);
  assert.equal(profiles[0]?.account_type, 'guest');
  await call('/rest/events?select=id&limit=1', undefined, 200, true);
  console.log('Login, cookie, token, profile and authenticated read succeeded.');
} finally {
  if (cookie) await signOut();
}
console.log('Live auth smoke passed. One synthetic guest account remains in Neon.');
