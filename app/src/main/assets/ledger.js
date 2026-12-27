'use strict';
const pad = (n) => String(n).padStart(2, '0'),
  iso = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
  date = (s) => new Date(s.slice(0, 10) + 'T12:00:00'),
  now = () => iso(new Date()),
  month = (s) => s.slice(0, 7),
  day = (s) => +s.slice(8, 10),
  md = (s) => +s.slice(5, 7) + '月' + day(s) + '日',
  weekday = (s) => '周' + '日一二三四五六'[date(s).getDay()],
  shift = (s, n) => {
    let d = date(s);
    d.setDate(d.getDate() + n);
    return iso(d);
  },
  days = (s, t = now()) => Math.round((date(s) - date(t)) / 86400000),
  when = (s) => {
    let n = days(s);
    return n === 0
      ? '今天'
      : n === 1
        ? '明天'
        : n === -1
          ? '昨天'
          : Math.abs(n) + (n > 0 ? ' 天后' : ' 天前');
  },
  end = (s) => iso(new Date(+s.slice(0, 4), +s.slice(5, 7), 0)),
  move = (s, n, anchor = day(s)) => {
    let d = date(s);
    d.setDate(1);
    d.setMonth(d.getMonth() + n);
    d.setDate(Math.min(anchor, day(end(iso(d)))));
    return iso(d);
  },
  uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 8),
  round = (n) => Math.round((n + Number.EPSILON) * 100) / 100,
  sum = (a, fn) => a.reduce((t, x) => t + Math.round(fn(x) * 100), 0) / 100,
  symbols = {
    CNY: '¥',
    USD: '$',
    EUR: '€',
    GBP: '£',
    JPY: 'JP¥',
    HKD: 'HK$',
    TRY: '₺',
    TWD: 'NT$',
    KRW: '₩',
    SGD: 'S$',
    AUD: 'A$',
    CAD: 'C$',
  },
  categories = {
    food: ['餐饮', 'utensils', '#e87a30'],
    drink: ['咖啡饮品', 'coffee', '#aa7658'],
    transport: ['交通', 'bus', '#3a82df'],
    shopping: ['购物', 'shopping-bag', '#db4678'],
    daily: ['日用', 'shopping-basket', '#2cb680'],
    digital: ['数码', 'smartphone', '#6756d1'],
    telecom: ['通讯', 'phone', '#1f9dc5'],
    housing: ['居住', 'house', '#22a9ac'],
    health: ['医疗', 'cross', '#df5263'],
    fun: ['娱乐', 'film', '#985fd3'],
    learning: ['学习', 'book-open', '#5476b9'],
    sport: ['运动', 'dumbbell', '#378bb4'],
    social: ['社交', 'users', '#eb8364'],
    travel: ['旅行', 'plane', '#1badab'],
    salary: ['工资', 'briefcase', '#139c71'],
    bonus: ['奖金', 'gift', '#e4972d'],
    redpacket: ['红包', 'mail', '#ec5050'],
    refund: ['退款', 'undo-2', '#13a57c'],
    invest: ['理财', 'trending-up', '#e69734'],
    side: ['其他收入', 'coins', '#548fdf'],
    transfer: ['转账', 'arrow-left-right', '#4a6385'],
    repay: ['还款', 'credit-card', '#b25b56'],
  },
  catalog = [
    ['claude', 'Claude Max 5x', 124.99, '#dc714e'],
    ['openai', 'ChatGPT Plus', 19.99, '#239983'],
    ['googlegemini', 'Google AI Pro', 19.99, '#4874cf'],
    ['perplexity', 'Perplexity', 20, '#28363e'],
    ['github', 'GitHub Pro', 4, '#2a3040'],
    ['cloudflare', 'Workers Paid', 5, '#ff8324'],
    ['githubcopilot', 'Copilot Pro', 10, '#493983'],
    ['vercel', 'Vercel Pro', 20, '#32333c'],
    ['notion', 'Notion Plus', 12, '#424553'],
    ['figma', 'Figma', 16, '#9a60e5'],
    ['icloud', 'iCloud+ 2TB', 68, '#51b1f6', 'CNY'],
    ['spotify', 'Spotify Premium', 11.99, '#19ae60'],
    ['youtube', 'YouTube Premium', 13.99, '#ff2134'],
    ['netflix', 'Netflix', 17.99, '#ce1438'],
    ['telegram', 'Telegram Premium', 4.99, '#1fa9e5'],
    ['x', 'X 订阅', 19.4, '#202125', 'TRY'],
    ['bilibili', '哔哩哔哩', 25, '#e87596', 'CNY'],
    ['apple', 'Apple Music', 11, '#f05a67', 'CNY'],
  ],
  cardColors = ['#34479e', '#0ca46e', '#1981e1', '#262938', '#ba4051', '#8657bd', '#dd793e', '#edf0ff'],
  periods = { week: '每周', monthly: '每月', quarter: '每季', year: '每年' },
  nextDate = (s) =>
    s.period === 'week'
      ? shift(s.date, 7)
      : move(s.date, { monthly: 1, quarter: 3, year: 12 }[s.period], s.anchor || day(s.date)),
  accounts = [
    ['ali', '支付宝', 'alipay', 2, 1842.6],
    ['wx', '微信', 'wechat', 1, 1266],
    ['cash', '现金', 'banknote', 3, 650],
    ['plasma', 'Plasma 卡', 'circle-dollar-sign', 0, 69.05, 'USD'],
    ['app', '美国区', 'appstore', 7, -133.03, 'USD'],
    ['bank', '招商银行', 'landmark', 4, 12680],
  ],
  makeAccount = ([id, name, icon, color, balance, currency = 'CNY']) => ({
    id,
    name,
    icon,
    color,
    balance,
    currency,
    track: true,
  }),
  timeNow = () => new Date().toTimeString().slice(0, 8);
