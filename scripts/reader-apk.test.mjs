import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, linkSync, mkdtempSync, readFileSync, readdirSync,
  rmSync, unlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { Registry } from './reader-apk.mjs';

function setup(t) {
  const dir = mkdtempSync(join(tmpdir(), 'reader-apk-test-'));
  t.after(() => {
    assert.ok(resolve(dir).startsWith(resolve(tmpdir(), 'reader-apk-test-')));
    rmSync(dir, { recursive: true, force: true });
  });
  const store = new Registry(dir);
  store.init();
  function add(n, type = 'development', text = 'data-' + n) {
    const input = join(dir, 'test-input');
    writeFileSync(input, text);
    return store.add(input, { type, versionName: '2.5.0', versionCode: 36,
      commit: n.toString(16).padStart(8, '0').padEnd(40, 'a'),
      builtAt: new Date(Date.UTC(2026, 0, n, 12)).toISOString() });
  }
  return { dir, store, add, path: b => join(store.base, b.path) };
}

test('init is idempotent; empty registry does not claim files', t => {
  const {store, add} = setup(t);
  assert.deepEqual(store.init(), []);
  const pkg = add(1);
  assert.deepEqual(store.init(), [pkg]);
  unlinkSync(store.file);
  assert.throws(() => store.init(), /Unregistered/);
  assert.equal(existsSync(store.file), false);
});

test('1 + 9 retention excludes permanent releases and protected builds', t => {
  const {store, add, path} = setup(t);
  const release = add(1, 'release');
  add(1);
  const initial = store.read();
  initial[0].protected = true;
  store.save(initial);
  for (let n = 2; n <= 13; n++) add(n);
  const all = store.check();
  assert.equal(all.length, 12);
  assert.equal(all.filter(x => x.path.startsWith('latest/')).length, 1);
  assert.equal(all.filter(x => x.path.startsWith('history/') && !x.protected).length, 9);
  assert.equal(readFileSync(path(release), 'utf8'), 'data-1');
  assert.equal(all.filter(x => x.protected).length, 2);
  assert.deepEqual(all.filter(x => !x.protected).map(x => readFileSync(path(x), 'utf8')),
    Array.from({ length: 10 }, (_, i) => 'data-' + (13 - i)));
  assert.equal(readdirSync(join(store.base, 'release')).length, 1);
});

test('same input is idempotent, conflicting bytes do not replace latest', t => {
  const {store, add, path} = setup(t);
  const a = add(2);
  assert.deepEqual(add(2), a);
  assert.throws(() => add(2, 'development', 'different'), /collision/);
  assert.throws(() => add(1), /Older/);
  assert.equal(readFileSync(path(a), 'utf8'), 'data-2');
  assert.deepEqual(store.check(), [a]);
});

test('unmanaged files and mismatches block rotation before changes', t => {
  const {store, add, path} = setup(t);
  const a = add(1);
  const foreign = join(store.base, 'history', 'personal.apk');
  writeFileSync(foreign, 'mine');
  assert.throws(() => add(2), /Unregistered/);
  assert.equal(readFileSync(foreign, 'utf8'), 'mine');
  unlinkSync(foreign);
  writeFileSync(path(a), 'broken');
  assert.throws(() => add(2), /mismatch/);
  assert.equal(readFileSync(path(a), 'utf8'), 'broken');
});

test('failed registration restores the original package and record', t => {
  const {store, add, path} = setup(t);
  const a = add(1);
  store.save = () => { throw new Error('disk full'); };
  assert.throws(() => add(2), /disk full/);
  assert.deepEqual(store.check(), [a]);
  assert.equal(readFileSync(path(a), 'utf8'), 'data-1');
});

test('malformed registry or traversal never touches outside files', t => {
  const {dir, store, add, path} = setup(t);
  const a = add(1);
  const outside = join(dir, 'outside.apk');
  writeFileSync(outside, 'private');
  store.save([{ ...a, path: '../../outside.apk' }]);
  assert.throws(() => add(2), /Invalid registry/);
  writeFileSync(store.file, '{');
  assert.throws(() => add(2), SyntaxError);
  assert.equal(readFileSync(outside, 'utf8'), 'private');
  assert.ok(existsSync(path(a)));
});

test('concurrent writers and linked files are rejected', t => {
  const {dir, store, add, path} = setup(t);
  const a = add(1);
  store.locked(() => assert.throws(() => add(2), /EEXIST/));
  linkSync(path(a), join(dir, 'linked.apk'));
  assert.throws(() => add(2), /Unsafe file/);
});

test('a release cannot be demoted into the cleanup set', t => {
  const {store, add, path} = setup(t);
  const release = add(1, 'release');
  store.save([{ ...release, protected: false }]);
  assert.throws(() => add(2), /Invalid registry/);
  assert.equal(readFileSync(path(release), 'utf8'), 'data-1');
});

test('digest is checked even when file length stays the same', t => {
  const {store, add, path} = setup(t);
  const a = add(1);
  writeFileSync(path(a), 'swap-1');
  assert.throws(() => add(2), /mismatch/);
  assert.equal(readFileSync(path(a), 'utf8'), 'swap-1');
});

test('interrupted pruning stops before further changes', t => {
  const {store, add} = setup(t);
  for (let i = 1; i <= 10; i++) add(i);
  const save = store.save.bind(store);
  store.save = builds => {
    if (builds.length === 10) throw new Error('registry unavailable');
    save(builds);
  };
  assert.throws(() => add(11), /registry unavailable/);
  assert.throws(() => add(12), /ENOENT/);
  assert.equal(readdirSync(join(store.base, 'history')).length, 9);
});
