// GatherLens API on Cloudflare Workers. Same /auth + /rest contract the Android and web clients already use.
import { neon } from '@neondatabase/serverless';
import { argon2idAsync } from '@noble/hashes/argon2.js';
import { AwsClient } from 'aws4fetch';

const enc = new TextEncoder();
const hex = b => [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, '0')).join('');
const rand = (n = 32) => hex(crypto.getRandomValues(new Uint8Array(n)));
const sha = async s => hex(await crypto.subtle.digest('SHA-256', enc.encode(s)));
const b64u = s => btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const json = (d, status = 200, h = {}) => Response.json(d, { status, headers: { 'Cache-Control': 'no-store', ...h } });
const fail = (status, message) => { throw Object.assign(new Error(message), { status }); };
const ID = /^[a-z_]+$/;
const TABLES = ['events', 'members', 'moments', 'photos', 'photo_files', 'audit_log', 'profiles'];
const RPCS = ['register_account', 'create_event', 'join_event', 'put_photo_file', 'commit_photo', 'moderate_photo',
  'set_member_status', 'set_approval_rules', 'update_event_policy', 'sync_pending', 'delete_event'];

const legacyHashPw = async (pw, salt) => hex(await argon2idAsync(pw, salt, { m: 19456, t: 2, p: 1, dkLen: 32 }));
const same = (a, b) => a.length === b.length && crypto.subtle.timingSafeEqual(enc.encode(a), enc.encode(b));

