const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const scripts = ['ledger', 'forms', 'pages', 'automation', 'find'].map((name) =>
  fs.readFileSync(path.join(__dirname, '../app/src/main/assets', name + '.js'), 'utf8'));
class FixedDate extends Date {
  constructor(...args) { super(...(args.length ? args : ['2026-06-15T12:00:00'])); }
}
vm.runInNewContext(scripts.join('\n') + '\n(' + fixture.toString() + ')()', {
  Date: FixedDate, assert, esc: String, money: String, join: (xs, fn) => xs.map(fn).join(''),
});
function fixture() {
  assert.match(explainCaptureLog('23:23:54 [BILL_TIMING_MS 1256 183]'), /等待 1256 毫秒.*解析 183 毫秒/);
  assert.match(explainCaptureLog('23:23:54 [BILL_FRAME_MS 432]'), /账单详情事件到确认卡首帧 432 毫秒/);
  assert.match(explainCaptureLog('23:23:54 [BILL_NODE_MATCH]'), /账单页面字段已匹配/);
  assert.match(explainCaptureLog('23:23:54 [PACKET_FRAME_MS 543]'), /首帧 543 毫秒/);
  assert.match(explainCaptureLog('23:23:54 [PACKET_OCR_MISS]'), /已读到文字/);
  assert.equal(explainCaptureLog('23:23:54 [OTHER_TAG]'), '23:23:54 [OTHER_TAG]');
  book = initial(false);
  const packet = {title:'收到微信红包', amount:18.5, accountId:'wx', category:'gift'};
  for (const query of ['18.50', '18.5', '微信红包']) assert.ok(matchesSearch(packet, query));
  assert.ok(!matchesSearch(packet, '18.51'));
  assert.ok(matchesSearch({...packet, amount:88}, '88.00'));
  const cat = ensureCats();
  cat.expense.push('cat_demo');
  cat.custom.cat_demo = ['书店','tag','#ffffff'];
  cat.hidden.push('cat_demo');
  const quick = {id:'q', title:'书', amount:2, category:'cat_demo', accountId:'ali', currency:'CNY'};
  book.quick.push(quick);
  book.subs.push({...quick, id:'s', date:'2026-06-01', anchor:1, period:'monthly'});
  assert.ok(catSelect('cat_demo').includes('value="cat_demo" selected'));
  assert.equal(catUsageCount('cat_demo'), 2);
  assert.ok(validBook(book));
  delete cat.custom.cat_demo;
  assert.ok(!validBook(book));
  assert.equal(healBookCats(book), 2);
  assert.ok(validBook(book));
  assert.equal(book.quick[book.quick.length - 1].category, 'daily');
  assert.equal(book.subs[book.subs.length - 1].category, 'daily');
  book = initial(false);
  for (const y of [2025, 2026]) {
    for (let i = 1; i <= (y === 2026 ? 6 : 12); i++)
      insert({type:'expense', category:'food', accountId:'ali', currency:'CNY',
        amount:100, time:y+'-'+pad(i)+'-01T12:00:00'});
  }
  const html = renderMoreDataBody(now(), true, 1);
  assert.ok(!html.includes('最大降幅 7月'));
  assert.ok(html.includes('>0.0%</b>'));
  const cfg = {enabled:true, ready:true, wx:true, wxVersion:'', notify:true, listener:true};
  assert.equal(ready(cfg), false);
  assert.equal(ready({...cfg, wxVersion:'8', wxTrusted:true}), false);
  const listener = {...cfg, wxVersion:'8', wxTrusted:true, connected:true, ocr:true};
  assert.equal(ready(listener), true);
  assert.equal(captureStatus(listener), '仅通知可用');
  assert.equal(captureStatus({...listener, a11y:true}), '页面 OCR 可用');
  assert.equal(captureStatus({...listener, a11y:true, ocr:false, nodes:true}), '页面文字可用');
  assert.equal(captureStatus({...listener, enabled:false}), '已暂停');
  assert.equal(captureStatus({...listener, a11y:true, wxTrusted:false, ali:true, aliVersion:'12', aliTrusted:true}), '微信需确认版本');
  assert.equal(captureStatus({...listener, a11y:true, ali:true, aliVersion:'12', aliTrusted:false}), '支付宝需确认版本');
}
console.log('Amount search, category references, annual comparison and capture readiness passed.');