function initial(demo) {
  const d = {
    version: 3,
    format: 'ShiPiao/1',
    methods: accounts.slice(0, demo ? 6 : 3).map(makeAccount),
    txns: [],
    subs: [],
    debts: [],
    budget: demo ? 12000 : 0,
    rates: {
      CNY: 1,
      USD: 6.675,
      EUR: 7.6,
      GBP: 8.95,
      JPY: 0.046,
      HKD: 0.86,
      TRY: 0.131,
      TWD: 0.22,
      KRW: 0.005,
      SGD: 5.2,
      AUD: 4.4,
      CAD: 4.86,
    },
    quick: [
      ['咖啡', 18, 'drink'],
      ['矿泉水', 2, 'drink'],
      ['干脆面', 2, 'food'],
    ].map(([title, amount, category]) => ({ id: uid(), title, amount, category, accountId: 'ali' })),
    hide: false,
    dark: false,
    haptic: true,
    reminder: '',
  };
  if (!demo) {
    d.methods.forEach((m) => (m.balance = 0));
    return d;
  }
  const today = now();
  [0, 14, 2, 5, 10, 11, 4, 1, 15, 12, 16].forEach((k, i) => {
    let [icon, title, amount, , currency = 'USD'] = catalog[k],
      date = shift(today, 6 + i * 2);
    d.subs.push({
      id: uid(),
      icon,
      title,
      amount,
      currency,
      date,
      anchor: day(date),
      accountId: currency === 'CNY' ? 'bank' : i % 2 ? 'app' : 'plasma',
      period: 'monthly',
      category: 'digital',
    });
  });
  for (let k of [3, 7, 9]) {
    let [icon, title, amount] = catalog[k];
    const due = shift(today, k - 3 + 1);
    d.subs.push({
      id: uid(),
      icon,
      title,
      amount,
      currency: 'USD',
      date: due,
      anchor: day(due),
      accountId: 'app',
      period: 'monthly',
      category: 'digital',
    });
  }
  for (let j = 0; j < 6; j++) {
    const base = move(today, -j);
    const add = (title, amount, category, delta, accountId = 'ali', icon = '') => {
      let time = shift(base, -Math.min(delta, day(base) - 1)) + 'T' + pad(20 - (delta % 13)) + ':36';
      d.txns.push({
        id: uid(),
        time,
        createdAt: time,
        title,
        amount,
        category,
        accountId,
        icon,
        type: category === 'salary' ? 'income' : 'expense',
        currency: 'CNY',
      });
    };
    add('工资', 18600 - j * 350, 'salary', 24, 'bank');
    add('中国电信宽带卡', 102, 'telecom', 18, 'bank');
    add('X 订阅', 2.54, 'digital', 0, 'app', 'x');
    if (j === 0) {
      for (let [i, k] of [10, 4, 11, 2, 1, 12, 14, 5, 16].entries()) {
        let [ic, title, amount, , c = 'USD'] = catalog[k];
        if (day(base) > 2 + i * 2) {
          add(title, amount, 'digital', 2 + i * 2, c === 'USD' ? 'plasma' : 'ali', ic);
          Object.assign(d.txns[d.txns.length - 1], { currency: c, subId: 'history-' + k });
        }
      }
    }
    add('周末采购', 226 + j * 43, 'shopping', 4, 'wx');
    add('房租', j ? 3500 : 1350, 'housing', 20, 'bank');
    for (let i = 0; i < 13; i++)
      add(
        ['瑞幸咖啡', '地铁', '午餐'][i % 3],
        [18, 4, 26][i % 3] + j,
        ['drink', 'transport', 'food'][i % 3],
        i,
        i % 2 ? 'ali' : 'wx',
      );
  }
  d.debts.push({ id: uid(), title: '花呗', total: 2460, balance: 1640, date: shift(today, 10) });
  return d;
}
let book, demo;
const defaultCatKeys = (type) =>
    Object.keys(categories).slice(
      ...(type === 'income' ? [14, 20] : type === 'expense' ? [0, 14] : [20, 22]),
    ),
  hasCategory = (k) =>
    !!(
      (book && book.cats && book.cats.custom && Object.prototype.hasOwnProperty.call(book.cats.custom, k)) ||
      Object.prototype.hasOwnProperty.call(categories, k)
    ),
  account = (id) => book.methods.find((a) => a.id === id),
  category = (k) =>
    (book && book.cats && book.cats.custom && book.cats.custom[k]) ||
    categories[k] ||
    categories.daily,
  ensureCats = () => {
    if (!book.cats || typeof book.cats !== 'object') {
      book.cats = {
        expense: defaultCatKeys('expense'),
        income: defaultCatKeys('income'),
        hidden: [],
        custom: {},
      };
    }
    if (!Array.isArray(book.cats.expense)) book.cats.expense = defaultCatKeys('expense');
    if (!Array.isArray(book.cats.income)) book.cats.income = defaultCatKeys('income');
    if (!Array.isArray(book.cats.hidden)) book.cats.hidden = [];
    if (!book.cats.custom || typeof book.cats.custom !== 'object') book.cats.custom = {};
    for (const tp of ['expense', 'income']) {
      for (const dk of defaultCatKeys(tp)) {
        if (!book.cats[tp].includes(dk)) book.cats[tp].push(dk);
      }
    }
    return book.cats;
  },
  allCats = (type) => {
    if (type === 'transfer') return defaultCatKeys('transfer');
    const c = book && book.cats;
    if (!c || !Array.isArray(c[type])) return defaultCatKeys(type);
    const list = c[type].filter((k) => hasCategory(k));
    for (const dk of defaultCatKeys(type)) {
      if (!list.includes(dk)) list.push(dk);
    }
    return list;
  },
  visibleCats = (type) => {
    if (type === 'transfer') return defaultCatKeys('transfer');
    const hid = new Set((book && book.cats && Array.isArray(book.cats.hidden) ? book.cats.hidden : []));
    const list = allCats(type).filter((k) => !hid.has(k));
    return list.length ? list : defaultCatKeys(type).slice(0, 1);
  },
  hiddenCats = (type) => {
    if (type === 'transfer') return [];
    const hid = new Set((book && book.cats && Array.isArray(book.cats.hidden) ? book.cats.hidden : []));
    return allCats(type).filter((k) => hid.has(k));
  },
  catUsageCount = (key) =>
    book
      ? [book.txns, book.quick, book.subs].reduce(
          (count, rows) => count + (Array.isArray(rows) ? rows : []).filter((r) => r && r.category === key).length,
          0,
        )
      : 0,
  fx = (cur) => book.rates[cur] || 1,
  value = (x) => round(x.amount * fx(x.currency)),
  byDate = (a, b) => b.time.localeCompare(a.time),
  records = (prefix) => book.txns.filter((t) => t.time.startsWith(prefix)).sort(byDate),
  total = (a, type = 'expense') =>
    sum(
      a.filter((t) => t.type === type),
      value,
    ),
  upcoming = () => book.subs.filter((x) => !x.paused).sort((a, b) => a.date.localeCompare(b.date));
