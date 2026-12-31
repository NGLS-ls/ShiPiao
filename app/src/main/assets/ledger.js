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
  cardColors = [
    '#34479e',
    '#0ca46e',
    '#1981e1',
    '#262938',
    '#ba4051',
    '#8657bd',
    '#dd793e',
    '#edf0ff',
    '#1a58c8',
    '#363b47',
  ],
  cardColorNames = ['靛蓝', '翠绿', '天蓝', '曜黑', '银行红', '暮紫', '暖橙', '霜白', '深海蓝', '钛灰'],
  accountKinds = [
    ['debit', '储蓄卡'],
    ['credit', '信用卡'],
    ['creditline', '花呗白条'],
    ['virtual', '虚拟卡'],
    ['wallet', '钱包'],
    ['cash', '现金'],
    ['store', 'Apple Store'],
    ['other', '其他'],
  ],
  cardBrands = [
    ['', '无标识'],
    ['unionpay', '银联'],
    ['visa', 'VISA'],
    ['mastercard', 'Mastercard'],
    ['amex', 'AMEX'],
    ['jcb', 'JCB'],
  ],
  periods = {
    monthly: '每月',
    quarter: '每季',
    halfyear: '每半年',
    year: '每年',
    week: '每周',
    days: '按天重复',
  },
  periodLabel = (s) =>
    s && s.period === 'days'
      ? `每 ${Math.max(1, Math.round(Number(s.intervalDays) || 30))} 天`
      : periods[s?.period] || '每月',
  subMonthlyFactor = (s) => {
    if (!s) return 1;
    if (s.period === 'days') return 30.4375 / Math.max(1, Math.round(Number(s.intervalDays) || 30));
    return { monthly: 1, week: 52 / 12, quarter: 1 / 3, halfyear: 1 / 6, year: 1 / 12 }[s.period] || 1;
  },
  nextDate = (s) =>
    s.period === 'week'
      ? shift(s.date, 7)
      : s.period === 'days'
        ? shift(s.date, Math.max(1, Math.round(Number(s.intervalDays) || 30)))
        : move(s.date, { monthly: 1, quarter: 3, halfyear: 6, year: 12 }[s.period] || 1, s.anchor || day(s.date)),
  accounts = [
    ['ali', '支付宝', 'alipay', 2, 1842.6, 'CNY', 'wallet', ''],
    ['wx', '微信', 'wechat', 1, 1266, 'CNY', 'wallet', ''],
    ['cash', '现金', 'banknote', 3, 650, 'CNY', 'cash', ''],
    ['plasma', 'Plasma 卡', 'circle-dollar-sign', 0, 69.05, 'USD', 'virtual', 'visa'],
    ['app', '美国区', 'appstore', 7, -133.03, 'USD', 'store', ''],
    ['bank', '招商银行', 'cmb', 4, 12680, 'CNY', 'debit', 'unionpay'],
  ],
  makeAccount = ([id, name, icon, color, balance, currency = 'CNY', kind = 'wallet', brand = '']) => ({
    id,
    name,
    icon,
    color,
    balance,
    currency,
    kind,
    brand,
    track: true,
    inNetWorth: true,
  }),
  defaultPrefs = () => ({
    themeMode: 'system',
    homeFirst: 'ticket',
    homeTiles: ['week', 'gap'],
    navTheme: 'glass',
    navPaused: false,
    autoSettleSubs: false,
    calPool: true,
    weekStart: 1,
    privacyStyle: 'highlighter',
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
    weekBudget: 0,
    catBudgets: {},
    prefs: defaultPrefs(),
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
  recordsInRange = (startIso, endIso) =>
    book.txns
      .filter((t) => {
        const d = t.time.slice(0, 10);
        return d >= startIso && d <= endIso;
      })
      .sort(byDate),
  ensurePrefs = (b = book) => {
    const base = defaultPrefs();
    if (!b || typeof b !== 'object') return base;
    if (!b.prefs || typeof b.prefs !== 'object') {
      b.prefs = { ...base, themeMode: b.dark ? 'dark' : 'light' };
    }
    const p = b.prefs;
    if (!['system', 'light', 'dark'].includes(p.themeMode)) p.themeMode = b.dark ? 'dark' : 'light';
    if (!['ticket', 'summary'].includes(p.homeFirst)) p.homeFirst = 'ticket';
    const validTiles = ['week', 'gap', 'net', 'balance', 'topCat', 'upcoming'];
    if (!Array.isArray(p.homeTiles) || p.homeTiles.length < 2) p.homeTiles = ['week', 'gap'];
    else p.homeTiles = [
      validTiles.includes(p.homeTiles[0]) ? p.homeTiles[0] : 'week',
      validTiles.includes(p.homeTiles[1]) ? p.homeTiles[1] : 'gap',
    ];
    const legacyNavMap = { meadow: 'leaf', frost: 'peak', wheat: 'flame' };
    if (legacyNavMap[p.navTheme]) p.navTheme = legacyNavMap[p.navTheme];
    const validNavThemes = [
      'glass', 'ink', 'orbit', 'train', 'jelly', 'flower', 'peak',
      'flame', 'leaf', 'bolt', 'lotus', 'fish', 'sunset',
    ];
    if (!validNavThemes.includes(p.navTheme)) p.navTheme = 'glass';
    if (typeof p.navPaused !== 'boolean') p.navPaused = false;
    if (typeof p.autoSettleSubs !== 'boolean') p.autoSettleSubs = false;
    if (typeof p.calPool !== 'boolean') p.calPool = true;
    if (p.weekStart !== 0 && p.weekStart !== 1) p.weekStart = 1;
    if (!['highlighter', 'sharpie', 'ink', 'crayon', 'tape'].includes(p.privacyStyle)) {
      p.privacyStyle = 'highlighter';
    }
    if (typeof b.weekBudget !== 'number' || !Number.isFinite(b.weekBudget) || b.weekBudget < 0) {
      b.weekBudget = 0;
    }
    if (!b.catBudgets || typeof b.catBudgets !== 'object' || Array.isArray(b.catBudgets)) {
      b.catBudgets = {};
    }
    return p;
  },
  weekStartOf = (s, startDay) => {
    const ws = startDay != null ? startDay : ensurePrefs().weekStart;
    const dow = date(s).getDay();
    const diff = (dow - ws + 7) % 7;
    return shift(s, -diff);
  },
  weekEndOf = (s, startDay) => shift(weekStartOf(s, startDay), 6),
  catAvgMonthly = (catKey) => {
    if (!book || !Array.isArray(book.txns)) return 0;
    const curM = month(now());
    const byMonth = new Map();
    for (const t of book.txns) {
      if (t.type !== 'expense' || t.category !== catKey) continue;
      const m = month(t.time);
      if (m > curM) continue;
      byMonth.set(m, round((byMonth.get(m) || 0) + value(t)));
    }
    const vals = [...byMonth.values()].filter((v) => v > 0);
    if (!vals.length) return 0;
    return round(vals.reduce((s, v) => s + v, 0) / vals.length);
  },
  accountInNetWorth = (a) => !!a && a.track !== false && a.inNetWorth !== false,
  total = (a, type = 'expense') =>
    sum(
      a.filter((t) => t.type === type),
      value,
    ),
  upcoming = () => book.subs.filter((x) => !x.paused).sort((a, b) => a.date.localeCompare(b.date));

function computeInsights(mode = 'month', refDate = now()) {
  const out = [];
  if (!book || !Array.isArray(book.txns)) return out;
  const prefs = ensurePrefs();
  const today = now();
  let start, last, prevStart, prevLast, periodLabel, prevLabel;
  if (mode === 'week') {
    start = weekStartOf(refDate, prefs.weekStart);
    last = shift(start, 6);
    prevStart = shift(start, -7);
    const elapsed = today >= start && today <= last ? Math.max(0, days(today, start)) : 6;
    prevLast = shift(prevStart, elapsed);
    periodLabel = '本周';
    prevLabel = '上周同期';
  } else if (mode === 'year') {
    const y = refDate.slice(0, 4);
    const py = String(+y - 1);
    start = y + '-01-01';
    last = y + '-12-31';
    prevStart = py + '-01-01';
    prevLast = y === today.slice(0, 4) ? py + today.slice(4, 10) : py + '-12-31';
    periodLabel = '本年';
    prevLabel = '去年同期';
  } else {
    const p = month(refDate);
    start = p + '-01';
    last = end(refDate);
    const prevD = move(refDate, -1);
    const pm = month(prevD);
    prevStart = pm + '-01';
    const cutoffDay = p === month(today) ? Math.min(day(today), day(end(pm + '-01'))) : day(end(pm + '-01'));
    prevLast = pm + '-' + pad(cutoffDay);
    periodLabel = '本月';
    prevLabel = '上月同期';
  }
  const curTxns = recordsInRange(start, last);
  const prevTxns = recordsInRange(prevStart, prevLast);
  const curExp = curTxns.filter((t) => t.type === 'expense');
  const curSp = total(curTxns);
  const curInc = total(curTxns, 'income');
  const prevSp = total(prevTxns);

  // 1. Total budget alert (month or week)
  if (mode === 'month' && book.budget > 0) {
    if (curSp > book.budget) {
      out.push({
        id: 'budget-over',
        tone: 'danger',
        icon: 'target',
        title: `${periodLabel}已超预算`,
        amount: curSp - book.budget,
        desc: `预算 ${money(book.budget)}，已花 ${money(curSp)}。可以看看哪个分类花得最多`,
        action: 'catBudget',
      });
    } else if (curSp / book.budget >= 0.8) {
      const pct = Math.round((curSp / book.budget) * 100);
      out.push({
        id: 'budget-warn',
        tone: 'warn',
        icon: 'target',
        title: `${periodLabel}预算已用 ${pct}%`,
        desc: `还剩 ${money(book.budget - curSp)}，近期消费可以稍微放缓节奏`,
        action: 'catBudget',
      });
    }
  } else if (mode === 'week' && book.weekBudget > 0 && curSp > book.weekBudget) {
    out.push({
      id: 'wbudget-over',
      tone: 'danger',
      icon: 'target',
      title: `本周已超预算`,
      amount: curSp - book.weekBudget,
      desc: `每周预算 ${money(book.weekBudget)}，本周已花 ${money(curSp)}`,
      action: 'weekBudget',
    });
  }

  // 2. Category budget breaches (month)
  if (mode === 'month' && book.catBudgets) {
    const overCats = [];
    for (const [k, lim] of Object.entries(book.catBudgets)) {
      if (!(lim > 0)) continue;
      const spent = total(curExp.filter((t) => t.category === k));
      if (spent > lim) overCats.push({ k, lim, spent, over: spent - lim });
    }
    overCats.sort((a, b) => b.over - a.over);
    if (overCats.length) {
      const top = overCats[0];
      out.push({
        id: 'cat-over-' + top.k,
        tone: 'warn',
        icon: 'layout-grid',
        title: `${category(top.k)[0]}分类超预算`,
        amount: top.over,
        desc: `上限 ${money(top.lim)}，本月已花 ${money(top.spent)}${overCats.length > 1 ? `；另有 ${overCats.length - 1} 个分类超支` : ''}`,
        icons: [top.k],
        action: 'catBudget',
      });
    }
  }

  // 3. Top category surge vs prior comparable period
  const byCat = (list) => {
    const m = new Map();
    for (const t of list) {
      if (t.type !== 'expense') continue;
      m.set(t.category, round((m.get(t.category) || 0) + value(t)));
    }
    return m;
  };
  const curCatMap = byCat(curTxns);
  const prevCatMap = byCat(prevTxns);
  let biggestSurge = null;
  for (const [k, v] of curCatMap) {
    const pv = prevCatMap.get(k) || 0;
    const diff = round(v - pv);
    if (diff >= 100 && (pv === 0 || diff / pv >= 0.28)) {
      if (!biggestSurge || diff > biggestSurge.diff) biggestSurge = { k, v, pv, diff };
    }
  }
  if (biggestSurge) {
    out.push({
      id: 'surge-' + biggestSurge.k,
      tone: 'orange',
      icon: 'trending-up',
      title: `${category(biggestSurge.k)[0]}比${prevLabel}多`,
      amount: biggestSurge.diff,
      desc: `${periodLabel} ${money(biggestSurge.v)}，${prevLabel} ${money(biggestSurge.pv)}`,
      icons: [biggestSurge.k],
      catKey: biggestSurge.k,
    });
  }

  // 4. High-frequency small-ticket habit (drinks / food / frequent merchant)
  const drinks = curExp.filter((t) => t.category === 'drink');
  if (drinks.length >= 4) {
    const dSum = total(drinks);
    out.push({
      id: 'habit-drink',
      tone: 'amber',
      icon: 'coffee',
      title: `${periodLabel}买了 ${drinks.length} 次咖啡饮品`,
      desc: `一共 ${money(dSum)}，平均每笔 ${money(dSum / drinks.length)}`,
      icons: ['drink'],
      catKey: 'drink',
    });
  } else {
    const mCounts = new Map();
    for (const t of curExp) {
      const k = t.title || category(t.category)[0];
      const item = mCounts.get(k) || { k, n: 0, v: 0, icon: t.icon || t.category };
      item.n++;
      item.v = round(item.v + value(t));
      mCounts.set(k, item);
    }
    const topFreq = [...mCounts.values()].filter((x) => x.n >= 4).sort((a, b) => b.n - a.n)[0];
    if (topFreq) {
      out.push({
        id: 'habit-freq',
        tone: 'amber',
        icon: 'sparkles',
        title: `${periodLabel}在「${topFreq.k}」消费 ${topFreq.n} 次`,
        desc: `累计 ${money(topFreq.v)}，平均每笔 ${money(topFreq.v / topFreq.n)}`,
        icons: [topFreq.icon],
      });
    }
  }

  // 5. Duplicate subscription clusters & annual savings
  const activeSubs = upcoming();
  const subMonthly = (s) => value(s) * subMonthlyFactor(s);
  const clusters = [
    { name: 'AI 助手', match: ['claude', 'openai', 'googlegemini', 'perplexity', 'githubcopilot'], kw: /\b(claude|gpt|chatgpt|gemini|perplexity|copilot|ai)\b/i },
    { name: '音乐会员', match: ['spotify', 'apple'], kw: /spotify|apple music|网易云|黑胶|qq音乐/i },
    { name: '视频流媒体', match: ['youtube', 'netflix', 'bilibili'], kw: /youtube|netflix|bilibili|哔哩哔哩|爱奇艺|腾讯视频|优酷/i },
  ];
  for (const cl of clusters) {
    const hit = activeSubs.filter((s) => cl.match.includes(s.icon) || cl.kw.test(s.title || ''));
    if (hit.length >= 2) {
      const monthlyTotal = sum(hit, subMonthly);
      const minMonthly = Math.min(...hit.map(subMonthly));
      const saveYear = round((monthlyTotal - minMonthly) * 12);
      if (saveYear > 0) {
        out.push({
          id: 'dup-' + cl.name,
          tone: 'indigo',
          icon: 'copy',
          title: `${hit.length} 个${cl.name}同时在扣`,
          desc: `${hit.map((x) => x.title).slice(0, 3).join('、')}，每月共 ${money(monthlyTotal)}。只留一个的话，最多每年可省 ${money(saveYear)}`,
          icons: hit.slice(0, 4).map((x) => x.icon || x.category),
          badge: `每年省 ${money(saveYear)}`,
          badgeTone: 'save',
          action: 'subs',
        });
      }
    }
  }

  // 6. Upcoming renewal alert within 14 days
  const soonSub = activeSubs.find((s) => {
    const d = days(s.date, today);
    return d >= 0 && d <= 14 && (s.period === 'year' || s.period === 'quarter' || value(s) >= 80);
  });
  if (soonSub) {
    const dLeft = days(soonSub.date, today);
    out.push({
      id: 'renew-' + soonSub.id,
      tone: 'amber',
      icon: 'bell',
      title: `${soonSub.title} ${dLeft === 0 ? '今天' : dLeft + ' 天后'}续费`,
      desc: `${md(soonSub.date)} 将扣 ${money(soonSub.amount, soonSub.currency)}（${periods[soonSub.period]}）。不再用的话记得提前取消`,
      icons: [soonSub.icon || soonSub.category],
      action: 'subs',
    });
  }

  // 7. Account balance shortage alert
  const shortMap = new Map();
  for (const s of activeSubs) {
    const a = account(s.accountId);
    if (!a || a.track === false) continue;
    const list = activeSubs.filter((t) => t.accountId === a.id);
    const idx = list.findIndex((t) => t.id === s.id);
    const left = Math.max(0, round(a.balance * fx(a.currency)) - sum(list.slice(0, idx), value));
    const gap = Math.max(0, round(value(s) - left));
    if (gap > 0) {
      const prev = shortMap.get(a.id) || { a, first: s, totalGap: 0 };
      prev.totalGap = round(prev.totalGap + gap);
      shortMap.set(a.id, prev);
    }
  }
  const firstShort = [...shortMap.values()][0];
  if (firstShort) {
    out.push({
      id: 'short-' + firstShort.a.id,
      tone: 'danger',
      icon: 'shield-alert',
      title: `${firstShort.a.name} ${md(firstShort.first.date)}不足`,
      desc: `${firstShort.first.title} 可能扣款失败，合计还差 ${money(firstShort.totalGap)}`,
      icons: [firstShort.a.icon],
      accountId: firstShort.a.id,
      action: 'wallet',
    });
  }

  // 8. Positive trend praise if spending dropped nicely or healthy savings
  if (prevSp > 0 && curSp < prevSp * 0.88 && prevSp - curSp >= 50) {
    const saved = round(prevSp - curSp);
    out.push({
      id: 'praise-drop',
      tone: 'save',
      icon: 'trending-down',
      title: `${periodLabel}支出明显放缓`,
      desc: `较${prevLabel}少花了 ${money(saved)}，继续保持这份克制节奏`,
      badge: `少花 ${money(saved)}`,
      badgeTone: 'save',
    });
  } else if (curInc > 0 && curInc > curSp && out.length < 2) {
    const rate = Math.round(((curInc - curSp) / curInc) * 100);
    out.push({
      id: 'praise-save',
      tone: 'save',
      icon: 'sparkles',
      title: `${periodLabel}结余率 ${rate}%`,
      desc: `收入 ${money(curInc)}，净结余 ${money(curInc - curSp)}，收支结构很稳健`,
      badge: `结余 ${money(curInc - curSp)}`,
      badgeTone: 'save',
    });
  }
  return out;
}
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
function evaluateBudgetAlerts(txn) {
  if (!book || !txn || txn.type !== 'expense' || !txn.time) return [];
  const prefs = ensurePrefs();
  const today = now();
  const txnDate = txn.time.slice(0, 10);
  const curMonth = month(today);
  const wkStart = weekStartOf(today, prefs.weekStart);
  const wkEnd = shift(wkStart, 6);
  const alerts = [];
  const fmt = (n) => '¥' + round(n).toFixed(2);

  if (txnDate >= wkStart && txnDate <= wkEnd && book.weekBudget > 0) {
    const wkSpent = total(recordsInRange(wkStart, wkEnd));
    if (wkSpent > book.weekBudget) {
      alerts.push({
        scope: 'week',
        over: round(wkSpent - book.weekBudget),
        text: `周预算超支 ${fmt(wkSpent - book.weekBudget)}（预算 ${fmt(book.weekBudget)}，已花 ${fmt(wkSpent)}）`,
      });
    }
  }
  if (txnDate.startsWith(curMonth)) {
    const catLim = Number(book.catBudgets?.[txn.category] || 0);
    if (catLim > 0) {
      const catSpent = total(records(curMonth).filter((t) => t.category === txn.category));
      if (catSpent > catLim) {
        alerts.push({
          scope: 'category',
          category: txn.category,
          over: round(catSpent - catLim),
          text: `${category(txn.category)[0]}分类超支 ${fmt(catSpent - catLim)}（上限 ${fmt(catLim)}，本月已花 ${fmt(catSpent)}）`,
        });
      }
    }
    if (book.budget > 0) {
      const mSpent = total(records(curMonth));
      if (mSpent > book.budget) {
        alerts.push({
          scope: 'month',
          over: round(mSpent - book.budget),
          text: `月总预算超支 ${fmt(mSpent - book.budget)}（预算 ${fmt(book.budget)}，已花 ${fmt(mSpent)}）`,
        });
      }
    }
  }
  return alerts;
}
function notifyIfBudgetExceeded(txn) {
  const alerts = evaluateBudgetAlerts(txn);
  if (!alerts.length) return alerts;
  const body = alerts.map((a) => a.text).join('；');
  if (typeof Phone !== 'undefined' && typeof Phone.notifyBudget === 'function') {
    try {
      Phone.notifyBudget('预算超额提醒', body, 88);
    } catch (ignored) {}
  }
  return alerts;
}
function subHistory(s) {
  if (!book || !Array.isArray(book.txns) || !s) return [];
  return book.txns
    .filter(
      (t) =>
        t.subId === s.id ||
        (t.subId && s.icon && t.icon === s.icon && t.title === s.title),
    )
    .sort(byDate);
}
function settle(s, atTime) {
  let due = s.date,
    next = nextDate(s);
  const t = {
    subId: s.id,
    due,
    next,
    title: s.title,
    icon: s.icon,
    time: atTime || now() + 'T' + timeNow(),
    accountId: s.accountId,
    category: s.category,
    currency: s.currency,
    amount: s.amount,
    type: s.type === 'income' ? 'income' : 'expense',
    ...(s.note ? { note: s.note } : {}),
  };
  insert(t);
  s.date = next;
  if (t.type === 'expense') notifyIfBudgetExceeded(t);
  return t;
}
function autoSettleDueSubs(isDemoBook = false) {
  if (!book || isDemoBook || !ensurePrefs().autoSettleSubs) return 0;
  const today = now();
  let count = 0;
  for (const s of upcoming()) {
    let guard = 0;
    while (s.date <= today && guard < 24) {
      const prev = s.date;
      settle(s, prev + 'T09:00:00');
      count++;
      guard++;
      if (s.date <= prev) break;
    }
  }
  return count;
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
    (b.weekBudget == null || (num(b.weekBudget) && b.weekBudget >= 0)) &&
    (b.catBudgets == null ||
      (typeof b.catBudgets === 'object' &&
        !Array.isArray(b.catBudgets) &&
        Object.entries(b.catBudgets).every(([k, v]) => safe(k) && num(v) && v >= 0))) &&
    (b.prefs == null || (typeof b.prefs === 'object' && !Array.isArray(b.prefs))) &&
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
        (m.kind == null || safe(m.kind)) &&
        (m.brand == null || m.brand === '' || safe(m.brand)) &&
        (m.last4 == null || str(m.last4)) &&
        (m.cover == null ||
          m.cover === '' ||
          (str(m.cover) && m.cover.startsWith('data:image/') && m.cover.length < 1500000)) &&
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
        s.anchor <= 31 &&
        (!s.type || s.type === 'expense' || s.type === 'income') &&
        (!s.intervalDays || (Number.isInteger(s.intervalDays) && s.intervalDays >= 1 && s.intervalDays <= 3650)) &&
        (s.remindDays == null || Number.isInteger(s.remindDays)) &&
        (!s.startDate || dayOK(s.startDate)) &&
        (!s.subTitle || str(s.subTitle)) &&
        (!s.note || str(s.note)),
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
