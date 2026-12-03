import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { ready, generateSecretKey, KDF_FAST_FOR_TESTS } from '../src/core/crypto';
import { VaultStore } from '../src/core/store';
import { blankContent } from '../src/core/templates';
import { BrowserBridge, matchLogins } from '../src/core/browserBridge';
import { EXTENSION_ID } from '../src/core/extensionId';
import { startBrowserHost, stopBrowserHost } from '../src/main/browserHost';

async function setup(approve = true, passkeyDecision: () => import('../src/core/browserBridge').PasskeyDecision = () => ({ action: 'ok', index: 0 })) {
  await ready();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sr-br-'));
  const store = await VaultStore.create(dir, 'correct horse battery', generateSecretKey(), KDF_FAST_FOR_TESTS);
  const vaultId = store.snapshot().vaults[0].id;
  const login = (title: string, url: string, user: string, pw: string, totp = '') => {
    const c = blankContent('login');
    c.title = title;
    c.urls = [{ label: 'website', url, primary: true }];
    c.fields.find(f => f.purpose === 'username')!.value = user;
    c.fields.find(f => f.purpose === 'password')!.value = pw;
    c.fields.find(f => f.purpose === 'totp')!.value = totp;
    return store.saveItem({ ...c, vaultId }).id;
  };
  let locked = false;
  const prompts: import('../src/core/browserBridge').PasskeyPrompt[] = [];
  const bridge = new BrowserBridge({
    store: () => (locked ? null : store), pairingsFile: path.join(dir, 'pairings.json'),
    approvePairing: async () => approve, showMain: () => {}, onChanged: () => {}, version: 'test',
    approvePasskey: async p => { prompts.push(p); return passkeyDecision(); },
    waitForUnlock: async () => !locked,
  });
  return { store, bridge, login, dir, prompts, lock: (v: boolean) => { locked = v; } };
}

const ORIGIN = `chrome-extension://${EXTENSION_ID}/`;

function frame(m: object): Buffer {
  const body = Buffer.from(JSON.stringify(m));
  const len = Buffer.alloc(4);
  len.writeUInt32LE(body.length);
  return Buffer.concat([len, body]);
}

/** Runs the native host like Chrome does and collects one reply per message. */
function talk(origin: string, sock: string, msgs: object[]): Promise<Record<string, unknown>[]> {
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [path.resolve('dist/nmhost.js'), origin], { env: { ...process.env, BOLTWORK_BROWSER_SOCK: sock } });
    let out = Buffer.alloc(0);
    const replies: Record<string, unknown>[] = [];
    const timer = setTimeout(() => { child.kill(); reject(new Error('timeout')); }, 10_000);
    child.stdout.on('data', (d: Buffer) => {
      out = Buffer.concat([out, d]);
      while (out.length >= 4 && out.length >= 4 + out.readUInt32LE(0)) {
        const len = out.readUInt32LE(0);
        replies.push(JSON.parse(out.subarray(4, 4 + len).toString()));
        out = out.subarray(4 + len);
      }
      if (replies.length >= msgs.length) { clearTimeout(timer); child.stdin.end(); resolve(replies); }
    });
    child.on('error', reject);
    for (const m of msgs) child.stdin.write(frame(m));
  });
}

test('matchLogins: same site only, exact host first, http(s) only', async () => {
  const { store, login } = await setup();
  login('Example main', 'https://example.com', 'a', '1');
  login('Example accounts', 'https://accounts.example.com/login', 'b', '2');
  login('Evil', 'https://example.com.evil.net', 'c', '3');
  login('Other', 'https://other.org', 'd', '4');
  const items = store.snapshot().items;
  assert.deepEqual(matchLogins(items, 'https://accounts.example.com/signin').map(m => m.title), ['Example accounts', 'Example main']);
  assert.deepEqual(matchLogins(items, 'https://www.example.com/').map(m => m.title), ['Example main', 'Example accounts']);
  assert.deepEqual(matchLogins(items, 'https://example.com.evil.net/').map(m => m.title), ['Evil']);
  assert.deepEqual(matchLogins(items, 'file:///C:/example.com.html'), []);
});

