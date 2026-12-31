const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const scripts = ['ledger', 'nav_themes', 'forms', 'pages', 'automation', 'find'].map((name) =>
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

  // Cungen UI optimization regressions: prefs, weekly report, category budgets, insights, bank covers, dynamic nav themes
  book = initial(true);
  const prefs = ensurePrefs();
  assert.equal(prefs.themeMode, 'system');
  assert.equal(prefs.navTheme, 'glass');
  assert.equal(prefs.navPaused, false);
  assert.equal(prefs.privacyStyle, 'highlighter');
  // All 13 nav themes (default glass + 12 dynamic presets) & legacy migration
  const expectedNavThemes = [
    'glass', 'ink', 'orbit', 'train', 'jelly', 'flower', 'peak',
    'flame', 'leaf', 'bolt', 'lotus', 'fish', 'sunset',
  ];
  assert.deepEqual(NavThemes.VALID_KEYS, expectedNavThemes);
  for (const tk of expectedNavThemes) {
    book.prefs.navTheme = tk;
    assert.equal(ensurePrefs().navTheme, tk);
  }
  book.prefs.navTheme = 'meadow';
  assert.equal(ensurePrefs().navTheme, 'leaf');
  book.prefs.navTheme = 'frost';
  assert.equal(ensurePrefs().navTheme, 'peak');
  book.prefs.navTheme = 'wheat';
  assert.equal(ensurePrefs().navTheme, 'flame');
  book.prefs.navTheme = 'unknown_theme';
  assert.equal(ensurePrefs().navTheme, 'glass');
  book.prefs.navPaused = true;
  assert.equal(ensurePrefs().navPaused, true);
  book.prefs.navPaused = false;
  // Recurring bills Cungen upgrades: halfyear/days periods, recurring income, subHistory, autoSettleDueSubs
  const halfSub = { id: 'sub_hy', title: '域名', amount: 120, currency: 'CNY', period: 'halfyear', date: '2026-01-15', anchor: 15, accountId: 'ali', category: 'digital' };
  assert.equal(nextDate(halfSub), '2026-07-15');
  assert.equal(round(subMonthlyFactor(halfSub)), round(1 / 6));
  const daysSub = { id: 'sub_days', title: '滤芯', amount: 90, currency: 'CNY', period: 'days', intervalDays: 45, date: '2026-06-01', anchor: 1, accountId: 'ali', category: 'daily' };
  assert.equal(nextDate(daysSub), '2026-07-16');
  assert.equal(periodLabel(daysSub), '每 45 天');
  book = initial(false);
  const salarySub = { id: 'sub_sal', type: 'income', title: '工资', amount: 10000, currency: 'CNY', period: 'monthly', date: '2026-06-10', anchor: 10, accountId: 'ali', category: 'salary', remindDays: 1, startDate: '2026-06-10' };
  book.subs.push(salarySub);
  assert.equal(validBook(book), true);
  ensurePrefs().autoSettleSubs = true;
  const settledN = autoSettleDueSubs(false);
  assert.equal(settledN, 1);
  assert.equal(salarySub.date, '2026-07-10');
  assert.equal(book.txns[0].type, 'income');
  assert.equal(subHistory(salarySub).length, 1);
  book = initial(true);
  assert.equal(weekStartOf('2026-06-17', 1), '2026-06-15');
  assert.equal(weekEndOf('2026-06-17', 1), '2026-06-21');
  assert.equal(weekStartOf('2026-06-17', 0), '2026-06-14');
  const wkHtml0 = renderMoreDataBody('2026-06-15', 'week', 0);
  const wkHtml1 = renderMoreDataBody('2026-06-15', 'week', 1);
  assert.ok(wkHtml0.includes('本周每日'));
  assert.ok(wkHtml1.includes('本周累计'));
  book.weekBudget = 800;
  book.catBudgets = { food: 1200, shopping: 500 };
  // Budget overrun alert engine checks (week, category, month)
  const cleanBook = initial(false);
  book = cleanBook;
  book.budget = 500;
  book.weekBudget = 200;
  book.catBudgets = { food: 100 };
  const overTxn = { type: 'expense', category: 'food', accountId: 'ali', currency: 'CNY', amount: 600, time: now() + 'T12:00:00' };
  insert(overTxn);
  const alerts = evaluateBudgetAlerts(overTxn);
  assert.deepEqual(alerts.map((a) => a.scope), ['week', 'category', 'month']);
  book = initial(true);
  book.weekBudget = 800;
  book.catBudgets = { food: 1200, shopping: 500 };
  book.methods[0].kind = 'debit';
  book.methods[0].brand = 'unionpay';
  book.methods[0].last4 = '8826';
  book.methods[0].cover = 'data:image/jpeg;base64,/9j/4AAQSkZJRg==';
  book.methods[0].coverFit = 'cover';
  book.methods[0].coverPos = 'center';
  book.methods[0].inNetWorth = false;
  assert.equal(accountInNetWorth(book.methods[0]), false);
  assert.equal(validBook(book), true);
  assert.equal(validBook({ ...book, catBudgets: { food: -10 } }), false);
  assert.equal(validBook({ ...book, weekBudget: -1 }), false);
  assert.equal(validBook({ ...book, methods: [{ ...book.methods[0], cover: 'javascript:alert(1)' }] }), false);
  const ins = computeInsights('month', now());
  assert.ok(ins.some((x) => x.id.startsWith('dup-')));
  assert.ok(catAvgMonthly('food') > 0);
}
console.log('Amount search, category references, annual comparison, capture readiness and Cungen UI regressions passed.');
