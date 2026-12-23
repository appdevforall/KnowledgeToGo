// sockets/forgejo.session.test.ts - K2GO-671
//
// The time limits of a Forgejo sign-in, with a scripted Forgejo and no real wait: each answer has a
// virtual duration, and a request whose limit is shorter times out.
/// <reference types="node" />
import { test, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { login, ForgejoAuthError } from './forgejo.session';

const realFetch = globalThis.fetch;
const realTimeout = AbortSignal.timeout;
afterEach(() => { globalThis.fetch = realFetch; AbortSignal.timeout = realTimeout; });

/** Forgejo takes `pageMs` for the login page and `signInMs` to check a password. */
function scriptForgejo(pageMs: number, signInMs: number): string[] {
    const asked: string[] = [];
    let limit = 0;
    AbortSignal.timeout = (ms: number) => { limit = ms; return new AbortController().signal; };
    globalThis.fetch = (async (_url: unknown, init?: RequestInit) => {
        const post = init?.method === 'POST';
        asked.push(post ? 'sign-in' : 'page');
        if ((post ? signInMs : pageMs) >= limit) throw new DOMException('timed out', 'TimeoutError');
        return post
            ? new Response(null, { status: 303, headers: { 'Set-Cookie': 'session=abc; Path=/' } })
            : new Response('', { status: 200 });
    }) as typeof fetch;
    return asked;
}

const cred = { username: 'k2goadmin', password: 'x' };
const unreachable = (e: unknown) => e instanceof ForgejoAuthError && e.reason === 'unreachable';

test('a password check as slow as the slowest measured one (busy Q8, 26.6 s) signs in', async () => {
    scriptForgejo(1_323, 26_638);
    assert.equal((await login(cred)).cookie, 'session=abc');
});

test('a Forgejo that hangs on its login page fails after 8 s, with no sign-in', async () => {
    const asked = scriptForgejo(8_000, 0);
    await assert.rejects(login(cred), unreachable);
    assert.deepEqual(asked, ['page']);
});

test('a password check that never ends has a limit', async () => {
    scriptForgejo(0, Number.MAX_SAFE_INTEGER);
    await assert.rejects(login(cred), unreachable);
});
