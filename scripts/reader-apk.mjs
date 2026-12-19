// Node 22+. Only the CLI below can select the live delivery directory.
import {
  closeSync, constants, copyFileSync, existsSync, fsyncSync, lstatSync, mkdirSync,
  openSync, readFileSync, readdirSync, realpathSync, renameSync, unlinkSync, writeFileSync,
} from 'node:fs';
import { createHash, randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const folders = ['latest', 'history', 'release'];
const packageName = 'com.linguareader.app';
// Public signing certificate pinned against the signed v2.5.0 archive and VALIDATION.md.
const certificate = 'ff9db6e100b067e199382025bb9c860cffd8f481aecf992b75cf8421a155836f';
const digest = file => createHash('sha256').update(readFileSync(file)).digest('hex');
const json = file => JSON.parse(readFileSync(file, 'utf8').replace(/^\uFEFF/, ''));
const ordinary = b => b.type === 'development' && !b.protected;
const validVersion = v => typeof v === 'string' && /^\d+\.\d+\.\d+(?:[-.][a-zA-Z0-9]+)*$/.test(v);
const ensure = (ok, message) => { if (!ok) throw new Error(message); };

function regular(path) {
  const s = lstatSync(path);
  ensure(s.isFile() && !s.isSymbolicLink() && s.nlink === 1, 'Unsafe file: ' + path);
  return s;
}

function directory(path, create = false) {
  if (create && !existsSync(path)) mkdirSync(path);
  const stat = lstatSync(path);
  ensure(stat.isDirectory() && !stat.isSymbolicLink() && realpathSync.native(path) === path,
    'Unsafe directory: ' + path);
}

function localDay(date) {
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 10).replaceAll('-', '');
}

function validateEntry(b) {
  const m = /^(latest|history|release)\/(LinguaReader-([\w.-]+)-(\d{8})-([0-9a-f]{8,40})\.apk)$/.exec(b.path);
  ensure(m && b.versionName === m[3] && validVersion(b.versionName) &&
    Number.isSafeInteger(b.versionCode) && b.versionCode > 0 &&
    /^[a-f0-9]{40}$/.test(b.commit) && b.commit.startsWith(m[5]) &&
    b.builtAt === new Date(b.builtAt).toISOString() &&
    b.type === (m[1] === 'release' ? 'release' : 'development') &&
    typeof b.protected === 'boolean' && (b.type !== 'release' || b.protected) &&
    /^[a-f0-9]{64}$/.test(b.sha256) && b.bytes > 0 && b.origin === 'reader-apk-v1',
    'Invalid registry entry: ' + b.path);
}

// A separate root makes rotation testable without touching actual packages.
export class Registry {
  constructor(repo) {
    this.parent = join(realpathSync.native(repo), 'deliveries');
    this.base = join(this.parent, 'apk');
    this.file = join(this.base, 'builds.json');
  }

  directories(create = false) {
    directory(this.parent, create);
    directory(this.base, create);
    for (const folder of folders) directory(join(this.base, folder), create);
  }

  locked(action) {
    this.directories();
    const lock = join(this.base, '.delivery.lock');
    const fd = openSync(lock, 'wx');
    try { return action(); }
    finally { closeSync(fd); unlinkSync(lock); }
  }

  init() {
    this.directories(true);
    return this.locked(() => {
      if (!existsSync(this.file)) {
        ensure(folders.every(f => !readdirSync(join(this.base, f)).length),
          'Unregistered files exist. Preserve them and reconcile before initialization.');
        writeFileSync(this.file, '{"schema":1,"builds":[]}\n', { flag: 'wx', flush: true });
      }
      return this.read();
    });
  }

  verify(b) {
    validateEntry(b);
    const path = join(this.base, b.path);
    directory(dirname(path));
    ensure(regular(path).size === b.bytes && digest(path) === b.sha256, 'APK mismatch: ' + b.path);
    return path;
  }

  read() {
    this.directories();
    regular(this.file);
    const data = json(this.file);
    ensure(data.schema === 1 && Array.isArray(data.builds), 'Unsupported registry');
    const names = new Set();
    for (const b of data.builds) {
      this.verify(b);
      const name = b.type + '/' + basename(b.path);
      ensure(!names.has(name), 'Duplicate APK: ' + name);
      names.add(name);
    }
    const paths = new Set(data.builds.map(b => b.path));
    for (const f of folders) {
      for (const name of readdirSync(join(this.base, f))) {
        ensure(paths.has(f + '/' + name), 'Unregistered file: ' + f + '/' + name);
      }
    }
    const current = data.builds.filter(b => b.path.startsWith('latest/'));
    ensure(current.length <= 1, 'Multiple latest packages');
    return data.builds;
  }

