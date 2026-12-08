#!/usr/bin/env node
// Linux administrator entry. Importing this module never changes system state.
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import https from 'node:https';
import net from 'node:net';
import tls from 'node:tls';
import { createHash, randomBytes } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const UNIT = 'linguareader-reading.service';
const BASE = '/opt/linguareader-reading';
const TOKEN = '/etc/linguareader-reading/token';
const SNIPPET = '/etc/nginx/snippets/linguareader-reading.conf';
const UNIT_FILE = `/etc/systemd/system/${UNIT}`;
const BEGIN = '# BEGIN LINGUAREADER READING GATEWAY';
const END = '# END LINGUAREADER READING GATEWAY';
const INCLUDE = `${BEGIN}\n    include ${SNIPPET};\n    ${END}`;
const fixed = code => Object.assign(new Error(code), { deployCode: code });
const assert = (ok, code) => { if (!ok) throw fixed(code); };
const safePath = (value, npmRuntime = false) => typeof value === 'string' &&
    (npmRuntime ? /^\/[A-Za-z0-9_.+@\/-]+$/ : /^\/[A-Za-z0-9_.+\/-]+$/).test(value) &&
    !value.split('/').includes('..');

// Nginx tokens preserve positions, ignoring comments and treating quoted braces as text.
export function nginxTokens(source) {
    const tokens = [];
    let i = 0;
    while (i < source.length) {
        if (/\s/.test(source[i])) { i++; continue; }
        if (source[i] === '#') { while (i < source.length && source[i] !== '\n') i++; continue; }
        const start = i;
        if ('{};'.includes(source[i])) { tokens.push({ value: source[i++], start, end: i }); continue; }
        let value = '';
        let quote;
        while (i < source.length) {
            const c = source[i];
            if (c === '\\') { value += source.slice(i, i + 2); i += 2; continue; }
            if (quote) { if (c === quote) quote = undefined; else value += c; i++; continue; }
            if (c === '"' || c === "'") { quote = c; i++; continue; }
            if (/\s/.test(c) || '{};#'.includes(c)) break;
            value += c; i++;
        }
        assert(!quote && i > start, 'nginx_parse_failed');
        tokens.push({ value, start, end: i });
    }
    return tokens;
}

export function patchSite(source, { tlsName, tlsPort = 25447 }) {
    assert(/^[A-Za-z0-9.-]+$/.test(tlsName || ''), 'invalid_tls_name');
    const stripped = source.replace(new RegExp(`^[ \\t]*${BEGIN}\\r?\\n[\\s\\S]*?^[ \\t]*${END}\\r?\\n?`, 'gm'), '');
    assert(!stripped.includes(BEGIN) && !stripped.includes(END), 'invalid_managed_marker');
    const tokens = nginxTokens(stripped);
    const servers = [];
    const stack = [];
    let directive = [];
    for (const token of tokens) {
        if (token.value === '{') {
            const parent = stack.at(-1);
            const block = { type: directive[0]?.value, open: token.end, close: 0, directives: [], locations: [] };
            if (block.type === 'server') servers.push(block);
            if (parent?.type === 'server' && block.type === 'location') parent.locations.push(directive.map(t => t.value));
            stack.push(block); directive = [];
        } else if (token.value === '}') {
            assert(stack.length > 0, 'nginx_parse_failed');
            stack.pop().close = token.start; directive = [];
        } else if (token.value === ';') {
            if (stack.at(-1)?.type === 'server') stack.at(-1).directives.push(directive.map(t => t.value));
            directive = [];
        } else directive.push(token);
    }
    assert(stack.length === 0, 'nginx_parse_failed');
    const matches = servers.filter(server => server.directives.some(d => d[0] === 'listen' && d.includes('ssl') &&
        d.slice(1).some(v => v === String(tlsPort) || v.endsWith(`:${tlsPort}`))) &&
        server.directives.some(d => d[0] === 'server_name' && d.slice(1).includes(tlsName)));
    assert(matches.length === 1, 'tls_server_not_unique');
    const server = matches[0];
    assert(!server.locations.some(d => d.includes('/reading-ai/v1/models') || d.includes('/reading-ai/v1/chat/completions')), 'route_already_defined');
    assert(!stripped.slice(server.open, server.close).includes(SNIPPET), 'unmanaged_gateway_include');
    return `${stripped.slice(0, server.close)}    ${INCLUDE}\n${stripped.slice(server.close)}`;
}