async function sign(env, data) {
  const k = await crypto.subtle.importKey('raw', enc.encode(env.AUTH_SECRET), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return hex(await crypto.subtle.sign('HMAC', k, enc.encode(data)));
}
const makeToken = async (env, sub) => {
  const body = `${b64u('{"alg":"HS256"}')}.${b64u(JSON.stringify({ sub, exp: Date.now() + 900000 }))}`;
  return `${body}.${await sign(env, body)}`;
};
async function userFromToken(env, req) {
  const [h, p, s] = (req.headers.get('Authorization') || '').replace('Bearer ', '').split('.');
  if (!s || !same(s, await sign(env, `${h}.${p}`))) fail(401, 'Please sign in again.');
  let c;
  try { c = JSON.parse(atob(p.replace(/-/g, '+').replace(/_/g, '/'))); }
  catch { fail(401, 'Please sign in again.'); }
  if (typeof c.sub !== 'string' || !Number.isFinite(c.exp) || c.exp < Date.now()) fail(401, 'Please sign in again.');
  return c.sub;
}

// Every data query runs as the signed-in user, so the SQL row-level security still applies.
const asUser = async (sql, uid, text, params) => (await sql.transaction([
  sql`select set_config('app.user_id', ${uid}, true)`,
  sql`set local role authenticated`,
  sql.query(text, params),
]))[2];

// SHA-256 prehash avoids bcrypt's 72-byte truncation. bcrypt generates its own random salt.
async function hashPw(sql, pw) {
  const [row] = await sql`select crypt(${await sha(pw)}, gen_salt('bf', 12)) as hash`;
  return row.hash;
}
const storageReady = env => ['OCI_ACCESS_KEY','OCI_SECRET_KEY','OCI_REGION','OCI_NAMESPACE','OCI_BUCKET'].every(k => Boolean(env[k]));
const thumbPath = /^events\/[0-9a-f-]{36}\/thumbs\/[0-9a-f-]{36}\.jpg$/;
const storageKey = /^[0-9a-f-]{36}\/events\/[0-9a-f-]{36}\/(originals|thumbs)\/[0-9a-f-]{36}\.jpg$/;
let storageFailures = 0, storageRetryAfter = 0;
let cacheRetryAfter = 0;
async function cache(env, command) {
  if (!env.REDIS_REST_URL || !env.REDIS_REST_TOKEN || Date.now() < cacheRetryAfter) return null;
  try {
    const r = await fetch(env.REDIS_REST_URL, {
      method: 'POST', headers: { Authorization: `Bearer ${env.REDIS_REST_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(command), signal: AbortSignal.timeout(1000)
    });
    if (!r.ok) throw new Error('Redis unavailable');
    return (await r.json()).result ?? null;
  } catch { cacheRetryAfter = Date.now() + 30000; return null; }
}
const toBase64 = bytes => {
  let s = '';
  for (let i = 0; i < bytes.length; i += 32768) s += String.fromCharCode(...bytes.subarray(i, i + 32768));
  return btoa(s);
};
// Only call after an RLS-authorized row has been fetched. Cache never stores permission decisions.
async function photoData(env, row, ctx) {
  if (!row.data?.startsWith('oci:')) return row.data;
  const key = row.data.slice(4);
  if (!storageKey.test(key)) fail(500, 'Invalid stored object key.');
  const isThumb = key.includes('/thumbs/');
  const ck = 'gl:thumb:v1:' + key;
  const cached = isThumb ? await cache(env, ['GET', ck]) : null;
  if (typeof cached === 'string') return cached;
  const bytes = new Uint8Array(await (await oci(env, 'GET', key)).arrayBuffer());
  const data = toBase64(bytes);
  if (isThumb && data.length <= 400000) ctx.waitUntil(cache(env, ['SET', ck, data, 'EX', 120]));
  return data;
}
async function thumbnails(req, env, sql, uid, ctx) {
  if (req.method !== 'POST') fail(405, 'Method not allowed.');
  const { paths } = await req.json();
  if (!Array.isArray(paths) || paths.length < 1 || paths.length > 12 || !paths.every(p => typeof p === 'string' && thumbPath.test(p))) fail(400, 'Supply 1–12 thumbnail paths.');
  const rows = await asUser(sql, uid, 'select path,data from public.photo_files where path = any($1::text[])', [[...new Set(paths)]]);
  const result = {};
  for (let i = 0; i < rows.length; i += 4) {
    await Promise.all(rows.slice(i, i + 4).map(async row => {
      try { result[row.path] = await photoData(env, row, ctx); }
      catch (e) { if (!e.status || e.status >= 500) throw e; }
    }));
  }
  return json(result);
}
async function drainStorageJobs(env) {
  if (!storageReady(env)) return;
  const sql = neon(env.DATABASE_URL);
  const jobs = await sql`update gl_storage_jobs set available_at = now() + interval '5 minutes', attempts = attempts + 1
    where object_key in (select object_key from gl_storage_jobs where available_at <= now() order by available_at limit 10 for update skip locked)
    returning object_key, attempts`;
  for (const job of jobs) {
    try {
      if (!storageKey.test(job.object_key)) throw new Error('Invalid object key');
      await oci(env, 'DELETE', job.object_key);
      await cache(env, ['DEL','gl:thumb:v1:' + job.object_key]);
      await sql`delete from gl_storage_jobs where object_key = ${job.object_key}`;
    } catch {
      const seconds = Math.min(3600, 30 * 2 ** Math.min(job.attempts, 7));
      await sql`update gl_storage_jobs set available_at = now() + ${seconds} * interval '1 second' where object_key = ${job.object_key}`;
      console.log(JSON.stringify({level:'warn', event:'storage_job_retry', attempts:job.attempts}));
    }
  }
}

async function oci(env, method, key, body) {
  if (!storageReady(env)) fail(503, 'Photo storage is not configured yet.');
  if (Date.now() < storageRetryAfter) fail(503, 'Photo storage temporarily unavailable. Try again soon.');
  const aws = new AwsClient({ accessKeyId: env.OCI_ACCESS_KEY, secretAccessKey: env.OCI_SECRET_KEY, region: env.OCI_REGION, service: 's3' });
  const url = `https://${env.OCI_NAMESPACE}.compat.objectstorage.${env.OCI_REGION}.oraclecloud.com/${env.OCI_BUCKET}/${key}`;
  let res;
  try {
    res = await aws.fetch(url, { method, body, signal: AbortSignal.timeout(10000) });
    if (!res.ok && !(method === 'DELETE' && res.status === 404)) throw new Error('Storage response failed');
    storageFailures = 0;
  } catch {
    if (++storageFailures >= 3) storageRetryAfter = Date.now() + 30000;
    fail(502, 'Photo storage is unavailable.');
  }
  return res;
}

async function session(sql, req) {
  const t = /(?:^|; )gl_session=([a-f0-9]{64})/.exec(req.headers.get('Cookie') || '')?.[1];
  if (!t) return null;
  const hash = await sha(t);
  const [row] = await sql`select user_id from app_sessions where token_hash = ${hash} and expires_at > now()`;
  return row && { uid: row.user_id, hash };
}

async function auth(path, req, env, sql, url) {
  if (path === 'verify') return new Response('Email verification is currently disabled.', { status: 410 });
  if (path === 'token') {
    const s = await session(sql, req) || fail(401, 'Please sign in again.');
    return json({ token: await makeToken(env, s.uid) });
  }
  if (req.method !== 'POST') fail(405, 'Method not allowed.');
  if (path === 'sign-out') {
    const s = await session(sql, req);
    if (s) await sql`delete from app_sessions where token_hash = ${s.hash}`;
    return json({}, 200, { 'Set-Cookie': 'gl_session=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Lax' });
  }
  if (!['sign-up/email','sign-in/email'].includes(path)) fail(404, 'Not found.');
  const { email = '', password = '', name = '' } = await req.json();
  const mailId = String(email).trim().toLowerCase();
  if (typeof password !== 'string' || mailId.length > 254 || !/^\S+@\S+\.\S+$/.test(mailId) || password.length < 8 || password.length > 128) fail(400, 'Enter a valid email and a password of 8 to 128 characters.');
  let user;
  if (path === 'sign-up/email') {
    const salt = rand(16);
    [user] = await sql`insert into app_users (email, name, salt, hash, verified)
      values (${mailId}, ${String(name).slice(0, 80)}, ${salt}, ${await hashPw(sql, password)}, false)
      on conflict (email) do nothing returning id, name`;
    if (!user) fail(409, 'That email is already registered.');
  } else if (path === 'sign-in/email') {
    const [u] = await sql`select id, name, salt, hash from app_users where email = ${mailId}`;
    if (u && !u.hash.startsWith('$2')) {
      if (env.ALLOW_LEGACY_ARGON2 !== 'true') fail(401, 'Legacy password requires administrator migration.');
      if (!same(await legacyHashPw(password, u.salt), u.hash)) fail(401, 'Wrong email or password.');
      await sql`update app_users set hash = ${await hashPw(sql, password)} where id = ${u.id} and hash = ${u.hash}`;
    } else {
      // Dummy cost-12 bcrypt for unknown accounts reduces account enumeration via timing.
      const [row] = await sql`select crypt(${await sha(password)}, coalesce(${u?.hash ?? null}, gen_salt('bf',12))) as hash`;
      if (!u || !same(row.hash, u.hash)) fail(401, 'Wrong email or password.');
    }
    user = u;
  } else fail(404, 'Not found.');
  const token = rand();
  await sql`insert into app_sessions (token_hash, user_id) values (${await sha(token)}, ${user.id})`;
  return json({ user: { id: user.id, name: user.name } }, 200,
    { 'Set-Cookie': `gl_session=${token}; Path=/; Max-Age=2592000; HttpOnly; Secure; SameSite=Lax` });
}

async function rpc(name, req, env, sql, uid, ctx) {
  if (!RPCS.includes(name) || req.method !== 'POST') fail(404, 'Not found.');
  const args = await req.json();
  let upload;
  if (name === 'put_photo_file') {
    if (!/^events\/[0-9a-f-]{36}\/(originals|thumbs)\/[0-9a-f-]{36}\.jpg$/.test(args.p_path)) fail(400, 'Bad photo path.');
    if (!storageReady(env)) fail(503, 'Photo storage is not configured yet.');
    if (!args.p_path.startsWith(`events/${args.p_event_id}/`)) fail(400, 'Photo event mismatch.');
    const [allowed] = await asUser(sql, uid, "select e.id from public.events e join public.members m on m.event_id=e.id where e.id=$1 and m.user_id=$2 and m.status='active' and e.status='active' and (e.end_at is null or e.end_at>=now())", [args.p_event_id,uid]);
    if (!allowed) fail(403, 'You cannot upload to this event.');
    const [existing] = await asUser(sql, uid, 'select path,user_id from public.photo_files where path=$1', [args.p_path]);
    if (existing) {
      if (existing.user_id !== uid) fail(409, 'Photo path already exists.');
      return json({path: args.p_path});
    }
    if (typeof args.p_data !== 'string' || args.p_data.length > (thumbPath.test(args.p_path) ? 400000 : 10000000)) fail(413, 'Photo too large.');
    let bytes;
    try { bytes = Uint8Array.fromBase64 ? Uint8Array.fromBase64(args.p_data) : Uint8Array.from(atob(args.p_data), c => c.charCodeAt(0)); }
    catch { fail(400, 'Invalid photo encoding.'); }
    const jpeg = bytes[0] === 255 && bytes[1] === 216;
    const webp = bytes.length >= 12 && String.fromCharCode(...bytes.subarray(0, 4)) === 'RIFF' && String.fromCharCode(...bytes.subarray(8, 12)) === 'WEBP';
    if (!jpeg && !(thumbPath.test(args.p_path) && webp)) fail(400, 'Invalid photo format.');
    upload = { key: `${uid}/${args.p_path}`, bytes };
    args.p_data = `oci:${upload.key}`;
  }
  const keys = Object.keys(args);
  if (!keys.every(k => ID.test(k))) fail(400, 'Bad parameter.');
  const call = `select to_jsonb(public.${name}(${keys.map((k, i) => `${k} => $${i + 1}`).join(', ')})) as r`;
  // Store the object first: the database row must never point at a missing file.
  if (upload) await oci(env, 'PUT', upload.key, upload.bytes);
  const [row] = await asUser(sql, uid, call, keys.map(k => args[k]));
  if (name === 'delete_event') ctx.waitUntil(drainStorageJobs(env).catch(() => console.log('Storage cleanup deferred')));
  return json(row?.r ?? null);
}

async function read(table, env, sql, uid, url, ctx) {
  if (!TABLES.includes(table)) fail(404, 'Not found.');
  const q = url.searchParams, where = [], params = [];
  if (table === 'photo_files' && !q.get('path')?.startsWith('eq.')) fail(400, 'Request a single photo path or use the thumbnail batch endpoint.');
  const col = c => (ID.test(c) ? `"${c}"` : fail(400, 'Bad column.'));
  const select = (q.get('select') || '*') === '*' ? '*' : q.get('select').split(',').map(col).join(',');
  for (const [k, v] of q) {
    if (['select', 'order', 'limit', 'offset'].includes(k)) continue;
    if (!v.startsWith('eq.')) fail(400, 'Unsupported filter.');
    params.push(v.slice(3));
    where.push(`${col(k)} = $${params.length}`);
  }
  const order = q.get('order')?.split(',').map(o => { const [c, d] = o.split('.'); return `${col(c)} ${d === 'desc' ? 'desc' : 'asc'}`; }).join(',');
  const limit = Math.min(Math.max(parseInt(q.get('limit')) || 300, 1), 300);
  const offset = Math.max(parseInt(q.get('offset')) || 0, 0);
  const rows = await asUser(sql, uid,
    `select ${select} from public.${table}${where.length ? ` where ${where.join(' and ')}` : ''}${order ? ` order by ${order}` : ''} limit ${limit} offset ${offset}`, params);
  if (table === 'photo_files') for (const r of rows) if (r.data?.startsWith('oci:')) r.data = await photoData(env, r, ctx);
  return json(rows);
}

export default {
  async scheduled(_event, env, ctx) { ctx.waitUntil(drainStorageJobs(env)); },
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    const [, root, ...rest] = url.pathname.split('/');
    if (url.pathname === '/healthz') {
      const ready = Boolean(env.DATABASE_URL && env.AUTH_SECRET && env.AUTH_SECRET.length >= 32);
      return json({ status: ready ? 'configured' : 'unconfigured', storage: storageReady(env) ? 'configured' : 'pending' }, ready ? 200 : 503);
    }
    if (root !== 'auth' && root !== 'rest') return env.ASSETS.fetch(req);
    const started = Date.now(), requestId = crypto.randomUUID();
    let status = 500;
    try {
      if (!env.DATABASE_URL || !env.AUTH_SECRET || env.AUTH_SECRET.length < 32) fail(503, 'Backend configuration incomplete.');
      const origin = req.headers.get('Origin');
      if (origin && origin !== url.origin) fail(403, 'Cross-origin requests are not supported.');
      const ip = req.headers.get('CF-Connecting-IP') || 'local';
      const limiter = root === 'auth' ? env.AUTH_LIMIT : env.API_LIMIT;
      if (!(await limiter.limit({ key: ip })).success) fail(429, 'Too many requests. Try again in a minute.');
      if (Number(req.headers.get('Content-Length')) > 11_000_000) fail(413, 'Upload too large.');
      const sql = neon(env.DATABASE_URL);
      let response;
      if (root === 'auth') response = await auth(rest.join('/'), req, env, sql, url);
      else {
        const uid = await userFromToken(env, req);
        if (rest[0] === 'gallery_counts') {
          const eventId = url.searchParams.get('event_id');
          if (!eventId || !/^[0-9a-f-]{36}$/.test(eventId)) fail(400, 'Invalid event id.');
          const rows = await asUser(sql, uid, 'select status,count(*)::int as count from public.photos where event_id=$1 group by status', [eventId]);
          response = json(Object.fromEntries(rows.map(r => [r.status,r.count])));
        } else response = rest[0] === 'thumbnails' ? await thumbnails(req, env, sql, uid, ctx)
          : rest[0] === 'rpc' ? await rpc(rest[1], req, env, sql, uid, ctx) : await read(rest[0], env, sql, uid, url, ctx);
      }
      status = response.status;
      response.headers.set('X-Request-ID', requestId);
      return response;
    } catch (e) {
      status = e.status || (e.code === '42501' ? 403 : e.code ? 400 : 500);
      return json({ message: status >= 500 && !e.status ? 'Something went wrong.' : e.message }, status, { 'X-Request-ID': requestId });
    } finally {
      console.log(JSON.stringify({ event:'request', requestId, route: root + '/' + rest.slice(0,2).join('/'), status, durationMs: Date.now()-started }));
    }
  },
};
