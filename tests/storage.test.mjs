import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac, timingSafeEqual } from 'node:crypto';
import { createPhotoStorage, objectRef, keyFromRef, thumbnailCacheKey } from '../worker/storage.js';
import { createWorker } from '../worker/index.js';

// Workers implements this constant-time comparison; Node Web Crypto doesn't.
if (typeof crypto.subtle.timingSafeEqual !== 'function') {
  Object.defineProperty(crypto.subtle, 'timingSafeEqual', {
    value: (a, b) => timingSafeEqual(Buffer.from(a),Buffer.from(b))
  });
}
const uid = '11111111-1111-1111-1111-111111111111';
const eventId = '22222222-2222-2222-2222-222222222222';
const photoId = '33333333-3333-3333-3333-333333333333';
const original = `events/${eventId}/originals/${photoId}.jpg`;
const thumb = `events/${eventId}/thumbs/${photoId}.jpg`;
const jpeg = Uint8Array.of(255,216,255,217);
const webp = new TextEncoder().encode('RIFF0000WEBP');
const b64 = bytes => Buffer.from(bytes).toString('base64');

function bucketFixture() {
  const objects = new Map(), calls = [];
  const bucket = {
    async put(key, bytes, options) {
      calls.push(['put',key]); objects.set(key, { bytes: Uint8Array.from(bytes), options });
      return { key };
    },
    async get(key) {
      calls.push(['get',key]);
      const item = objects.get(key);
      return item ? { arrayBuffer: async () => item.bytes.slice().buffer } : null;
    },
    async delete(key) { calls.push(['delete',key]); objects.delete(key); }
  };
  return { bucket, objects, calls };
}
const makeContext = () => {
  const promises = [];
  return { waitUntil(p) { promises.push(p); }, flush: () => Promise.all(promises) };
};
const noCache = async () => null;

test('native R2 writes and reads originals and WebP thumbnails with MIME types', async () => {
  const { bucket, objects, calls } = bucketFixture();
  const env = { PHOTO_BUCKET: bucket };
  const storage = createPhotoStorage();
  for (const [path, bytes, mime] of [[original,jpeg,'image/jpeg'],[thumb,webp,'image/webp']]) {
    const key = uid + '/' + path;
    await storage.put(env,key,bytes,mime);
    assert.equal(objects.get(key).options.httpMetadata.contentType,mime);
    assert.deepEqual(await storage.get(env,key),bytes);
    assert.equal(await storage.photoData(env,{data:objectRef(key)},makeContext(),noCache),b64(bytes));
    await storage.remove(env,key);
    await storage.remove(env,key); // idempotent
    await assert.rejects(storage.get(env,key),{status:404});
  }
  assert.equal(objects.size,0);
  assert.equal(calls.filter(c=>c[0]==='delete').length,4);
});

test('R2 cache is namespaced; legacy inline bytes are unchanged and Oracle references are never fetched', async () => {
  const { bucket,calls } = bucketFixture();
  const env = {PHOTO_BUCKET:bucket};
  const storage = createPhotoStorage();
  const key = uid+'/'+thumb;
  const ctx = makeContext(), commands=[];
  const cache = async (_env,c) => {commands.push(c); return c[0]==='GET' ? 'cached' : null;};
  assert.equal(await storage.photoData(env,{data:'r2:'+key},ctx,cache),'cached');
  assert.deepEqual(commands,[['GET',thumbnailCacheKey(key)]]);
  assert.match(thumbnailCacheKey(key),/^gl:thumb:r2:v2:/);
  assert.equal(await storage.photoData(env,{data:'YWJj'},ctx,cache),'YWJj');
  await assert.rejects(storage.photoData(env,{data:'oci:'+key},ctx,cache),{status:410});
  await assert.rejects(storage.photoData(env,{data:'r2:../../not-allowed'},ctx,cache),{status:500});
  assert.deepEqual(calls,[]);
  assert.throws(()=>keyFromRef('oci:'+key),{status:500});
});

test('missing binding and R2 errors return retryable statuses with cooldown', async () => {
  let now=0, calls=0;
  const storage=createPhotoStorage(()=>now);
  const key=uid+'/'+original;
  await assert.rejects(storage.put({},key,jpeg,'image/jpeg'),{status:503});
  const {bucket}=bucketFixture();
  const env={PHOTO_BUCKET:{...bucket,put:async()=>{calls++; throw new Error('private details');}}};
  for(let i=0;i<3;i++) await assert.rejects(storage.put(env,key,jpeg,'image/jpeg'),{status:502,message:'Photo storage is unavailable.'});
  await assert.rejects(storage.put(env,key,jpeg,'image/jpeg'),{status:503});
  assert.equal(calls,3);
  now=30001;
  await storage.put({PHOTO_BUCKET:bucket},key,jpeg,'image/jpeg');
});