  check() {
    const builds = this.read();
    const dev = builds.filter(ordinary);
    ensure(dev.length <= 10 && dev.filter(b => b.path.startsWith('history/')).length <= 9,
      'Retention incomplete. Check the interrupted delivery.');
    return builds;
  }

  save(builds) {
    const tmp = this.file + '.' + randomUUID() + '.tmp';
    const fd = openSync(tmp, 'wx');
    try {
      writeFileSync(fd, JSON.stringify({ schema: 1, builds }, null, 2) + '\n');
      fsyncSync(fd);
    } finally { closeSync(fd); }
    renameSync(tmp, this.file);
  }

  // Call only with metadata obtained from a verified APK, never via a user-supplied path list.
  add(input, meta) {
    return this.locked(() => {
      const old = this.check();
      const day = localDay(new Date(meta.builtAt));
      const short = meta.short ?? meta.commit.slice(0, 8);
      const name = 'LinguaReader-' + meta.versionName + '-' + day + '-' + short + '.apk';
      const release = meta.type === 'release';
      const b = {
        origin: 'reader-apk-v1', type: meta.type, protected: release, builtAt: meta.builtAt,
        versionName: meta.versionName, versionCode: meta.versionCode, commit: meta.commit,
        path: (release ? 'release/' : 'latest/') + name,
        bytes: regular(input).size, sha256: digest(input),
      };
      validateEntry(b);
      ensure(!meta.expected || b.sha256 === meta.expected, 'Source changed after verification');
      const existing = old.find(x => x.type === b.type && basename(x.path) === name);
      if (existing) {
        ensure(existing.sha256 === b.sha256 && existing.commit === b.commit &&
          existing.type === b.type && existing.versionCode === b.versionCode, 'Name collision: ' + name);
        return existing;
      }
      const latest = !release && old.find(x => x.path.startsWith('latest/'));
      if (latest) ensure(b.builtAt >= latest.builtAt, 'Older than latest build');
      const moved = latest && { ...latest, path: 'history/' + basename(latest.path) };
      const next = [b, ...old.map(x => x === latest ? moved : x)];
      const output = join(this.base, b.path);
      let copied = false, archived = false, saved = false;
      try {
        copyFileSync(input, output, constants.COPYFILE_EXCL);
        copied = true;
        this.verify(b);
        if (latest) {
          const previous = this.verify(latest);
          const archive = join(this.base, moved.path);
          ensure(!existsSync(archive), 'History collision');
          renameSync(previous, archive);
          archived = true;
          this.verify(moved);
        }
        this.save(next);
        saved = true;
        this.read();
      } catch (error) {
        // Undo only this operation's own writes. Never overwrite an unexpected file.
        if (archived) {
          const dest = join(this.base, latest.path);
          ensure(!existsSync(dest), 'Restore target occupied, reconcile registry');
          renameSync(this.verify(moved), dest);
        }
        if (copied) unlinkSync(this.verify(b));
        if (saved) this.save(old);
        this.check();
        throw error;
      }

      if (!release) {
        const excess = next.filter(ordinary).sort((a, z) => z.builtAt.localeCompare(a.builtAt)).slice(10);
        for (const victim of excess) {
          const current = this.read();
          const entry = current.find(x => x.path === victim.path);
          ensure(entry && ordinary(entry) && entry.path.startsWith('history/') &&
            entry.sha256 === victim.sha256 && entry.commit === victim.commit, 'Retention target changed');
          unlinkSync(this.verify(entry));
          this.save(current.filter(x => x !== entry));
          this.read();
        }
      }
      this.check();
      return b;
    });
  }
}

function run(file, args, options = {}) {
  return execFileSync(file, args, { cwd: root, windowsHide: true, encoding: 'utf8',
    maxBuffer: 16 * 1024 * 1024, ...options })?.trim();
}
const git = (...args) => run('git', ['--no-optional-locks', ...args]);
const toolchain = join(root, 'toolchain');
function version(text) {
  const versionName = /\bversionName\s*=\s*"([^"]+)"/.exec(text)?.[1];
  const versionCode = Number(/\bversionCode\s*=\s*(\d+)/.exec(text)?.[1]);
  ensure(validVersion(versionName) && Number.isSafeInteger(versionCode), 'Unexpected Android version configuration');
  return { versionName, versionCode };
}

