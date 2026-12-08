import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { patchSite, renderUnit, transaction, runtimeFiles, nginxTokens, rollbackDeployment, tlsProbeOptions, parseOptions,
    parseProbeResponse, probeTransportFailure, probeDiagnostic, waitForTls } from './deploy.mjs';

const tlsSite = `# unrelated task service must remain byte-identical outside insertion
server {
    listen 8080;
    server_name packs.example.test;
    return 301 https://$host$request_uri;
}
server {
    listen 25447 ssl;
    listen [::]:25447 ssl;
    server_name packs.example.test;
    ssl_certificate /existing/fullchain.pem;
    ssl_certificate_key /existing/privkey.pem;
    location /existing-task/ { proxy_pass http://127.0.0.1:9000; }
    location /packs/ { root /srv/packs; }
}
`;
const opts = { tlsName: 'packs.example.test', tlsPort: 25447 };
const own = t => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'reading-deploy-offline-'));
    t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
    return dir;
};

test('site patch targets only existing named TLS server and is idempotent', () => {
    const patched = patchSite(tlsSite, opts);
    assert.equal(patchSite(patched, opts), patched);
    const stripped = patched.replace(/^    # BEGIN LINGUAREADER READING GATEWAY\n[\s\S]*?^    # END LINGUAREADER READING GATEWAY\n/m, '');
    assert.equal(stripped, tlsSite);
    assert.equal((patched.match(/include \/etc\/nginx\/snippets\/linguareader-reading.conf/g) || []).length, 1);
    assert.ok(patched.includes('location /existing-task/ { proxy_pass http://127.0.0.1:9000; }'));
});

test('Nginx parser ignores comments/quoted braces and refuses ambiguous/missing/colliding targets', () => {
    assert.ok(nginxTokens('server { set $v "{#}"; # }\n }').some(t => t.value === '{#}'));
    assert.throws(() => patchSite(tlsSite + tlsSite, opts), /tls_server_not_unique/);
    assert.throws(() => patchSite(tlsSite, { ...opts, tlsName: 'wrong.example' }), /tls_server_not_unique/);
    assert.throws(() => patchSite(tlsSite.replace('location /packs/', 'location = /reading-ai/v1/models'), opts), /route_already_defined/);
    assert.throws(() => patchSite(tlsSite, { ...opts, tlsName: 'bad; inject' }), /invalid_tls_name/);
});

test('scoped npm runtime is accepted without weakening other deployment path checks', () => {
    const runtime = '/home/ubuntu/.npm-global/lib/node_modules/@deepseek-ai/dsh';
    const argv = ['apply', '--tls-name', 'packs.example.test', '--runtime-source', runtime];
    assert.equal(parseOptions(argv).runtime, runtime);
    for (const invalid of ['relative/@deepseek-ai/dsh', `${runtime}/../other`, `${runtime} with space`, `${runtime};id`, `${runtime}$(id)`])
        assert.throws(() => parseOptions(['apply', '--tls-name', 'packs.example.test', '--runtime-source', invalid]), /invalid_path/);
    for (const option of ['--system-file', '--env-file', '--site-file', '--tls-ca-file'])
        assert.throws(() => parseOptions([...argv, option, '/etc/@scope/config']), /invalid_path/);
});

test('unit uses a separate DynamicUser, systemd credential and task secret exclusion', () => {
    const unit = renderUnit('/etc/dsh-task-api.env');
    assert.ok(unit.includes('DynamicUser=yes'));
    assert.ok(unit.includes('LoadCredential=reading-gateway-token:/etc/linguareader-reading/token'));
    assert.ok(unit.includes('RuntimeDirectoryMode=0700'));
    assert.ok(unit.includes('ExecStartPre=/usr/bin/install -m 0400 ${CREDENTIALS_DIRECTORY}/reading-gateway-token /run/linguareader-reading/token'));
    assert.match(unit, /UnsetEnvironment=TASK_API_TOKEN/);
    assert.ok(unit.includes('ProtectHome=yes'));
    assert.ok(!unit.includes('@ENV_FILE@'));
    assert.throws(() => renderUnit('/etc/has space.env'), /invalid_env_file/);
});

test('Nginx exposes exactly two exact routes, keeps authorization private and uses 255s', () => {
    const snippet = fs.readFileSync(new URL('./reading-gateway.nginx.conf', import.meta.url), 'utf8');
    assert.deepEqual([...snippet.matchAll(/^location = (\S+) /gm)].map(m => m[1]), ['/reading-ai/v1/models', '/reading-ai/v1/chat/completions']);
    assert.ok(snippet.includes('proxy_pass http://127.0.0.1:25201/v1/models;'));
    assert.ok(snippet.includes('proxy_pass http://127.0.0.1:25201/v1/chat/completions;'));
    assert.equal((snippet.match(/proxy_read_timeout 255s;/g) || []).length, 2);
    assert.equal((snippet.match(/proxy_send_timeout 255s;/g) || []).length, 2);
    assert.equal((snippet.match(/proxy_pass_request_headers off;/g) || []).length, 2);
    assert.equal((snippet.match(/access_log off;/g) || []).length, 2);
    assert.ok(!snippet.includes('TASK_API_TOKEN'));
});

test('transaction restores replaced files and removes new files after a failed deployment', t => {
    const dir = own(t);
    const existing = path.join(dir, 'existing');
    const created = path.join(dir, 'created');
    fs.writeFileSync(existing, 'original');
    const tx = transaction([existing, created], path.join(dir, 'backups'));
    fs.writeFileSync(existing, 'changed'); fs.writeFileSync(created, 'new');
    assert.equal(tx.rollback(), true);
    assert.equal(fs.readFileSync(existing, 'utf8'), 'original');
    assert.equal(fs.existsSync(created), false);
});

test('runtime copy inventory includes dependency files but never provider dotenv', t => {
    const dir = own(t);
    fs.mkdirSync(path.join(dir, 'lib')); fs.mkdirSync(path.join(dir, 'node_modules', 'dependency'), { recursive: true });
    fs.writeFileSync(path.join(dir, 'lib', 'bin.js'), 'entry');
    fs.writeFileSync(path.join(dir, 'node_modules', 'dependency', 'index.js'), 'dependency');
    fs.writeFileSync(path.join(dir, '.env'), 'DO_NOT_COPY');
    const files = runtimeFiles(dir);
    assert.equal(files.length, 2);
    assert.ok(files.some(file => file.relative === path.join('node_modules', 'dependency', 'index.js')));
    assert.ok(!files.some(file => file.relative.includes('.env')));
});

test('deployment module import and syntax checks have no system side effects', () => {
    assert.equal(typeof patchSite, 'function');
    const script = fs.readFileSync(new URL('./deploy.mjs', import.meta.url), 'utf8');
    assert.ok(script.includes("process.platform === 'linux' && process.getuid?.() === 0"));
    assert.ok(!script.includes("['restart', 'dsh-task-api"));
    assert.ok(!script.includes('console.log(token)'));
    assert.ok(script.includes("run('nginx', ['-s', 'reload'])"));
});

test('first-install rollback stops/disables new service before removing its absent original unit', () => {
    const actions = [];
    const restored = rollbackDeployment({ rollback: () => { actions.push('restore files'); return true; } },
        { systemdTouched: true, wasActive: false, wasEnabled: false, reloadNeeded: true },
        (command, args) => actions.push([command, ...args].join(' ')));
    assert.equal(restored, true);
    assert.deepEqual(actions, ['systemctl stop linguareader-reading.service', 'systemctl disable linguareader-reading.service',
        'restore files', 'systemctl daemon-reload', 'nginx -t', 'nginx -s reload']);
});

test('upgrade rollback restores only the previous reading service and reports recovery failures', () => {
    const actions = [];
    assert.equal(rollbackDeployment({ rollback: () => { actions.push('restore'); return true; } },
        { systemdTouched: true, wasActive: true, wasEnabled: true, reloadNeeded: false },
        (command, args) => actions.push([command, ...args].join(' '))), true);
    assert.deepEqual(actions, ['systemctl stop linguareader-reading.service', 'restore', 'systemctl daemon-reload',
        'systemctl enable linguareader-reading.service', 'systemctl start linguareader-reading.service']);
    assert.equal(rollbackDeployment({ rollback: () => false },
        { systemdTouched: false, reloadNeeded: false }, () => assert.fail()), false);
    assert.equal(rollbackDeployment({ rollback: () => true },
        { systemdTouched: false, reloadNeeded: true }, () => { throw Error('simulated reload failure'); }), false);
});

test('IPv4 TLS target verifies IP SAN without literal-IP SNI; DNS still uses SNI', () => {
    const ip = tlsProbeOptions('62.234.28.97');
    assert.equal(ip.servername, '');
    assert.equal(ip.checkServerIdentity('127.0.0.1', { subjectaltname: 'IP Address:62.234.28.97' }), undefined);
    assert.ok(ip.checkServerIdentity('127.0.0.1', { subjectaltname: 'IP Address:192.0.2.1' }) instanceof Error);
    const dns = tlsProbeOptions('reading.example.test');
    assert.equal(dns.servername, 'reading.example.test');
    assert.equal(dns.checkServerIdentity('127.0.0.1', { subjectaltname: 'DNS:reading.example.test' }), undefined);
});

test('IPv4 server_name can select the existing TLS server', () => {
    const site = tlsSite.replaceAll('packs.example.test', '62.234.28.97');
    assert.ok(patchSite(site, { tlsName: '62.234.28.97', tlsPort: 25447 }).includes('# BEGIN LINGUAREADER READING GATEWAY'));
});

test('post-reload TLS readiness retries old HTML 404 and temporary proxy statuses until ready', async () => {
    let time = 0;
    let calls = 0;
    const statuses = [404, 502, 503, 504];
    await waitForTls(async remaining => {
        assert.equal(remaining, 3000 - time);
        if (calls++ < statuses.length) parseProbeResponse(statuses[calls - 1], '<html>old worker or temporary proxy error</html>', '/reading-ai/v1/models');
    }, { timeoutMs: 3000, intervalMs: 500, now: () => time, sleep: async ms => { time += ms; } });
    assert.equal(calls, 5);
    assert.equal(time, 2000);
});

test('post-reload TLS readiness retries connection resets and timeouts but remains time bounded', async () => {
    for (const code of ['ECONNRESET', 'ECONNREFUSED', 'EPIPE', 'ETIMEDOUT']) {
        let time = 0;
        let calls = 0;
        const failure = probeTransportFailure({ code }, '/reading-ai/v1/models');
        await assert.rejects(waitForTls(async () => { calls++; throw failure; },
            { timeoutMs: 1200, intervalMs: 500, now: () => time, sleep: async ms => { time += ms; } }), error => error === failure);
        assert.equal(time, 1200);
        assert.equal(calls, 3);
    }
});

test('post-reload TLS readiness immediately rejects certificate, permissions and invalid success bodies', async () => {
    const failures = ['ERR_TLS_CERT_ALTNAME_INVALID', 'CERT_HAS_EXPIRED', 'DEPTH_ZERO_SELF_SIGNED_CERT', 'UNABLE_TO_VERIFY_LEAF_SIGNATURE', 'EPROTO']
        .map(code => probeTransportFailure({ code }, '/reading-ai/v1/models'));
    for (const status of [200, 400, 401, 403, 405, 500]) {
        try { parseProbeResponse(status, '<html>must not be printed</html>', '/reading-ai/v1/models'); }
        catch (error) { failures.push(error); }
    }
    // A valid JSON authorization failure is also permanent.
    failures.push(Object.assign(Error('probe_models'), { probeStatus: 401, probeRoute: '/reading-ai/v1/models' }));
    for (const failure of failures) {
        let calls = 0;
        await assert.rejects(waitForTls(async () => { calls++; throw failure; },
            { sleep: async () => assert.fail('permanent failures must not sleep') }), error => error === failure);
        assert.equal(calls, 1);
    }
    assert.equal(failures[0].deployCode, 'probe_tls_authentication');
});

test('probe diagnostics contain only allowlisted status and route, never body or transport messages', () => {
    let failure;
    try { parseProbeResponse(404, '<html>secret response body</html>', '/reading-ai/v1/models'); } catch (error) { failure = error; }
    assert.equal(probeDiagnostic(failure), 'http=404 route=/reading-ai/v1/models');
    assert.equal(probeDiagnostic({ probeStatus: 9999, probeRoute: 'secret arbitrary URL' }), 'http=none route=none');
    assert.equal(probeDiagnostic(probeTransportFailure({ code: 'ECONNRESET', message: 'secret transport message' }, '/reading-ai/v1/models')),
        'http=none route=/reading-ai/v1/models');
});