export function renderUnit(envFile) {
    assert(safePath(envFile), 'invalid_env_file');
    return fs.readFileSync(path.join(HERE, 'reading-gateway.service.in'), 'utf8').replaceAll('@ENV_FILE@', envFile);
}

// Snapshot/restore only explicitly managed files; never copy or print secret contents.
export function transaction(files, work, rollbackFailed = () => {}) {
    fs.mkdirSync(work, { recursive: true, mode: 0o700 });
    const snapshots = files.map((file, i) => {
        const st = fs.lstatSync(file, { throwIfNoEntry: false });
        if (!st) return { file };
        if (st.isSymbolicLink()) return { file, link: fs.readlinkSync(file) };
        assert(st.isFile(), 'managed_target_not_file');
        const backup = path.join(work, String(i));
        fs.copyFileSync(file, backup);
        fs.chmodSync(backup, 0o600);
        return { file, backup, mode: st.mode & 0o777 };
    });
    return {
        rollback() {
            let ok = true;
            for (const item of [...snapshots].reverse()) {
                try {
                    if (item.backup) atomicWrite(item.file, fs.readFileSync(item.backup), item.mode);
                    else if (item.link !== undefined) atomicLink(item.file, item.link);
                    else fs.rmSync(item.file, { force: true });
                } catch { ok = false; }
            }
            if (!ok) rollbackFailed();
            return ok;
        },
    };
}

function atomicWrite(file, data, mode = 0o644) {
    const temporary = `${file}.reading-new-${process.pid}`;
    fs.writeFileSync(temporary, data, { mode, flag: 'wx' });
    try { fs.chmodSync(temporary, mode); fs.renameSync(temporary, file); }
    finally { fs.rmSync(temporary, { force: true }); }
}
function atomicLink(file, target) {
    const temporary = `${file}.reading-link-${process.pid}`;
    fs.symlinkSync(target, temporary);
    try { fs.renameSync(temporary, file); } finally { fs.rmSync(temporary, { force: true }); }
}
function run(command, args) {
    return execFileSync(command, args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 120000 }).trim();
}
const state = (subcommand, expected) => { try { return run('systemctl', [subcommand, UNIT]) === expected; } catch { return false; } };

export function rollbackDeployment(tx, { systemdTouched, wasActive, wasEnabled, reloadNeeded }, execute = run) {
    let restored = true;
    if (systemdTouched) {
        try {
            execute('systemctl', ['stop', UNIT]);
            if (!wasEnabled) execute('systemctl', ['disable', UNIT]);
        } catch { restored = false; }
    }
    restored = tx.rollback() && restored;
    if (systemdTouched) {
        try {
            execute('systemctl', ['daemon-reload']);
            if (wasEnabled) execute('systemctl', ['enable', UNIT]);
            if (wasActive) execute('systemctl', ['start', UNIT]);
        } catch { restored = false; }
    }
    if (reloadNeeded) {
        try { execute('nginx', ['-t']); execute('nginx', ['-s', 'reload']); } catch { restored = false; }
    }
    return restored;
}

async function requireFreePort() {
    const listener = net.createServer();
    await new Promise((resolve, reject) => {
        listener.once('error', () => reject(fixed('loopback_port_in_use')));
        listener.listen(25201, '127.0.0.1', () => listener.close(resolve));
    });
}
function rootFile(file, privateFile = false) {
    const st = fs.lstatSync(file);
    assert(st.isFile() && !st.isSymbolicLink() && st.uid === 0 && (st.mode & (privateFile ? 0o077 : 0o022)) === 0, 'unsafe_root_file');
}
function ensureDirectory(directory, mode) {
    if (!fs.existsSync(directory)) {
        ensureDirectory(path.dirname(directory), 0o755);
        fs.mkdirSync(directory, { mode });
        fs.chmodSync(directory, mode);
    }
    const st = fs.lstatSync(directory);
    assert(st.isDirectory() && !st.isSymbolicLink() && st.uid === 0 && (st.mode & 0o022) === 0 &&
        (mode !== 0o700 || (st.mode & 0o777) === 0o700), 'unsafe_root_directory');
}

