/// <reference types="node" />
// K2GO-657: the plan of mirror_addons.py, from the current mirror and from an older one.
import test from 'node:test';
import assert from 'node:assert/strict';
import { parsePlan } from './addons-plan';

test('a staged plan gives the download size and the aria2 input', () => {
    assert.deepEqual(parsePlan('#status=stage bytes=1234\nhttps://x/dl/a.cgp\n  out=a.cgp\n'),
        { upToDate: false, bytes: 1234, body: 'https://x/dl/a.cgp\n  out=a.cgp' });
});

test('a staged plan with no download has an empty body', () => {
    assert.deepEqual(parsePlan('#status=stage bytes=0\n'), { upToDate: false, bytes: 0, body: '' });
});

test('an older mirror gives no size', () => {
    assert.deepEqual(parsePlan('#status=stage\nhttps://x/dl/a.cgp\n'),
        { upToDate: false, bytes: 0, body: 'https://x/dl/a.cgp' });
});

test('the same build is up to date', () => {
    assert.deepEqual(parsePlan('#status=uptodate\n'), { upToDate: true, bytes: 0, body: '' });
});
