const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const code = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/ledger.js'), 'utf8');
vm.runInNewContext(code + '\n(' + check.toString() + ')()', { assert, console });
function check() {
  const eq = assert.equal;
  book = initial(false);
  eq(validBook(book), true);
  eq(validBook(initial(true)), true);
  eq(book.txns.length, 0);
  const t = {
    type: 'expense',
    category: 'food',
    accountId: 'ali',
    currency: 'CNY',
    amount: 13.99,
    time: now() + 'T12:00',
  };
  insert(t);
  eq(account('ali').balance, -13.99);
  eq(total(records(month(now()))), 13.99);
  insert({ ...t, id: null, type: 'income', category: 'salary', amount: 1000 });
  eq(account('ali').balance, 986.01);
  const tx = { ...t, id: null, type: 'transfer', to: 'wx', amount: 100 };
  insert(tx);
  eq(total(book.txns), 13.99);
  eq(account('ali').balance, 886.01);
  eq(account('wx').balance, 100);
  remove(tx);
  eq(account('ali').balance, 986.01);
  eq(account('wx').balance, 0);
  remove(t);
  eq(account('ali').balance, 1000);
  account('ali').track = false;
  let frozen = { ...t, id: null };
  insert(frozen);
  account('ali').track = true;
  remove(frozen);
  eq(account('ali').balance, 1000);
  const bill = {
    id: 'monthly',
    category: 'digital',
    title: '订阅',
    currency: 'USD',
    accountId: 'ali',
    amount: 124.99,
    period: 'monthly',
    date: '2028-01-31',
    anchor: 31,
  };
  book.subs.push(bill);
  let dates = schedule('2028-01-01', '2028-03-31');
  eq(dates.map((i) => i.date).join(','), '2028-01-31,2028-02-29,2028-03-31');
  eq(bill.date, '2028-01-31');
  eq(nextDate({ ...bill, date: '2027-01-31' }), '2027-02-28');
  eq(nextDate({ ...bill, period: 'week' }), '2028-02-07');
  eq(nextDate({ ...bill, period: 'year' }), '2029-01-31');
  eq(nextDate({ ...bill, period: 'quarter' }), '2028-04-30');
  settle(bill);
  eq(bill.date, '2028-02-29');
  eq(account('ali').balance, 165.69);
  book.rates.USD = 7.1;
  remove(book.txns[0]);
  eq(account('ali').balance, 1000);
  eq(bill.date, '2028-01-31');
  bill.paused = true;
  eq(schedule('2028-01-01', '2029-12-31').length, 0);
  eq(validBook(JSON.parse(JSON.stringify(book))), true);
  eq(validBook({ ...book, methods: [] }), false);
  eq(validBook({ ...book, txns: [...book.txns, ...book.txns] }), false);
  eq(validBook({ ...book, rates: { ...book.rates, USD: 0 } }), false);
  eq(validBook({ ...book, subs: [{ ...bill, anchor: 0 }] }), false);
  console.log('Ledger calculations, recurrence, reversals and import validation passed.');
}