// Follow only symlinks whose targets stay inside the selected runtime distribution.
export function runtimeFiles(source) {
    const root = fs.realpathSync(source);
    const files = [];
    function walk(current, relative, ancestors) {
        const real = fs.realpathSync(current);
        assert(real === root || real.startsWith(root + path.sep), 'runtime_symlink_outside_distribution');
        const st = fs.statSync(real);
        if (st.isDirectory()) {
            assert(!ancestors.has(real), 'runtime_symlink_cycle');
            const next = new Set(ancestors).add(real);
            for (const name of fs.readdirSync(real).sort()) {
                // Only the explicit service EnvironmentFile supplies model configuration.
                if (name === '.env' || name.startsWith('.env.')) continue;
                walk(path.join(real, name), path.join(relative, name), next);
            }
        } else {
            assert(st.isFile(), 'runtime_special_file');
            files.push({ source: real, relative, executable: (st.mode & 0o111) !== 0 });
        }
    }
    walk(root, '', new Set());
    return files;
}

export function tlsProbeOptions(tlsName, caFile) {
    return {
        // An IP address is verified against IP SAN, but must never be sent as SNI (DEP0123).
        servername: net.isIP(tlsName) ? '' : tlsName,
        checkServerIdentity: (_host, cert) => tls.checkServerIdentity(tlsName, cert),
        ...(caFile ? { ca: fs.readFileSync(caFile) } : {}),
    };
}

const probeError = (code, route, status) => Object.assign(fixed(code), { probeRoute: route, probeStatus: status });
export function parseProbeResponse(status, source, route) {
    try { return { status, body: JSON.parse(source), route }; }
    catch { throw probeError('probe_invalid_json', route, status); }
}
export function probeTransportFailure(error, route) {
    const temporary = ['ECONNRESET', 'ECONNREFUSED', 'EPIPE', 'ETIMEDOUT'].includes(error?.code) || error?.deployCode === 'probe_timeout';
    const certificate = /CERT|SELF_SIGNED|UNABLE_TO_VERIFY|UNABLE_TO_GET_ISSUER/.test(error?.code || '');
    return Object.assign(probeError(certificate ? 'probe_tls_authentication' : temporary ? 'probe_transport_temporary' : 'probe_transport_failed', route),
        { probeRetryable: temporary });
}
export function probeDiagnostic(error) {
    const status = Number.isInteger(error?.probeStatus) && error.probeStatus >= 100 && error.probeStatus <= 599 ? error.probeStatus : 'none';
    const routes = ['/v1/models', '/v1/chat/completions', '/reading-ai/v1/models', '/reading-ai/v1/chat/completions'];
    return `http=${status} route=${routes.includes(error?.probeRoute) ? error.probeRoute : 'none'}`;
}
const assertProbe = (ok, code, result) => { if (!ok) throw probeError(code, result.route, result.status); };