test('matchLogins: a website set to fill only on its exact site skips the rest of its domain', async () => {
  const { store, login } = await setup();
  const exact = store.getItem(login('Work SSO', 'https://sso.example.com/login', 'w', '1'));
  store.saveItem({ ...exact, urls: [{ ...exact.urls[0], match: 'host' }], id: exact.id, vaultId: exact.vaultId });
  login('Example main', 'https://example.com', 'a', '2');
  const items = store.snapshot().items;
  assert.deepEqual(matchLogins(items, 'https://sso.example.com/x').map(m => m.title), ['Work SSO', 'Example main']);
  assert.deepEqual(matchLogins(items, 'https://www.sso.example.com/').map(m => m.title), ['Work SSO', 'Example main']);
  assert.deepEqual(matchLogins(items, 'https://mail.example.com/').map(m => m.title), ['Example main']);
  assert.deepEqual(matchLogins(items, 'https://example.com/').map(m => m.title), ['Example main']);
  // The saved setting survives a reload of the vault data.
  assert.equal(store.getItem(exact.id).urls[0].match, 'host');
});

test('websiteMatch: wording for each website', async () => {
  const { matchChoices, pageMatch } = await import('../src/core/websiteMatch');
  assert.deepEqual(matchChoices('https://accounts.google.com/x'), { domain: 'anywhere on google.com', host: 'only on accounts.google.com' });
  assert.deepEqual(matchChoices('https://www.bbc.co.uk'), { domain: 'anywhere on bbc.co.uk', host: 'only on bbc.co.uk, not its subdomains' });
  assert.equal(matchChoices('intranet'), null);
  assert.equal(matchChoices(''), null);
  assert.equal(pageMatch({ url: 'https://a.example.com', match: 'host' }, 'b.example.com'), null);
  assert.equal(pageMatch({ url: 'https://a.example.com' }, 'b.example.com'), 'domain');
  assert.equal(pageMatch({ url: 'https://a.example.com', match: 'host' }, 'a.example.com'), 'exact');
});

test('bridge: pairing, locked state, fill domain check, save and update', async () => {
  const { bridge, login, lock, store } = await setup();
  const gh = login('GitHub', 'https://github.com', 'octo', 'old-pass', 'JBSWY3DPEHPK3PXP');
  assert.deepEqual(await bridge.handle({ type: 'status' }, ORIGIN), { error: 'unpaired' });
  assert.deepEqual(await bridge.handle({ type: 'status', token: 'made-up' }, ORIGIN), { error: 'unpaired' });
  const { token } = await bridge.handle({ type: 'pair', code: 'ABC-123', name: 'Chrome' }, ORIGIN) as { token: string };
  assert.ok(token.length > 20);
  const call = (m: object) => bridge.handle({ ...m, token } as never, ORIGIN) as Promise<Record<string, unknown>>;

  assert.deepEqual(await call({ type: 'status' }), { locked: false, version: 'test' });
  lock(true);
  assert.deepEqual(await call({ type: 'matches', url: 'https://github.com/login' }), { locked: true });
  lock(false);

  const m = await call({ type: 'matches', url: 'https://github.com/login' }) as { items: Record<string, unknown>[] };
  assert.equal(m.items[0].id, gh);
  assert.equal(m.items[0].hasTotp, true);
  assert.equal(m.items[0].password, undefined, 'matches never include passwords');

  const filled = await call({ type: 'fill', id: gh, url: 'https://github.com/login' });
  assert.equal(filled.password, 'old-pass');
  assert.match(String(filled.totp), /^\d{6}$/);
  assert.deepEqual(await call({ type: 'fill', id: gh, url: 'https://github.com.evil.net/login' }), { error: 'domain-mismatch' });
  assert.equal((await call({ type: 'fill', id: gh, url: 'https://evil.net', explicit: true })).password, 'old-pass');

  assert.equal((await call({ type: 'checkSave', url: 'https://github.com/session', username: 'octo', password: 'old-pass' })).status, 'same');
  assert.deepEqual(await call({ type: 'checkSave', url: 'https://github.com/session', username: 'octo', password: 'new-pass' }), { status: 'update', id: gh, title: 'GitHub' });
  assert.equal((await call({ type: 'checkSave', url: 'https://github.com/session', username: 'someone-else', password: 'x' })).status, 'new');

  await call({ type: 'update', id: gh, username: 'octo', password: 'new-pass' });
  assert.equal(store.getItem(gh).fields.find(f => f.purpose === 'password')!.value, 'new-pass');
  assert.equal(store.getItem(gh).history.length, 1, 'old password kept in history');

  const saved = await call({ type: 'save', url: 'https://news.example.org/login?next=/', username: 'me', password: 'pw' });
  const item = store.getItem(String(saved.id));
  assert.equal(item.title, 'news.example.org');
  assert.equal(item.urls[0].url, 'https://news.example.org');
});