function schedule(start, until) {
  const list = [];
  for (const s of upcoming()) {
    let item = { ...s };
    while (item.date <= until) {
      if (item.date >= start) list.push({ ...item });
      const next = nextDate(item);
      if (next <= item.date) break;
      item.date = next;
    }
  }
  return list.sort((a, b) => a.date.localeCompare(b.date));
}
function apply(t, direction) {
  if (t.adjusted === false && !t.to) return;
  const a = account(t.accountId),
    b = account(t.to);
  if (t.type === 'transfer' && !b) return;
  if (a && t.adjusted !== false && (direction < 0 || a.track !== false))
    a.balance = round(
      a.balance +
        (t.type === 'income' ? 1 : -1) * direction * (t.debit ?? round(value(t) / fx(a.currency))),
    );
  if (b && (direction < 0 ? t.creditApplied !== false : b.track !== false))
    b.balance = round(b.balance + direction * (t.credit ?? round(value(t) / fx(b.currency))));
}
function insert(t) {
  t.id = t.id || uid();
  t.createdAt = t.createdAt || t.time;
  t.adjusted = account(t.accountId).track !== false;
  if (t.to) t.creditApplied = account(t.to).track !== false;
  t.debit = round((t.amount * fx(t.currency)) / fx(account(t.accountId).currency));
  if (t.to) t.credit = round((t.amount * fx(t.currency)) / fx(account(t.to).currency));
  apply(t, 1);
  book.txns.unshift(t);
}
function remove(t) {
  apply(t, -1);
  book.txns = book.txns.filter((x) => x.id !== t.id);
  if (t.subId) {
    let s = book.subs.find((x) => x.id === t.subId);
    if (s && s.date === t.next) s.date = t.due;
  }
}
function settle(s) {
  let due = s.date,
    next = nextDate(s);
  insert({
    subId: s.id,
    due,
    next,
    title: s.title,
    icon: s.icon,
    time: now() + 'T' + timeNow(),
    accountId: s.accountId,
    category: s.category,
    currency: s.currency,
    amount: s.amount,
    type: 'expense',
  });
  s.date = next;
}
function healBookCats(b) {
  if (!b || typeof b !== 'object') return 0;
  const custom = b.cats && typeof b.cats.custom === 'object' && b.cats.custom ? b.cats.custom : {};
  let healed = 0;
  for (const rows of [b.txns, b.subs, b.quick]) {
    if (!Array.isArray(rows)) continue;
    for (const r of rows) {
      if (
        r &&
        typeof r.category === 'string' &&
        r.category.startsWith('cat_') &&
        !Object.prototype.hasOwnProperty.call(custom, r.category)
      ) {
        r.category = r.type === 'income' ? 'side' : 'daily';
        healed++;
      }
    }
  }
  return healed;
}
function validBook(b) {
  if (!b || typeof b !== 'object' || !b.rates || typeof b.rates !== 'object') return false;
  if (!Array.isArray(b.methods)) return false;
  const num = (x) => Number.isFinite(x) && Math.abs(x) < 1e12,
    str = (x) => typeof x === 'string',
    safe = (x) => str(x) && /^[a-zA-Z0-9_-]{1,128}$/.test(x),
    dayOK = (x) =>
      str(x) &&
      x >= '1900-01-01' &&
      x <= '2200-12-31' &&
      /^\d{4}-\d\d-\d\d$/.test(x) &&
      iso(date(x)) === x,
    acct = (x) => b.methods.some((a) => a && typeof a === 'object' && a.id === x),
    money = (x) =>
      num(x.amount) && x.amount > 0 && acct(x.accountId) && num(b.rates[x.currency]) && str(x.category);
  return (
    [b.txns, b.subs, b.quick].every((rows) => Array.isArray(rows) && rows.every((r) =>
      r && (typeof r.category !== 'string' || !r.category.startsWith('cat_') ||
        Object.prototype.hasOwnProperty.call(b.cats?.custom || {}, r.category)))) &&
    b.format === 'ShiPiao/1' &&
    b.version === 3 &&
    num(b.budget) &&
    b.methods.length > 0 &&
    (!b.reminder || /^([01]\d|2[0-3]):[0-5]\d$/.test(b.reminder)) &&
    [b.methods, b.txns, b.subs, b.quick, b.debts].every(
      (arr) =>
        Array.isArray(arr) &&
        arr.every(
          (x) =>
            x &&
            typeof x === 'object' &&
            safe(x.id) &&
            (!x.icon || safe(x.icon)) &&
            (!x.category || safe(x.category)) &&
            (!x.title || str(x.title)) &&
            (!x.currency || Object.keys(symbols).includes(x.currency)),
        ) &&
        new Set(arr.map((x) => x.id)).size === arr.length,
    ) &&
    Object.keys(symbols).every((c) => num(b.rates[c]) && b.rates[c] > 0) &&
    b.rates.CNY === 1 &&
    b.methods.every(
      (m) =>
        str(m.name) &&
        num(m.balance) &&
        (m.color == null || Number.isInteger(m.color)) &&
        num(b.rates[m.currency]),
    ) &&
    b.txns.every(
      (t) =>
        money(t) &&
        (t.debit == null || num(t.debit)) &&
        (t.credit == null || num(t.credit)) &&
        dayOK(t.time.slice(0, 10)) &&
        ['income', 'expense', 'transfer'].includes(t.type) &&
        (!t.to || acct(t.to)),
    ) &&
    b.subs.every(
      (s) =>
        money(s) &&
        dayOK(s.date) &&
        Object.keys(periods).includes(s.period) &&
        Number.isInteger(s.anchor) &&
        s.anchor >= 1 &&
        s.anchor <= 31,
    ) &&
    b.quick.every((q) => num(q.amount) && q.amount > 0 && str(q.title) && acct(q.accountId)) &&
    b.debts.every((d) => num(d.balance) && num(d.total) && dayOK(d.date)) &&
    (!b.cats ||
      (typeof b.cats === 'object' &&
        (!b.cats.expense || (Array.isArray(b.cats.expense) && b.cats.expense.every(safe))) &&
        (!b.cats.income || (Array.isArray(b.cats.income) && b.cats.income.every(safe))) &&
        (!b.cats.hidden || (Array.isArray(b.cats.hidden) && b.cats.hidden.every(safe))) &&
        (!b.cats.custom ||
          (typeof b.cats.custom === 'object' &&
            Object.entries(b.cats.custom).every(
              ([k, v]) =>
                safe(k) && Array.isArray(v) && v.length >= 3 && str(v[0]) && safe(v[1]) && str(v[2]),
            )))))
  );
}