// Mock the authorized SQL boundary, but use the actual request handlers, HMAC and R2 code.
function routeFixture() {
  const { bucket,objects,calls }=bucketFixture();
  const records=new Map(), photos=new Map(), jobs=new Map(), queries=[];
  let allowed=true, visible=true;
  const sql=async (parts,...params)=>{
    const q=parts.join('?'); queries.push(q);
    if(q.startsWith('update gl_storage_jobs set available_at = now() + interval')) {
      assert.match(q,/object_key like 'r2:%'/);
      return [...jobs].filter(([k])=>k.startsWith('r2:')).map(([object_key,attempts])=>({object_key,attempts:attempts+1}));
    }
    if(q.startsWith('delete from gl_storage_jobs')) {jobs.delete(params[0]); return [];}
    throw Error('Unexpected scheduled SQL: '+q);
  };
  // Tagged queries are lazy in Neon; mock the transaction's three steps.
  const connect=()=>new Proxy(function(parts,...params) {
    if(parts.join('?').startsWith('select set_config')) return {kind:'user',params};
    if(parts.join('?').startsWith('set local role')) return {kind:'role'};
    return sql(parts,...params);
  },{
    get(_target,prop) {
      if(prop==='query') return (q,params)=>({q,params});
      if(prop==='transaction') return async ([user,role,{q,params}])=>{
        assert.equal(user.kind,'user'); assert.equal(user.params[0],uid);
        assert.equal(role.kind,'role');
        queries.push(q);
        let result;
        if(q.startsWith('select e.id')) result=allowed?[{id:eventId}]:[];
        else if(q.startsWith('select path,user_id,left')) {
          const row=records.get(params[0]);
          result=row?[{path:row.path,user_id:uid,storage_prefix:row.data.slice(0,4)}]:[];
        } else if(q.startsWith('select to_jsonb(public.put_photo_file')) {
          assert.equal(objects.has(uid+'/'+params[1]),true,'object exists before SQL pointer');
          records.set(params[1],{path:params[1],data:params[2]});
          result=[{r:{path:params[1]}}];
        } else if(q.startsWith('select to_jsonb(public.commit_photo')) {
          assert.equal(q,'select to_jsonb(public.commit_photo(p_photo_id => $1, p_event_id => $2, p_bytes => $3, p_width => $4, p_height => $5, p_sha256 => $6, p_phash => $7, p_captured_at => $8)) as r');
          assert.equal(params[0],photoId);
          assert.equal(params[1],eventId);
          assert.match(params[5],/^[a-f0-9]{64}$/);
          assert.ok(records.has(thumb) && records.has(original));
          if (!photos.has(photoId)) photos.set(photoId,{id:photoId,event_id:eventId,sha256:params[5],status:'pending'});
          result=[{r:photos.get(photoId)}];
        } else if(q.startsWith('select "sha256" from public.photos')) {
          result=[...photos.values()].map(p=>({sha256:p.sha256}));
        } else if(q.startsWith('select path,data from public.photo_files')) {
          result=visible?params[0].map(p=>records.get(p)).filter(Boolean):[];
        } else if(q.startsWith('select "data" from public.photo_files')) {
          result=visible&&records.has(params[0])?[{data:records.get(params[0]).data}]:[];
        } else if(q.startsWith('select to_jsonb(public.delete_event')) {
          for(const row of records.values()) jobs.set(row.data,0);
          records.clear();
          result=[{r:null}];
        } else throw Error('Unexpected transactional SQL: '+q);
        return [[],[],result];
      };
    }
  });
  const env={DATABASE_URL:'postgresql://local-test',AUTH_SECRET:'test-only'.repeat(8),PHOTO_BUCKET:bucket,
    API_LIMIT:{limit:async()=>({success:true})},AUTH_LIMIT:{limit:async()=>({success:true})}};
  const worker=createWorker(connect), ctx=makeContext();
  const header=Buffer.from('{"alg":"HS256"}').toString('base64url');
  const payload=Buffer.from(JSON.stringify({sub:uid,exp:Date.now()+60000})).toString('base64url');
  const sig=createHmac('sha256',env.AUTH_SECRET).update(header+'.'+payload).digest('hex');
  const request=(path,body,authenticated=true)=>worker.fetch(new Request('https://gatherlens.test'+path,{
    method:body===undefined?'GET':'POST', headers: authenticated ? {Authorization:'Bearer '+header+'.'+payload+'.'+sig} : {},
    ...(body===undefined?{}:{body:JSON.stringify(body)})
  }),env,ctx);
  return {bucket,objects,calls,records,photos,jobs,queries,request,worker,env,ctx,
    denyUpload(){allowed=false;},denyRead(){visible=false;}};
}