test('bridge: new logins from the popup, with a generated password', async () => {
  const { bridge, store } = await setup();
  const { token } = await bridge.handle({ type: 'pair', code: 'ABC-123', name: 'Chrome' }, ORIGIN) as { token: string };
  const call = (m: object) => bridge.handle({ ...m, token } as never, ORIGIN) as Promise<Record<string, unknown>>;
  const a = String((await call({ type: 'generate' })).password);
  const b = String((await call({ type: 'generate' })).password);
  assert.ok(a.length >= 12 && a !== b, 'a fresh, strong password each time');
  assert.deepEqual(await bridge.handle({ type: 'generate' } as never, ORIGIN), { error: 'unpaired' }, 'only paired browsers');

  const saved = await call({ type: 'save', url: 'https://x.com', title: 'X', username: 'me@example.com', password: a });
  const item = store.getItem(String(saved.id));
  assert.equal(item.title, 'X');
  assert.equal(item.urls[0].url, 'https://x.com');
  assert.equal(item.fields.find(f => f.purpose === 'password')!.value, a);
  assert.equal((await call({ type: 'matches', url: 'https://x.com/i/flow/login' }) as { items: { id: string }[] }).items[0].id, item.id);
});

test('bridge: declined pairing gives no token', async () => {
  const { bridge } = await setup(false);
  assert.deepEqual(await bridge.handle({ type: 'pair', code: 'X', name: 'Chrome' }, ORIGIN), { error: 'denied' });
});

test('native host relays Chrome-framed messages to the app pipe, and only for our extension', async () => {
  const { store, dir } = await setup();
  const sock = process.platform === 'win32' ? `\\\\.\\pipe\\boltwork-test-${process.pid}` : path.join(dir, 'b.sock');
  process.env.BOLTWORK_BROWSER_SOCK = sock;
  let approvals = 0;
  await startBrowserHost({
    store: () => store, pairingsFile: path.join(dir, 'pairings.json'), version: 'test',
    approvePairing: async () => { approvals++; return true; }, showMain: () => {}, onChanged: () => {},
    approvePasskey: async () => ({ action: 'cancel' }), waitForUnlock: async () => true,
  });
  try {
    const [paired] = await talk(ORIGIN, sock, [{ id: 1, msg: { type: 'pair', code: 'A', name: 'Chrome' } }]);
    const token = (paired.body as { token: string }).token;
    assert.ok(token);
    const [st] = await talk(ORIGIN, sock, [{ id: 7, msg: { type: 'status', token } }]);
    assert.deepEqual(st, { id: 7, body: { locked: false, version: 'test' } });
    const [other] = await talk('chrome-extension://abcdefghijklmnopabcdefghijklmnop/', sock, [{ id: 2, msg: { type: 'pair', code: 'A', name: 'Evil' } }]);
    assert.deepEqual(other, { id: 2, body: { error: 'unknown-extension' } });
    assert.equal(approvals, 1, 'other extensions never reach the approval prompt');
  } finally {
    stopBrowserHost();
  }
  // With the app gone, the host answers instead of hanging.
  const [gone] = await talk(ORIGIN, sock, [{ id: 3, msg: { type: 'status' } }]);
  assert.deepEqual(gone, { id: 3, body: { error: 'not-running' } });
});

