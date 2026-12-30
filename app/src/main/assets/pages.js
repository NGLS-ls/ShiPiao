'use strict';
function ticket(t) {
  return `<div class="ticket">${logo(t.icon || t.category, 64)}<b>${esc(t.title || category(t.category)[0])}</b><small>${md(t.date)} ${weekday(t.date)}</small><div class="tear"></div><strong>${money(value(t), 'CNY', true)}</strong><small>${t.currency === 'CNY' ? (t.time ? '已记账' : periods[t.period]) : money(t.amount, t.currency)}</small></div>`;
}
function budget(spent) {
  let limit = book.budget,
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
  let leftHtml = limit
    ? `<span class="budgetTopLeft"><small>月预算</small><b class="budgetPct">${book.hide ? '••%' : used + '%'}</b><em class="budgetTag">· ${tag}</em></span>`
    : `<span class="budgetTopLeft"><small>月预算</small><b class="budgetPct">未设置</b><em class="budgetTag">· 点击设定</em></span>`;
  let rightHtml = limit
    ? `<span class="budgetTopRight"><small>${spent > limit ? '超出' : '还剩'}</small><b class="budgetRemain">${money(Math.abs(limit - spent))}</b></span>`
    : `<span class="budgetTopRight"><b class="budgetRemain">设置 ›</b></span>`;
  return btn(
    `<span class="budgetTop">${leftHtml}${rightHtml}</span>` +
      `<span class="budgetSegs" aria-hidden="true">${segs}</span>`,
    budgetForm,
    `budget budget-${state}`,
    '每月预算',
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
  return `<header class="homeHead">${row(`<div><h1 id="distance">${when(focusDate)}</h1><div class="dayRow"><span id="dayLabel">${weekday(focusDate)} · ${md(focusDate)}</span>${btn(esc(curBookName) + ' ▾', booksPage, 'bookPill' + (demo ? ' isDemo' : ''), '切换或管理账本')}</div></div>`, `<div class="tools${hasActiveUpdate() ? ' hasUpdate' : ''}" id="homeTools"><span id="updateSlot">${renderHomeUpdateBtn()}</span>${circ('bot', assistant, '助手')}${circ('search', search, '搜索')}</div>`)}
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
function axisMoney(v) {
  if (book.hide) return '••';
  if (v <= 0) return '0';
  if (v >= 10000) return (v / 10000).toFixed(1).replace(/\.0$/, '') + 'w';
  if (v >= 1000) return (v / 1000).toFixed(1).replace(/\.0$/, '') + 'k';
  return String(Math.round(v));
}
function fmtPct(v) {
  if (v == null || !Number.isFinite(v)) return '—';
  const r = Math.round(v * 10) / 10;
  return (r > 0 ? '+' : '') + r.toFixed(Math.abs(r) >= 100 ? 0 : 1) + '%';
}
function renderMoreDataBody(d, isAnnual, mode) {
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

  if (!isAnnual) {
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

    // Mode 1: This month vs last month cumulative comparison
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
      const cutoff = y === thisYear && i + 1 === elapsedM
        ? prefix + '-' + pad(Math.min(day(today), day(end(prefix + '-01'))))
        : end(prefix + '-01');
      return total(records(prefix).filter((t) => t.time.slice(0, 10) <= cutoff), type);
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
    const xTicks = [1, 4, 7, 10, 12].filter((m) => m <= elapsedM)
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

  // Annual Mode 1: Month-over-Month (MoM) diverging bar chart + YoY reference dots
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
  const validMoms = momArr
    .map((v, i) => (v == null ? null : { m: i + 1, v }))
    .filter(Boolean);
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
function renderMoreDataCard(d, isAnnual) {
  const mode = typeof reportMoreMode === 'number' ? reportMoreMode : 0;
  const labels = isAnnual ? ['收支趋势', '环比·同比'] : ['每日趋势', '累计对比'];
  return `<section class="moreCard" id="moreDataCard">${row(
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
          host.innerHTML = renderMoreDataBody(reportDate, annual, reportMoreMode);
          if (typeof animateMoreData === 'function') animateMoreData(host);
        }
      }
    }),
    'moreHead',
  )}<div id="moreDataContent">${renderMoreDataBody(d, isAnnual, mode)}</div></section>`;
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
        `<div class="bars ${annual ? 'isAnnual' : ''}">${join(bars, ([v, i, b], j) => btn(`<div><i class="barCol" data-col="${j}" style="height:${(v / max) * 100}px"></i><i class="barCol" data-col="${j}" style="bottom:${(v / max) * 100}px;height:${(b / max) * 100}px"></i><i class="barCol" data-col="${j}" style="height:${(i / max) * 100}px"></i></div><span class="barLbl">${+months[j].slice(5)}月</span>`, () => showList(months[j], records(months[j]))))}</div>`,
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
    renderMoreDataCard(d, annual) +
    card(line('周期账单', book.subs.length + ' 个', subscriptions)) +
    `</div>`
  );
}
function walletCard(a, mini = false) {
  let due = upcoming().find((s) => s.accountId === a.id && shortage(s) > 0),
    c = cardColors[a.color] || '#347cc6';
  let topRow = mini
    ? row(logo(a.icon, 22) + '<b>' + esc(a.name) + '</b>', '')
    : row(
        logo(a.icon, 30) +
          `<span class="cardMeta"><b>${esc(a.name)}</b><small class="cardTag">${esc(a.currency)}${due ? ' · 差 ' + money(shortage(due)) : a.track === false ? ' · 不计净资产' : ''}</small></span>`,
        `<span class="cardPeekBal">${money(a.balance, a.currency, true)}</span>`,
        'cardTopRow',
      );
  return btn(
    `<div class="plastic ${a.color === 7 ? 'pale' : ''}" style="--c:${esc(c)}">${topRow}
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
      `<div class="tools">${circ('search', search, '搜索')}${circ('settings', settings, '设置')}</div>`,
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
