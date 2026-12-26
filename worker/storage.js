// Private R2 storage. Only Worker code receives the bucket binding.
const fail = (status, message) => { throw Object.assign(new Error(message), { status }); };

export const thumbPath = /^events\/[0-9a-f-]{36}\/thumbs\/[0-9a-f-]{36}\.jpg$/;
export const storageKey = /^[0-9a-f-]{36}\/events\/[0-9a-f-]{36}\/(originals|thumbs)\/[0-9a-f-]{36}\.jpg$/;
export const storageReady = env => ['get', 'put', 'delete'].every(method => typeof env.PHOTO_BUCKET?.[method] === 'function');
export const objectRef = key => {
  if (typeof key !== 'string' || !storageKey.test(key)) fail(500, 'Invalid stored object key.');
  return 'r2:' + key;
};
export const keyFromRef = ref => {
  if (typeof ref !== 'string' || !ref.startsWith('r2:') || !storageKey.test(ref.slice(3))) fail(500, 'Invalid stored object key.');
  return ref.slice(3);
};

// Separate from legacy cache keys; permissions are always evaluated in Neon before cache access.
export const thumbnailCacheKey = key => 'gl:thumb:r2:v2:' + key;
const toBase64 = bytes => {
  if (typeof bytes.toBase64 === 'function') return bytes.toBase64();
  let s = '';
  for (let i = 0; i < bytes.length; i += 32768) s += String.fromCharCode(...bytes.subarray(i, i + 32768));
  return btoa(s);
};

export function createPhotoStorage(now = Date.now) {
  let failures = 0, retryAfter = 0;

  async function operation(env, key, action) {
    if (!storageReady(env)) fail(503, 'Photo storage is not configured yet.');
    if (!storageKey.test(key)) fail(500, 'Invalid stored object key.');
    if (now() < retryAfter) fail(503, 'Photo storage temporarily unavailable. Try again soon.');
    try {
      const value = await action(env.PHOTO_BUCKET);
      failures = 0;
      return value;
    } catch {
      if (++failures >= 3) retryAfter = now() + 30000;
      fail(502, 'Photo storage is unavailable.');
    }
  }

  async function put(env, key, bytes, contentType) {
    return operation(env, key, bucket => bucket.put(key, bytes, {
      httpMetadata: { contentType }
    }));
  }

  async function get(env, key) {
    // Read the body inside the retry/circuit-breaker boundary.
    const bytes = await operation(env, key, async bucket => {
      const body = await bucket.get(key);
      return body === null ? null : new Uint8Array(await body.arrayBuffer());
    });
    if (bytes === null) fail(404, 'Photo file not found.');
    return bytes;
  }

  async function remove(env, key) {
    await operation(env, key, bucket => bucket.delete(key));
  }

  // Call only with an RLS-authorized photo_files row, never a key from user input.
  async function photoData(env, row, ctx, cache) {
    // Legacy inline base64 rows remain readable; never treat OCI references as R2 objects.
    if (row.data?.startsWith('oci:')) fail(410, 'This photo is in legacy storage and must be migrated before it can be viewed.');
    if (!row.data?.startsWith('r2:')) return row.data;
    const key = keyFromRef(row.data);
    const isThumb = key.includes('/thumbs/');
    const ck = thumbnailCacheKey(key);
    const cached = isThumb ? await cache(env, ['GET', ck]) : null;
    if (typeof cached === 'string') return cached;
    const data = toBase64(await get(env, key));
    if (isThumb && data.length <= 400000) ctx.waitUntil(cache(env, ['SET', ck, data, 'EX', 120]));
    return data;
  }

  return { put, get, remove, photoData };
}