test('passkeys through the bridge: create and sign in with approval, verified like a real site', async () => {
  const { verifyAuthenticationResponse, verifyRegistrationResponse } = await import('@simplewebauthn/server');
  let decision: import('../src/core/browserBridge').PasskeyDecision = { action: 'ok', index: 0 };
  const { bridge, store, prompts, lock } = await setup(true, () => decision);
  const { token } = await bridge.handle({ type: 'pair', code: 'X', name: 'Chrome' }, ORIGIN) as { token: string };
  const ch = () => Buffer.from(Array.from({ length: 32 }, () => Math.floor(Math.random() * 256))).toString('base64url');
  const createReq = { rp: { id: 'example.com', name: 'Example' }, user: { id: 'dXNlci0x', name: 'octo' }, challenge: ch(), pubKeyCredParams: [{ type: 'public-key', alg: -7 }] };

  const made = await bridge.handle({ token, type: 'passkeyCreate', url: 'https://www.example.com/settings', request: createReq }, ORIGIN) as { response: never };
  assert.equal(prompts.at(-1)?.kind, 'create');
  assert.match(prompts.at(-1)!.site, /example\.com/);
  const reg = await verifyRegistrationResponse({ response: made.response, expectedChallenge: createReq.challenge, expectedOrigin: 'https://www.example.com', expectedRPID: 'example.com' });
  assert.ok(reg.verified);
  assert.equal(store.passkeysFor('example.com').length, 1);

  // The same account again: excluded.
  const again = await bridge.handle({ token, type: 'passkeyCreate', url: 'https://example.com', request: { ...createReq, challenge: ch(), excludeCredentials: [{ id: reg.registrationInfo!.credential.id }] } }, ORIGIN) as { error: { name: string } };
  assert.equal(again.error.name, 'InvalidStateError');

  const getReq = { rpId: 'example.com', challenge: ch() };
  const got = await bridge.handle({ token, type: 'passkeyGet', url: 'https://example.com/login', request: getReq }, ORIGIN) as { response: never };
  assert.equal(prompts.at(-1)?.kind, 'get');
  assert.deepEqual(prompts.at(-1)?.accounts, ['octo']);
  const auth = await verifyAuthenticationResponse({ response: got.response, expectedChallenge: getReq.challenge, expectedOrigin: 'https://example.com', expectedRPID: 'example.com',
    credential: { id: reg.registrationInfo!.credential.id, publicKey: reg.registrationInfo!.credential.publicKey, counter: 0 } });
  assert.ok(auth.verified);

  // The in-page menu: lists accounts without keys, and a picked passkey signs in without another prompt.
  const list = await bridge.handle({ token, type: 'passkeyList', url: 'https://example.com/login', rpId: 'example.com' }, ORIGIN) as { passkeys: { credentialId: string; userName: string }[] };
  assert.deepEqual(list.passkeys.map(p => p.userName), ['octo']);
  assert.ok(!JSON.stringify(list).includes('privateKey'));
  const before = prompts.length;
  const picked = await bridge.handle({ token, type: 'passkeyGet', url: 'https://example.com/login', request: { challenge: ch() }, conditional: true, credentialId: list.passkeys[0].credentialId }, ORIGIN) as { response?: unknown };
  assert.ok(picked.response);
  assert.equal(prompts.length, before);

  // "Use another device" and Cancel.
  decision = { action: 'fallback' };
  assert.deepEqual(await bridge.handle({ token, type: 'passkeyGet', url: 'https://example.com', request: { challenge: ch() } }, ORIGIN), { fallback: true });
  decision = { action: 'cancel' };
  assert.equal((await bridge.handle({ token, type: 'passkeyGet', url: 'https://example.com', request: { challenge: ch() } }, ORIGIN) as { error: { name: string } }).error.name, 'NotAllowedError');

  // A site Boltwork has no passkey for goes to the browser, with no prompt.
  const n = prompts.length;
  assert.deepEqual(await bridge.handle({ token, type: 'passkeyGet', url: 'https://other.com', request: { challenge: ch() } }, ORIGIN), { fallback: true });
  assert.equal(prompts.length, n);

  // Another site can't ask for example.com's passkeys, and plain http is refused.
  assert.equal((await bridge.handle({ token, type: 'passkeyGet', url: 'https://evil.com', request: { rpId: 'example.com', challenge: ch() } }, ORIGIN) as { error: { name: string } }).error.name, 'SecurityError');
  assert.equal((await bridge.handle({ token, type: 'passkeyCreate', url: 'http://example.com', request: createReq }, ORIGIN) as { error: { name: string } }).error.name, 'SecurityError');

  // Locked: silent autofill requests don't pop up the lock screen.
  lock(true);
  assert.deepEqual(await bridge.handle({ token, type: 'passkeyGet', url: 'https://example.com', request: { challenge: ch() }, conditional: true }, ORIGIN), { fallback: true });
  // An unpaired extension gets nothing.
  assert.deepEqual(await bridge.handle({ token: 'nope', type: 'passkeyList', url: 'https://example.com' } as never, ORIGIN), { error: 'unpaired' });
});