export function inspect(file, expected) {
  regular(file);
  const sdk = join(toolchain, 'android-sdk', 'build-tools', '35.0.0');
  const java = join(toolchain, 'jdk', 'jdk-17.0.20.1+1', 'bin', 'java.exe');
  const hash = digest(file);
  const attrs = run(join(sdk, 'aapt.exe'), ['dump', 'badging', file]).split(/\r?\n/)[0];
  const attr = key => new RegExp(" " + key + "='([^']+)'").exec(attrs)?.[1];
  ensure(attr('name') === packageName && attr('versionName') === expected.versionName &&
    attr('versionCode') === String(expected.versionCode), 'Unexpected application, version or verification variant');
  const signed = run(java, ['-jar', join(sdk, 'lib', 'apksigner.jar'), 'verify', '--print-certs', file]);
  const signers = [...signed.matchAll(/^Signer #\d+ certificate SHA-256 digest: ([\da-f]+)\s*$/gmi)];
  ensure(signers.length === 1 && signers[0][1].toLowerCase() === certificate, 'Unrecognized signing certificate');
  ensure(hash === digest(file), 'APK changed during inspection');
  return hash;
}

function archiveRelease(store, tag) {
  ensure(/^v\d+\.\d+\.\d+$/.test(tag), 'Expected a release tag like v2.5.0');
  const commit = git('rev-parse', '--verify', 'refs/tags/' + tag + '^{commit}');
  const dir = join(root, 'artifacts', 'release-' + tag);
  const info = json(join(dir, 'github-release.json'));
  const apk = join(dir, 'LinguaReader-' + tag + '.apk');
  const asset = info.assets.find(a => a.name === basename(apk));
  const v = version(git('show', commit + ':src/app/build.gradle.kts'));
  ensure(info.tag_name === tag && !info.draft && !info.prerelease && info.published_at &&
    info.target_commitish === commit && tag === 'v' + v.versionName && asset?.size === regular(apk).size,
    'Release metadata does not match the local tag');
  const expected = inspect(apk, v);
  ensure(asset.digest === 'sha256:' + expected, 'Published APK digest mismatch');
  return store.add(apk, { ...v, type: 'release', commit, short: git('rev-parse', '--short=8', commit),
    builtAt: regular(apk).mtime.toISOString(), expected });
}

function build(store, plan = false) {
  store.check();
  const commit = git('rev-parse', 'HEAD');
  function clean() {
    ensure(!git('status', '--porcelain', '--untracked-files=all', '--', 'src') &&
      git('rev-parse', 'HEAD') === commit, 'Commit Android inputs before building; verify HEAD has not moved');
  }
  clean();
  regular(join(toolchain, 'guser', '.android', 'debug.keystore'));
  const v = version(git('show', commit + ':src/app/build.gradle.kts'));
  const start = Date.now();
  // Force only the packaging task so an old .verify output cannot masquerade as a fresh build.
  run('pwsh.exe', ['-NoProfile', '-NonInteractive', '-File', join(toolchain, 'build.ps1'),
    ':app:packageDebug', '--rerun', ':app:assembleDebug', '--offline', '--no-daemon', '--console=plain',
    ...(plan ? ['--dry-run'] : [])], { stdio: 'inherit' });
  if (plan) return { plan: true, commit, ...v };
  const dir = join(root, 'src/app/build/outputs/apk/debug');
  const meta = json(join(dir, 'output-metadata.json'));
  const apk = join(dir, 'app-debug.apk');
  ensure(meta.variantName === 'debug' && meta.applicationId === packageName &&
    meta.elements.length === 1 && meta.elements[0].outputFile === basename(apk) &&
    regular(apk).mtimeMs >= start, 'No fresh daily APK');
  const expected = inspect(apk, v);
  clean();
  return store.add(apk, { ...v, type: 'development', commit, short: git('rev-parse', '--short=8', commit),
    builtAt: new Date().toISOString(), expected });
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const store = new Registry(root);
  const [, , cmd, arg] = process.argv;
  try {
    let result;
    if (cmd === 'init') result = store.init();
    else if (cmd === 'check') result = store.check();
    else if (cmd === 'plan' || cmd === 'build') result = build(store, cmd === 'plan');
    else if (cmd === 'archive-release') result = archiveRelease(store, arg);
    else throw new Error('Expected init | check | plan | build | archive-release vX.Y.Z');
    if (result.path) console.log(join(store.base, result.path));
    console.log(JSON.stringify(result, null, 2));
  } catch (e) {
    console.error('Delivery stopped:', e.message);
    process.exitCode = 1;
  }
}
