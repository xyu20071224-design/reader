#!/usr/bin/env node
/** Node 24+, system tar. Offline, pinned-input StarDict -> LinguaReader pack. */
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {execFileSync} from 'node:child_process';
import {gunzipSync, deflateRawSync} from 'node:zlib';
import {DatabaseSync} from 'node:sqlite';

export const SOURCE_SHA256 = '910d8fc3bf054f7a36f5db134f0624619711e5b414ebf7de45a3c0e04e98232c';
export const PACK_ID = 'koreader-en-zh';
export const VERSION = '1.0.0';
const here = path.dirname(fileURLToPath(import.meta.url));
const hash = value => crypto.createHash('sha256').update(value).digest('hex');
const entities = {
    amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ',
    mdash: '—', ndash: '–', ldquo: '“', rdquo: '”',
    lsquo: '‘', rsquo: '’', hellip: '…'
};

export function plain(value) {
    return value.replace(/<[^>]*>/g, '').replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (all, key) => {
        if (key[0] === '#') {
            const hex = key[1].toLowerCase() === 'x';
            return String.fromCodePoint(parseInt(key.slice(hex ? 2 : 1), hex ? 16 : 10));
        }
        return entities[key] ?? all;
    }).replace(/(?<=\p{Script=Han})\+(?=\p{Script=Han})/gu, '').replace(/\s+/g, ' ').trim();
}