async function probe(tokenFile, { tlsName, tlsPort, caFile }, secure, timeoutMs = 15000) {
    const token = fs.readFileSync(tokenFile, 'utf8').trim();
    assert(/^[A-Za-z0-9_-]{32,256}$/.test(token), 'invalid_reading_token');
    const deadline = Date.now() + timeoutMs;
    const request = (route, authorized, method = 'GET') => {
        const probeRoute = secure ? `/reading-ai${route}` : route;
        const remaining = Math.min(5000, deadline - Date.now());
        if (remaining <= 0) return Promise.reject(probeTransportFailure(fixed('probe_timeout'), probeRoute));
        let timer;
        return new Promise((resolve, reject) => {
            const transport = secure ? https : http;
            const req = transport.request({ hostname: '127.0.0.1', port: secure ? tlsPort : 25201, path: probeRoute, method,
                headers: { ...(secure ? { Host: tlsName } : {}), ...(authorized ? { Authorization: `Bearer ${token}` } : {}),
                    ...(method === 'POST' ? { 'Content-Type': 'application/json' } : {}) },
                ...(secure ? tlsProbeOptions(tlsName, caFile) : {}), timeout: remaining }, res => {
                let body = ''; res.setEncoding('utf8');
                res.on('data', chunk => { body += chunk; if (body.length > 32768) {
                    reject(probeError('probe_response_too_large', probeRoute, res.statusCode)); req.destroy();
                } });
                res.on('error', error => reject(probeTransportFailure(error, probeRoute)));
                res.on('aborted', () => reject(probeTransportFailure({ code: 'ECONNRESET' }, probeRoute)));
                res.on('end', () => { try { resolve(parseProbeResponse(res.statusCode, body, probeRoute)); } catch (error) { reject(error); } });
            });
            req.on('timeout', () => req.destroy(fixed('probe_timeout')));
            req.on('error', error => reject(probeTransportFailure(error, probeRoute)));
            // Bound total wall time even if a peer continually sends response fragments.
            timer = setTimeout(() => req.destroy(fixed('probe_timeout')), remaining);
            req.end(method === 'POST' ? '{}' : undefined);
        }).finally(() => clearTimeout(timer));
    };
    const anonymous = await request('/v1/models', false);
    assertProbe(anonymous.status === 401, 'probe_authentication', anonymous);
    const models = await request('/v1/models', true);
    assertProbe(models.status === 200 && models.body?.object === 'list' && models.body.data?.length > 0, 'probe_models', models);
    const invalid = await request('/v1/chat/completions', true, 'POST');
    assertProbe(invalid.status === 400 && invalid.body?.error?.code === 'invalid_request', 'probe_chat_route', invalid);
}

const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
export async function waitForTls(probeOnce, { timeoutMs = 30000, intervalMs = 500, now = Date.now, sleep = wait } = {}) {
    const deadline = now() + timeoutMs;
    let lastError;
    while (now() < deadline) {
        try { await probeOnce(deadline - now()); return; }
        catch (error) {
            if (![404, 502, 503, 504].includes(error?.probeStatus) && !error?.probeRetryable) throw error;
            lastError = error;
        }
        const remaining = deadline - now();
        if (remaining > 0) await sleep(Math.min(intervalMs, remaining));
    }
    throw lastError || fixed('probe_timeout');
}
async function waitForLocal(options) {
    for (let attempt = 0; attempt < 30; attempt++) {
        try {
            assert(state('is-active', 'active'), 'service_not_ready');
            await probe(TOKEN, options, false); return;
        } catch { if (attempt === 29) throw fixed('service_not_ready'); }
        await wait(1000);
    }
}

export function parseOptions(argv) {
    const result = { command: argv[0], envFile: '/etc/dsh-task-api.env', siteFile: '/etc/nginx/sites-available/linguareader-packs', tlsPort: 25447 };
    const names = { '--runtime-source': 'runtime', '--system-file': 'systemFile', '--env-file': 'envFile', '--site-file': 'siteFile', '--tls-name': 'tlsName', '--tls-port': 'tlsPort', '--tls-ca-file': 'caFile' };
    assert(['apply', 'check', 'reset-token'].includes(result.command) && argv.length % 2 === 1, 'usage');
    for (let i = 1; i < argv.length; i += 2) { assert(names[argv[i]] && argv[i + 1], 'usage'); result[names[argv[i]]] = argv[i + 1]; }
    result.tlsPort = Number(result.tlsPort);
    assert(Number.isInteger(result.tlsPort) && result.tlsPort > 0 && result.tlsPort < 65536 && /^[A-Za-z0-9.-]+$/.test(result.tlsName || ''), 'invalid_tls_options');
    // npm installs scoped packages under @scope; only the runtime input needs that character.
    for (const key of ['runtime', 'systemFile', 'envFile', 'siteFile', 'caFile']) if (result[key]) assert(safePath(result[key], key === 'runtime'), 'invalid_path');
    return result;
}

