import assert from 'node:assert/strict';
import { test } from 'node:test';
import { CloudflareAdminClient, buildInviteUri, inviteCodeFromInput, resolveCloudflareBackendUrl } from '../web-admin/src/lib/cloudflare.ts';

const origin = 'https://worker.example.test';
globalThis.window = { location: { origin } };
globalThis.__CLOUDFLARE_BACKEND_URL__ = origin;
const bearer = n => 'header.' + Buffer.from(JSON.stringify({ sub: 'user-id', n })).toString('base64url') + '.signature';
const json = (value, status = 200) => Response.json(value, { status });

test('web uses only configured same-origin Worker and ignores legacy QR routing', () => {
  assert.equal(resolveCloudflareBackendUrl(origin, origin), origin);
  assert.equal(resolveCloudflareBackendUrl('', origin), null);
  assert.equal(resolveCloudflareBackendUrl('https://elsewhere.test', origin), null);
  assert.throws(() => new CloudflareAdminClient({ url: 'https://elsewhere.test' }));
  assert.equal(buildInviteUri('ABC123'), 'gatherlens://join?invite=ABC123');
  assert.equal(inviteCodeFromInput('gatherlens://join?invite=ABC123&url=https%3A%2F%2Felsewhere.test&anon=key'), 'ABC123');
});

test('registration, login, authenticated reads and refresh require no API key', async () => {
  let tokenCount = 0, readCount = 0;
  const paths = [];
  const oldFetch = globalThis.fetch;
  globalThis.fetch = async (raw, init) => {
    const url = new URL(raw);
    assert.equal(url.origin, origin);
    assert.equal(init.credentials, 'same-origin');
    assert.equal(init.redirect, 'error');
    const headers = new Headers(init.headers);
    assert.equal(headers.has('apikey'), false);
    paths.push(url.pathname);
    switch (url.pathname) {
      case '/auth/sign-up/email':
      case '/auth/sign-in/email':
        return json({ user: { id: 'user-id', name: 'Test User' } });
      case '/auth/token':
        return json({ token: bearer(++tokenCount) });
      case '/auth/sign-out':
        return json({});
      case '/rest/rpc/register_account':
        assert.equal(headers.get('authorization'), 'Bearer ' + bearer(tokenCount));
        assert.equal(JSON.parse(init.body).p_account_type, 'guest');
        return json({ account_type: 'guest' });
      case '/rest/profiles':
        return json([{ account_type: 'guest' }]);
      case '/rest/events':
        assert.equal(headers.get('authorization'), 'Bearer ' + bearer(tokenCount));
        return ++readCount === 1 ? json({ message: 'expired' }, 401) : json([]);
      default: throw new Error('Unexpected path ' + url.pathname);
    }
  };
  try {
    const client = new CloudflareAdminClient({ url: origin });
    await client.signUp('fake@example.test', 'example-password', 'Test User', 'guest');
    await client.signOut();
    await client.signIn('fake@example.test', 'example-password');
    assert.equal(client.accountType, 'guest');
    assert.deepEqual(await client.listEvents(), []);
    assert.equal(tokenCount, 3);
    assert.equal(readCount, 2);
    assert.ok(paths.includes('/rest/rpc/register_account'));
    assert.ok(paths.includes('/auth/sign-in/email'));
  } finally { globalThis.fetch = oldFetch; }
});
