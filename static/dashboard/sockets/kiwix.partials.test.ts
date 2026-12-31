/// <reference types="node" />
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'fs';
import os from 'os';
import path from 'path';
import {
    moveLegacyPartials, isComplete, dropUnprovenData, promote, discardPartial, listPartials, jobFiles,
} from './kiwix.partials';

function dirs(): { content: string; partial: string } {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'k678-'));
    const content = path.join(root, 'content');
    const partial = path.join(root, 'partial');
    fs.mkdirSync(content);
    return { content, partial };
}

function put(dir: string, name: string, bytes = 4): void {
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, name), Buffer.alloc(bytes));
}

test('moveLegacyPartials: a stopped download of the old layout leaves the library, a complete file stays', () => {
    const { content, partial } = dirs();
    put(content, 'a_en_all_2026-01.zim');
    put(content, 'a_en_all_2026-01.zim.aria2');
    put(content, 'a_en_all_2026-01.zim.meta4');
    put(content, 'done_en_all_2026-01.zim');
    assert.deepEqual(moveLegacyPartials(content, partial), ['a_en_all_2026-01.zim']);
    assert.deepEqual(fs.readdirSync(content).sort(), ['done_en_all_2026-01.zim']);
    assert.deepEqual(fs.readdirSync(partial).sort(),
        ['a_en_all_2026-01.zim', 'a_en_all_2026-01.zim.aria2', 'a_en_all_2026-01.zim.meta4']);
});

test('moveLegacyPartials: nothing to move and no partial folder made when the library is clean', () => {
    const { content, partial } = dirs();
    put(content, 'done.zim');
    assert.deepEqual(moveLegacyPartials(content, partial), []);
    assert.equal(fs.existsSync(partial), false);
});

test('moveLegacyPartials: a missing library folder is not an error', () => {
    const { partial } = dirs();
    assert.deepEqual(moveLegacyPartials('/no/such/dir', partial), []);
});

test('isComplete: in the library with no download waiting = complete', () => {
    const { content, partial } = dirs();
    put(content, 'x.zim');
    assert.equal(isComplete('x.zim', content, partial), true);
    put(partial, 'x.zim');
    assert.equal(isComplete('x.zim', content, partial), false, 'a new download of it runs');
    assert.equal(isComplete('y.zim', content, partial), false);
});

test('dropUnprovenData: a full-size file with no control file is removed, a resumable pair stays', () => {
    const { partial } = dirs();
    put(partial, 'stray.zim', 1000);
    put(partial, 'pair.zim', 1000);
    put(partial, 'pair.zim.aria2', 41);
    dropUnprovenData('stray.zim', partial);
    dropUnprovenData('pair.zim', partial);
    assert.deepEqual(fs.readdirSync(partial).sort(), ['pair.zim', 'pair.zim.aria2']);
});

test('promote: the file moves into the library and its control files go', () => {
    const { content, partial } = dirs();
    put(partial, 'x.zim', 10);
    put(partial, 'x.zim.meta4');
    put(content, 'x.zim', 3);   // an older copy of the same name is replaced
    promote('x.zim', content, partial);
    assert.equal(fs.statSync(path.join(content, 'x.zim')).size, 10);
    assert.deepEqual(fs.readdirSync(partial), []);
});

test('discardPartial: removes the download and its control files, never the library copy', () => {
    const { content, partial } = dirs();
    put(content, 'x.zim');
    put(partial, 'x.zim');
    put(partial, 'x.zim.aria2');
    discardPartial('x.zim', partial);
    assert.deepEqual(fs.readdirSync(partial), []);
    assert.deepEqual(fs.readdirSync(content), ['x.zim']);
});

test('listPartials: each half file with its job, a lost one with no job', () => {
    const { partial } = dirs();
    put(partial, 'b.zim', 2048);
    put(partial, 'b.zim.aria2');
    put(partial, 'lost.zim', 4096);
    const rows = listPartials([
        { id: 'kiwix-1', phase: 'downloading', percent: 70, ids: ['b.zim'] },
    ], partial);
    assert.deepEqual(rows.map((r) => [r.name, r.jobId, r.phase, r.percent]), [
        ['b.zim', 'kiwix-1', 'downloading', 70],
        ['lost.zim', null, null, -1],
    ]);
    assert.ok(rows[1].bytes >= 4096, 'the space on disk');
});

test('listPartials: a job of several files gives no percent for one file', () => {
    const { partial } = dirs();
    put(partial, 'second.zim', 2048);
    put(partial, 'second.zim.aria2');
    // The first file is done and in the library; the job percent (50) counts both files.
    const rows = listPartials([
        { id: 'kiwix-2', phase: 'paused', percent: 50, ids: ['wikipedia/first.zim', 'wikipedia/second.zim'] },
    ], partial);
    assert.deepEqual(rows.map((r) => [r.name, r.jobId, r.phase, r.percent]), [
        ['second.zim', 'kiwix-2', 'paused', -1],
    ]);
});

test('listPartials: no partial folder = empty list', () => {
    assert.deepEqual(listPartials([], '/no/such/dir'), []);
});

test('jobFiles: the file names of a stored job target', () => {
    assert.deepEqual(jobFiles('["wikipedia/a.zim","zimit/b.zim"]'), ['a.zim', 'b.zim']);
    assert.deepEqual(jobFiles('not json'), []);
    assert.deepEqual(jobFiles('{"x":1}'), []);
});