test('real Worker upload/read routes preserve base64 contract, enforce SQL authorization and drain only R2 jobs', async ()=>{
  const f=routeFixture();
  const upload=async(path,bytes)=>f.request('/rest/rpc/put_photo_file',{p_event_id:eventId,p_path:path,p_data:b64(bytes)});
  assert.equal((await f.request('/rest/photos',undefined,false)).status,401);
  assert.equal((await upload(thumb,webp)).status,200);
  assert.equal((await upload(original,jpeg)).status,200);
  assert.equal(f.records.get(thumb).data,'r2:'+uid+'/'+thumb);
  assert.equal(f.objects.get(uid+'/'+thumb).options.httpMetadata.contentType,'image/webp');
  assert.equal(f.objects.get(uid+'/'+original).options.httpMetadata.contentType,'image/jpeg');
  const before=f.calls.length;
  assert.equal((await upload(thumb,webp)).status,200);
  assert.equal(f.calls.length,before,'retry must not duplicate storage write');
  const read=await f.request('/rest/photo_files?select=data&path=eq.'+encodeURIComponent(original));
  assert.deepEqual(await read.json(),[{data:b64(jpeg)}]);
  const thumbs=await f.request('/rest/thumbnails',{paths:[thumb]});
  assert.deepEqual(await thumbs.json(),{[thumb]:b64(webp)});
  f.denyRead();
  const denied=await f.request('/rest/photo_files?select=data&path=eq.'+encodeURIComponent(original));
  assert.deepEqual(await denied.json(),[]);
  const deniedThumb=await f.request('/rest/thumbnails',{paths:[thumb]});
  assert.deepEqual(await deniedThumb.json(),{});
  f.denyUpload();
  const writes=f.calls.filter(c=>c[0]==='put').length;
  assert.equal((await upload(thumb,webp)).status,403);
  assert.equal(f.calls.filter(c=>c[0]==='put').length,writes);
  f.jobs.set(uid+'/'+thumb,1); // legacy untagged job
  assert.equal((await f.request('/rest/rpc/delete_event',{p_event_id:eventId})).status,200);
  await f.ctx.flush();
  assert.equal(f.objects.size,0);
  assert.deepEqual([...f.jobs.keys()],[uid+'/'+thumb]);
});

test('Android can commit uploaded R2 files, retry safely, and read numeric SQL identifiers', async () => {
  const f=routeFixture();
  const upload=(path,bytes)=>f.request('/rest/rpc/put_photo_file',{p_event_id:eventId,p_path:path,p_data:b64(bytes)});
  assert.equal((await upload(thumb,webp)).status,200);
  assert.equal((await upload(original,jpeg)).status,200);
  const payload={p_photo_id:photoId,p_event_id:eventId,p_bytes:jpeg.length,p_width:1,p_height:1,p_sha256:'a'.repeat(64),p_phash:'0'.repeat(16),p_captured_at:'2026-12-26T12:00:00Z'};
  for(let i=0;i<2;i++) {
    const response=await f.request('/rest/rpc/commit_photo',payload);
    assert.equal(response.status,200,JSON.stringify(await response.clone().json()));
    assert.deepEqual(await response.json(),{id:photoId,event_id:eventId,sha256:payload.p_sha256,status:'pending'});
  }
  assert.equal(f.photos.size,1);
  assert.equal(f.objects.size,2);
  const response=await f.request('/rest/photos?select=sha256');
  assert.equal(response.status,200);
  assert.deepEqual(await response.json(),[{sha256:payload.p_sha256}]);
  const before=f.queries.length;
  for(const key of ['p_sha256);--','1invalid','p.sha256','p_sha256\"']) {
    assert.equal((await f.request('/rest/rpc/commit_photo',{...payload,[key]:'bad'})).status,400);
  }
  assert.equal((await f.request('/rest/photos?select=sha256%3B')).status,400);
  assert.equal(f.queries.length,before,'unsafe identifiers must never reach SQL');
});
