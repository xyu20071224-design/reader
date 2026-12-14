const fs = require('fs');
const vm = require('vm');
const assert = require('assert');
const productionHandlers = fs.readFileSync(process.argv[2], 'utf8');

function session() {
  const handlers = {};
  const calls = [];
  let selected = false;
  let now = 0;
  let text = true;
  let han = null;
  const scroller = { scrollTop: 10, scrollHeight: 1000, clientHeight: 500 };
  const context = {
    window: { innerWidth: 400, getSelection: () => ({
      isCollapsed: !selected, rangeCount: selected ? 1 : 0,
      getRangeAt: () => ({ commonAncestorContainer: {} })
    }), lrTurn: direction => calls.push(['turn', direction]) },
    document: {
      addEventListener: (type, callback) => { handlers[type] = callback; },
      getElementById: id => id === 'lingua-reader-content' ? { contains: () => true } : scroller
    },
    Date: { now: () => now },
    Math, Number,
    dragScrollActive: false, lastScrollY: 0, scrollMode: false,
    scrollRatio: 0, page: 0, pageCount: 2, tapEdgesToTurn: true,
    textAtPoint: () => text ? ({ word: 'word', sentence: 'word sentence', paragraph: 'paragraph', sentenceOffset: 0, x: 10, y: 10 }) : null,
    hanPassageAtPoint: () => han,
    currentScrollRatio: () => .1, pageFromRatio: () => 0,
    noteUserTakeover() {}, updateEndHint() {},
    enterScrollMode: () => calls.push(['scroll']),
    ReaderBridge: {
      onWord: () => calls.push(['word']),
      onToolbarRequested: () => calls.push(['toolbar']),
      onScrollProgress: () => calls.push(['progress']),
      onChapterRequested: () => calls.push(['chapter']),
      onSentenceTapped: () => calls.push(['sentence']),
      onExplainPassage: (text, block, start, end) => calls.push(['explain', text, block, start, end])
    }
  };
  vm.runInNewContext(productionHandlers, context);
  return {
    calls, context,
    select: value => { selected = value; },
    text: value => { text = value; },
    han: value => { han = value; },
    event(type, x, y, time, options = {}) {
      now = time;
      const event = { clientX: x, clientY: y, pointerType: 'touch', button: 0, isPrimary: true,
        target: { closest: () => null }, prevented: false,
        preventDefault() { this.prevented = true; }, ...options };
      handlers[type](event);
      return event;
    }
  };
}

let s = session();
s.select(true);
s.event('pointerdown', 200, 100, 0);
assert.strictEqual(s.event('pointermove', 100, 100, 80).prevented, false);
assert.strictEqual(s.event('pointerup', 80, 100, 100).prevented, false);
assert.deepStrictEqual(s.calls, [], 'Selection handles must not turn pages or open lookup');

s = session();
s.event('pointerdown', 200, 100, 0);
s.select(true);
assert.strictEqual(s.event('pointermove', 200, 170, 550).prevented, false);
s.event('pointerup', 200, 180, 600);
assert.deepStrictEqual(s.calls, [], 'A newly created long-press range must beat slow scrolling');

s = session();
s.event('pointerdown', 200, 100, 0, { pointerType: 'mouse', button: 2 });
s.event('pointerup', 200, 100, 30, { pointerType: 'mouse', button: 2 });
assert.deepStrictEqual(s.calls, [], 'Right-click must preserve the native context menu');

s = session();
s.event('pointerdown', 200, 100, 0, { isPrimary: false });
s.event('pointerup', 200, 100, 30, { isPrimary: false });
assert.deepStrictEqual(s.calls, [], 'Secondary pointers must not open a lookup');

s = session();
s.event('pointerdown', 200, 100, 0, { pointerType: 'mouse' });
assert.strictEqual(s.event('pointermove', 100, 100, 100, { pointerType: 'mouse' }).prevented, false);
s.event('pointerup', 80, 100, 150, { pointerType: 'mouse' });
assert.deepStrictEqual(s.calls, [], 'Desktop text dragging must remain native selection');

s = session();
s.event('pointerdown', 200, 100, 0);
s.event('pointerup', 80, 100, 150);
assert.deepStrictEqual(s.calls, [['turn', 1]], 'A regular touch swipe must still turn the page');

s = session();
s.event('pointerdown', 200, 100, 0);
s.event('pointerup', 200, 100, 100);
assert.deepStrictEqual(s.calls, [['word']], 'A regular word tap must still open lookup');

s = session();
s.event('pointerdown', 200, 100, 0);
s.event('pointermove', 200, 140, 550);
assert.deepStrictEqual(s.calls, [['scroll']], 'A slow touch drag without a selection must still scroll');
s.select(true);
assert.strictEqual(s.event('pointermove', 200, 180, 600).prevented, false);
s.event('pointerup', 200, 200, 650);
assert.deepStrictEqual(s.calls, [['scroll']], 'An emerging selection must stop an already claimed drag');

s = session();
s.text(false);
s.han({ text: '魏其侯', block: 2, start: 4, end: 7 });
s.event('pointerdown', 100, 100, 0);
assert.strictEqual(s.event('pointerup', 100, 100, 80).prevented, true);
assert.deepStrictEqual(s.calls, [['explain', '魏其侯', 2, 4, 7]],
  'A Han character tap must open the passage explanation bridge');

s = session();
s.text(false);
s.event('pointerdown', 100, 100, 0);
s.event('pointerup', 100, 100, 80);
assert.deepStrictEqual(s.calls, [['toolbar']],
  'A non-text tap must still toggle the toolbar');
console.log('SELECTION_GESTURES_OK 10 scenarios');