export function parseEntry(html) {
    const translations = [];
    const definitions = [];
    for (const section of html.matchAll(/<div(?:\s[^>]*)?>([\s\S]*?)<\/div>/g)) {
        const body = section[1];
        const pos = plain(/^<i>(.*?)<\/i>/.exec(body)?.[1] ?? '');
        for (const b of body.matchAll(/<b>([\s\S]*?)<\/b>/g)) {
            const text = plain(b[1]);
            if (/\p{Script=Han}/u.test(text)) translations.push(`${pos} ${text}`.trim());
        }
        for (const span of body.matchAll(/<span(?:\s[^>]*)?>([\s\S]*?)<\/span>/g)) {
            const text = plain(span[1]).replace(/^—\s*/, '');
            if (text && !/^\d+\.$/.test(text)) definitions.push(`${pos} ${text}`.trim());
        }
    }
    const first = /^<div[^>]*>(\/[^<]*\/)<\/div>/.exec(html)?.[1] ?? '';
    return {
        phonetic: plain(first),
        translation: [...new Set(translations)],
        definition: [...new Set(definitions)]
    };
}
function member(source, name) {
    return execFileSync('tar', ['-xOf', source, `en-zh/${name}`], {maxBuffer:128 * 1024 ** 2});
}
function crc32(buffer) {
    let crc = 0xffffffff;
    for (const b of buffer) {
        crc ^= b;
        for (let i = 0; i < 8; i++) {
            crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
        }
    }
    return (crc ^ 0xffffffff) >>> 0;
}
/** Fixed DOS timestamp, UTF-8 names, sorted payloads; no platform metadata. */
export function zipFiles(files) {
    const local = [];
    const central = [];
    let offset = 0;
    for (const [name, raw] of files) {
        const body = Buffer.isBuffer(raw) ? raw : Buffer.from(raw);
        const filename = Buffer.from(name);
        const compressed = deflateRawSync(body, {level: 9});
        const crc = crc32(body);
        const header = Buffer.alloc(30);
        header.writeUInt32LE(0x04034b50);
        header.writeUInt16LE(20, 4);
        header.writeUInt16LE(0x800, 6);
        header.writeUInt16LE(8, 8);
        header.writeUInt16LE(33, 12);
        header.writeUInt32LE(crc, 14);
        header.writeUInt32LE(compressed.length, 18);
        header.writeUInt32LE(body.length, 22);
        header.writeUInt16LE(filename.length, 26);
        local.push(header, filename, compressed);
        const entry = Buffer.alloc(46);
        entry.writeUInt32LE(0x02014b50);
        entry.writeUInt16LE(20, 4);
        entry.writeUInt16LE(20, 6);
        entry.writeUInt16LE(0x800, 8);
        entry.writeUInt16LE(8, 10);
        entry.writeUInt16LE(33, 14);
        entry.writeUInt32LE(crc, 16);
        entry.writeUInt32LE(compressed.length, 20);
        entry.writeUInt32LE(body.length, 24);
        entry.writeUInt16LE(filename.length, 28);
        entry.writeUInt32LE(offset, 42);
        central.push(entry, filename);
        offset += header.length + filename.length + compressed.length;
    }
    const directory = Buffer.concat(central);
    const end = Buffer.alloc(22);
    end.writeUInt32LE(0x06054b50);
    end.writeUInt16LE(files.length, 8);
    end.writeUInt16LE(files.length, 10);
    end.writeUInt32LE(directory.length, 12);
    end.writeUInt32LE(offset, 16);
    return Buffer.concat([...local, directory, end]);
}
export function build({source, out}) {
    if (hash(fs.readFileSync(source)) !== SOURCE_SHA256) throw new Error('Source ZIP SHA-256 differs from pinned 2026-09-11 release');
    if (fs.existsSync(out)) throw new Error('Output exists; choose a new output path');
    fs.mkdirSync(path.dirname(path.resolve(out)), {recursive:true});
    const database = out.replace(/\.lrpack$/, '') + '.sqlite';
    if (fs.existsSync(database)) throw new Error('SQLite output exists; choose a new output path');
    const idx = member(source, 'en-zh.idx');
    const dict = gunzipSync(member(source, 'en-zh.dict.dz'));
    const syn = member(source, 'en-zh.syn');
    const rows = [];
    const entries = new Map();
    let offset = 0;
    while (offset < idx.length) {
        const end = idx.indexOf(0, offset);
        if (end < 0 || end + 9 > idx.length) throw new Error('Truncated StarDict index');
        const original = idx.toString('utf8', offset, end);
        const word = original.toLowerCase();
        const start = idx.readUInt32BE(end + 1);
        const bytes = idx.readUInt32BE(end + 5);
        if (start + bytes > dict.length) throw new Error('Out-of-bounds dictionary entry');
        const parsed = parseEntry(dict.toString('utf8', start, start + bytes));
        rows.push(word);
        if (parsed.translation.length) {
            const prior = entries.get(word);
            if (prior) {
                prior.translation.push(...parsed.translation);
                prior.definition.push(...parsed.definition);
                if (!prior.phonetic) prior.phonetic = parsed.phonetic;
            } else {
                entries.set(word, parsed);
            }
        }
        offset = end + 9;
    }
    const db=new DatabaseSync(database);
    db.exec(`PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF; PRAGMA page_size=4096;
        CREATE TABLE entries(word TEXT PRIMARY KEY COLLATE NOCASE,phonetic TEXT NOT NULL DEFAULT '',translation TEXT NOT NULL DEFAULT '',definition TEXT NOT NULL DEFAULT '') WITHOUT ROWID;
        CREATE TABLE forms(form TEXT NOT NULL COLLATE NOCASE,lemma TEXT NOT NULL COLLATE NOCASE,PRIMARY KEY(form,lemma)) WITHOUT ROWID; BEGIN;`);
    const insert = db.prepare('INSERT INTO entries VALUES(?,?,?,?)');
    for (const [word, entry] of [...entries].sort(([a], [b]) => a < b ? -1 : a > b ? 1 : 0)) {
        insert.run(word, entry.phonetic, [...new Set(entry.translation)].join('\n'), [...new Set(entry.definition)].join('\n'));
    }
    const formInsert = db.prepare('INSERT OR IGNORE INTO forms VALUES(?,?)');
    let sourceForms = 0;
    offset = 0;
    while (offset < syn.length) {
        const end = syn.indexOf(0, offset);
        if (end < 0 || end + 5 > syn.length) throw new Error('Truncated StarDict synonym index');
        const form = syn.toString('utf8', offset, end).toLowerCase();
        const target = syn.readUInt32BE(end + 1);
        const lemma = rows[target];
        if (lemma === undefined) throw new Error('Invalid StarDict synonym target');
        if (entries.has(lemma)) formInsert.run(form, lemma);
        sourceForms++;
        offset = end + 5;
    }
    db.exec('COMMIT; VACUUM;');
    const stats = {
        sourceEntries: rows.length,
        sourceSynonyms: sourceForms,
        entries: db.prepare('SELECT count(*) AS n FROM entries').get().n,
        forms: db.prepare('SELECT count(*) AS n FROM forms').get().n,
        integrity: db.prepare('PRAGMA integrity_check').get().integrity_check
    };
    db.close();
    if(stats.integrity!=='ok')throw new Error('SQLite integrity_check failed');
    const notice=`LinguaReader adaptation of koreader-dicts English → Chinese\nPack: ${PACK_ID} ${VERSION}\nSource release: 2026-09-11\nSource: https://danielgregorini.github.io/koreader-dicts/en/en-zh/\nProject: https://github.com/DanielGregorini/koreader-dicts\nSource ZIP SHA-256: ${SOURCE_SHA256}\n\nCredits: DanielGregorini / koreader-dicts; Chinese Open Wordnet via Open Multilingual Wordnet 1.4; Princeton University WordNet 3.0 (Copyright 2006 Princeton University); English Wiktionary contributors via kaikki.org / wiktextract. Not affiliated with KOReader.\n\nThis adaptation is distributed under CC-BY-SA-4.0. The source-specific WordNet terms continue to apply. See upstream/ATTRIBUTION.txt, upstream/LICENSE.txt, licenses/CC-BY-SA-4.0.txt and licenses/WordNet-3.0.txt.\n\nChanges: StarDict HTML converted into LinguaReader entries/forms SQLite. Only entries with a Han-script Chinese translation in a bold sense are retained; English-only entries are omitted. Part-of-speech labels and translation order are retained. HTML/entities are decoded and Open Wordnet '+' segmentation markers removed. English definitions are retained separately. Case-insensitive headwords are merged without losing their translated senses. The original .syn inflection index is mapped to retained headwords, without inventing heuristic forms. No per-word overrides or benchmark-driven additions are used.\n\nBuild offline with Node 24+ and tar:\nnode scripts/build_koreader_dictionary.mjs --source SOURCE.zip --out koreader-en-zh-1.0.0.lrpack\nThe input SHA-256 is pinned. SQLite and ZIP generation are deterministic for the same Node/SQLite/zlib versions; archive timestamps are fixed to 1980-01-01.\n\nCounts: ${JSON.stringify(stats)}\n`;
    const files=new Map([
        ['dictionary/koreader-en-zh.sqlite',fs.readFileSync(database)],
        ['NOTICE.txt',Buffer.from(notice)],
        ['upstream/ATTRIBUTION.txt',member(source,'ATTRIBUTION')],
        ['upstream/LICENSE.txt',member(source,'LICENSE')],
        ['upstream/README.txt',member(source,'README.txt')],
        ['upstream/en-zh.ifo',member(source,'en-zh.ifo')],
        ['licenses/CC-BY-SA-4.0.txt',fs.readFileSync(path.join(here,'dictionary-licenses/CC-BY-SA-4.0.txt'))],
        ['licenses/WordNet-3.0.txt',fs.readFileSync(path.join(here,'dictionary-licenses/WordNet-3.0.txt'))]
    ]);
    const manifest={packId:PACK_ID,type:'dictionary',version:VERSION,nameZh:'KOReader Dicts 英汉词典',nameEn:'KOReader Dicts English–Chinese',schemaVersion:1,minAppVersion:1,
        files:[...files].map(([p,b])=>({path:p,bytes:b.length,sha256:hash(b)})),
        dictionary:{entryFile:'dictionary/koreader-en-zh.sqlite',source:'koreader-dicts (2026-09-11); Chinese Open Wordnet / Princeton WordNet 3.0 / English Wiktionary',license:'CC-BY-SA-4.0; WordNet-3.0',sourceUrl:'https://danielgregorini.github.io/koreader-dicts/en/en-zh/',licenseFile:'NOTICE.txt'},
        descriptionZh:'含中文释义的开源英汉词典，保留原包词形索引。许可及署名见包内 NOTICE.txt。',descriptionEn:'Chinese translations with the upstream inflection index. Attribution and licenses: NOTICE.txt.',licenseFiles:['NOTICE.txt','upstream/ATTRIBUTION.txt','upstream/LICENSE.txt','licenses/CC-BY-SA-4.0.txt','licenses/WordNet-3.0.txt']};
    const body = zipFiles([
        ['manifest.json', JSON.stringify(manifest, null, 2) + '\n'],
        ...[...files].sort(([a], [b]) => a < b ? -1 : 1)
    ]);
    fs.writeFileSync(out, body, {flag: 'wx'});
    const receipt = {
        packId: PACK_ID,
        version: VERSION,
        file: path.resolve(out),
        bytes: body.length,
        sha256: hash(body),
        database: path.resolve(database),
        databaseSha256: hash(fs.readFileSync(database)),
        stats,
        runtime: {node: process.version, sqlite: process.versions.sqlite, zlib: process.versions.zlib},
        sourceSha256: SOURCE_SHA256
    };
    fs.writeFileSync(out+'.receipt.json',JSON.stringify(receipt,null,2)+'\n',{flag:'wx'});
    return receipt;
}
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    try {
        const args = process.argv.slice(2);
        const options = {};
        for (let i = 0; i < args.length; i += 2) {
            if (!['--source', '--out'].includes(args[i]) || !args[i + 1] || options[args[i].slice(2)]) {
                throw new Error('Expected --source SOURCE.zip --out OUTPUT.lrpack');
            }
            options[args[i].slice(2)] = args[i + 1];
        }
        if (!options.source || !options.out) throw new Error('Expected --source SOURCE.zip --out OUTPUT.lrpack');
        console.log(JSON.stringify(build(options), null, 2));
    } catch (error) {
        console.error(error);
        process.exitCode = 1;
    }
}