test('bridge: quick unlock from the extension, PIN or Windows Hello', async () => {
  await ready();
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'sr-br-'));
  let open = false;
  let method: 'pin' | 'hello' | null = 'pin';
  const tries: (string | undefined)[] = [];
  const bridge = new BrowserBridge({
    store: () => (open ? ({ snapshot: () => ({ items: [] }) } as unknown as VaultStore) : null),
    pairingsFile: path.join(dir, 'pairings.json'),
    approvePairing: async () => true, showMain: () => {}, onChanged: () => {}, version: 'test',
    approvePasskey: async () => ({ action: 'cancel' }), waitForUnlock: async () => open,
    quickMethod: () => method,
    unlockQuick: async pin => { tries.push(pin); if (method === 'pin' && pin !== '2468') throw new Error('Wrong PIN. 4 tries left before your password is needed.'); open = true; },
  });
  const { token } = await bridge.handle({ type: 'pair', code: 'ABC-123', name: 'Test' }, ORIGIN) as { token: string };

  assert.deepEqual(await bridge.handle({ token, type: 'status' }, ORIGIN), { locked: true, version: 'test', quick: 'pin' });
  assert.deepEqual(await bridge.handle({ type: 'unlock', pin: '2468' }, ORIGIN), { error: 'unpaired' });
  // No PIN is never tried (it would count as a wrong one).
  assert.equal((await bridge.handle({ token, type: 'unlock' }, ORIGIN) as { needsPin?: boolean }).needsPin, true);
  assert.deepEqual(tries, []);
  assert.match(String((await bridge.handle({ token, type: 'unlock', pin: '1111' }, ORIGIN) as { error: string }).error), /Wrong PIN/);
  assert.deepEqual(await bridge.handle({ token, type: 'unlock', pin: '2468' }, ORIGIN), { ok: true });
  assert.deepEqual(await bridge.handle({ token, type: 'status' }, ORIGIN), { locked: false, version: 'test' });

  // Windows Hello: no PIN is passed on, even if one is sent.
  open = false; method = 'hello'; tries.length = 0;
  assert.deepEqual(await bridge.handle({ token, type: 'unlock', pin: 'x' }, ORIGIN), { ok: true });
  assert.deepEqual(tries, [undefined]);

  // Only the account password: the extension sends the person to the app.
  open = false; method = null;
  assert.equal((await bridge.handle({ token, type: 'unlock' }, ORIGIN) as { needsApp?: boolean }).needsApp, true);
});
