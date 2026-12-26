'use strict';
function ticket(t) {
  return `<div class="ticket">${logo(t.icon || t.category, 64)}<b>${esc(t.title || category(t.category)[0])}</b><small>${md(t.date)} ${weekday(t.date)}</small><div class="tear"></div><strong>${money(value(t), 'CNY', true)}</strong><small>${t.currency === 'CNY' ? (t.time ? '已记账' : periods[t.period]) : money(t.amount, t.currency)}</small></div>`;
}
function budget(spent) {
  let limit = book.budget,
    used = limit ? Math.round((100 * spent) / limit) : 0;
  return btn(
    `<span style="width:${Math.max(34, Math.min(used, 60))}%"><small>${limit ? '已花 ' + (book.hide ? '' : used + '%') : '已花'}</small>${money(spent)}</span><span><small>${limit ? (spent > limit ? '超出预算' : '预算还剩') : '每月预算'}</small>${limit ? money(Math.abs(limit - spent)) : '点击设置'}</span>`,
    budgetForm,
    'budget',
  );
}
function renderHomeUpdateBtn() {
  const u = typeof appUpdate === 'object' && appUpdate ? appUpdate : { status: 'idle' };
  const activeStatuses = ['update_available', 'downloading', 'verifying', 'ready', 'permission_required'];
  if (!activeStatuses.includes(u.status)) return '';
  const text =
    u.status === 'downloading'
      ? (u.progress || 0) + '%'
      : u.status === 'verifying'
        ? '校验'
        : u.status === 'ready' || u.status === 'permission_required'
          ? '安装'
          : '更新';
  return btn(esc(text), updateSheet, 'updateChip', '发现新版本，点击更新');
}
function home() {
  let all = upcoming(),
    t = all.find((x) => x.date === focusDate) || records(focusDate)[0],
    m = month(now()),
    a = records(m),
    sp = total(a),
    hue = t ? tint(t.icon || t.category) : 212,
    pending = Phone.pending(),
    quick = book.quick,
    start = shift(now(), -((date(now()).getDay() + 6) % 7)),
    week = Array.from({ length: 7 }, (_, i) => total(records(shift(start, i)))),
    max = Math.max(1, ...week);
  let due = all.filter((s) => shortage(s) > 0),
    cards = book.methods
      .slice()
      .sort(
        (a, b) => +!!due.find((s) => s.accountId === b.id) - +!!due.find((s) => s.accountId === a.id),
      )
      .slice(0, 2);
  let curBookName =
    typeof currentBookMeta === 'function' ? currentBookMeta().name : demo ? '示例账本' : '个人账本';
  page.style.setProperty('--h', Number(hue) || 0);
  return `<header class="homeHead">${row(`<div><h1 id="distance">${when(focusDate)}</h1><div class="dayRow"><span id="dayLabel">${weekday(focusDate)} · ${md(focusDate)}</span>${btn(esc(curBookName) + ' ▾', booksPage, 'bookPill' + (demo ? ' isDemo' : ''), '切换或管理账本')}</div></div>`, `<div class="tools"><span id="updateSlot">${renderHomeUpdateBtn()}</span>${circ('bot', assistant, '助手')}${circ('plus', () => entry(), '记一笔')}</div>`)}
 </header><div id="stage"><div class="deck" ${act(openTicket)}></div><div class="scale"><div class="ruler"></div><i class="pointer"></i></div></div>
 <div class="drawer" id="homeDrawer" data-state="collapsed"><button type="button" class="handle" id="drawerHandle" aria-label="展开或收起账单抽屉" aria-expanded="false"></button>
 <div class="drawerBody" id="drawerBody">
 ${demo ? btn('<span>当前为示例账本（虚构数据）</span><b>切换或新建 ›</b>', booksPage, 'demoBanner') : ''}
 ${row(`<div><small>${+m.slice(5)}月支出 ${eye()}</small><h1>${money(sp, 'CNY', true)}</h1></div>`, `<div class="right"><small>收入 <b class="profit">+${money(total(a, 'income'))}</b></small><small>${a.length} 笔</small></div>`)}
 ${budget(sp)}
 ${pending ? card(line('待核对的自动记账', pending + ' 笔', historyPage)) : ''}
 ${label('随手记', link('管理', quickManage))}<div class="horizontal">${join(quick, (q) => btn(logo(q.category, 34) + `<span><b>${esc(q.title)}</b><small>${money(q.amount, account(q.accountId)?.currency)} · ${esc(account(q.accountId)?.name)}</small></span>`, () => quickAdd(q), 'quick'))}${btn(icon('plus'), () => quickEdit(), 'quick')}</div>
 <div class="tiles">${join(cards, (a) => walletCard(a, true))}
 ${btn(`<small>本周</small><b>${money(sum(week, (n) => n))}</b><div class="week">${join(week, (v, i) => `<div><i style="height:${v ? Math.max(5, (36 * v) / max) : 0}px"></i>${'一二三四五六日'[i]}</div>`)}</div>`, () => go(2), 'tile')}
 ${btn(`<small>${due.length} 笔余额不足</small>${icon('credit-card')}<small>账单缺口</small><strong>${money(sum(due, shortage))}</strong>`, () => go(3), 'tile gap')}</div>
 ${label(
   '最近记账',
   link('去日历看全部', () => go(1)),
 )}${join(records('').slice(0, 5), (x) => receipt(x)) || empty('点右上角 ＋ 记第一笔')}
 ${label('待扣账单', link(book.subs.length + ' 个周期账单', subscriptions))}${join(all, (x) => receipt(x, true)) || btn('添加周期账单', catalogPage, 'submit')}
 ${line('账本与设置', esc(curBookName), settings)}</div></div>`;
}
function shortage(s) {
  let a = account(s.accountId);
  if (!a || a.track === false) return 0;
  const list = upcoming().filter((t) => t.accountId === a.id),
    i = list.findIndex((t) => t.id === s.id);
  let left = Math.max(0, round(a.balance * fx(a.currency)) - sum(list.slice(0, i), value));
  return Math.max(0, round(value(s) - left));
}
function calendar() {
  let d = calDate,
    m = month(d),
    y = d.slice(0, 4),
    a = records(yearView ? y : m),
    b = schedule(yearView ? y + '-01-01' : m + '-01', yearView ? y + '-12-31' : end(d)),
    daily = records(d),
    todue = b.filter((s) => s.date === d),
    name = yearView ? y + '年' : +m.slice(5) + '月',
    hue = todue.length ? tint(todue[0].icon) : 220;
  page.style.setProperty('--h', hue);
  let grid = yearView
    ? join(
        Array.from({ length: 12 }, (_, i) => y + '-' + pad(i + 1)),
        (s, i) =>
          btn(`${i + 1}月<small>${money(total(records(s)))}</small>`, () => {
            calDate = s + '-01';
            yearView = false;
            render();
          }),
      )
    : join([...'一二三四五六日'], (s) => '<span>' + s + '</span>') +
      '<i></i>'.repeat((date(m + '-01').getDay() + 6) % 7) +
      join(
        Array.from({ length: day(end(d)) }, (_, i) => m + '-' + pad(i + 1)),
        (s) => {
          let tx = records(s),
            due = b.filter((x) => x.date === s),
            big = due[0] || tx.find((x) => x.icon),
            cost = total(tx);
          return btn(
            big
              ? logo(big.icon || big.category, 36)
              : day(s) +
                  (tx.length
                    ? `<small>${book.hide ? '••' : cost >= 1000 ? (cost / 1000).toFixed(1) + 'k' : cost ? round(cost) : '+' + round(total(tx, 'income'))}</small>`
                    : ''),
            () => {
              calDate = s;
              render(true);
            },
            (s === d ? 'picked ' : '') + (s === now() ? 'today ' : '') + (tx.length ? 'filled' : ''),
            md(s),
          );
        },
      );
  return `<header>${row(
    `<h1>${name}</h1>`,
    btn(
      yearView ? '月' : '年',
      () => {
        yearView = !yearView;
        render();
      },
      'circle year',
    ),
  )}
 ${row(`<div><small>${a.length} 笔</small><h1>${money(total(a), 'CNY', true)}</h1></div>`, `<span>待扣 ${money(sum(b, value))}</span>`, 'calTotal')}</header>
 <div class="calPanel ${yearView ? 'annual' : ''}">${grid}</div>
 ${row(
   circ('chevron-left', () => step(-1), '上一期'),
   btn(
     yearView ? y + '年' : md(d) + ' ' + weekday(d) + (d === now() ? ' · 今天' : ''),
     () => {
       calDate = now();
       render();
     },
     'calTitle',
   ) + circ('chevron-right', () => step(1), '下一期'),
   'dateBar',
 )}
 ${yearView ? '' : join(todue, (x) => receipt(x, true)) + join(daily, (x) => receipt(x)) + (daily.length + todue.length === 0 ? btn('+  记一笔', () => entry({ time: d + 'T' + timeNow() }), 'empty addDay') : '')}
 ${label(name + '流水', a.length + ' 笔')}<small class="center">支出 ${money(total(a))} · 收入 ${money(total(a, 'income'))} · 结余 ${money(total(a, 'income') - total(a))}</small>
 ${b.length ? label('还要扣', money(sum(b, value))) + join(b, (x) => receipt(x, true)) : ''}
 ${join(a, (x) => receipt(x)) || empty('这一期还没有流水')}`;
}
function step(n) {
  if (tab === 1) {
    calAnimDir = Math.sign(n);
    calDate = move(calDate, n * (yearView ? 12 : 1));
  } else {
    reportAnimDir = Math.sign(n);
    reportDate = move(reportDate, n * (annual ? 12 : 1));
  }
  render();
}
function donutSvg(cats, sp, count) {
  const r = 54,
    C = 2 * Math.PI * r;
  let offset = 0;
  const slices = cats.map(([, rList, v], idx) => {
    const frac = sp > 0 ? v / sp : 0;
    const len = Math.max(0.8, frac * C - (cats.length > 1 ? 2.2 : 0));
    const dashOffset = -offset;
    offset += frac * C;
    const clr = category(rList[0].category)[2];
    return `<circle class="donutSlice" cx="72" cy="72" r="${r}" fill="none" stroke="${esc(clr)}" stroke-width="18" stroke-dasharray="${len.toFixed(2)} ${C.toFixed(2)}" stroke-dashoffset="${dashOffset.toFixed(2)}" data-final-dash="${len.toFixed(2)}" data-circ="${C.toFixed(2)}" data-idx="${idx}" transform="rotate(-90 72 72)"/>`;
  });
  return `<div class="donut donutSvgWrap"><svg viewBox="0 0 144 144" class="donutSvg" aria-hidden="true"><circle cx="72" cy="72" r="${r}" fill="none" stroke="var(--dim)" stroke-width="18" opacity="0.5"/>${slices.join('')}</svg><div class="donutCenter"><b>${count} 笔</b><small>支出构成</small></div></div>`;
}
function report() {
  const d = reportDate,
    y = d.slice(0, 4),
    p = annual ? y : month(d),
    a = records(p),
    sp = total(a),
    inc = total(a, 'income'),
    out = a.filter((x) => x.type === 'expense'),
    start = annual ? y + '-01-01' : p + '-01',
    last = annual ? y + '-12-31' : end(d),
    due = sum(schedule(start, last), value),
    compare = sp - total(records(move(d, annual ? -12 : -1).slice(0, p.length))),
    months = Array.from({ length: annual ? 12 : 6 }, (_, i) =>
      month(move(annual ? start : d, annual ? i : i - 5)),
    ),
    bars = months.map((m) => [
      total(records(m)),
      total(records(m), 'income'),
      sum(schedule(m + '-01', end(m)), value),
    ]),
    max = Math.max(1, ...bars.map(([e, i, b]) => Math.max(e + b, i)));
  function groups(fn) {
    let map = new Map();
    for (let t of out) {
      let k = fn(t);
      if (!map.has(k)) map.set(k, []);
      map.get(k).push(t);
    }
    return [...map].map(([k, r]) => [k, r, total(r)]).sort((a, b) => b[2] - a[2]);
  }
  const cats = groups((t) => category(t.category)[0]);
  const groupRows = (arr) =>
    join(arr, ([name, r, v], idx) =>
      btn(
        logo(r[0].icon || r[0].category, 32) +
          `<span class="grow">${row(esc(name), '<small>' + r.length + ' 次　' + money(v) + '</small>')}<div class="meter"><i class="meterFill" data-idx="${idx}" style="width:${(100 * v) / arr[0][2]}%;background:${category(r[0].category)[2]}"></i></div></span>`,
        () => showList(name, r),
        'ranking',
      ),
    );
  return (
    row(
      '<h1>报告</h1>',
      pill(['月', '年'], +annual, (i) => {
        if (annual === !!i) return;
        reportAnimDir = i ? 1 : -1;
        annual = !!i;
        render();
      }),
      'title',
    ) +
    row(
      circ('chevron-left', () => step(-1), '上一期'),
      btn(
        annual ? y + '年' : y + '年' + +p.slice(5) + '月',
        () => {
          reportAnimDir = 0;
          reportDate = now();
          render();
        },
        'calTitle',
      ) + circ('chevron-right', () => step(1), '下一期'),
      'dateBar',
    ) +
    `<div class="reportBody">` +
    card(`<small>${annual ? '本年' : '本月'}支出</small>${row('<h2>' + money(sp, 'CNY', true) + '</h2>', '<small class="tag">' + (compare >= 0 ? '↗ ' : '↘ ') + money(Math.abs(compare)) + ' 较上期</small>')}
 <small>待扣 ${money(due)}，预计共 ${money(sp + due)}</small><div class="stats">${join(['收入', '结余', '日均支出'], (s, i) => `<div><small>${s}</small><b>${money([inc, inc - sp, sp / Math.max(1, days(now() < last ? now() : last, start) + 1)][i])}</b></div>`)}</div>`) +
    (!annual
      ? card(line('预算', book.budget ? money(book.budget) + '/月' : '未设置', budgetForm) + budget(sp))
      : '') +
    card(
      label(
        annual ? '每月收支' : '近 6 个月',
        '<i class="legend"></i>支出　<i class="legend est"></i>预计　<i class="legend in"></i>收入',
      ) +
        `<div class="bars">${join(bars, ([v, i, b], j) => btn(`<div><i class="barCol" data-col="${j}" style="height:${(v / max) * 100}px"></i><i class="barCol" data-col="${j}" style="bottom:${(v / max) * 100}px;height:${(b / max) * 100}px"></i><i class="barCol" data-col="${j}" style="height:${(i / max) * 100}px"></i></div>${+months[j].slice(5)}月`, () => showList(months[j], records(months[j]))))}</div>`,
    ) +
    card(
      label('花在哪儿', '点分类看明细') +
        (cats.length ? donutSvg(cats, sp, out.length) + groupRows(cats) : empty('暂无支出')),
    ) +
    (sp
      ? card(
          label('钱花在哪些地方') +
            groupRows(groups((t) => t.title || category(t.category)[0]).slice(0, 10)),
        ) + card(label('币种') + groupRows(groups((t) => t.currency)))
      : '') +
    card(line('周期账单', book.subs.length + ' 个', subscriptions)) +
    `</div>`
  );
}
function walletCard(a, mini = false) {
  let due = upcoming().find((s) => s.accountId === a.id && shortage(s) > 0),
    c = cardColors[a.color] || '#347cc6';
  return btn(
    `<div class="plastic ${a.color === 7 ? 'pale' : ''}" style="--c:${esc(c)}">${row(logo(a.icon, mini ? 22 : 30) + '<b>' + esc(a.name) + '</b>', mini ? '' : '<small>' + esc(a.currency) + '</small>')}
 <div><small>${mini ? '' : a.track === false ? '不跟踪余额' : '余额'}</small>${row('<strong>' + money(a.balance, a.currency, true) + '</strong>', mini ? '' : '<small>≈ ' + money(a.balance * fx(a.currency)) + '</small>')}
 <small>${due ? md(due.date) + ' 不足 · 差 ' + money(shortage(due)) : mini ? esc(a.currency) + ' · ' + money(a.balance * fx(a.currency)) : book.methods.length > 1 ? '点主卡展开 · 左右滑动换卡' : '查看账户流水　›'}</small></div></div>`,
    () => {
      if (mini) {
        active = a.id;
        walletOpen = false;
        go(3);
      } else toggleWallet(a.id);
    },
    mini ? 'mini' : 'full',
    a.name,
  );
}
function wallet() {
  let a = account(active) || book.methods[0];
  active = a.id;
  let owed = sum(book.debts, (x) => x.balance),
    gap = sum(upcoming(), shortage);
  let curBookName =
    typeof currentBookMeta === 'function' ? currentBookMeta().name : demo ? '示例账本' : '个人账本';
  return (
    row(
      '<h1>钱包</h1>',
      `<div class="tools">${circ('settings', settings, '设置')}${circ('plus', () => editAccount(), '新建账户')}</div>`,
      'title',
    ) +
    `<small>净资产 ${eye()}</small><h1>${money(
      sum(
        book.methods.filter((x) => x.track !== false),
        (x) => x.balance * fx(x.currency),
      ) - owed,
      'CNY',
      true,
    )}</h1><small>${book.methods.length} 个账户 · 已折算人民币　缺口 ${money(gap)}</small>
 <div class="walletDeck">${join(book.methods, (x) => walletCard(x))}</div>
 <div class="selectedDetails">
 <div class="operations">${join(['记一笔', '转账', '调余额', '编辑'], (s, i) => btn(icon(['plus', 'arrow-left-right', 'circle-dollar-sign', 'pencil'][i]) + s, [() => entry({ accountId: active }), () => entry({ type: 'transfer', accountId: active }), () => adjust(account(active)), () => editAccount(account(active))][i]))}</div>
 <div id="accountSummary"></div></div>
 ${label(
   '欠款',
   link('添加', () => debtForm()),
 )}${card(join(book.debts, (t) => line(esc(t.title), md(t.date) + ' 还款 · ' + money(t.balance), () => debtForm(t))) || empty('暂无欠款'))}
 ${card(line('周期账单', book.subs.length + ' 个', subscriptions) + line('自动记账', autoStatus(), autoPage) + line('账本管理', esc(curBookName), booksPage) + line('设置', esc(curBookName), settings))}`
  );
}
