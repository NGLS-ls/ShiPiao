'use strict';
function ticket(t) {
  const fmt = typeof moneyRaw === 'function' ? moneyRaw : money;
  const pLbl = typeof periodLabel === 'function' ? periodLabel(t) : periods[t.period];
  return `<div class="ticket">${logo(t.icon || t.category, 64)}<b>${esc(t.title || category(t.category)[0])}</b><small>${md(t.date)} ${weekday(t.date)}</small><div class="tear"></div><strong>${fmt(value(t), 'CNY', true)}</strong><small>${t.currency === 'CNY' ? (t.time ? '已记账' : pLbl) : fmt(t.amount, t.currency)}</small></div>`;
}
function budget(spent, limitOverride = null, labelText = '月预算', onTap = null) {
  let limit = limitOverride != null ? limitOverride : book.budget,
    ratio = limit > 0 ? Math.min(1, Math.max(0, spent / limit)) : 0,
    used = limit > 0 ? Math.round((100 * spent) / limit) : 0,
    state = !limit ? 'unset' : spent > limit ? 'over' : used >= 70 ? 'warn' : 'safe',
    tag = state === 'safe' ? '充足' : state === 'warn' ? '紧迫' : state === 'over' ? '超出' : '';
  const segCount = 24;
  let activeCount = !limit || spent <= 0 ? 0 : Math.min(segCount, Math.max(1, Math.round(ratio * segCount)));
  let segs = '';
  for (let i = 0; i < segCount; i++) {
    let on = i < activeCount;
    let tip = on && i === activeCount - 1;
    let zone = '';
    if (on) {
      if (state === 'over') zone = i < 14 ? 'z-warn' : 'z-over';
      else {
        let pos = (i + 1) / segCount;
        zone = pos <= 0.68 ? 'z-safe' : pos <= 0.94 ? 'z-warn' : 'z-over';
      }
    }
    segs += `<i class="budgetSeg${on ? ' is-on ' + zone : ''}${tip ? ' is-tip' : ''}" data-seg="${i}"></i>`;
  }
  const pvHidden = typeof isPrivacyHiddenNow === 'function' ? isPrivacyHiddenNow() : false;
  let leftHtml = limit
    ? `<span class="budgetTopLeft"><small>${esc(labelText)}</small><b class="budgetPct" data-pv-real="${used}%" data-pv-mask="••%">${pvHidden ? '••%' : used + '%'}</b><em class="budgetTag">· ${tag}</em></span>`
    : `<span class="budgetTopLeft"><small>${esc(labelText)}</small><b class="budgetPct">未设置</b><em class="budgetTag">· 点击设定</em></span>`;
  let rightHtml = limit
    ? `<span class="budgetTopRight"><small>${spent > limit ? '超出' : '还剩'}</small><b class="budgetRemain">${money(Math.abs(limit - spent))}</b></span>`
    : `<span class="budgetTopRight"><b class="budgetRemain">设置 ›</b></span>`;
  const handler = onTap || (() => (typeof openBudgetKeypad === 'function' ? openBudgetKeypad('month') : budgetForm()));
  return btn(
    `<span class="budgetTop">${leftHtml}${rightHtml}</span>` +
      `<span class="budgetSegs" aria-hidden="true">${segs}</span>`,
    handler,
    `budget budget-${state}`,
    labelText,
  );
}
const ACTIVE_UPDATE_STATUSES = ['update_available', 'downloading', 'verifying', 'ready', 'permission_required'];
function hasActiveUpdate() {
  const u = typeof appUpdate === 'object' && appUpdate ? appUpdate : null;
  return !!(u && ACTIVE_UPDATE_STATUSES.includes(u.status));
}
function renderHomeUpdateBtn() {
  if (!hasActiveUpdate()) return '';
  const u = appUpdate;
  if (u.status === 'downloading' || u.status === 'verifying') {
    const pct = Math.max(0, Math.min(100, Math.round(Number(u.progress) || 0)));
    const circLen = 103.67;
    const offset = u.status === 'verifying' ? 0 : +(circLen * (1 - pct / 100)).toFixed(2);
    const label = u.status === 'verifying' ? '校验' : pct + '%';
    const aria = u.status === 'verifying' ? '正在校验更新包' : '正在下载更新 ' + pct + '%';
    const html =
      `<svg class="updRing" viewBox="0 0 36 36" aria-hidden="true">` +
      `<circle class="updRingTrack" cx="18" cy="18" r="16.5"></circle>` +
      `<circle class="updRingArc" cx="18" cy="18" r="16.5" stroke-dasharray="${circLen}" stroke-dashoffset="${offset}"></circle>` +
      `</svg><span class="updPct">${esc(label)}</span>`;
    return btn(html, updateSheet, 'circle updateCircle is-progress', aria);
  }
  if (u.status === 'ready' || u.status === 'permission_required') {
    const html =
      `<svg class="updGlyph" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">` +
      `<polyline points="5.5 12.5 10.2 17.2 18.8 7.5"></polyline></svg>`;
    return btn(html, updateSheet, 'circle updateCircle is-ready', '新版本校验完成，点击安装');
  }
  const html =
    `<svg class="updGlyph" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">` +
    `<path d="M12 4.5v10.2"></path><path d="M8.2 11.2 12 15l3.8-3.8"></path><path d="M6.5 18.5h11"></path></svg>` +
    `<i class="updDot" aria-hidden="true"></i>`;
  return btn(html, updateSheet, 'circle updateCircle is-avail', '发现新版本，点击查看更新');
}
const HOME_TILE_OPTIONS = [
  ['week', '本周支出', '7日柱状消费节奏'],
  ['gap', '账单缺口', '待扣余额不足预警'],
  ['net', '净资产', '计入净资产账户总额'],
  ['balance', '本月结余', '本月收入减去支出'],
  ['topCat', '最花钱分类', '本月占比最高支出项'],
  ['upcoming', '近期待扣', '未来30天周期账单'],
];
function renderHomeTile(type, slotIdx, ctx) {
  const { week, max, due, sp, inc, all, curTxns } = ctx;
  const tagAttr = `data-tile-slot="${slotIdx}"`;
  if (type === 'net') {
    const owed = sum(book.debts, (x) => x.balance);
    const net =
      sum(
        book.methods.filter((x) => accountInNetWorth(x)),
        (x) => x.balance * fx(x.currency),
      ) - owed;
    return `<button type="button" class="tile homeTile tileNet" ${tagAttr} ${act(() => go(3))}><div class="tileHead"><small>净资产</small>${icon('wallet')}</div><strong class="tileVal">${money(net)}</strong><small class="tileSub">${book.methods.filter((x) => accountInNetWorth(x)).length} 个账户${owed > 0 ? ' · 含欠款' : ''}</small></button>`;
  }
  if (type === 'balance') {
    const bal = round(inc - sp);
    return `<button type="button" class="tile homeTile tileBal" ${tagAttr} ${act(() => {
      reportMode = 'month';
      annual = false;
      go(2);
    })}><div class="tileHead"><small>本月结余</small>${icon('trending-up')}</div><strong class="tileVal ${bal >= 0 ? 'profit' : 'dangerTxt'}">${bal < 0 ? '-' : ''}${money(Math.abs(bal))}</strong><small class="tileSub">收入 ${money(inc)}</small></button>`;
  }
  if (type === 'topCat') {
    const byC = new Map();
    for (const x of curTxns) {
      if (x.type !== 'expense') continue;
      byC.set(x.category, round((byC.get(x.category) || 0) + value(x)));
    }
    const top = [...byC.entries()].sort((a, b) => b[1] - a[1])[0];
    const pct = top && sp > 0 ? Math.round((top[1] / sp) * 100) : 0;
    return `<button type="button" class="tile homeTile tileTopCat" ${tagAttr} ${act(() => {
      reportMode = 'month';
      annual = false;
      go(2);
    })}><div class="tileHead"><small>本月最花钱</small>${top ? logo(top[0], 24) : icon('chart-pie')}</div><strong class="tileVal">${top ? esc(category(top[0])[0]) : '暂无'}</strong><small class="tileSub">${top ? money(top[1]) + (book.hide ? '' : ' · 占 ' + pct + '%') : '还没有支出'}</small></button>`;
  }
  if (type === 'upcoming') {
    const next30 = schedule(now(), shift(now(), 30));
    return `<button type="button" class="tile homeTile tileUp" ${tagAttr} ${act(subscriptions)}><div class="tileHead"><small>30天待扣</small>${icon('calendar-clock')}</div><strong class="tileVal">${money(sum(next30, value))}</strong><small class="tileSub">${next30.length} 笔周期账单</small></button>`;
  }
  if (type === 'gap') {
    const gapVal = sum(due, shortage);
    return `<button type="button" class="tile homeTile gap" ${tagAttr} ${act(() => go(3))}><div class="tileHead"><small>${due.length ? due.length + ' 笔余额不足' : '余额充足'}</small>${icon('credit-card')}</div><small class="tileGapLbl">账单缺口</small><strong>${money(gapVal)}</strong></button>`;
  }
  // default: 'week'
  const prefs = ensurePrefs();
  const wkChars = prefs.weekStart === 0 ? '日一二三四五六' : '一二三四五六日';
  return `<button type="button" class="tile homeTile" ${tagAttr} ${act(() => {
    reportMode = 'week';
    annual = false;
    go(2);
  })}><small>本周</small><b>${money(sum(week, (n) => n))}</b><div class="week">${join(week, (v, i) => `<div><i style="height:${v ? Math.max(5, (36 * v) / max) : 0}px"></i>${wkChars[i]}</div>`)}</div></button>`;
}
function home() {
  const prefs = ensurePrefs();
  let all = upcoming(),
    t = all.find((x) => x.date === focusDate) || records(focusDate)[0],
    m = month(now()),
    a = records(m),
    sp = total(a),
    inc = total(a, 'income'),
    hue = t ? tint(t.icon || t.category) : 212,
    pending = Phone.pending(),
    quick = book.quick,
    wkStart = weekStartOf(now(), prefs.weekStart),
    week = Array.from({ length: 7 }, (_, i) => total(records(shift(wkStart, i)))),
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
  const tileCtx = { week, max, due, sp, inc, all, curTxns: a };
  const insights = computeInsights('month', now());
  const topIns = insights[0];
  page.style.setProperty('--h', Number(hue) || 0);
  return `<header class="homeHead">${row(`<div><h1 id="distance">${when(focusDate)}</h1><div class="dayRow"><span id="dayLabel">${weekday(focusDate)} · ${md(focusDate)}</span>${btn(esc(curBookName) + ' ▾', booksPage, 'bookPill' + (demo ? ' isDemo' : ''), '切换或管理账本')}</div></div>`, `<div class="tools${hasActiveUpdate() ? ' hasUpdate' : ''}" id="homeTools"><span id="updateSlot">${renderHomeUpdateBtn()}</span>${circ('bot', assistant, '助手')}${circ('search', search, '搜索')}</div>`)}
 </header><div id="stage"><div class="deck" ${act(openTicket)}></div><div class="scale"><div class="ruler"></div><i class="pointer"></i></div></div>
 <div class="drawer" id="homeDrawer" data-state="collapsed"><button type="button" class="handle" id="drawerHandle" aria-label="展开或收起账单抽屉" aria-expanded="false"></button>
 <div class="drawerBody" id="drawerBody">
 ${demo ? btn('<span>当前为示例账本（虚构数据）</span><b>切换或新建 ›</b>', booksPage, 'demoBanner') : ''}
 ${row(`<div><small class="inlineLabel">${+m.slice(5)}月支出</small><h1>${money(sp, 'CNY', true)}</h1></div>`, `<div class="right"><small>收入 <b class="profit">+${money(inc)}</b></small><small>${a.length} 笔</small></div>`)}
 ${budget(sp)}
 ${pending ? card(line('待核对的自动记账', pending + ' 笔', historyPage)) : ''}
 ${label('随手记', link('管理', quickManage))}<div class="horizontal">${join(quick, (q) => btn(logo(q.category, 34) + `<span><b>${esc(q.title)}</b><small>${money(q.amount, account(q.accountId)?.currency)} · ${esc(account(q.accountId)?.name)}</small></span>`, () => quickAdd(q), 'quick'))}${btn(icon('plus'), () => quickEdit(), 'quick')}</div>
 <div class="tiles">${join(cards, (x) => walletCard(x, true))}
 ${renderHomeTile(prefs.homeTiles[0], 0, tileCtx)}
 ${renderHomeTile(prefs.homeTiles[1], 1, tileCtx)}</div>
 ${topIns ? btn(`<span class="insMiniIcon tone-${esc(topIns.tone)}">${icon(topIns.icon)}</span><span class="grow"><b>${esc(topIns.title)}${topIns.amount != null ? ' ' + money(topIns.amount) : ''}</b><small>${insights.length > 1 ? `另有 ${insights.length - 1} 条洞察与建议` : '前往报告查看详情'}</small></span>${icon('chevron-right')}`, () => { reportMode = 'month'; annual = false; go(2); }, 'homeInsightBanner') : ''}
 ${label(
   '最近记账',
   link('去日历看全部', () => go(1)),
 )}${join(records('').slice(0, 5), (x) => receipt(x)) || empty('点右下角 ＋ 记第一笔')}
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
  const prefs = ensurePrefs();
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
                    ? `<small>${cost >= 1000 ? (cost / 1000).toFixed(1) + 'k' : cost ? round(cost) : '+' + round(total(tx, 'income'))}</small>`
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
  const poolPlug = !yearView
    ? btn(
        '<span class="plugChain"></span><span class="plugCap"></span>',
        () => {
          prefs.calPool = !prefs.calPool;
          save();
          render(true);
          toast(prefs.calPool ? '日历水波已注入' : '已放干日历水波（更省电）');
        },
        'calPlug' + (prefs.calPool ? '' : ' is-drained'),
        prefs.calPool ? '拔塞放水（关闭水波）' : '塞上水塞（开启水波）',
      )
    : '';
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
 <div class="calPanel ${yearView ? 'annual' : ''}${prefs.calPool && !yearView ? ' hasPool' : ''}">${grid}${poolPlug}</div>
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
    if (reportMode === 'week') {
      reportDate = shift(reportDate, n * 7);
    } else {
      reportDate = move(reportDate, n * (reportMode === 'year' ? 12 : 1));
    }
  }
  render();
}
function axisMoneyRaw(v) {
  if (v <= 0) return '0';
  if (v >= 10000) return (v / 10000).toFixed(1).replace(/\.0$/, '') + 'w';
  if (v >= 1000) return (v / 1000).toFixed(1).replace(/\.0$/, '') + 'k';
  return String(Math.round(v));
}
function axisMoney(v) {
  const pvHidden = typeof isPrivacyHiddenNow === 'function' ? isPrivacyHiddenNow() : !!(book && book.hide);
  if (pvHidden) return '••';
  return axisMoneyRaw(v);
}
function fmtPct(v) {
  if (v == null || !Number.isFinite(v)) return '—';
  const r = Math.round(v * 10) / 10;
  return (r > 0 ? '+' : '') + r.toFixed(Math.abs(r) >= 100 ? 0 : 1) + '%';
}
function renderMoreDataBody(d, isAnnualOrMode, mode) {
  const rMode =
    typeof isAnnualOrMode === 'string' ? isAnnualOrMode : isAnnualOrMode ? 'year' : 'month';
  const W = 320,
    H = 158,
    L = 38,
    R = 308,
    T = 18,
    B = 128,
    PW = R - L,
    PH = B - T;
  const toX = (i, n) => (n <= 1 ? L + PW / 2 : L + (i / (n - 1)) * PW);
  const toY = (v, maxV) => B - (maxV > 0 ? (v / maxV) * PH : 0);
  const linePath = (pts) =>
    pts.map((pt, i) => `${i === 0 ? 'M' : 'L'}${pt[0].toFixed(1)},${pt[1].toFixed(1)}`).join(' ');
  const areaPath = (pts) =>
    pts.length
      ? `${linePath(pts)} L${pts[pts.length - 1][0].toFixed(1)},${B} L${pts[0][0].toFixed(1)},${B} Z`
      : '';

  if (rMode === 'week') {
    const prefs = ensurePrefs();
    const wkStart = weekStartOf(d, prefs.weekStart);
    const prevStart = shift(wkStart, -7);
    const curDaily = Array.from({ length: 7 }, (_, i) => total(records(shift(wkStart, i))));
    const prevDaily = Array.from({ length: 7 }, (_, i) => total(records(shift(prevStart, i))));
    const curSp = sum(curDaily, (x) => x);
    const prevSp = sum(prevDaily, (x) => x);
    const today = now();
    const wkLast = shift(wkStart, 6);
    const elapsed = today < wkStart ? 0 : today > wkLast ? 7 : days(today, wkStart) + 1;
    const prevSameSp = sum(prevDaily.slice(0, Math.max(1, elapsed)), (x) => x);
    const wowPct = prevSameSp > 0 ? ((curSp - prevSameSp) / prevSameSp) * 100 : null;
    const avgDay = elapsed > 0 ? curSp / elapsed : 0;
    const wkChars = prefs.weekStart === 0 ? '日一二三四五六' : '一二三四五六日';
    let peakI = 0,
      peakVal = 0,
      activeDays = 0;
    curDaily.forEach((v, idx) => {
      if (v > 0) activeDays++;
      if (v > peakVal) {
        peakVal = v;
        peakI = idx;
      }
    });
    const kpis = `<div class="moreKpis">
      <div class="moreKpi"><small>环比上周同期</small><b class="${wowPct == null ? '' : wowPct > 0 ? 'up' : 'down'}">${wowPct == null ? '上周无支出' : fmtPct(wowPct)}</b></div>
      <div class="moreKpi"><small>本周日均</small><b>${money(avgDay)}</b></div>
      <div class="moreKpi"><small>${peakVal > 0 ? '峰值 周' + wkChars[peakI] : '活跃消费'}</small><b>${peakVal > 0 ? money(peakVal) : activeDays + ' 天'}</b></div>
    </div>`;
    const xTicks = Array.from({ length: 7 }, (_, i) => `<text x="${toX(i, 7).toFixed(1)}" y="${H - 10}" text-anchor="middle" class="svgTick">周${wkChars[i]}</text>`).join('');
    if (mode === 0) {
      const maxV = Math.max(10, ...curDaily, ...prevDaily);
      const curPts = curDaily.map((v, i) => [toX(i, 7), toY(v, maxV)]);
      const prevPts = prevDaily.map((v, i) => [toX(i, 7), toY(v, maxV)]);
      const yTicks = [0, maxV / 2, maxV]
        .map(
          (val) =>
            `<line x1="${L}" y1="${toY(val, maxV).toFixed(1)}" x2="${R}" y2="${toY(val, maxV).toFixed(1)}" class="svgGrid"/>` +
            `<text x="${L - 6}" y="${(toY(val, maxV) + 3.5).toFixed(1)}" text-anchor="end" class="svgTick">${esc(axisMoney(val))}</text>`,
        )
        .join('');
      const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="本周与上周每日支出对比">
        <defs><linearGradient id="wAreaGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#6162dc" stop-opacity="0.24"/><stop offset="100%" stop-color="#6162dc" stop-opacity="0.01"/></linearGradient></defs>
        ${yTicks}
        <path d="${linePath(prevPts)}" fill="none" stroke="var(--muted)" stroke-width="1.6" stroke-dasharray="4 3" opacity="0.65" class="moreLine"/>
        <path d="${areaPath(curPts)}" fill="url(#wAreaGrad)" class="moreArea"/>
        <path d="${linePath(curPts)}" fill="none" stroke="#6162dc" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
        ${xTicks}
      </svg>`;
      return (
        kpis +
        `<div class="moreLegend"><span><i class="dot exp"></i>本周每日</span><span><i class="dot prev"></i>上周每日</span></div>` +
        `<div class="moreChartWrap">${svg}</div>` +
        `<div class="moreFoot"><span>消费活跃 ${activeDays} 天</span><span>上周全周 ${money(prevSp)}</span></div>`
      );
    }
    // Mode 1: cumulative week comparison
    const curCum = [],
      prevCum = [];
    let cA = 0,
      pA = 0;
    for (let i = 0; i < 7; i++) {
      cA += curDaily[i];
      pA += prevDaily[i];
      curCum.push(cA);
      prevCum.push(pA);
    }
    const sliceN = Math.max(1, elapsed);
    const maxC = Math.max(10, ...curCum.slice(0, sliceN), ...prevCum);
    const curPts = curCum.slice(0, sliceN).map((v, i) => [toX(i, 7), toY(v, maxC)]);
    const prevPts = prevCum.map((v, i) => [toX(i, 7), toY(v, maxC)]);
    const yTicks = [0, maxC / 2, maxC]
      .map(
        (val) =>
          `<line x1="${L}" y1="${toY(val, maxC).toFixed(1)}" x2="${R}" y2="${toY(val, maxC).toFixed(1)}" class="svgGrid"/>` +
          `<text x="${L - 6}" y="${(toY(val, maxC) + 3.5).toFixed(1)}" text-anchor="end" class="svgTick">${esc(axisMoney(val))}</text>`,
      )
      .join('');
    const diff = curSp - prevSameSp;
    const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="本周与上周累计对比">
      <defs><linearGradient id="wcAreaGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#6162dc" stop-opacity="0.22"/><stop offset="100%" stop-color="#6162dc" stop-opacity="0.01"/></linearGradient></defs>
      ${yTicks}
      <path d="${linePath(prevPts)}" fill="none" stroke="var(--muted)" stroke-width="1.6" stroke-dasharray="4 3" opacity="0.65" class="moreLine"/>
      <path d="${areaPath(curPts)}" fill="url(#wcAreaGrad)" class="moreArea"/>
      <path d="${linePath(curPts)}" fill="none" stroke="#6162dc" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
      ${xTicks}
    </svg>`;
    return (
      kpis +
      `<div class="moreLegend"><span><i class="dot exp"></i>本周累计 ${money(curSp)}</span><span><i class="dot prev"></i>上周同期 ${money(prevSameSp)}</span></div>` +
      `<div class="moreChartWrap">${svg}</div>` +
      `<div class="moreFoot"><span>截至周${wkChars[Math.min(6, Math.max(0, elapsed - 1))]}</span><span>较上周同期 ${diff >= 0 ? '+' : '-'}${money(Math.abs(diff))}</span></div>`
    );
  }

  if (rMode === 'month') {
    const p = month(d);
    const totalDays = day(end(d));
    const curDaily = Array.from({ length: totalDays }, (_, i) =>
      total(records(p + '-' + pad(i + 1))),
    );
    const curSp = sum(curDaily, (x) => x);
    const prevM = month(move(d, -1));
    const prevTotalDays = day(end(prevM + '-01'));
    const prevDaily = Array.from({ length: prevTotalDays }, (_, i) =>
      total(records(prevM + '-' + pad(i + 1))),
    );
    const prevSp = sum(prevDaily, (x) => x);
    const yoyM = +d.slice(0, 4) - 1 + d.slice(4, 7);
    const yoySp = total(records(yoyM));
    const todayM = month(now());
    const cutoff = p === todayM ? Math.min(totalDays, day(now())) : p > todayM ? 0 : totalDays;
    const momPct = prevSp > 0 ? ((curSp - prevSp) / prevSp) * 100 : null;
    const yoyPct = yoySp > 0 ? ((curSp - yoySp) / yoySp) * 100 : null;
    let peakDay = 0,
      peakVal = 0,
      activeDays = 0;
    curDaily.forEach((v, idx) => {
      if (v > 0) activeDays++;
      if (v > peakVal) {
        peakVal = v;
        peakDay = idx + 1;
      }
    });
    const avgDay = cutoff > 0 ? curSp / cutoff : 0;

    const kpis = `<div class="moreKpis">
      <div class="moreKpi"><small>环比上月</small><b class="${momPct == null ? '' : momPct > 0 ? 'up' : 'down'}">${momPct == null ? '上月无支出' : fmtPct(momPct)}</b></div>
      <div class="moreKpi"><small>同比去年</small><b class="${yoyPct == null ? '' : yoyPct > 0 ? 'up' : 'down'}">${yoyPct == null ? '暂无去年' : fmtPct(yoyPct)}</b></div>
      <div class="moreKpi"><small>${peakVal > 0 ? '峰值 ' + peakDay + '日' : '日均支出'}</small><b>${money(peakVal > 0 ? peakVal : avgDay)}</b></div>
    </div>`;

    const tickDays = [1, 8, 15, 22, totalDays];
    const xTicks = tickDays
      .map(
        (dd) =>
          `<text x="${toX(dd - 1, totalDays).toFixed(1)}" y="${H - 10}" text-anchor="middle" class="svgTick">${dd}日</text>`,
      )
      .join('');

    if (mode === 0) {
      const maxV = Math.max(10, peakVal, avgDay * 1.25);
      const pts = curDaily.map((v, i) => [toX(i, totalDays), toY(v, maxV)]);
      const avgY = toY(avgDay, maxV);
      const yTicks = [0, maxV / 2, maxV]
        .map(
          (val) =>
            `<line x1="${L}" y1="${toY(val, maxV).toFixed(1)}" x2="${R}" y2="${toY(val, maxV).toFixed(1)}" class="svgGrid"/>` +
            `<text x="${L - 6}" y="${(toY(val, maxV) + 3.5).toFixed(1)}" text-anchor="end" class="svgTick">${esc(axisMoney(val))}</text>`,
        )
        .join('');
      const peakMarker =
        peakVal > 0
          ? `<circle cx="${toX(peakDay - 1, totalDays).toFixed(1)}" cy="${toY(peakVal, maxV).toFixed(1)}" r="4" class="svgPeakDot"/>`
          : '';
      const avgLine =
        avgDay > 0
          ? `<line x1="${L}" y1="${avgY.toFixed(1)}" x2="${R}" y2="${avgY.toFixed(1)}" class="svgAvgLine"/>`
          : '';
      const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="每日支出趋势图">
        <defs><linearGradient id="mAreaGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#6162dc" stop-opacity="0.28"/><stop offset="100%" stop-color="#6162dc" stop-opacity="0.01"/></linearGradient></defs>
        ${yTicks}${avgLine}
        <path d="${areaPath(pts)}" fill="url(#mAreaGrad)" class="moreArea"/>
        <path d="${linePath(pts)}" fill="none" stroke="#6162dc" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
        ${peakMarker}${xTicks}
      </svg>`;
      return (
        kpis +
        `<div class="moreLegend"><span><i class="dot exp"></i>每日支出</span><span><i class="dot avg"></i>日均 ${money(avgDay)}</span></div>` +
        `<div class="moreChartWrap">${svg}</div>` +
        `<div class="moreFoot"><span>消费活跃 ${activeDays} 天</span><span>${peakVal > 0 ? '最高 ' + +p.slice(5) + '月' + peakDay + '日 ' + money(peakVal) : '本月暂无消费'}</span></div>`
      );
    }

    const curCum = [];
    let acc = 0;
    for (let i = 0; i < totalDays; i++) {
      acc += curDaily[i];
      curCum.push(acc);
    }
    const prevCum = [];
    let pAcc = 0;
    for (let i = 0; i < totalDays; i++) {
      pAcc += i < prevTotalDays ? prevDaily[i] : 0;
      prevCum.push(pAcc);
    }
    const curSlice = curCum.slice(0, Math.max(1, cutoff));
    const maxC = Math.max(10, ...curSlice, ...prevCum);
    const curPts = curSlice.map((v, i) => [toX(i, totalDays), toY(v, maxC)]);
    const prevPts = prevCum.map((v, i) => [toX(i, totalDays), toY(v, maxC)]);
    const yTicks = [0, maxC / 2, maxC]
      .map(
        (val) =>
          `<line x1="${L}" y1="${toY(val, maxC).toFixed(1)}" x2="${R}" y2="${toY(val, maxC).toFixed(1)}" class="svgGrid"/>` +
          `<text x="${L - 6}" y="${(toY(val, maxC) + 3.5).toFixed(1)}" text-anchor="end" class="svgTick">${esc(axisMoney(val))}</text>`,
      )
      .join('');
    const sameDayPrev = cutoff > 0 ? prevCum[cutoff - 1] : 0;
    const diffSameDay = curSp - sameDayPrev;
    const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="本月与上月累计支出对比">
      <defs><linearGradient id="cAreaGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#6162dc" stop-opacity="0.22"/><stop offset="100%" stop-color="#6162dc" stop-opacity="0.01"/></linearGradient></defs>
      ${yTicks}
      <path d="${linePath(prevPts)}" fill="none" stroke="var(--muted)" stroke-width="1.6" stroke-dasharray="4 3" opacity="0.65" class="moreLine"/>
      <path d="${areaPath(curPts)}" fill="url(#cAreaGrad)" class="moreArea"/>
      <path d="${linePath(curPts)}" fill="none" stroke="#6162dc" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
      ${xTicks}
    </svg>`;
    return (
      kpis +
      `<div class="moreLegend"><span><i class="dot exp"></i>本月累计 ${money(curSp)}</span><span><i class="dot prev"></i>上月同期 ${money(sameDayPrev)}</span></div>` +
      `<div class="moreChartWrap">${svg}</div>` +
      `<div class="moreFoot"><span>截至 ${cutoff || 1} 日累计</span><span>较上月同期 ${diffSameDay >= 0 ? '+' : '-'}${money(Math.abs(diffSameDay))}</span></div>`
    );
  }

  // Annual View
  const y = d.slice(0, 4);
  const prevY = String(+y - 1);
  const today = now();
  const thisYear = today.slice(0, 4);
  const elapsedM = y === thisYear ? +today.slice(5, 7) : y < thisYear ? 12 : 0;
  const monthly = (year, type = 'expense') =>
    Array.from({ length: elapsedM }, (_, i) => {
      const prefix = year + '-' + pad(i + 1);
      const cutoff =
        y === thisYear && i + 1 === elapsedM
          ? prefix + '-' + pad(Math.min(day(today), day(end(prefix + '-01'))))
          : end(prefix + '-01');
      return total(
        records(prefix).filter((t) => t.time.slice(0, 10) <= cutoff),
        type,
      );
    });
  if (!elapsedM) return '<p class="center">本年尚未开始</p>';
  const expM = monthly(y);
  const incM = monthly(y, 'income');
  const prevExpM = monthly(prevY);
  const curSp = sum(expM, (x) => x);
  const curInc = sum(incM, (x) => x);
  const prevSp = sum(prevExpM, (x) => x);
  const yoyPct = prevSp > 0 ? ((curSp - prevSp) / prevSp) * 100 : null;
  const avgMonth = curSp / elapsedM;
  const saveRate = curInc > 0 ? Math.round(((curInc - curSp) / curInc) * 100) : null;
  let peakM = 0,
    peakMVal = 0;
  expM.forEach((v, idx) => {
    if (v > peakMVal) {
      peakMVal = v;
      peakM = idx + 1;
    }
  });

  const kpis = `<div class="moreKpis">
    <div class="moreKpi"><small>同比去年</small><b class="${yoyPct == null ? '' : yoyPct > 0 ? 'up' : 'down'}">${yoyPct == null ? '暂无去年' : fmtPct(yoyPct)}</b></div>
    <div class="moreKpi"><small>月均支出</small><b>${money(avgMonth)}</b></div>
    <div class="moreKpi"><small>累计结余率</small><b class="${saveRate != null && saveRate >= 0 ? 'down' : saveRate != null ? 'up' : ''}">${saveRate == null ? '—' : saveRate + '%'}</b></div>
  </div>`;

  if (mode === 0) {
    const maxV = Math.max(10, ...expM, ...incM);
    const expPts = expM.map((v, i) => [toX(i, 12), toY(v, maxV)]);
    const incPts = incM.map((v, i) => [toX(i, 12), toY(v, maxV)]);
    const yTicks = [0, maxV / 2, maxV]
      .map(
        (val) =>
          `<line x1="${L}" y1="${toY(val, maxV).toFixed(1)}" x2="${R}" y2="${toY(val, maxV).toFixed(1)}" class="svgGrid"/>` +
          `<text x="${L - 6}" y="${(toY(val, maxV) + 3.5).toFixed(1)}" text-anchor="end" class="svgTick">${esc(axisMoney(val))}</text>`,
      )
      .join('');
    const xTicks = [1, 4, 7, 10, 12]
      .filter((m) => m <= elapsedM)
      .map(
        (mm) =>
          `<text x="${toX(mm - 1, 12).toFixed(1)}" y="${H - 10}" text-anchor="middle" class="svgTick">${mm}月</text>`,
      )
      .join('');
    const peakDot =
      peakMVal > 0
        ? `<circle cx="${toX(peakM - 1, 12).toFixed(1)}" cy="${toY(peakMVal, maxV).toFixed(1)}" r="4" class="svgPeakDot"/>`
        : '';
    const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="年度月度收支趋势">
      <defs><linearGradient id="yAreaGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#6162dc" stop-opacity="0.22"/><stop offset="100%" stop-color="#6162dc" stop-opacity="0.01"/></linearGradient></defs>
      ${yTicks}
      <path d="${areaPath(expPts)}" fill="url(#yAreaGrad)" class="moreArea"/>
      <path d="${linePath(incPts)}" fill="none" stroke="#3ab67c" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
      <path d="${linePath(expPts)}" fill="none" stroke="#6162dc" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round" class="moreLine"/>
      ${peakDot}${xTicks}
    </svg>`;
    return (
      kpis +
      `<div class="moreLegend"><span><i class="dot exp"></i>月度支出</span><span><i class="dot inc"></i>月度收入</span></div>` +
      `<div class="moreChartWrap">${svg}</div>` +
      `<div class="moreFoot"><span>${peakMVal > 0 ? '最高支出 ' + peakM + '月 ' + money(peakMVal) : '本年暂无支出'}</span><span>累计净结余 ${money(curInc - curSp)}</span></div>`
    );
  }

  const momArr = expM.map((v, i) => {
    if (y === thisYear && i === elapsedM - 1) return null;
    const base = i === 0 ? total(records(prevY + '-12')) : expM[i - 1];
    if (base <= 0) return null;
    return ((v - base) / base) * 100;
  });
  const yoyArr = expM.map((v, i) => {
    const base = prevExpM[i];
    if (base <= 0) return null;
    return ((v - base) / base) * 100;
  });
  const zeroY = (T + B) / 2;
  const halfH = (B - T) / 2 - 4;
  const clampP = (p) => Math.max(-100, Math.min(100, p));
  const stepW = PW / 12;
  const barsSvg = momArr
    .map((pct, i) => {
      const cx = L + stepW * (i + 0.5);
      const bw = Math.min(13, stepW * 0.54);
      let barHtml = '';
      if (pct != null && Math.abs(pct) >= 0.5) {
        const h = Math.max(3, (Math.abs(clampP(pct)) / 100) * halfH);
        const yPos = pct >= 0 ? zeroY - h : zeroY;
        const cls = pct >= 0 ? 'moreDeltaBar up' : 'moreDeltaBar down';
        barHtml = `<rect x="${(cx - bw / 2).toFixed(1)}" y="${yPos.toFixed(1)}" width="${bw.toFixed(1)}" height="${h.toFixed(1)}" rx="3" class="${cls}" data-col="${i}" style="transform-origin:${cx.toFixed(1)}px ${zeroY.toFixed(1)}px"/>`;
      }
      let yoyDot = '';
      if (yoyArr[i] != null) {
        const dy = zeroY - (clampP(yoyArr[i]) / 100) * halfH;
        yoyDot = `<circle cx="${cx.toFixed(1)}" cy="${dy.toFixed(1)}" r="2.8" class="svgYoyDot"/>`;
      }
      const lbl = `<text x="${cx.toFixed(1)}" y="${H - 10}" text-anchor="middle" class="svgTick">${i + 1}</text>`;
      return barHtml + yoyDot + lbl;
    })
    .join('');
  const validMoms = momArr.map((v, i) => (v == null ? null : { m: i + 1, v })).filter(Boolean);
  const maxRise = validMoms.length ? validMoms.reduce((a, b) => (b.v > a.v ? b : a)) : null;
  const maxDrop = validMoms.length ? validMoms.reduce((a, b) => (b.v < a.v ? b : a)) : null;
  const svg = `<svg viewBox="0 0 ${W} ${H}" class="moreSvg" aria-label="月度环比与同比变化率">
    <line x1="${L}" y1="${T + 4}" x2="${R}" y2="${T + 4}" class="svgGrid"/>
    <line x1="${L}" y1="${zeroY.toFixed(1)}" x2="${R}" y2="${zeroY.toFixed(1)}" class="svgZero"/>
    <line x1="${L}" y1="${B - 4}" x2="${R}" y2="${B - 4}" class="svgGrid"/>
    <text x="${L - 5}" y="${T + 7}" text-anchor="end" class="svgTick">+100%</text>
    <text x="${L - 5}" y="${(zeroY + 3).toFixed(1)}" text-anchor="end" class="svgTick">0%</text>
    <text x="${L - 5}" y="${B - 1}" text-anchor="end" class="svgTick">-100%</text>
    ${barsSvg}
  </svg>`;
  return (
    kpis +
    `<div class="moreLegend"><span><i class="dot up"></i>环比上升</span><span><i class="dot down"></i>环比下降</span><span><i class="dot yoy"></i>同比点位</span></div>` +
    `<div class="moreChartWrap">${svg}</div>` +
    `<div class="moreFoot"><span>${maxRise && maxRise.v > 0 ? '最大增幅 ' + maxRise.m + '月 ' + fmtPct(maxRise.v) : validMoms.length ? '环比均持平或下降' : '环比数据积累中'}</span><span>${maxDrop && maxDrop.v < 0 ? '最大降幅 ' + maxDrop.m + '月 ' + fmtPct(maxDrop.v) : '对比去年 ' + (yoyPct == null ? '暂无' : fmtPct(yoyPct))}</span></div>`
  );
}
function renderMoreDataCard(d, rMode) {
  const mode = typeof reportMoreMode === 'number' ? reportMoreMode : 0;
  const labels =
    rMode === 'year'
      ? ['收支趋势', '环比·同比']
      : rMode === 'week'
        ? ['每日对比', '累计对比']
        : ['每日趋势', '累计对比'];
  return `<section class="moreCard" id="moreDataCard" data-reveal="more">${row(
    '<b>更多数据</b>',
    pill(labels, mode, (i) => {
      if (reportMoreMode === i) return;
      reportMoreMode = i;
      const cardEl = $('#moreDataCard');
      if (cardEl) {
        const pillWrap = cardEl.querySelector('.pill');
        if (pillWrap) {
          pillWrap.querySelectorAll('button').forEach((b, idx) => b.classList.toggle('current', idx === i));
          if (typeof syncPillIndicator === 'function') syncPillIndicator(pillWrap, true);
        }
        const host = $('#moreDataContent');
        if (host) {
          host.innerHTML = renderMoreDataBody(reportDate, reportMode, reportMoreMode);
          if (typeof animateMoreData === 'function') animateMoreData(host);
        }
      }
    }),
    'moreHead',
  )}<div id="moreDataContent">${renderMoreDataBody(d, rMode, mode)}</div></section>`;
}
function whereDonutSvg(cats, sp, focusIdx = 0) {
  const r = 48,
    C = 2 * Math.PI * r;
  const safeFocus = Math.min(Math.max(0, focusIdx), Math.max(0, cats.length - 1));
  const focused = cats[safeFocus];
  const focusPct = focused && sp > 0 ? Math.round((focused[2] / sp) * 100) : 0;
  let offset = 0;
  const slices = cats.map(([name, rList, v], idx) => {
    const frac = sp > 0 ? v / sp : 0;
    const gap = cats.length > 1 ? 2.4 : 0;
    const len = Math.max(1.2, frac * C - gap);
    const dashOffset = -offset;
    offset += frac * C;
    const clr = category(rList[0].category)[2];
    const isSel = idx === safeFocus;
    return `<circle class="donutSlice${isSel ? ' is-focus' : ''}" cx="64" cy="64" r="${r}" fill="none" stroke="${esc(clr)}" stroke-width="${isSel ? 19 : 16}" stroke-dasharray="${len.toFixed(2)} ${C.toFixed(2)}" stroke-dashoffset="${dashOffset.toFixed(2)}" data-final-dash="${len.toFixed(2)}" data-circ="${C.toFixed(2)}" data-idx="${idx}" transform="rotate(-90 64 64)" ${act(() => {
      reportFocusCat = idx;
      const host = $('#spendWhereBody');
      if (host && globalThis._lastWhereData) {
        host.innerHTML = renderSpendWhereBody(globalThis._lastWhereData);
      }
    })}/>`;
  });
  const pvHidden = typeof isPrivacyHiddenNow === 'function' ? isPrivacyHiddenNow() : false;
  return `<div class="whereDonut"><svg viewBox="0 0 128 128" class="donutSvg" aria-label="支出分类构成"><circle cx="64" cy="64" r="${r}" fill="none" stroke="var(--dim)" stroke-width="16" opacity="0.5"/>${slices.join('')}</svg><div class="donutCenter"><b data-pv-real="${focusPct}%" data-pv-mask="••%">${pvHidden ? '••%' : focusPct + '%'}</b><small>${esc(focused ? focused[0] : '暂无')}</small></div></div>`;
}
function renderSpendWhereBody(data) {
  const { cats, merchants, sp } = data;
  const groupRows = (arr) =>
    join(arr, ([name, r, v], idx) =>
      btn(
        logo(r[0].icon || r[0].category, 34) +
          `<span class="grow">${row('<b>' + esc(name) + '</b>', '<small>' + r.length + ' 笔　<b>' + money(v) + '</b></small>')}<div class="meter"><i class="meterFill" data-idx="${idx}" style="width:${(100 * v) / Math.max(0.01, arr[0][2])}%;background:${category(r[0].category)[2]}"></i></div></span>`,
        () => showList(name, r),
        'ranking',
      ),
    );
  if (!cats.length) return empty('这一期暂无支出');
  if (reportWhereMode === 1) {
    const topMerchants = merchants.slice(0, 5);
    return (
      '<small class="whereHint">未选商户的支出按名称汇总</small>' +
      groupRows(topMerchants) +
      (merchants.length > 5
        ? btn(
            `查看全部 ${merchants.length} 个商户 ${icon('chevron-right')}`,
            () => openSheet('全部商户去向', () => card(groupRows(merchants))),
            'whereAllBtn',
          )
        : '')
    );
  }
  const topCats = cats.slice(0, 3);
  const safeFocus = Math.min(Math.max(0, reportFocusCat), cats.length - 1);
  return (
    `<div class="whereSplit">${whereDonutSvg(cats, sp, safeFocus)}<div class="whereTopList">${join(
      topCats,
      ([name, r, v], idx) => {
        const clr = category(r[0].category)[2];
        return btn(
          `<i class="whereDot" style="background:${esc(clr)}"></i><span class="grow"><small>${esc(name)}</small><b>${money(v)}</b></span>${icon('chevron-right')}`,
          () => showList(name, r),
          'whereRow' + (idx === safeFocus ? ' is-focus' : ''),
        );
      },
    )}</div></div>` +
    btn(
      `查看全部 ${cats.length} 个分类 ${icon('chevron-right')}`,
      () => openSheet('全部分类去向', () => card(groupRows(cats))),
      'whereAllBtn',
    )
  );
}
function renderInsightsSection(insights, outTxns) {
  if (!insights.length) return '';
  const openInsight = (ins) => {
    if (ins.action === 'catBudget') return typeof categoryBudgetsPage === 'function' ? categoryBudgetsPage() : budgetForm();
    if (ins.action === 'weekBudget') return typeof openBudgetKeypad === 'function' ? openBudgetKeypad('week') : budgetForm();
    if (ins.action === 'subs') return subscriptions();
    if (ins.action === 'wallet') {
      if (ins.accountId) active = ins.accountId;
      return go(3);
    }
    if (ins.catKey) {
      const list = outTxns.filter((t) => t.category === ins.catKey);
      if (list.length) return showList(category(ins.catKey)[0] + '明细', list);
    }
  };
  return (
    label('洞察与建议', insights.length + ' 条') +
    `<div class="insightsList">${join(insights, (ins) => {
      const clickable = !!(ins.action || ins.catKey);
      const logosHtml = ins.icons?.length
        ? `<span class="insLogos">${join([...new Set(ins.icons)].slice(0, 4), (k) => logo(k, 22))}</span>`
        : '<span></span>';
      const badgeHtml = ins.badge
        ? `<span class="insBadge tone-${esc(ins.badgeTone || ins.tone)}">${ins.badge}</span>`
        : '';
      const footer = ins.icons?.length || ins.badge ? `<div class="insFoot">${logosHtml}${badgeHtml}</div>` : '';
      const body = `<span class="insIcon tone-${esc(ins.tone)}">${icon(ins.icon)}</span><div class="insBody"><b>${esc(ins.title)}${ins.amount != null ? ' <span class="insAmt">' + money(ins.amount) + '</span>' : ''}</b><p>${ins.desc}</p>${footer}</div>`;
      return clickable ? btn(body, () => openInsight(ins), 'insightCard is-click') : `<div class="insightCard">${body}</div>`;
    })}</div>`
  );
}
function renderMonthCatBudgetsPreview(outTxns) {
  const map = book.catBudgets || {};
  const items = Object.entries(map)
    .filter(([, lim]) => lim > 0)
    .map(([k, lim]) => {
      const spent = total(outTxns.filter((t) => t.category === k));
      return { k, lim, spent, ratio: spent / lim };
    })
    .sort((a, b) => b.ratio - a.ratio)
    .slice(0, 3);
  if (!items.length) return '';
  return `<div class="repCatBudgets">${join(items, ({ k, lim, spent, ratio }) => {
    const pct = Math.min(100, Math.round(ratio * 100));
    const over = spent > lim;
    const [name, , clr] = category(k);
    return `<div class="repCbRow">${row(`<span>${logo(k, 20)}<b>${esc(name)}</b></span>`, `<small class="${over ? 'dangerTxt' : ''}">${money(spent)} / ${money(lim)}</small>`)}<div class="meter"><i style="width:${pct}%;background:${over ? '#db5235' : esc(clr)}"></i></div></div>`;
  })}</div>`;
}
function smoothLinePath(pts, minY = -Infinity, maxY = Infinity) {
  const n = pts.length;
  if (!n) return '';
  if (n === 1) return `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)}`;
  if (n === 2) {
    return `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)} L${pts[1][0].toFixed(1)},${pts[1][1].toFixed(1)}`;
  }
  const dx = new Array(n - 1);
  const slopes = new Array(n - 1);
  for (let i = 0; i < n - 1; i++) {
    dx[i] = pts[i + 1][0] - pts[i][0];
    slopes[i] = dx[i] > 0 ? (pts[i + 1][1] - pts[i][1]) / dx[i] : 0;
  }
  const m = new Array(n);
  m[0] = slopes[0];
  m[n - 1] = slopes[n - 2];
  for (let i = 1; i < n - 1; i++) {
    if (slopes[i - 1] === 0 || slopes[i] === 0 || slopes[i - 1] * slopes[i] < 0) {
      m[i] = 0;
    } else {
      const w1 = 2 * dx[i] + dx[i - 1];
      const w2 = dx[i] + 2 * dx[i - 1];
      m[i] = (w1 + w2) / (w1 / slopes[i - 1] + w2 / slopes[i]);
    }
  }
  for (let i = 0; i < n - 1; i++) {
    if (slopes[i] === 0) {
      m[i] = 0;
      m[i + 1] = 0;
    } else {
      const a = m[i] / slopes[i];
      const b = m[i + 1] / slopes[i];
      const h = Math.hypot(a, b);
      if (h > 3) {
        const tau = 3 / h;
        m[i] = tau * a * slopes[i];
        m[i + 1] = tau * b * slopes[i];
      }
    }
  }
  const clampY = (y) => Math.max(minY, Math.min(maxY, y));
  let d = `M${pts[0][0].toFixed(1)},${pts[0][1].toFixed(1)}`;
  for (let i = 0; i < n - 1; i++) {
    const stepX = dx[i] / 3;
    const cp1x = pts[i][0] + stepX;
    const cp1y = clampY(pts[i][1] + m[i] * stepX);
    const cp2x = pts[i + 1][0] - stepX;
    const cp2y = clampY(pts[i + 1][1] - m[i + 1] * stepX);
    d += ` C${cp1x.toFixed(1)},${cp1y.toFixed(1)} ${cp2x.toFixed(1)},${cp2y.toFixed(1)} ${pts[i + 1][0].toFixed(1)},${pts[i + 1][1].toFixed(1)}`;
  }
  return d;
}
function renderSixMonthLineChart(months, bars) {
  const W = 328,
    H = 176,
    L = 36,
    R = 310,
    T = 26,
    B = 138,
    PW = R - L,
    PH = B - T;
  const maxV = Math.max(10, ...bars.map(([e, inc, est]) => Math.max(e + est, inc)));
  const toX = (i) => L + (i / Math.max(1, months.length - 1)) * PW;
  const toY = (v) => B - (v / maxV) * PH;
  const expPts = bars.map(([e], i) => [toX(i), toY(e)]);
  const incPts = bars.map(([, inc], i) => [toX(i), toY(inc)]);
  const expCurve = smoothLinePath(expPts, T, B);
  const incCurve = smoothLinePath(incPts, T, B);
  const expArea = `${expCurve} L${expPts[expPts.length - 1][0].toFixed(1)},${B} L${expPts[0][0].toFixed(1)},${B} Z`;
  const pvHidden = typeof isPrivacyHiddenNow === 'function' ? isPrivacyHiddenNow() : false;
  const yTicks = [0, maxV / 2, maxV]
    .map((val) => {
      const y = toY(val).toFixed(1);
      const raw = axisMoneyRaw(val);
      return `<line x1="${L}" y1="${y}" x2="${R}" y2="${y}" class="svgGrid"/><text x="${L - 6}" y="${(+y + 3.5).toFixed(1)}" text-anchor="end" class="svgTick" data-pv-real="${esc(raw)}" data-pv-mask="••">${pvHidden ? '••' : esc(raw)}</text>`;
    })
    .join('');
  const lastIdx = months.length - 1;
  const lastEst = bars[lastIdx][2];
  const estMarker =
    lastEst > 0
      ? `<line x1="${expPts[lastIdx][0].toFixed(1)}" y1="${expPts[lastIdx][1].toFixed(1)}" x2="${expPts[lastIdx][0].toFixed(1)}" y2="${toY(bars[lastIdx][0] + lastEst).toFixed(1)}" stroke="#6162dc" stroke-width="2" stroke-dasharray="3 3" opacity="0.72" class="sixLinePath"/><circle cx="${expPts[lastIdx][0].toFixed(1)}" cy="${toY(bars[lastIdx][0] + lastEst).toFixed(1)}" r="4.2" fill="var(--card)" stroke="#6162dc" stroke-width="2" stroke-dasharray="2 1.5" class="sixNode" data-idx="${lastIdx}"/>`
      : '';
  const nodes = months
    .map((m, i) => {
      const [e, inc] = bars[i];
      const [ex, ey] = expPts[i];
      const [ix, iy] = incPts[i];
      const rawE = e > 0 ? axisMoneyRaw(e) : '';
      return `<g class="sixHit" ${act(() => showList(m, records(m)))}>
        <rect x="${(ex - 22).toFixed(1)}" y="${T - 10}" width="44" height="${B - T + 34}" fill="transparent"/>
        <circle cx="${ix.toFixed(1)}" cy="${iy.toFixed(1)}" r="3.1" fill="#2eb67d" stroke="var(--card)" stroke-width="1.6" class="sixNode" data-idx="${i}"/>
        <circle cx="${ex.toFixed(1)}" cy="${ey.toFixed(1)}" r="${i === lastIdx ? 4.8 : 3.8}" fill="#5b62e0" stroke="var(--card)" stroke-width="2" class="sixNode" data-idx="${i}"/>
        ${rawE ? `<text x="${ex.toFixed(1)}" y="${Math.max(13, ey - 10).toFixed(1)}" text-anchor="middle" class="svgNodeVal" data-pv-real="${esc(rawE)}" data-pv-mask="••">${pvHidden ? '••' : esc(rawE)}</text>` : ''}
        <text x="${ex.toFixed(1)}" y="${H - 12}" text-anchor="middle" class="svgTick${i === lastIdx ? ' isTodayTick' : ''}">${+m.slice(5)}月</text>
      </g>`;
    })
    .join('');
  return `<div class="sixLineWrap"><svg viewBox="0 0 ${W} ${H}" class="sixLineSvg" aria-label="近 6 个月收支折线趋势图">
    <defs><linearGradient id="sixExpGrad" x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stop-color="#5b62e0" stop-opacity="0.26"/><stop offset="100%" stop-color="#5b62e0" stop-opacity="0.01"/></linearGradient></defs>
    ${yTicks}
    <path d="${expArea}" fill="url(#sixExpGrad)" class="sixAreaPath"/>
    <path d="${incCurve}" fill="none" stroke="#2eb67d" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" opacity="0.88" class="sixLinePath"/>
    <path d="${expCurve}" fill="none" stroke="#5b62e0" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" class="sixLinePath"/>
    ${estMarker}
    ${nodes}
  </svg></div>`;
}
function report() {
  const prefs = ensurePrefs();
  const mode = reportMode || (annual ? 'year' : 'month');
  annual = mode === 'year';
  const d = reportDate,
    y = d.slice(0, 4),
    today = now();
  let start, last, prevStart, prevLast, titleDate, spendLabel, cmpLabel, a, due, compare;

  if (mode === 'week') {
    start = weekStartOf(d, prefs.weekStart);
    last = shift(start, 6);
    prevStart = shift(start, -7);
    const elapsed = today >= start && today <= last ? Math.max(0, days(today, start)) : 6;
    prevLast = shift(prevStart, elapsed);
    a = recordsInRange(start, last);
    due = sum(schedule(start, last), value);
    compare = total(a) - total(recordsInRange(prevStart, prevLast));
    const sameY = start.slice(0, 4) === last.slice(0, 4);
    titleDate = sameY ? `${+start.slice(0, 4)}年${md(start)} – ${md(last)}` : `${start.slice(0, 4)}年${md(start)} – ${last.slice(0, 4)}年${md(last)}`;
    spendLabel = today >= start && today <= last ? '本周支出' : '该周支出';
    cmpLabel = '较上周同期';
  } else if (mode === 'year') {
    start = y + '-01-01';
    last = y + '-12-31';
    const py = String(+y - 1);
    prevStart = py + '-01-01';
    prevLast = y === today.slice(0, 4) ? py + today.slice(4, 10) : py + '-12-31';
    a = records(y);
    due = sum(schedule(start, last), value);
    compare = total(a) - total(recordsInRange(prevStart, prevLast));
    titleDate = y + '年';
    spendLabel = y === today.slice(0, 4) ? '本年支出' : y + '年支出';
    cmpLabel = '较去年同期';
  } else {
    const p = month(d);
    start = p + '-01';
    last = end(d);
    const prevD = move(d, -1);
    const pm = month(prevD);
    const cutoffDay = p === month(today) ? Math.min(day(today), day(end(pm + '-01'))) : day(end(pm + '-01'));
    prevStart = pm + '-01';
    prevLast = pm + '-' + pad(cutoffDay);
    a = records(p);
    due = sum(schedule(start, last), value);
    compare = total(a) - total(recordsInRange(prevStart, prevLast));
    titleDate = y + '年' + +p.slice(5) + '月';
    spendLabel = +p.slice(5) + '月支出';
    cmpLabel = '较上月同期';
  }

  const sp = total(a),
    inc = total(a, 'income'),
    out = a.filter((x) => x.type === 'expense'),
    incList = a.filter((x) => x.type === 'income'),
    elapsedDays = Math.max(1, days(today < start ? start : today < last ? today : last, start) + 1);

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
  const merchants = groups((t) => t.title || category(t.category)[0]);
  if (reportFocusCat >= cats.length) reportFocusCat = 0;
  globalThis._lastWhereData = { cats, merchants, sp };

  // Trend bars card
  let trendCardHtml = '';
  if (mode === 'week') {
    const wkChars = prefs.weekStart === 0 ? '日一二三四五六' : '一二三四五六日';
    const dayRows = Array.from({ length: 7 }, (_, i) => {
      const ds = shift(start, i);
      const dayTx = records(ds);
      const dayExp = total(dayTx);
      const dayInc = total(dayTx, 'income');
      const dayDue = sum(schedule(ds, ds), value);
      return { ds, dayTx, dayExp, dayInc, dayDue, lbl: ds === today ? '今天' : wkChars[i], isToday: ds === today };
    });
    const maxW = Math.max(1, ...dayRows.map((r) => Math.max(r.dayExp + r.dayDue, r.dayInc)));
    trendCardHtml = `<section data-reveal="weekbars">${
      label('每天收支', '<i class="legend"></i>支出　<i class="legend est"></i>预计　<i class="legend in"></i>收入') +
        `<div class="bars weekBars">${join(dayRows, (r, j) => {
          const expH = r.dayExp ? Math.max(6, (r.dayExp / maxW) * 100) : 0;
          const dueH = r.dayDue ? Math.max(6, (r.dayDue / maxW) * 100) : 0;
          const incH = r.dayInc ? Math.max(6, (r.dayInc / maxW) * 100) : 0;
          const topVal = r.dayExp + r.dayDue;
          const rawTop = topVal > 0 ? axisMoneyRaw(topVal) : '';
          return btn(
            `<small class="barTopVal" ${rawTop ? `data-pv-real="${esc(rawTop)}" data-pv-mask="••"` : ''}>${topVal > 0 ? esc(axisMoney(topVal)) : ''}</small><div class="barTrack"><i class="barCol" data-col="${j}" style="height:${expH}px"></i><i class="barCol barEst" data-col="${j}" style="bottom:${expH}px;height:${dueH}px"></i><i class="barCol barInc" data-col="${j}" style="height:${incH}px"></i></div><span class="barLbl${r.isToday ? ' isToday' : ''}">${r.lbl}</span>`,
            () => showList(md(r.ds) + ' ' + weekday(r.ds), r.dayTx),
          );
        })}</div>`
    }</section>`;
  } else {
    const months = Array.from({ length: mode === 'year' ? 12 : 6 }, (_, i) =>
      month(move(mode === 'year' ? start : d, mode === 'year' ? i : i - 5)),
    );
    const bars = months.map((m) => [
      total(records(m)),
      total(records(m), 'income'),
      sum(schedule(m + '-01', end(m)), value),
    ]);
    if (mode === 'month') {
      trendCardHtml = `<section data-reveal="sixline">${
        label('近 6 个月', '<i class="legend"></i>支出　<i class="legend est"></i>预计　<i class="legend in"></i>收入') +
        renderSixMonthLineChart(months, bars)
      }</section>`;
    } else {
      const max = Math.max(1, ...bars.map(([e, i, b]) => Math.max(e + b, i)));
      trendCardHtml = `<section data-reveal="yearbars">${
        label('每月收支', '<i class="legend"></i>支出　<i class="legend est"></i>预计　<i class="legend in"></i>收入') +
        `<div class="bars isAnnual">${join(bars, ([v, i, b], j) => btn(`<div><i class="barCol" data-col="${j}" style="height:${(v / max) * 100}px"></i><i class="barCol" data-col="${j}" style="bottom:${(v / max) * 100}px;height:${(b / max) * 100}px"></i><i class="barCol" data-col="${j}" style="height:${(i / max) * 100}px"></i></div><span class="barLbl">${+months[j].slice(5)}月</span>`, () => showList(months[j], records(months[j]))))}</div>`
      }</section>`;
    }
  }

  // Currency bar card
  const curGroups = groups((t) => t.currency);
  const currencyCardHtml = sp
    ? card(
        label('币种') +
          `<div class="curBar">${join(curGroups, ([cur, , v], idx) => `<i style="flex:${Math.max(1, v)};background:${['#5b62e0', '#df7c47', '#17a47b', '#c64b7d', '#3e84db'][idx % 5]}"></i>`)}</div>` +
          join(curGroups, ([cur, rows, v], idx) => {
            const orig = sum(rows, (t) => t.amount);
            const curName = { CNY: '人民币', USD: '美元', EUR: '欧元', GBP: '英镑', JPY: '日元', HKD: '港币', TRY: '土耳其里拉', TWD: '新台币', KRW: '韩元', SGD: '新加坡元', AUD: '澳元', CAD: '加元' }[cur] || cur;
            return btn(
              `<i class="whereDot" style="background:${['#5b62e0', '#df7c47', '#17a47b', '#c64b7d', '#3e84db'][idx % 5]}"></i><span class="grow"><b>${esc(curName)}</b>${cur !== 'CNY' ? '<small>' + money(orig, cur) + '</small>' : ''}</span><b class="curVal">${money(v)}</b>`,
              () => showList(curName + '支出', rows),
              'curRow',
            );
          }),
      )
    : '';

  // Fixed subscriptions summary card
  const activeSubs = upcoming();
  const subMonthlyTotal = sum(activeSubs, (s) => value(s) * ({ monthly: 1, week: 52 / 12, quarter: 1 / 3, year: 1 / 12 }[s.period] || 1));
  const subsBannerHtml = activeSubs.length
    ? card(
        btn(
          `<span class="subStackLogos">${join(activeSubs.slice(0, 3), (s) => logo(s.icon || s.category, 30))}</span><span class="grow"><b>固定支出 ${activeSubs.length} 个 · 每月 ${money(subMonthlyTotal)}</b><small>一年约 ${money(subMonthlyTotal * 12)}</small></span>${icon('chevron-right')}`,
          subscriptions,
          'subSummaryBtn',
        ),
      )
    : card(line('周期账单', '暂无', subscriptions));

  // Weekly budget strip inside week summary card
  const weekBudgetHtml =
    mode === 'week'
      ? `<div class="sumDash"></div>` +
        (book.weekBudget > 0
          ? budget(sp, book.weekBudget, '每周预算', () =>
              typeof openBudgetKeypad === 'function' ? openBudgetKeypad('week') : budgetForm(),
            )
          : btn(
              `<span class="wkBudPrompt">${icon('target')}<span>设一个每周预算</span></span>${icon('chevron-right')}`,
              () => (typeof openBudgetKeypad === 'function' ? openBudgetKeypad('week') : budgetForm()),
              'wkBudRow',
            ))
      : '';

  // Month budget card with category budgets entry
  const monthBudgetCardHtml =
    mode === 'month'
      ? `<section data-reveal="budget">${
          budget(sp, book.budget, '月预算', () =>
            typeof openBudgetKeypad === 'function' ? openBudgetKeypad('month') : budgetForm(),
          ) +
            renderMonthCatBudgetsPreview(out) +
            `<div class="sumDash"></div>` +
            btn(
              `<span class="wkBudPrompt">${icon('layout-grid')}<span>按分类设预算</span></span><small>${Object.values(book.catBudgets || {}).filter((v) => v > 0).length ? Object.values(book.catBudgets || {}).filter((v) => v > 0).length + ' 个已设 ' : ''}${icon('chevron-right')}</small>`,
              () => (typeof categoryBudgetsPage === 'function' ? categoryBudgetsPage() : budgetForm()),
              'wkBudRow',
            )
        }</section>`
      : '';

  const insights = computeInsights(mode, d);
  const modeIndex = ['week', 'month', 'year'].indexOf(mode);

  return (
    row(
      '<h1>报告</h1>',
      `<div class="reportTopTools">${eye('report')}${pill(['周', '月', '年'], modeIndex, (i) => {
        const nextMode = ['week', 'month', 'year'][i];
        if (nextMode === reportMode) return;
        reportAnimDir = i > modeIndex ? 1 : -1;
        reportMode = nextMode;
        annual = nextMode === 'year';
        reportFocusCat = 0;
        render();
      })}</div>`,
      'title',
    ) +
    row(
      circ('chevron-left', () => step(-1), '上一期'),
      btn(
        esc(titleDate),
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
    card(
      `<div class="sumTop"><small>${esc(spendLabel)}</small><small class="tag ${compare <= 0 ? 'is-down' : 'is-up'}">${compare > 0 ? '↗ ' : '↘ '}${money(Math.abs(compare))} ${cmpLabel}</small></div>` +
        `<h2 class="sumMain">${money(sp, 'CNY', true)}</h2>` +
        (due > 0 ? `<small class="sumDue">还有 ${money(due)} 周期账单要扣，预计共 ${money(sp + due)}</small>` : '') +
        `<div class="stats">${btn(`<small>收入 ›</small><b class="profit">${money(inc)}</b>`, () => showList('本期收入', incList), 'statBtn')}<div><small>结余</small><b class="${inc - sp < 0 ? 'dangerTxt' : ''}">${inc - sp < 0 ? '-' : ''}${money(Math.abs(inc - sp))}</b></div><div><small>日均支出</small><b>${money(sp / elapsedDays)}</b></div></div>` +
        weekBudgetHtml,
    ) +
    monthBudgetCardHtml +
    trendCardHtml +
    `<section class="whereCard" id="spendWhereCard" data-reveal="where">${row(
      '<b>支出去向</b>',
      pill(['分类', '商户'], reportWhereMode, (i) => {
        if (reportWhereMode === i) return;
        reportWhereMode = i;
        const wrap = $('#spendWhereCard .pill');
        if (wrap) {
          wrap.querySelectorAll('button').forEach((b, idx) => b.classList.toggle('current', idx === i));
          if (typeof syncPillIndicator === 'function') syncPillIndicator(wrap, true);
        }
        const host = $('#spendWhereBody');
        if (host && globalThis._lastWhereData) {
          host.innerHTML = renderSpendWhereBody(globalThis._lastWhereData);
        }
      }),
      'whereHead',
    )}<div id="spendWhereBody">${renderSpendWhereBody({ cats, merchants, sp })}</div></section>` +
    currencyCardHtml +
    subsBannerHtml +
    renderInsightsSection(insights, out) +
    renderMoreDataCard(d, mode) +
    `</div>`
  );
}
function accountKindLabel(kind) {
  const hit = accountKinds.find((x) => x[0] === kind);
  return hit ? hit[1] : '';
}
function renderCardCoverHtml(a) {
  if (!a.cover) return '';
  const fit = a.coverFit === 'contain' ? 'contain' : 'cover';
  const pos = a.coverPos === 'top' ? '50% 18%' : a.coverPos === 'bottom' ? '50% 82%' : '50% 50%';
  const backdrop =
    fit === 'contain'
      ? `<img class="cardCoverBlur" src="${esc(a.cover)}" alt="" aria-hidden="true">`
      : '';
  return `<span class="cardCoverLayer fit-${fit}" aria-hidden="true">${backdrop}<img class="cardCoverImg" src="${esc(a.cover)}" style="object-fit:${fit};object-position:${pos}" alt=""><i class="cardCoverScrim"></i></span>`;
}
function walletCard(a, mini = false) {
  let due = upcoming().find((s) => s.accountId === a.id && shortage(s) > 0),
    c = cardColors[a.color] || '#347cc6',
    hasCover = !!a.cover,
    pale = !hasCover && a.color === 7,
    kindLbl = accountKindLabel(a.kind),
    brandSvg = a.brand && icons['net-' + a.brand] ? `<span class="cardBrandMark">${icons['net-' + a.brand]}</span>` : '',
    last4Html = a.last4 ? `<span class="cardLast4">•••• ${esc(a.last4)}</span>` : '';

  let topRow = mini
    ? row(logo(a.icon, 24) + '<b class="cardName">' + esc(a.name) + '</b>', kindLbl ? `<small class="miniKind">${esc(kindLbl)}</small>` : '')
    : row(
        logo(a.icon, 32) +
          `<span class="cardMeta"><b>${esc(a.name)}</b><small class="cardTag">${esc(a.currency)}${kindLbl ? ' · ' + esc(kindLbl) : ''}${due ? ' · 差 ' + money(shortage(due)) : a.track === false ? ' · 不跟踪余额' : a.inNetWorth === false ? ' · 不计净资产' : ''}</small></span>`,
        `<span class="cardPeekBal">${money(a.balance, a.currency, true)}</span>`,
        'cardTopRow',
      );
  return btn(
    `<div class="plastic ${pale ? 'pale' : ''}${hasCover ? ' hasCover' : ''}" style="--c:${esc(c)}">${renderCardCoverHtml(a)}<div class="cardContent">${topRow}
 <div class="cardBottom"><div class="cardBalRow"><small>${mini ? '' : a.track === false ? '不跟踪余额' : '余额'}${!mini && last4Html ? ' ' + last4Html : ''}</small>${!mini ? brandSvg : ''}</div>${row('<strong>' + money(a.balance, a.currency, true) + '</strong>', mini ? brandSvg : '<small>≈ ' + money(a.balance * fx(a.currency)) + '</small>')}
 <small class="cardFootNote">${due ? md(due.date) + ' 不足 · 差 ' + money(shortage(due)) : mini ? esc(a.currency) + ' · ' + money(a.balance * fx(a.currency)) : book.methods.length > 1 ? '点主卡展开 · 左右滑动换卡' : '查看账户流水　›'}</small></div></div></div>`,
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
    gap = sum(upcoming(), shortage),
    netAccounts = book.methods.filter((x) => accountInNetWorth(x));
  let curBookName =
    typeof currentBookMeta === 'function' ? currentBookMeta().name : demo ? '示例账本' : '个人账本';
  return (
    row(
      '<h1>钱包</h1>',
      `<div class="tools">${circ('search', search, '搜索')}${circ('settings', settings, '设置')}</div>`,
      'title',
    ) +
    `<div class="walletNetHead"><small>净资产</small>${eye('wallet')}</div><h1>${money(
      sum(netAccounts, (x) => x.balance * fx(x.currency)) - owed,
      'CNY',
      true,
    )}</h1><small>${book.methods.length} 个账户 · 已折算人民币　${gap > 0 ? '<b class="dangerTxt">缺口 ' + money(gap) + '</b>' : '账单充足'}</small>
 <div class="walletBar">${book.methods.length > 1 ? btn(walletOpen ? '收起卡包 ▴' : '展开卡包 ▾', () => toggleWalletStack(), 'walletToggle', '切换卡包收起或适度展开') : '<i></i>'}${btn('＋ 添加账户', () => editAccount(), 'link walletAdd')}</div>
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
