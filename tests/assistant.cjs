const { readFileSync } = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const el = { addEventListener() {} };
const env = { document: { querySelector: () => el, addEventListener() {} }, console, assert };
const files = ['ledger', 'ui', 'pages', 'motion', 'assistant'];
const src = files
  .map((f) => readFileSync(path.join(__dirname, '../app/src/main/assets/' + f + '.js'), 'utf8'))
  .join('\n');
vm.runInNewContext(src + '\n(' + test.toString() + ')()', env);
function test() {
  book = initial(false);
  book.budget = 100;
  const today = '2026-12-26';
  const add = (title, date, amount, category = 'drink', type = 'expense') =>
    insert({
      title,
      time: date + 'T12:12',
      amount,
      currency: 'CNY',
      category,
      type,
      accountId: 'ali',
      note: 'secret-test-only',
      tradeNo: 'order-private',
    });
  add('咖啡', '2026-11-15', 18);
  add('咖啡', '2026-12-25', 12);
  add('美团外卖', '2026-12-26', 32.2, 'food');
  add('工资', '2026-12-22', 2000, 'salary', 'income');
  add('地铁', '2026-12-14', 2, 'transport');
  book.debts.push({ title: '车贷', date: '2027-01-02', balance: 1320 });
  book.subs.push({
    title: '视频会员',
    date: '2026-12-30',
    category: 'digital',
    currency: 'CNY',
    amount: 5000,
    period: 'monthly',
    anchor: 30,
    accountId: 'ali',
  });
  const ask = (q) => askLedger(q, today).text;
  const expected = ['46.20', '53.80', '餐饮', '32.20', '1,320.00', '视频会员', '视频会员', '少一次'];
  starters.forEach((q, i) => assert.ok(ask(q).includes(expected[i]), q + ' ' + ask(q)));
  assert.match(ask('上个月咖啡花了多少'), /18.00/);
  assert.match(ask('这周外卖'), /32.20/);
  assert.match(ask('这周餐饮'), /32.20/);
  assert.match(ask('昨天咖啡'), /12.00/);
  assert.match(ask('上周地铁'), /2.00/);
  assert.match(ask('这个月收入'), /2,000.00/);
  assert.equal(askLedger('这个月花了多少？', today).items.length, 4);
  assert.equal(queryRange('上个月', '2026-01-08')[0], '2025-12-01');
  assert.equal(queryRange('这周外卖', today)[0], '2026-12-21');
  const sent = JSON.stringify(onlineContext('本月支出', askLedger('本月支出', today), []));
  assert.ok(!sent.includes('secret-test-only') && !sent.includes('order-private'));
  book.hide = true;
  assert.match(ask('今天花了多少？'), /已隐藏/);
  rail = { marks: [-10, -3, 0, 2, 4, 9] };
  assert.equal(nearest(3.8), 4);
  assert.equal(nearest(-7), -10);
  assert.equal(nearest(20), 9);
  console.log(
    'Assistant shortcuts, text queries, calendar boundaries, privacy and day snapping passed.',
  );
}
