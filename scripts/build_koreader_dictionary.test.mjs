import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {build, parseEntry, plain, zipFiles} from './build_koreader_dictionary.mjs';

test('translated sense keeps POS, decodes entities and removes OMW segmentation markers', () => {
    const parsed=parseEntry('<div style="color:#666666">/meɪk/</div><div><i>v.</i> <span>1.</span> <b>做出, 创作+的 &amp; &#x4f5c;</b><span>&mdash; create &quot;something&quot;</span><br/><span>2.</span><b>作, 做</b></div>');
    assert.equal(parsed.phonetic,'/meɪk/');
    assert.deepEqual(parsed.translation,['v. 做出, 创作的 & 作','v. 作, 做']);
    assert.deepEqual(parsed.definition,['v. create "something"']);
});
test('English-only entries have no fabricated Chinese translation', () => {
    const parsed=parseEntry('<div><i>n.</i><span>1.</span><span>a neighborhood</span></div>');
    assert.deepEqual(parsed.translation,[]);
    assert.deepEqual(parsed.definition,['n. a neighborhood']);
});
test('non-Chinese bold labels do not qualify an entry for an English-Chinese pack', () => {
    assert.deepEqual(parseEntry('<div><i>n.</i><b>noun</b></div>').translation,[]);
    assert.equal(plain('鄂溫人 /鄂温人 &rsquo; &#39;'),'鄂溫人 /鄂温人 ’ \'');
});
test('meaningful plus signs survive while Han-to-Han segmentation markers are removed', () => {
    assert.equal(plain('C++ Na+ 1+1 汉+字 平坦+的'), 'C++ Na+ 1+1 汉字 平坦的');
    const parsed = parseEntry('<div><i>n.</i><b>C++ 程序设计语言</b><span>a C++ language</span></div>');
    assert.deepEqual(parsed.translation, ['n. C++ 程序设计语言']);
    assert.deepEqual(parsed.definition, ['n. a C++ language']);
});
test('archive bytes are deterministic and contain fixed 1980 date', () => {
    const files=[['manifest.json','{}'],['NOTICE.txt','来源与许可']];
    const a=zipFiles(files), b=zipFiles(files);
    assert.deepEqual(a,b);
    assert.equal(a.readUInt32LE(0),0x04034b50);
    assert.equal(a.readUInt16LE(12),33);
});
test('unrecognized input fails before creating any output', () => {
    const directory=fs.mkdtempSync(path.join(os.tmpdir(),'lr-koreader-pin-'));
    try {
        const source=path.join(directory,'invalid.zip'), out=path.join(directory,'invalid.lrpack');
        fs.writeFileSync(source,'not the verified release');
        assert.throws(()=>build({source,out}),/SHA-256 differs/);
        assert.equal(fs.existsSync(out),false);
        assert.equal(fs.existsSync(out.replace('.lrpack','.sqlite')),false);
    } finally {fs.rmSync(directory,{recursive:true});}
});
