// sockets/forgejo.status.test.ts - K2GO-671
//
// What each Forgejo answer means for the repos action, with a scripted Forgejo and no real wait.
/// <reference types="node" />
import { test, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { forgejoStatus } from './forgejo.status';

const realFetch = globalThis.fetch;
const realTimeout = AbortSignal.timeout;
afterEach(() => { globalThis.fetch = realFetch; AbortSignal.timeout = realTimeout; });

type Answer = { status: number; body?: unknown; ms?: number };

/** `signedIn` answers each request that carries the password, `user` the public user page. */
function scriptForgejo(signedIn: Answer, user: Answer = { status: 200, body: {} }): { hashes: number } {
    const seen = { hashes: 0 };
    let limit = 0;
    AbortSignal.timeout = (ms: number) => { limit = ms; return new AbortController().signal; };
    globalThis.fetch = (async (_url: unknown, init?: RequestInit) => {
        const withPassword = new Headers(init?.headers).has('Authorization');
        if (withPassword) seen.hashes++;
        const a = withPassword ? signedIn : user;
        if ((a.ms ?? 0) >= limit) throw new DOMException('timed out', 'TimeoutError');
        return new Response(JSON.stringify(a.body ?? {}), { status: a.status });
    }) as typeof fetch;
    return seen;
}

test('a slow password check (busy Q8, 26.6 s) still gives the repos, with one check', async () => {
    const seen = scriptForgejo({ status: 200, body: [{ name: 'a' }, { name: 'b' }], ms: 26_638 });
    const s = await forgejoStatus();
    assert.deepEqual(s, { reachable: true, adminExists: true, adminAuthenticable: true, repos: ['a', 'b'], manageable: true });
    assert.equal(seen.hashes, 1);
});

test('no org yet: signed in, nothing to update, the seed can run', async () => {
    scriptForgejo({ status: 404 });
    const s = await forgejoStatus();
    assert.equal(s.manageable, true);
    assert.deepEqual(s.repos, []);
});

test('a refused password blocks only when the admin exists', async () => {
    scriptForgejo({ status: 401 });
    let s = await forgejoStatus();
    assert.equal(s.reachable, true);
    assert.equal(s.manageable, false);
    scriptForgejo({ status: 401 }, { status: 404 });
    s = await forgejoStatus();
    assert.equal(s.adminExists, false);
    assert.equal(s.manageable, true);
});

test('no answer is not a refused password', async () => {
    const cases: [Answer, Answer?][] = [
        [{ status: 200, ms: Number.MAX_SAFE_INTEGER }],
        [{ status: 500 }],
        [{ status: 401 }, { status: 200, ms: 8_000 }],
        [{ status: 401 }, { status: 502 }],
    ];
    for (const [signedIn, user] of cases) {
        scriptForgejo(signedIn, user);
        assert.equal((await forgejoStatus()).reachable, false);
    }
});