export async function main(argv) {
    const opts = parseOptions(argv);
    assert(process.platform === 'linux' && process.getuid?.() === 0, 'linux_root_required');
    rootFile('/usr/bin/node');
    rootFile(opts.envFile, true);
    rootFile(opts.siteFile);
    if (opts.caFile) rootFile(opts.caFile);
    if (opts.command === 'check') {
        assert(state('is-active', 'active'), 'reading_service_not_active');
        rootFile(TOKEN, true);
        await probe(TOKEN, opts, false);
        await probe(TOKEN, opts, true);
        console.log('OK reading gateway local/TLS/auth/routes; no model request');
        return;
    }
    const wasActive = state('is-active', 'active');
    const wasEnabled = state('is-enabled', 'enabled');
    if (opts.command === 'apply' && !wasActive) await requireFreePort();
    if (opts.command === 'reset-token') assert(wasActive, 'reading_service_must_be_active');
    let stage = 'preflight';
    let reloadNeeded = false;
    let systemdTouched = false;
    ensureDirectory('/etc/linguareader-reading', 0o700);
    ensureDirectory('/var/lib/linguareader-reading-deploy', 0o700);
    const current = fs.lstatSync(`${BASE}/current`, { throwIfNoEntry: false });
    assert(!current || (current.isSymbolicLink() && current.uid === 0 && fs.readlinkSync(`${BASE}/current`).startsWith(`${BASE}/releases/`)), 'current_must_be_managed_symlink');
    for (const file of [TOKEN, UNIT_FILE, SNIPPET]) if (fs.lstatSync(file, { throwIfNoEntry: false })) rootFile(file, file === TOKEN);
    const backup = fs.mkdtempSync('/var/lib/linguareader-reading-deploy/backup-');
    fs.chmodSync(backup, 0o700);
    const targets = opts.command === 'reset-token' ? [TOKEN] : [TOKEN, `${BASE}/current`, UNIT_FILE, SNIPPET, opts.siteFile];
    const tx = transaction(targets, backup);
    try {
        if (opts.command === 'apply') {
            assert(opts.runtime, 'runtime_source_required');
            const manifest = JSON.parse(fs.readFileSync(path.join(opts.runtime, 'package.json'), 'utf8'));
            assert(manifest.name === '@deepseek-ai/dsh', 'not_dsh_runtime');
            const sourceFiles = runtimeFiles(opts.runtime);
            const gateway = fs.readFileSync(path.join(HERE, 'gateway.mjs'));
            const systemPath = opts.systemFile || path.resolve(HERE, '../../src/shared/src/main/resources/com/linguareader/shared/ai/reading-explanation-system.txt');
            const system = fs.readFileSync(systemPath);
            const hash = createHash('sha256').update(gateway).update(system).update(fs.readFileSync(fileURLToPath(import.meta.url)));
            for (const file of sourceFiles) hash.update(file.relative).update(fs.readFileSync(file.source));
            const release = `${BASE}/releases/${hash.digest('hex').slice(0, 24)}`;
            const launch = '#!/bin/sh\nset -eu\nunset TASK_API_TOKEN SSH_AUTH_SOCK SSH_AGENT_PID NODE_OPTIONS NODE_PATH LD_PRELOAD LD_LIBRARY_PATH\nexport HOME=/var/lib/linguareader-reading\nexport DSH_HOME=/var/lib/linguareader-reading/home\nexport DSH_TELEMETRY_DISABLED=1\nexport DSH_READING_GATEWAY_PORT=25201\nexport DSH_READING_GATEWAY_TOKEN_FILE=/run/linguareader-reading/token\nexport DSH_READING_GATEWAY_SYSTEM_FILE=/opt/linguareader-reading/current/reading-system.txt\nexec /usr/bin/node /opt/linguareader-reading/current/runtime/lib/bin.js --profile headless --patch /opt/linguareader-reading/current/gateway.patch.yml\n';
            const patch = '- id: headless-startup\n  disabled: true\n- id: headless-runner\n  disabled: true\n- insert:\n    - id: linguareader-reading\n      name: /opt/linguareader-reading/current/gateway.mjs\n';
            stage = 'stage_runtime';
            ensureDirectory(BASE, 0o755);
            ensureDirectory(`${BASE}/releases`, 0o755);
            if (!fs.existsSync(release)) {
                const temporary = fs.mkdtempSync(`${BASE}/releases/.staging-`);
                fs.chmodSync(temporary, 0o755);
                for (const file of sourceFiles) {
                    const target = path.join(temporary, 'runtime', file.relative);
                    ensureDirectory(path.dirname(target), 0o755);
                    fs.copyFileSync(file.source, target); fs.chmodSync(target, file.executable ? 0o755 : 0o644);
                }
                atomicWrite(path.join(temporary, 'gateway.mjs'), gateway);
                atomicWrite(path.join(temporary, 'reading-system.txt'), system);
                atomicWrite(path.join(temporary, 'gateway.patch.yml'), patch);
                atomicWrite(path.join(temporary, 'launch.sh'), launch, 0o755);
                fs.renameSync(temporary, release);
            } else {
                rootFile(path.join(release, 'launch.sh'));
                rootFile(path.join(release, 'gateway.mjs'));
                rootFile(path.join(release, 'reading-system.txt'));
                for (const file of runtimeFiles(path.join(release, 'runtime'))) rootFile(file.source);
            }
            const unit = renderUnit(opts.envFile);
            const snippet = fs.readFileSync(path.join(HERE, 'reading-gateway.nginx.conf'));
            const site = patchSite(fs.readFileSync(opts.siteFile, 'utf8'), opts);
            const previousRelease = fs.lstatSync(`${BASE}/current`, { throwIfNoEntry: false })?.isSymbolicLink() ? fs.readlinkSync(`${BASE}/current`) : undefined;
            const same = (file, value) => fs.existsSync(file) && fs.readFileSync(file).equals(Buffer.from(value));
            const changed = previousRelease !== release || !same(UNIT_FILE, unit) || !same(SNIPPET, snippet) || !same(opts.siteFile, site) || !fs.existsSync(TOKEN);
            if (!changed && wasActive && wasEnabled) {
                await probe(TOKEN, opts, false); await probe(TOKEN, opts, true);
                console.log('OK already deployed; no service restart or nginx reload'); return;
            }
            stage = 'install_configuration';
            if (!fs.existsSync(TOKEN)) atomicWrite(TOKEN, randomBytes(32).toString('hex') + '\n', 0o600);
            rootFile(TOKEN, true);
            atomicLink(`${BASE}/current`, release);
            ensureDirectory(path.dirname(SNIPPET), 0o755);
            atomicWrite(UNIT_FILE, unit); atomicWrite(SNIPPET, snippet); atomicWrite(opts.siteFile, site);
            run('nginx', ['-t']);
            systemdTouched = true;
            run('systemctl', ['daemon-reload']);
            run('systemctl', ['enable', UNIT]);
        } else {
            stage = 'rotate_reading_token';
            rootFile(TOKEN, true);
            atomicWrite(TOKEN, randomBytes(32).toString('hex') + '\n', 0o600);
            systemdTouched = true;
        }
        stage = 'start_reading_service';
        run('systemctl', ['restart', UNIT]);
        await waitForLocal(opts);
        if (opts.command === 'apply') { stage = 'reload_nginx'; reloadNeeded = true; run('nginx', ['-s', 'reload']); }
        stage = 'verify_tls';
        if (opts.command === 'apply') await waitForTls(remaining => probe(TOKEN, opts, true, remaining));
        else await probe(TOKEN, opts, true);
        console.log(`OK ${opts.command}; token not displayed; backup=${backup}`);
    } catch (error) {
        const restored = rollbackDeployment(tx, { systemdTouched, wasActive, wasEnabled, reloadNeeded });
        console.error(`FAILED stage=${stage} category=${error?.deployCode || 'operation_failed'} ${probeDiagnostic(error)} rollback=${restored ? 'restored' : 'NEEDS_OPERATOR'} backup=${backup}`);
        process.exitCode = 1;
    }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
    main(process.argv.slice(2)).catch(error => { console.error(`FAILED ${error?.deployCode || 'preflight_failed'}`); process.exitCode = 1; });
}
