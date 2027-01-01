/// <reference types="node" />
// K2GO-668: the pure parts of the phyphox "Update APK" runner.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'fs';
import os from 'os';
import path from 'path';
import { roleFiles, parseProgress, percentOf, outcome, parsePlanBytes, ByteTally, docsArgs, DOCS_DEST } from './phyphox-update';

test('a progress line gives its four numbers; another line gives null', () => {
    assert.deepEqual(parseProgress('progress: 1 2 4096 8192'), { step: 1, steps: 2, done: 4096, total: 8192 });
    assert.deepEqual(parseProgress('progress: 2 2 10 -1'), { step: 2, steps: 2, done: 10, total: -1 });
    assert.equal(parseProgress('got x.apk (10 bytes) from https://m; F-Droid signature good'), null);
});

test('each file is an equal part of the percent', () => {
    assert.equal(percentOf(1, 2, 0, 100), 0);
    assert.equal(percentOf(1, 2, 50, 100), 25);
    assert.equal(percentOf(1, 2, 100, 100), 50);
    assert.equal(percentOf(2, 2, 100, 100), 100);
    assert.equal(percentOf(2, 2, 10, -1), 50);       // no size: the file counts from its start
    assert.equal(percentOf(0, 2, 10, 100), -1);
});

test('exit 0 is done: up to date or updated', () => {
    assert.deepEqual(outcome(0, 'result: up-to-date 1.3.0'), { ok: true, detail: 'up to date' });
    assert.deepEqual(outcome(0, 'result: updated 1.3.1'), { ok: true, detail: 'updated' });
});

test('exit 3 and exit 1 are failures with the reason of the updater', () => {
    assert.deepEqual(outcome(3, 'result: kept 1.3.0: the update failed: no route'),
        { ok: false, detail: 'kept 1.3.0: the update failed: no route' });
    assert.deepEqual(outcome(1, 'result: failed: no mirror'), { ok: false, detail: 'failed: no mirror' });
    assert.deepEqual(outcome(2, ''), { ok: false, detail: 'the updater ended with exit 2' });
});

test('the role files come from the first folder that has all of them', () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'phyphox-'));
    const clone = path.join(tmp, 'clone'), baked = path.join(tmp, 'baked');
    fs.mkdirSync(clone); fs.mkdirSync(baked);
    for (const f of ['fetch_phyphox.py', 'fdroid.json', 'fdroid-signing-key.asc']) fs.writeFileSync(path.join(baked, f), '');
    fs.writeFileSync(path.join(clone, 'fetch_phyphox.py'), '');      // a clone with no fdroid.json
    assert.equal(roleFiles([clone, baked]), baked);
    assert.equal(roleFiles([path.join(tmp, 'none')]), null);
    fs.rmSync(tmp, { recursive: true, force: true });
});

test('K2GO-682: the plan line gives the size of both files', () => {
    assert.equal(parsePlanBytes('plan: bytes 45000000'), 45000000);
    assert.equal(parsePlanBytes('plan: bytes 0'), 0);
    assert.equal(parsePlanBytes('progress: 1 2 10 20'), null);
});

test('K2GO-682: the bytes count both files against the plan total', () => {
    const t = new ByteTally();
    t.setPlan(300);
    assert.deepEqual(t.add(1, 50, 100), { done: 50, total: 300 });
    assert.deepEqual(t.add(1, 100, 100), { done: 100, total: 300 });
    assert.deepEqual(t.add(2, 0, 200), { done: 100, total: 300 });
    assert.deepEqual(t.add(2, 200, 200), { done: 300, total: 300 });
});

test('K2GO-682: a new try of a file adds nothing twice; with no plan the total grows with each file', () => {
    const t = new ByteTally();
    assert.deepEqual(t.add(1, 60, 100), { done: 60, total: 100 });
    assert.deepEqual(t.add(1, 10, 100), { done: 10, total: 100 });   // the next mirror starts again
    assert.deepEqual(t.add(1, 100, 100), { done: 100, total: 100 });
    assert.deepEqual(t.add(2, 20, 50), { done: 120, total: 150 });
});

test('K2GO-682: the documentation arguments need a pin with a download address', () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'phyphox-docs-'));
    const pin = path.join(tmp, 'docs.json');
    assert.deepEqual(docsArgs(tmp), []);                                  // no pin: the APK only
    fs.writeFileSync(pin, JSON.stringify({ docs: { commit: 'c', file: 'f.tar.gz', sha256: '' } }));
    assert.deepEqual(docsArgs(tmp), []);                                  // a pin from before "base"
    fs.writeFileSync(pin, 'not json');
    assert.deepEqual(docsArgs(tmp), []);
    fs.writeFileSync(pin, JSON.stringify({ docs: { base: 'https://h/p', commit: 'c', file: 'f.tar.gz' } }));
    assert.deepEqual(docsArgs(tmp), ['--docs-pin', pin, '--docs-dest', DOCS_DEST]);
    fs.rmSync(tmp, { recursive: true, force: true });
});

test('K2GO-682: the role pin has a download address, so a box run also updates the documentation', () => {
    const role = path.join(__dirname, '..', '..', '..', 'tools', 'upstream-patches', 'overlays', 'roles', 'phyphox', 'files');
    assert.equal(docsArgs(role).length, 4);
});
