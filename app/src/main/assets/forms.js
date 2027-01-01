'use strict';
const field = (label, id, val = '', type = 'text') =>
    `<label><span>${label}</span><input id="${id}" type="${type}" value="${esc(val)}" ${type === 'number' ? 'inputmode="decimal" step="any"' : 'maxlength="80"'}></label>`,
  select = (name, id, options, current) =>
    `<label><span>${name}</span><select id="${id}">${join(options, ([v, l]) => `<option value="${esc(v)}" ${String(v) === String(current) ? 'selected' : ''}>${esc(l)}</option>`)}</select></label>`,
  accountSelect = (id = 'acct', v, name = '支付账户') =>
    select(
      name,
      id,
      book.methods.map((a) => [a.id, a.name + ' · ' + a.currency]),
      v,
    ),
  cats = (type) =>
    typeof visibleCats === 'function'
      ? visibleCats(type)
      : Object.keys(categories).slice(
          ...(type === 'income' ? [14, 20] : type === 'expense' ? [0, 14] : [20, 22]),
        ),
  catSelect = (v = 'daily') =>
    select(
      '分类',
      'cat',
      [...new Set([...cats('expense'), ...(hiddenCats('expense').includes(v) ? [v] : [])])]
        .map((k) => [k, category(k)[0]]),
      v,
    ),
  curr = (v) =>
    select(
      '币种',
      'cur',
      Object.keys(symbols).map((k) => [k, k + ' ' + symbols[k]]),
      v,
    ),
  val = (k) => $('#' + k).value.trim(),
  getMoney = (k) => round(+val(k)),
  ok = (n) => n > 0 && n < 1e10 && Number.isFinite(n),
  submit = (fn, s = '保存') => btn(s, fn, 'submit'),
  del = (fn, s = '删除') => btn(s, () => confirmAction('确定要' + s + '吗？', fn, s), 'destruct'),
  warn = () => toast('请检查名称、日期和金额'),
  removeOne = (key, t) => {
    book[key] = book[key].filter((x) => x.id !== t.id);
    finish('已删除');
  },
  put = (list, item) => {
    let i = list.findIndex((x) => x.id === item.id);
    if (i >= 0) list[i] = item;
    else list.push({ ...item, id: uid() });
  };
function txnDetails(t) {
  let acc = account(t.accountId),
    name = t.title || category(t.category)[0];
  openSheet(
    '流水详情',
    () =>
      receipt(t) +
      card(
        kvRow('类型', { expense: '支出', income: '收入', transfer: '转账' }[t.type]) +
          kvRow('分类', esc(category(t.category)[0])) +
          kvRow('账户', esc(acc?.name || '未指定') + (t.to ? ' → ' + esc(account(t.to)?.name || '未指定') : '')) +
          kvRow('日期', esc(t.time.replace('T', ' ').slice(0, 19))) +
          kvRow('来源', esc(t.source || (t.subId ? '周期账单' : '手动记账'))) +
          (t.note ? kvRow('备注', esc(t.note)) : ''),
      ) +
      (t.subId ? '' : submit(() => entry(t), '编辑流水')) +
      del(() => {
        remove(t);
        finish('已删除 ' + name);
      }, '删除流水'),
  );
}
function entry(original = {}) {
  const normTime = (raw, fallback) => {
    const base = String(raw || fallback || now() + 'T' + timeNow()).trim();
    if (base.length === 10 && /^\d{4}-\d\d-\d\d$/.test(base)) {
      const fbTime = String(fallback || '').length >= 19 ? String(fallback).slice(11, 19) : timeNow();
      return base + 'T' + fbTime;
    }
    if (base.length === 16) {
      const fbSec = String(fallback || '').length >= 19 ? String(fallback).slice(16, 19) : ':00';
      return base + fbSec;
    }
    return base.slice(0, 19);
  };
  const entryCats = (type) => {
    const list = cats(type).slice();
    const keepCat = original.category;
    if (
      keepCat &&
      !list.includes(keepCat) &&
      typeof allCats === 'function' &&
      allCats(type).includes(keepCat)
    ) {
      list.push(keepCat);
    }
    return list;
  };
  const fmtTimePill = (isoStr) => {
    const t = normTime(isoStr, draft.time);
    const dPart = t.slice(0, 10);
    const hms = t.slice(11, 19) || timeNow();
    return (dPart === now() ? '今天' : md(dPart)) + ' ' + hms;
  };
  let draft = {
      type: 'expense',
      accountId: book.methods[0].id,
      time: now() + 'T' + timeNow(),
      ...original,
    },
    expr = draft.amount ? String(draft.amount) : '',
    pickedMerchant = '',
    savingTicket = false;
  draft.time = normTime(draft.time);
  const remember = () => {
    if ($('#note')) draft.note = val('note');
  };
  const result = () => round((expr.match(/[+-]?\d*\.?\d+/g) || []).reduce((t, x) => t + Number(x), 0));
  function tap(k) {
    if (savingTicket) return;
    if (k === '删除') expr = expr.slice(0, -1);
    else if (k === '完成' || k === '再记') {
      remember();
      let n = result();
      if (!draft.time || draft.time < '1900-01-01' || draft.time > '2200-12-31T23:59:59' || !ok(n))
        return warn();
      if (draft.type === 'transfer' && (!draft.to || draft.to === draft.accountId))
        return toast('请选择不同的转入账户');
      if (draft.type !== 'transfer') delete draft.to;
      let origCatDefault = original.category ? category(original.category)[0] : '';
      let keepOrigTitle =
        !!original.title &&
        (original.title !== origCatDefault ||
          (draft.category === original.category && draft.type === original.type));
      let t = {
        ...draft,
        amount: n,
        title: pickedMerchant || (keepOrigTitle ? original.title : category(draft.category)[0]),
        currency:
          original.currency && draft.accountId === original.accountId
            ? original.currency
            : account(draft.accountId).currency,
      };
      if (original.id) remove(original);
      insert(t);
      if (!save()) return;
      const alerts = typeof notifyIfBudgetExceeded === 'function' ? notifyIfBudgetExceeded(t) : [];
      const fmtP = typeof moneyPlain === 'function' ? moneyPlain : money;
      const msg = alerts.length
        ? '已记 ' + t.title + ' · ' + String(alerts[0]?.text || '').split('（')[0]
        : '已记 ' + t.title + ' ' + fmtP(n, t.currency);
      const undoFn = original.id ? null : () => undoTxn(t.id);
      const nextAcct = draft.accountId;
      const topEl = $('article.entry .entryTop');
      const entrySheet = stack.length ? stack[stack.length - 1] : null;
      const complete = (fromTimer) => {
        savingTicket = false;
        const stillSameEntry =
          !fromTimer || (topEl && topEl.isConnected && stack.length > 0 && stack[stack.length - 1] === entrySheet);
        if (stillSameEntry) {
          closeAll();
          render(true);
          if (msg) toast(msg, undoFn);
          if (k === '再记') entry({ accountId: nextAcct });
        } else {
          render(true);
          if (msg) toast(msg, undoFn);
        }
      };
      const allowMotion = !(typeof reduced === 'function' && reduced());
      if (book?.haptic) Phone.haptic();
      if (allowMotion && topEl) {
        savingTicket = true;
        topEl.classList.remove('is-issuing');
        void topEl.offsetWidth;
        topEl.classList.add('is-issuing');
        setTimeout(() => complete(true), 180);
      } else {
        complete(false);
      }
      return;
    } else if (k === '+' || k === '-') expr = String(result()) + k;
    else {
      let last = expr.split(/[+-]/).pop();
      if ((last.includes('.') && (k === '.' || last.split('.')[1].length >= 2)) || last.length >= 11)
        return;
      expr += (k === '.' && !last ? '0' : '') + k;
    }
    amount();
  }
  function amount() {
    let cur =
      original.currency && draft.accountId === original.accountId
        ? original.currency
        : account(draft.accountId)?.currency || 'CNY';
    let sym = symbols[cur] || '¥';
    let amtEl = $('#amount');
    if (!amtEl) return;
    if (!expr) {
      amtEl.innerHTML = `<em>${esc(sym)}</em>0<em>.00</em>`;
    } else if (/^\d+(?:\.\d*)?$/.test(expr)) {
      const [whole, dec] = expr.split('.');
      const wholeFmt = (whole || '0').replace(/\B(?=(\d{3})+(?!\d))/g, ',');
      amtEl.innerHTML =
        `<em>${esc(sym)}</em>${esc(wholeFmt)}` +
        (dec != null ? `<em>.${esc(dec)}</em>` : '');
    } else {
      amtEl.innerHTML = `<em>${esc(sym)}</em>${esc(expr)}`;
    }
  }
  function frequentMerchants(catKey) {
    const defName = category(catKey)[0];
    const counts = new Map();
    for (const t of book.txns) {
      if (t.category !== catKey || t.type !== draft.type || !t.title || t.title === defName) continue;
      const prev = counts.get(t.title) || { title: t.title, icon: t.icon || catKey, n: 0 };
      prev.n++;
      if (t.icon && prev.icon === catKey) prev.icon = t.icon;
      counts.set(t.title, prev);
    }
    return [...counts.values()].sort((a, b) => b.n - a.n).slice(0, 6);
  }
  function updateCategoryVisuals(animatePop = false) {
    let cat = category(draft.category);
    let top = $('.entryTop');
    if (top) {
      top.style.setProperty('--tone', cat[2]);
      top.style.backgroundColor = cat[2];
    }
    let logoWrap = $('#entryLogo');
    if (logoWrap) {
      logoWrap.innerHTML = logo(draft.category, 50);
      if (animatePop && !reduced()) {
        logoWrap.animate(
          [
            { transform: 'scale(0.86)', opacity: 0.72 },
            { transform: 'scale(1.04)', opacity: 1, offset: 0.65 },
            { transform: 'scale(1)', opacity: 1 },
          ],
          { duration: 220, easing: 'cubic-bezier(0.22, 1, 0.36, 1)' },
        );
      }
    }
    let catName = $('#entryCatName');
    if (catName) catName.textContent = pickedMerchant ? `${cat[0]} · ${pickedMerchant}` : cat[0];
  }
  function renderAcctBar() {
    let barAcct = $('#entryAcctSlot');
    if (!barAcct) return;
    if (draft.type === 'transfer') {
      barAcct.innerHTML = '';
      return;
    }
    let curAcc = account(draft.accountId) || book.methods[0];
    draft.accountId = curAcc.id;
    barAcct.innerHTML = `<button type="button" class="entryPill acctPill" id="entryAcctBtn" aria-label="切换支付账户"><span class="pillFace">${logo(curAcc.icon, 22)}<span>${esc(curAcc.name)}</span></span></button>`;
    const acctBtn = $('#entryAcctBtn');
    if (acctBtn) {
      acctBtn.onclick = () => {
        if (book?.haptic) Phone.haptic();
        openAccountPicker(draft.accountId, (id) => {
          draft.accountId = id;
          renderAcctBar();
          amount();
        });
      };
    }
  }
  function renderModeArea() {
    let type = draft.type,
      keys = entryCats(type);
    if (!keys.includes(draft.category)) draft.category = keys[0];
    let host = $('#entryModeArea');
    if (!host) return;
    if (type === 'transfer') {
      let fromAcc = account(draft.accountId) || book.methods[0];
      let toId = draft.to || book.methods.find((x) => x.id !== fromAcc.id)?.id || fromAcc.id;
      let toAcc = account(toId) || fromAcc;
      draft.accountId = fromAcc.id;
      draft.to = toAcc.id;
      const balLine = (a) =>
        a.track === false ? '不计余额' : '余额 ' + money(a.balance, a.currency);
      host.innerHTML = `<div class="transferCards">
        <button type="button" class="transferCard" id="tfFromBtn">
          <small>从</small>
          <div class="tfAcct">${logo(fromAcc.icon, 26)}<b>${esc(fromAcc.name)}</b></div>
          <small class="tfBal">${balLine(fromAcc)}</small>
        </button>
        <span class="transferArrow" aria-hidden="true">${icon('arrow-right')}</span>
        <button type="button" class="transferCard" id="tfToBtn">
          <small>到</small>
          <div class="tfAcct">${logo(toAcc.icon, 26)}<b>${esc(toAcc.name)}</b></div>
          <small class="tfBal">${balLine(toAcc)}</small>
        </button>
      </div>`;
      const fromBtn = $('#tfFromBtn');
      const toBtn = $('#tfToBtn');
      if (fromBtn) {
        fromBtn.onclick = () => {
          if (book?.haptic) Phone.haptic();
          openAccountPicker(
            draft.accountId,
            (id) => {
              draft.accountId = id;
              renderModeArea();
            },
            '转出账户',
          );
        };
      }
      if (toBtn) {
        toBtn.onclick = () => {
          if (book?.haptic) Phone.haptic();
          openAccountPicker(
            draft.to,
            (id) => {
              draft.to = id;
              renderModeArea();
            },
            '转入账户',
          );
        };
      }
    } else {
      const freq = frequentMerchants(draft.category);
      const freqHtml = freq.length
        ? `<div class="cgFreqWrap"><small class="cgFreqTitle">常去</small><div class="cgFreqRow">${join(
            freq,
            (m) =>
              `<button type="button" class="cgFreqItem ${pickedMerchant === m.title ? 'on' : ''}" data-freq="${esc(m.title)}">${logo(m.icon, 36)}<span>${esc(m.title)}</span></button>`,
          )}</div></div>`
        : '';
      host.innerHTML =
        `<div class="categories">${join(
          keys,
          (k) =>
            `<button type="button" data-cat="${esc(k)}" class="${k === draft.category ? 'on' : ''}">${logo(k, 38)}${esc(category(k)[0])}</button>`,
        )}<button type="button" class="catManageTile" data-manage-cat="1"><span class="manageIcon">${icon('sliders-horizontal')}</span>管理</button></div>` +
        freqHtml;
      const grid = host.querySelector('.categories');
      if (grid) {
        grid.onclick = (e) => {
          const mg = e.target.closest('button[data-manage-cat]');
          if (mg) {
            if (book.haptic) Phone.haptic();
            remember();
            return openCategoryManager(draft.type);
          }
          const btnEl = e.target.closest('button[data-cat]');
          if (!btnEl) return;
          const k = btnEl.dataset.cat;
          if (!k || k === draft.category) return;
          if (book.haptic) Phone.haptic();
          draft.category = k;
          pickedMerchant = '';
          const prevScroll = grid.scrollTop;
          renderModeArea();
          const nextGrid = host.querySelector('.categories');
          if (nextGrid) nextGrid.scrollTop = prevScroll;
          updateCategoryVisuals(true);
        };
      }
      const freqRow = host.querySelector('.cgFreqRow');
      if (freqRow) {
        freqRow.onclick = (e) => {
          const item = e.target.closest('button[data-freq]');
          if (!item) return;
          if (book.haptic) Phone.haptic();
          const name = item.dataset.freq;
          pickedMerchant = pickedMerchant === name ? '' : name;
          freqRow.querySelectorAll('.cgFreqItem').forEach((b) =>
            b.classList.toggle('on', b.dataset.freq === pickedMerchant),
          );
          updateCategoryVisuals(false);
        };
      }
    }
    renderAcctBar();
    updateCategoryVisuals(false);
    amount();
  }
  openSheet(
    '',
    () => {
      let type = draft.type,
        keys = entryCats(type);
      if (!keys.includes(draft.category)) draft.category = keys[0];
      let cat = category(draft.category);
      return `<div class="entryTop" style="--tone:${esc(cat[2])}">${row(
        circ('x', back, '取消') +
          pill(['支出', '收入', '转账'], ['expense', 'income', 'transfer'].indexOf(type), (i) => {
            const nextType = ['expense', 'income', 'transfer'][i];
            if (nextType === draft.type) return;
            remember();
            draft.type = nextType;
            pickedMerchant = '';
            const pillWrap = $('.entryTop .pill');
            if (pillWrap) {
              pillWrap.querySelectorAll('button').forEach((b, idx) => b.classList.toggle('current', idx === i));
              syncPillIndicator(pillWrap, true);
            }
            renderModeArea();
          }),
        '<i></i>',
      )}
   <div id="entryLogo">${logo(draft.category, 50)}</div><b id="entryCatName">${esc(cat[0])}</b><h1 id="amount"></h1></div>
   <div class="entryBody"><div id="entryModeArea"></div>
    <div class="entryBar">
      <div id="entryAcctSlot"></div>
      <button type="button" class="entryPill timePill" id="entryTimeBtn" aria-label="选择交易时间"><span class="pillFace">${icon('calendar-days')}<span id="entryTimeText">${esc(fmtTimePill(draft.time))}</span></span></button>
      <input id="note" class="entryPill notePill" maxlength="160" value="${esc(draft.note)}" placeholder="备注" aria-label="备注">
    </div>
    <div class="keyboard">${join(['1', '2', '3', '删除', '4', '5', '6', '+', '7', '8', '9', '-', '.', '0', original.id ? '删除' : '再记', '完成'], (k) => btn(k === '删除' ? icon('delete') : k, () => tap(k), '', k))}</div>
    </div>`;
    },
    () => {
      renderModeArea();
      const timeBtn = $('#entryTimeBtn');
      if (timeBtn) {
        timeBtn.onclick = () => {
          if (book?.haptic) Phone.haptic();
          openDateTimePicker(draft.time, (pickedIso) => {
            draft.time = normTime(pickedIso, draft.time);
            const lbl = $('#entryTimeText');
            if (lbl) lbl.textContent = fmtTimePill(draft.time);
          });
        };
      }
      const pillWrap = $('.entryTop .pill');
      if (pillWrap) syncPillIndicator(pillWrap, false);
    },
    'entry',
  );
}
function undoTxn(id) {
  let t = book.txns.find((x) => x.id === id);
  if (t) {
    remove(t);
    finish('已撤销');
  }
}
function quickAdd(q) {
  let t = {
    ...q,
    id: uid(),
    time: now() + 'T' + timeNow(),
    type: 'expense',
    currency: account(q.accountId).currency,
  };
  insert(t);
  const alerts = typeof notifyIfBudgetExceeded === 'function' ? notifyIfBudgetExceeded(t) : [];
  const fmtP = typeof moneyPlain === 'function' ? moneyPlain : money;
  const msg = alerts.length
    ? '已记 ' + q.title + ' · ' + alerts[0].text.split('（')[0]
    : '已记 ' + q.title + ' ' + fmtP(q.amount, t.currency);
  finish(msg, () => undoTxn(t.id));
}
function quickManage() {
  openSheet(
    '随手记',
    () =>
      card(
        join(book.quick, (q) =>
          line(esc(q.title), money(q.amount, account(q.accountId).currency), () => quickEdit(q)),
        ),
      ) + submit(() => quickEdit(), '新增快捷记账'),
  );
}
function quickEdit(q = {}) {
  openSheet(
    '快捷记账',
    () =>
      card(
        field('名称', 'title', q.title) +
          field('金额', 'amt', q.amount, 'number') +
          catSelect(q.category) +
          accountSelect('acct', q.accountId),
      ) +
      submit(() => {
        if (!val('title') || !ok(getMoney('amt'))) return warn();
        put(book.quick, {
          ...q,
          title: val('title'),
          category: val('cat'),
          accountId: val('acct'),
          amount: getMoney('amt'),
        });
        finish('已保存');
      }) +
      (q.id ? del(() => removeOne('quick', q)) : ''),
  );
}
function openBudgetKeypad(scope = 'month', catKey = '', onSaved = null) {
  ensurePrefs();
  const isCat = scope === 'cat' && !!catKey;
  const isWeek = scope === 'week';
  const curVal = isCat ? Number(book.catBudgets?.[catKey] || 0) : isWeek ? Number(book.weekBudget || 0) : Number(book.budget || 0);
  const titleHint = isCat
    ? `${category(catKey)[0]}每月预算（填 0 不设）`
    : isWeek
      ? '每周预算（填 0 不设预算）'
      : '每月预算（填 0 不设预算）';
  let expr = curVal > 0 ? String(curVal) : '';
  const monthSpent = isCat
    ? total(records(month(now())).filter((t) => t.type === 'expense' && t.category === catKey))
    : 0;
  const avgM = isCat ? catAvgMonthly(catKey) : 0;

  const paintDisp = () => {
    const el = $('#bkVal');
    if (!el) return;
    if (!expr) {
      el.innerHTML = '<em>¥</em>0';
      return;
    }
    const [w, d] = expr.split('.');
    const wFmt = (w || '0').replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    el.innerHTML = `<em>¥</em>${esc(wFmt)}${d != null ? '<em>.' + esc(d) + '</em>' : ''}`;
  };
  const press = (k) => {
    if (k === '⌫') {
      expr = expr.slice(0, -1);
    } else if (k === '.') {
      if (expr.includes('.')) return;
      expr = (expr || '0') + '.';
    } else {
      const [w, d] = expr.split('.');
      if (d != null && d.length >= 2) return;
      if (d == null && w.length >= 9) return;
      expr = expr === '0' ? k : expr + k;
    }
    paintDisp();
  };
  const commit = () => {
    const n = expr ? round(Number(expr)) : 0;
    if (!Number.isFinite(n) || n < 0 || n >= 1e10) return toast('请输入有效预算金额');
    if (isCat) {
      if (!book.catBudgets || typeof book.catBudgets !== 'object') book.catBudgets = {};
      if (n > 0) book.catBudgets[catKey] = n;
      else delete book.catBudgets[catKey];
    } else if (isWeek) {
      book.weekBudget = n;
    } else {
      book.budget = n;
    }
    if (!save()) return;
    if (n > 0 && typeof Phone !== 'undefined' && typeof Phone.reminders === 'function') {
      try {
        Phone.reminders();
      } catch (ignored) {}
    }
    stack.pop();
    paintSheet();
    render(true);
    if (typeof onSaved === 'function') onSaved(n);
    toast(n > 0 ? '预算已更新' : '已清除该预算');
  };
  const keys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', '⌫'];
  openSheet(
    '',
    () =>
      `<div class="bkSheet">
        <div class="bkHandle" ${act(back)}></div>
        <div class="bkHint">${esc(titleHint)}</div>
        <div class="bkPill"><span id="bkVal"></span></div>
        ${
          isCat
            ? `<div class="bkRefRow"><span>本月已花 ${money(monthSpent)}${avgM > 0 ? ' · 平时约 ' + money(avgM) : ''}</span>${
                avgM > 0
                  ? btn('按均值设', () => {
                      expr = String(Math.round(avgM));
                      paintDisp();
                    }, 'bkRefChip')
                  : ''
              }</div>`
            : ''
        }
        <div class="bkGrid">${join(keys, (k) =>
          btn(k === '⌫' ? icon('delete') : k, () => press(k), 'bkKey' + (k === '⌫' ? ' is-del' : ''), k === '⌫' ? '退格' : k),
        )}</div>
        ${btn('完成', commit, 'bkDone')}
      </div>`,
    () => paintDisp(),
    'budgetKeypadSheet',
  );
}
function budgetForm() {
  openBudgetKeypad('month');
}
function categoryBudgetsPage() {
  ensurePrefs();
  const buildBody = () => {
    const curM = month(now());
    const outTxns = records(curM).filter((t) => t.type === 'expense');
    const expCats = visibleCats('expense');
    const map = book.catBudgets || {};
    const totalLimit = Number(book.budget || 0);
    const allocatedList = expCats
      .map((k) => ({ k, lim: Number(map[k] || 0), clr: category(k)[2], name: category(k)[0] }))
      .filter((x) => x.lim > 0);
    const allocatedSum = sum(allocatedList, (x) => x.lim);
    const baseMax = Math.max(totalLimit, allocatedSum, 1);
    const unalloc = Math.max(0, round(totalLimit - allocatedSum));
    const overAlloc = totalLimit > 0 && allocatedSum > totalLimit ? round(allocatedSum - totalLimit) : 0;

    const allocBar = allocatedList.length
      ? `<div class="cbTicketBar">${join(
          allocatedList,
          (x) => `<i class="cbSeg" style="flex:${x.lim};background:${esc(x.clr)}" title="${esc(x.name)}"></i>`,
        )}${unalloc > 0 ? `<i class="cbSeg is-unalloc" style="flex:${unalloc}"></i>` : ''}</div>`
      : `<div class="cbTicketBar is-empty"><i class="cbSeg is-unalloc" style="flex:1"></i></div>`;

    const allocNote = !allocatedList.length
      ? '还没分到分类里'
      : totalLimit <= 0
        ? `已为 ${allocatedList.length} 个分类设上限，共 ${money(allocatedSum)}`
        : overAlloc > 0
          ? `分类合计超出总预算 ${money(overAlloc)}（已设 ${allocatedList.length} 项）`
          : `已分配 ${money(allocatedSum)} · 未分配 ${money(unalloc)}`;

    return (
      card(
        btn(
          `<span class="cbTopLbl">每月总预算</span><span class="cbTopVal">${totalLimit > 0 ? money(totalLimit) : '未设置'} ${icon('chevron-right')}</span>`,
          () => openBudgetKeypad('month', '', () => paintSheet()),
          'cbTopBtn',
        ) +
          allocBar +
          `<small class="cbAllocNote${overAlloc > 0 ? ' dangerTxt' : ''}">${allocNote}</small>`,
      ) +
      card(
        join(expCats, (k) => {
          const [name, , clr] = category(k);
          const spent = total(outTxns.filter((t) => t.category === k));
          const avg = catAvgMonthly(k);
          const lim = Number(map[k] || 0);
          const over = lim > 0 && spent > lim;
          const pct = lim > 0 ? Math.min(100, Math.round((spent / lim) * 100)) : 0;
          return btn(
            `${logo(k, 40)}<span class="grow"><b>${esc(name)}</b><small>本月 ${money(spent)}${avg > 0 ? '　平时约 ' + money(avg) : ''}</small>${
              lim > 0
                ? `<div class="meter cbMeter"><i style="width:${pct}%;background:${over ? '#db5235' : esc(clr)}"></i></div>`
                : ''
            }</span>${
              lim > 0
                ? `<span class="cbRowRight"><b class="${over ? 'dangerTxt' : ''}">${money(lim)}</b><small class="${over ? 'dangerTxt' : ''}">${over ? '超 ' + money(spent - lim) : '剩 ' + money(lim - spent)}</small></span>`
                : `<span class="cbAddCircle" aria-hidden="true">${icon('plus')}</span>`
            }`,
            () => openBudgetKeypad('cat', k, () => paintSheet()),
            'cbRow',
          );
        }),
      )
    );
  };
  openSheet('分类预算', buildBody);
}
const SUB_PLANS = {
  claude: [
    ['Claude Pro', 20, 'USD', 'monthly'],
    ['Claude Max 5x', 100, 'USD', 'monthly'],
    ['Claude Max 20x', 200, 'USD', 'monthly'],
  ],
  openai: [
    ['ChatGPT Plus', 20, 'USD', 'monthly'],
    ['ChatGPT Pro', 200, 'USD', 'monthly'],
  ],
  googlegemini: [
    ['Google AI Pro', 19.99, 'USD', 'monthly'],
    ['Google AI Ultra', 249.99, 'USD', 'monthly'],
  ],
  perplexity: [
    ['Perplexity Pro', 20, 'USD', 'monthly'],
    ['Perplexity 年付', 200, 'USD', 'year'],
  ],
  github: [
    ['GitHub Pro', 4, 'USD', 'monthly'],
    ['Copilot Pro', 10, 'USD', 'monthly'],
    ['Copilot Pro 年付', 100, 'USD', 'year'],
  ],
  githubcopilot: [
    ['Copilot Pro', 10, 'USD', 'monthly'],
    ['GitHub Pro', 4, 'USD', 'monthly'],
    ['Copilot Pro 年付', 100, 'USD', 'year'],
  ],
  cloudflare: [
    ['Workers Paid', 5, 'USD', 'monthly'],
    ['Cloudflare Pro', 20, 'USD', 'monthly'],
  ],
  vercel: [['Vercel Pro', 20, 'USD', 'monthly']],
  notion: [
    ['Notion Plus', 12, 'USD', 'monthly'],
    ['Notion Plus 年付', 120, 'USD', 'year'],
  ],
  figma: [
    ['Figma Pro', 15, 'USD', 'monthly'],
    ['Figma 年付', 144, 'USD', 'year'],
  ],
  icloud: [
    ['iCloud+ 50GB', 6, 'CNY', 'monthly'],
    ['iCloud+ 200GB', 21, 'CNY', 'monthly'],
    ['iCloud+ 2TB', 68, 'CNY', 'monthly'],
  ],
  spotify: [
    ['Spotify 个人', 11.99, 'USD', 'monthly'],
    ['Spotify 家庭', 19.99, 'USD', 'monthly'],
  ],
  youtube: [
    ['YouTube Premium', 13.99, 'USD', 'monthly'],
    ['YouTube 家庭', 22.99, 'USD', 'monthly'],
  ],
  netflix: [
    ['Netflix 标准', 17.99, 'USD', 'monthly'],
    ['Netflix 高级 4K', 24.99, 'USD', 'monthly'],
  ],
  telegram: [
    ['Telegram Premium', 4.99, 'USD', 'monthly'],
    ['Telegram 年付', 35.99, 'USD', 'year'],
  ],
  x: [
    ['X 订阅 (土区)', 19.4, 'TRY', 'monthly'],
    ['X Premium', 8, 'USD', 'monthly'],
  ],
  bilibili: [
    ['大会员月卡', 25, 'CNY', 'monthly'],
    ['大会员季卡', 68, 'CNY', 'quarter'],
    ['大会员年卡', 233, 'CNY', 'year'],
  ],
  apple: [
    ['Apple Music 个人', 11, 'CNY', 'monthly'],
    ['Apple Music 家庭', 17, 'CNY', 'monthly'],
  ],
};
const CURRENCY_NAMES = {
  CNY: '人民币',
  USD: '美元',
  TRY: '土耳其里拉',
  HKD: '港币',
  EUR: '欧元',
  JPY: '日元',
  GBP: '英镑',
  TWD: '新台币',
  KRW: '韩元',
  SGD: '新元',
  AUD: '澳元',
  CAD: '加元',
};
const SUB_REMIND_OPTIONS = [
  [-1, '不提醒'],
  [0, '当天'],
  [1, '提前 1 天'],
  [3, '提前 3 天'],
  [7, '提前 7 天'],
];
function subRemindText(daysVal) {
  const n = daysVal == null ? 1 : Number(daysVal);
  const found = SUB_REMIND_OPTIONS.find(([v]) => v === n);
  return found ? found[1] : '提前 1 天';
}
function fmtCnYmd(isoDate) {
  if (!isoDate || isoDate.length < 10) return '';
  return `${+isoDate.slice(0, 4)}年${+isoDate.slice(5, 7)}月${+isoDate.slice(8, 10)}日`;
}
function openSubAmountKeypad(curAmount, currency, onCommit) {
  const sym = symbols[currency] || '¥';
  let expr = curAmount > 0 ? String(curAmount) : '';
  const paintDisp = () => {
    const el = $('#bkVal');
    if (!el) return;
    if (!expr) {
      el.innerHTML = `<em>${esc(sym)}</em>0`;
      return;
    }
    const [w, d] = expr.split('.');
    const wFmt = (w || '0').replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    el.innerHTML = `<em>${esc(sym)}</em>${esc(wFmt)}${d != null ? '<em>.' + esc(d) + '</em>' : ''}`;
  };
  const press = (k) => {
    if (k === '⌫') expr = expr.slice(0, -1);
    else if (k === '.') {
      if (expr.includes('.')) return;
      expr = (expr || '0') + '.';
    } else {
      const [w, d] = expr.split('.');
      if (d != null && d.length >= 2) return;
      if (d == null && w.length >= 9) return;
      expr = expr === '0' ? k : expr + k;
    }
    paintDisp();
  };
  const commit = () => {
    const n = expr ? round(Number(expr)) : 0;
    if (!ok(n)) return toast('请输入大于 0 的金额');
    stack.pop();
    paintSheet();
    onCommit(n);
  };
  const keys = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0', '⌫'];
  openSheet(
    '',
    () =>
      `<div class="bkSheet">
        <div class="bkHandle" ${act(back)}></div>
        <div class="bkHint">每期金额（${esc(CURRENCY_NAMES[currency] || currency)}）</div>
        <div class="bkPill"><span id="bkVal"></span></div>
        <div class="bkGrid">${join(keys, (k) =>
          btn(k === '⌫' ? icon('delete') : k, () => press(k), 'bkKey' + (k === '⌫' ? ' is-del' : ''), k === '⌫' ? '退格' : k),
        )}</div>
        ${btn('确定', commit, 'bkDone')}
      </div>`,
    () => paintDisp(),
    'budgetKeypadSheet',
  );
}
function subscriptions() {
  const fmt = typeof moneyRaw === 'function' ? moneyRaw : money;
  const pLbl = (s) => (typeof periodLabel === 'function' ? periodLabel(s) : periods[s.period] || '每月');
  const mFac = (s) => (typeof subMonthlyFactor === 'function' ? subMonthlyFactor(s) : 1);
  const buildBody = () => {
    const prefs = ensurePrefs();
    const activeExp = book.subs
      .filter((s) => !s.paused && s.type !== 'income')
      .sort((a, b) => a.date.localeCompare(b.date));
    const activeInc = book.subs
      .filter((s) => !s.paused && s.type === 'income')
      .sort((a, b) => a.date.localeCompare(b.date));
    const activeAll = [...activeExp, ...activeInc].sort((a, b) => a.date.localeCompare(b.date));
    const pausedList = book.subs
      .filter((s) => s.paused)
      .sort((a, b) => a.date.localeCompare(b.date));
    const monthlyOut = sum(activeExp, (s) => value(s) * mFac(s));
    const yearlyOut = round(monthlyOut * 12);
    const monthlyIn = sum(activeInc, (s) => value(s) * mFac(s));

    const renderSubItem = (s) => {
      const acct = account(s.accountId);
      const isInc = s.type === 'income';
      const titleLine = s.subTitle ? `${esc(s.title)} · ${esc(s.subTitle)}` : esc(s.title);
      const dateMeta = s.paused
        ? `${pLbl(s)} · 已暂停`
        : `${pLbl(s)} · ${md(s.date)}（${when(s.date)}）`;
      return btn(
        `${logo(s.icon || s.category, 44)}<span class="grow cgSubMid"><b>${titleLine}</b><small>${esc(dateMeta)}</small></span><span class="cgSubRight"><b class="${isInc ? 'profit' : ''}">${isInc ? '+' : ''}${fmt(s.amount, s.currency)}</b><small>${esc(acct ? acct.name : '未指定')}</small></span>`,
        () => subDetails(s),
        'cgSubRow' + (s.paused ? ' is-paused' : ''),
      );
    };

    return (
      `<div class="cgSubTopBar">${circ('arrow-left', back, '返回')}<h2>周期账单</h2>${circ('plus', catalogPage, '添加周期账单')}</div>` +
      `<div class="scroll">` +
      `<section class="subHeroCard">
        <div class="subHeroHead">
          <span class="subHeroLbl">每月固定支出</span>
          ${monthlyIn > 0 ? `<span class="subHeroIncBadge">月固定收入 +${fmt(monthlyIn)}</span>` : ''}
        </div>
        <div class="subHeroAmt">${fmt(monthlyOut, 'CNY', true)}</div>
        <small class="subHeroSub">${activeExp.length ? `${activeExp.length} 个在扣 · 一年约 ${fmt(yearlyOut)}` : '还没有在扣的周期支出'}</small>
        <div class="subHeroDivider"></div>
        ${btn(
          `<span class="grow"><b>到期自动记一笔</b><small>每一期到了日期，自动记成一笔支出或收入</small></span><span class="switch ${prefs.autoSettleSubs ? 'checked' : ''}" aria-hidden="true"></span>`,
          () => {
            prefs.autoSettleSubs = !prefs.autoSettleSubs;
            let settledCount = 0;
            if (prefs.autoSettleSubs && !demo && typeof autoSettleDueSubs === 'function') {
              settledCount = autoSettleDueSubs(demo);
            }
            save();
            render(true);
            paintSheet();
            toast(
              prefs.autoSettleSubs
                ? settledCount > 0
                  ? `已开启自动记账，并补记了 ${settledCount} 笔到期账单`
                  : '已开启到期自动记账'
                : '已关闭到期自动记账',
            );
          },
          'subAutoToggle',
        )}
      </section>` +
      (activeAll.length
        ? label('在扣', `${activeAll.length} 个`) + card(join(activeAll, renderSubItem))
        : '') +
      (pausedList.length
        ? label('已暂停', `${pausedList.length} 个`) + card(join(pausedList, renderSubItem))
        : '') +
      (!book.subs.length
        ? empty('还没有周期账单') + submit(catalogPage, '＋ 添加第一笔周期账单')
        : '') +
      `</div>`
    );
  };
  openSheet('', buildBody, null, 'screen subListScreen');
}
function catalogPage() {
  const groups = [
    ['AI 工具', 0, 4],
    ['开发与效率', 4, 10],
    ['影音与云存储', 10, 18],
  ];
  openSheet(
    '',
    () =>
      `<div class="cgSubTopBar">${circ('arrow-left', back, '返回')}<i></i><i></i></div>` +
      `<div class="scroll subCatScroll">
        <div class="subCatHeader">
          <h1>添加周期账单</h1>
          <small>选一个服务，常见套餐会自动填好</small>
        </div>
        <div class="subCatSearch">${icon('search')}<input id="filter" placeholder="搜索 Claude、网盘、音乐…"></div>
        <div class="subQuickGrid">
          ${btn(`<span class="sqBadge sq-inc">${icon('trending-up')}</span><b>周期收入</b><small>工资、收租</small>`, () => editSub({ type: 'income', category: 'salary', title: '工资', amount: 0, currency: 'CNY', period: 'monthly' }), 'subQuickCard')}
          ${btn(`<span class="sqBadge sq-life">${icon('house')}</span><b>固定生活</b><small>房租、话费</small>`, () => editSub({ type: 'expense', category: 'housing', title: '房租', amount: 0, currency: 'CNY', period: 'monthly' }), 'subQuickCard')}
          ${btn(`<span class="sqBadge sq-custom">${icon('plus')}</span><b>自己填一个</b><small>自定义账单</small>`, () => editSub({ type: 'expense', category: 'digital', title: '', amount: 0, currency: 'CNY', period: 'monthly' }), 'subQuickCard')}
        </div>
        ${join(
          groups,
          ([name, start, last]) =>
            `<div class="subCatGroup" data-cat-group="${esc(name)}">${label(name)}<div class="subCatGrid">${join(
              catalog.slice(start, last),
              ([ic, title, amount, , currency = 'USD']) => {
                const shortName = title.split(' ')[0];
                return btn(
                  `${logo(ic, 56)}<span>${esc(shortName)}</span>`,
                  () => editSub({ icon: ic, title, amount, currency, type: 'expense', period: 'monthly', category: 'digital' }),
                  'subCatTile',
                );
              },
            )}</div></div>`,
        )}
      </div>`,
    () => {
      const inp = $('#filter');
      if (!inp) return;
      inp.oninput = () => {
        const q = inp.value.trim().toLowerCase();
        document.querySelectorAll('.subCatGroup').forEach((g) => {
          let visible = 0;
          g.querySelectorAll('.subCatTile').forEach((b) => {
            const hit = !q || b.textContent.toLowerCase().includes(q);
            b.hidden = !hit;
            if (hit) visible++;
          });
          g.hidden = visible === 0;
        });
      };
    },
    'screen subCatalogScreen',
  );
}
function editSub(s = {}) {
  const isEdit = !!s.id;
  const fmt = typeof moneyRaw === 'function' ? moneyRaw : money;
  const draft = {
    id: s.id || '',
    type: s.type === 'income' ? 'income' : 'expense',
    icon: s.icon || '',
    title: s.title || '',
    subTitle: s.subTitle || '',
    amount: Number(s.amount) > 0 ? round(Number(s.amount)) : 0,
    currency: s.currency || 'CNY',
    period: s.period && periods[s.period] ? s.period : 'monthly',
    intervalDays: Number(s.intervalDays) > 0 ? Math.round(Number(s.intervalDays)) : 30,
    date: s.date || now(),
    anchor: s.anchor || day(s.date || now()),
    accountId: s.accountId && account(s.accountId) ? s.accountId : book.methods[0]?.id || 'ali',
    category: s.category || (s.type === 'income' ? 'salary' : 'digital'),
    remindDays: s.remindDays == null ? 1 : Number(s.remindDays),
    note: s.note || '',
    startDate: s.startDate || now(),
    paused: !!s.paused,
  };
  let showMoreCurr = !['CNY', 'USD', 'TRY', 'HKD', 'EUR'].includes(draft.currency);

  const syncTextInputs = () => {
    const tEl = $('#subTitleInput');
    const stEl = $('#subSubInput');
    const nEl = $('#subNoteInput');
    const dEl = $('#subDaysInput');
    if (tEl) draft.title = tEl.value.trim();
    if (stEl) draft.subTitle = stEl.value.trim();
    if (nEl) draft.note = nEl.value.trim();
    if (dEl) draft.intervalDays = Math.max(1, Math.min(3650, Math.round(Number(dEl.value) || 30)));
  };

  const repaintEditor = () => {
    syncTextInputs();
    paintSheet(true);
  };

  const saveSub = () => {
    syncTextInputs();
    if (!draft.title) return toast('请填写账单名称');
    if (!ok(draft.amount)) return toast('请点击上方金额输入有效数值');
    if (!draft.date || draft.date < '1900-01-01' || draft.date > '2200-12-31') return toast('请选择有效日期');
    const nextItem = {
      ...(isEdit ? s : {}),
      id: draft.id || uid(),
      type: draft.type,
      icon: draft.icon,
      title: draft.title,
      subTitle: draft.subTitle,
      amount: draft.amount,
      currency: draft.currency,
      period: draft.period,
      ...(draft.period === 'days' ? { intervalDays: draft.intervalDays } : {}),
      date: draft.date,
      anchor: draft.date === s.date ? s.anchor || day(draft.date) : day(draft.date),
      accountId: draft.accountId,
      category: draft.category,
      remindDays: draft.remindDays,
      note: draft.note,
      startDate: draft.startDate || now(),
      paused: draft.paused,
    };
    if (draft.period !== 'days') delete nextItem.intervalDays;
    put(book.subs, nextItem);
    focusDate = draft.date;
    if (!save()) return;
    if (typeof Phone !== 'undefined' && typeof Phone.reminders === 'function') {
      try {
        Phone.reminders();
      } catch (ignored) {}
    }
    stack.pop();
    if (isEdit && stack.length && stack[stack.length - 1].cls?.includes('subDetailScreen')) {
      stack.pop();
      paintSheet(true);
      subDetails(book.subs.find((x) => x.id === nextItem.id) || nextItem);
    } else if (!isEdit && stack.length && stack[stack.length - 1].cls?.includes('subCatalogScreen')) {
      stack.pop();
      paintSheet();
    } else {
      paintSheet();
    }
    render(true);
    toast(isEdit ? '周期账单已更新' : '已添加周期账单');
  };

  const buildBody = () => {
    const heroHue = tint(draft.icon || draft.category);
    const plans = draft.icon && SUB_PLANS[draft.icon] ? SUB_PLANS[draft.icon] : [];
    const primaryCurrs = ['CNY', 'USD', 'TRY', 'HKD', 'EUR'];
    const shownCurrs = showMoreCurr ? Object.keys(symbols) : primaryCurrs;
    const dateChoices = [-2, -1, 0, 1].map((delta) => shift(draft.date, delta));
    const catList = cats(draft.type);
    const cnyEst = draft.currency !== 'CNY' && draft.amount > 0 ? `≈ ${fmt(round(draft.amount * fx(draft.currency)))} · ` : '';

    return (
      `<div class="subEditWrap" style="--h:${heroHue}">` +
      `<div class="subEditHero">
        <div class="subHeroBar">
          ${circ('arrow-left', back, '返回')}
          <b>${isEdit ? '编辑周期账单' : '新建周期账单'}</b>
          ${btn('保存', saveSub, 'subHeroSaveBtn')}
        </div>
        <div class="subEditLogo">${logo(draft.icon || draft.category, 66)}</div>
        <input id="subTitleInput" class="subTitleField" value="${esc(draft.title)}" placeholder="输入账单名称" maxlength="40">
        <input id="subSubInput" class="subSubField" value="${esc(draft.subTitle)}" placeholder="账号 / 备注名（可不填）" maxlength="32">
        ${btn(
          `<div class="subAmtVal">${draft.amount > 0 ? fmt(draft.amount, draft.currency, true) : `<em>${esc(symbols[draft.currency] || '¥')}</em>0<em>.00</em>`}</div><small>${esc(cnyEst)}点按修改</small>`,
          () => {
            syncTextInputs();
            openSubAmountKeypad(draft.amount, draft.currency, (n) => {
              draft.amount = n;
              paintSheet(true);
            });
          },
          'subAmtHeroBtn',
        )}
      </div>` +
      `<div class="subEditSheet">` +
      `<div class="subFormBlk"><div class="subFormLbl">类型</div><div class="subChipRow">${join(
        [
          ['expense', '周期支出'],
          ['income', '周期收入'],
        ],
        ([k, name]) =>
          btn(
            name,
            () => {
              if (draft.type === k) return;
              draft.type = k;
              const nextCats = cats(k);
              if (!nextCats.includes(draft.category)) draft.category = nextCats[0] || (k === 'income' ? 'salary' : 'digital');
              repaintEditor();
            },
            'subChip' + (draft.type === k ? ' on' : ''),
          ),
      )}</div></div>` +
      (plans.length
        ? `<div class="subFormBlk"><div class="subFormLbl">常见套餐</div><div class="subChipCol">${join(
            plans,
            ([pName, pAmt, pCur, pPer]) => {
              const matched = draft.title === pName && Math.abs(draft.amount - pAmt) < 0.01 && draft.currency === pCur && draft.period === pPer;
              const perTail = pPer === 'year' ? '/年' : pPer === 'quarter' ? '/季' : '';
              return btn(
                `${esc(pName)} · ${fmt(pAmt, pCur)}${perTail}`,
                () => {
                  draft.title = pName;
                  draft.amount = pAmt;
                  draft.currency = pCur;
                  draft.period = pPer;
                  if (!primaryCurrs.includes(pCur)) showMoreCurr = true;
                  repaintEditor();
                },
                'subChip' + (matched ? ' on' : ''),
              );
            },
          )}</div></div>`
        : '') +
      `<div class="subFormBlk"><div class="subFormLbl">币种</div><div class="subChipRow">${join(shownCurrs, (c) =>
        btn(
          `${esc(symbols[c])} ${esc(CURRENCY_NAMES[c] || c)}`,
          () => {
            draft.currency = c;
            repaintEditor();
          },
          'subChip' + (draft.currency === c ? ' on' : ''),
        ),
      )}${
        !showMoreCurr
          ? btn(
              '更多币种',
              () => {
                showMoreCurr = true;
                repaintEditor();
              },
              'subChip is-more',
            )
          : ''
      }</div></div>` +
      `<div class="subFormBlk"><div class="subFormLbl">周期</div><div class="subChipRow">${join(
        [
          ['monthly', '每月'],
          ['quarter', '每季度'],
          ['year', '每年'],
          ['week', '每周'],
          ['halfyear', '每半年'],
          ['days', '按天重复'],
        ],
        ([k, name]) =>
          btn(
            k === 'days' ? icon('repeat') + name : name,
            () => {
              draft.period = k;
              repaintEditor();
            },
            'subChip' + (draft.period === k ? ' on' : ''),
          ),
      )}</div>${
        draft.period === 'days'
          ? `<div class="subDaysRow"><span>每隔</span><input id="subDaysInput" type="number" inputmode="numeric" min="1" max="3650" value="${draft.intervalDays}"><span>天重复一次</span></div>`
          : ''
      }</div>` +
      `<div class="subFormBlk"><div class="subFormLbl">${draft.type === 'income' ? '下次入账' : '下次扣款'}</div><div class="subDateStrip">${join(
        dateChoices,
        (dIso) =>
          btn(
            `<small>${weekday(dIso)}</small><b>${day(dIso)}</b>`,
            () => {
              draft.date = dIso;
              draft.anchor = day(dIso);
              repaintEditor();
            },
            'subDateCard' + (dIso === draft.date ? ' on' : ''),
          ),
      )}${btn(
        `${icon('calendar-days')}<span>其他</span>`,
        () => {
          syncTextInputs();
          if (typeof openDateTimePicker === 'function') {
            openDateTimePicker(draft.date + 'T09:00', (picked) => {
              draft.date = picked.slice(0, 10);
              draft.anchor = day(draft.date);
              paintSheet(true);
            });
          }
        },
        'subDateCard is-other',
      )}</div><small class="subDateHint">当前选择：${fmtCnYmd(draft.date)}（${when(draft.date)}）</small></div>` +
      `<div class="subFormBlk"><div class="subFormLbl">支付方式</div><div class="subChipRow">${join(book.methods, (a) =>
        btn(
          `${logo(a.icon, 22)}<span>${esc(a.name)}</span>`,
          () => {
            draft.accountId = a.id;
            repaintEditor();
          },
          'subChip subAcctChip' + (draft.accountId === a.id ? ' on' : ''),
        ),
      )}</div></div>` +
      `<div class="subFormBlk"><div class="subFormLbl">分类</div><div class="subChipRow">${join(catList, (k) =>
        btn(
          esc(category(k)[0]),
          () => {
            draft.category = k;
            repaintEditor();
          },
          'subChip' + (draft.category === k ? ' on' : ''),
        ),
      )}</div></div>` +
      `<div class="subFormBlk"><div class="subFormLbl">提醒</div><div class="subChipRow">${join(
        SUB_REMIND_OPTIONS,
        ([v, name]) =>
          btn(
            name,
            () => {
              draft.remindDays = v;
              repaintEditor();
            },
            'subChip' + (draft.remindDays === v ? ' on' : ''),
          ),
      )}</div>${demo ? '<small class="subDateHint">示例账本里的账单不会真的发通知</small>' : ''}</div>` +
      `<div class="subFormBlk"><div class="subFormLbl">备注</div><input id="subNoteInput" class="subNoteField" value="${esc(draft.note)}" placeholder="比如：学生优惠到 6 月" maxlength="80"></div>` +
      submit(saveSub, isEdit ? '保存修改' : '添加周期账单') +
      `</div></div>`
    );
  };

  openSheet('', buildBody, null, 'screen darkHero subEditScreen');
}
function subDetails(s) {
  const fmt = typeof moneyRaw === 'function' ? moneyRaw : money;
  const pLbl = typeof periodLabel === 'function' ? periodLabel(s) : periods[s.period] || '每月';
  const mFac = typeof subMonthlyFactor === 'function' ? subMonthlyFactor(s) : 1;
  const isInc = s.type === 'income';
  const acct = account(s.accountId);
  const hist = typeof subHistory === 'function' ? subHistory(s) : [];
  const histSum = sum(hist, value);
  const earliestHistDate = hist.length ? hist[hist.length - 1].time.slice(0, 10) : '';
  const startDisp = fmtCnYmd(s.startDate || earliestHistDate || s.date);
  const prefs = ensurePrefs();
  const countdownText = s.paused
    ? `已暂停 · 原定 ${md(s.date)}`
    : `${isInc ? '下次入账' : '下次扣款'} ${md(s.date)} · ${when(s.date)}`;
  const remindDisp = subRemindText(s.remindDays) + (demo && s.remindDays !== -1 ? ' · 示例不发通知' : '');

  openSheet(
    '',
    () =>
      `<div class="subDetailCanvas" style="--h:${tint(s.icon || s.category)}">
        <div class="subDetailTop">
          ${circ('arrow-left', back, '返回')}
          ${circ('pencil', () => editSub(s), '编辑账单')}
        </div>
        <div class="subDetailScroll">
          <div class="subDetailStage">
            <div class="subDetailTicketWrap">${ticket(s)}</div>
            <div class="subCountPill${s.paused ? ' is-paused' : ''}">${esc(countdownText)}</div>
          </div>
          <div class="subOpsRow">
            ${
              s.paused
                ? ''
                : btn(`${icon('badge-check')}<span>${isInc ? '标记已收' : '标记已扣'}</span>`, () => {
                    settle(s);
                    finish((isInc ? '已入账' : '已扣款') + '，下次 ' + md(s.date));
                  }, 'subOpBtn')
            }
            ${btn(`${icon(s.paused ? 'play' : 'pause')}<span>${s.paused ? '恢复' : '暂停'}</span>`, () => {
              s.paused = !s.paused;
              finish(s.paused ? '已暂停' : '已恢复');
            }, 'subOpBtn')}
            ${btn(`${icon('x')}<span>取消账单</span>`, () => {
              confirmAction('确定要取消这笔周期账单吗？历史流水不会被删除。', () => removeOne('subs', s), '取消账单');
            }, 'subOpBtn is-danger')}
          </div>
          <section class="subInfoCard">
            ${kvRow('类型', isInc ? '周期收入' : '周期支出')}
            ${kvRow('金额', `${fmt(s.amount, s.currency)}${s.currency !== 'CNY' ? ' &nbsp;≈ ' + fmt(value(s)) : ''}`)}
            ${kvRow('周期', esc(pLbl))}
            ${kvRow('月均', fmt(value(s) * mFac))}
            ${kvRow('支付方式', acct ? `<span class="subAcctPill">${logo(acct.icon, 20)}<span>${esc(acct.name)}</span></span>` : '未指定')}
            ${kvRow('分类', esc(category(s.category)[0]))}
            ${kvRow('开始于', esc(startDisp))}
            ${kvRow(isInc ? '已记录的收入' : '已记录的支出', `${fmt(histSum)} · ${hist.length} 笔`)}
            ${kvRow('自动记账', prefs.autoSettleSubs ? '到期自动记一笔' : '仅提醒，手动记账')}
            ${kvRow('提醒', esc(remindDisp))}
            ${s.note ? kvRow('备注', esc(s.note)) : ''}
          </section>
          <div class="subHistSec">
            ${label(isInc ? '收款记录' : '扣款记录', hist.length ? `${hist.length} 笔` : '')}
            ${
              hist.length
                ? `<div class="subHistStrip">${join(hist, (t) => {
                    const dStr = t.time.slice(0, 10);
                    const stampDate = `${+dStr.slice(5, 7)}.${+dStr.slice(8, 10)}`;
                    return btn(
                      `<span class="shDate">${md(dStr)}</span><small class="shState">${isInc ? '已收' : '已扣'}</small><b class="shAmt">${fmt(t.amount, t.currency)}</b><span class="shStamp${isInc ? ' is-inc' : ''}"><i>${isInc ? 'IN' : 'PAID'} ${stampDate}</i><em>${isInc ? '已收' : '已扣'}</em></span>`,
                      () => txnDetails(t),
                      'subHistStub',
                    );
                  })}</div>`
                : `<div class="subHistEmpty">还没有历史记录，点击上方「${isInc ? '标记已收' : '标记已扣'}」即可记录第一笔</div>`
            }
          </div>
        </div>
      </div>`,
    null,
    'screen darkHero subDetailScreen',
  );
}
function adjust(a) {
  openSheet(
    '调整余额',
    () =>
      card(field(esc(a.name), 'bal', a.balance, 'number')) +
      '<p>调整余额不计入收支。</p>' +
      submit(() => {
        const bal = getMoney('bal');
        if (!val('bal') || !Number.isFinite(bal) || Math.abs(bal) >= 1e10) return warn();
        a.balance = bal;
        finish('余额已调整');
      }),
  );
}
function editAccount(a = {}) {
  let color = a.color ?? 0,
    ic = a.icon || 'icbc',
    kind = a.kind || (a.id ? 'wallet' : 'debit'),
    brand = a.brand || '',
    track = a.track !== false,
    inNet = a.inNetWorth !== false,
    cover = a.cover || '',
    coverFit = a.coverFit || 'cover',
    coverPos = a.coverPos || 'center',
    coverDim = a.coverDim || '',
    iconQuery = '';

  const iconList =
    typeof bankIconKeys === 'object' && Array.isArray(bankIconKeys)
      ? bankIconKeys
      : ['icbc', 'abc', 'ccb', 'boc', 'cmb', 'bocom', 'psbc', 'alipay', 'wechat', 'credit-card', 'banknote', 'wallet', 'appstore', 'circle-dollar-sign', 'landmark'];

  const iconNameOf = (k) =>
    (typeof bankPalette === 'object' && bankPalette[k]?.[0]) ||
    {
      'credit-card': '银行卡',
      banknote: '现金',
      wallet: '钱包',
      'circle-dollar-sign': '外币卡',
      landmark: '机构',
    }[k] ||
    k;
  const iconShortOf = (k) =>
    ({
      unionpay: '云闪付',
      huabei: '花呗',
      appstore: '商店',
      apple: 'Apple',
      alipay: '支付宝',
      wechat: '微信',
    })[k] || iconNameOf(k).slice(0, 4);

  const updatePreview = () => {
    const host = $('#acctLivePreview');
    if (!host) return;
    const nameVal = $('#title')?.value.trim() || '账户名称';
    const last4Val = ($('#last4')?.value || '').replace(/\D/g, '').slice(0, 4);
    const curVal = $('#cur')?.value || a.currency || 'CNY';
    const balNum = round(Number($('#bal')?.value || 0)) || 0;
    const mockAcc = {
      id: a.id || 'preview',
      name: nameVal,
      icon: ic,
      color,
      balance: balNum,
      currency: curVal,
      kind,
      brand,
      last4: last4Val,
      track,
      inNetWorth: inNet,
      cover,
      coverFit,
      coverPos,
    };
    const c = cardColors[color] || '#34479e';
    const hasCover = !!cover;
    const pale = !hasCover && color === 7;
    const kindLbl = accountKindLabel(kind);
    const brandSvg = brand && icons['net-' + brand] ? `<span class="cardBrandMark">${icons['net-' + brand]}</span>` : '';
    host.innerHTML = `<div class="plastic acctPreviewCard ${pale ? 'pale' : ''}${hasCover ? ' hasCover' : ''}" style="--c:${esc(c)}">${renderCardCoverHtml(mockAcc)}<div class="cardContent">${row(
      logo(ic, 34) + `<span class="cardMeta"><b>${esc(nameVal)}</b><small class="cardTag">${esc(curVal)}${last4Val ? ' · •••• ' + esc(last4Val) : ''}</small></span>`,
      kindLbl ? `<span class="previewKind">${esc(kindLbl)}</span>` : '',
      'cardTopRow',
    )}<div class="cardBottom"><div class="cardBalRow"><small>${track ? '余额' : '不跟踪余额'}</small>${brandSvg}</div><strong>${money(balNum, curVal, true)}</strong></div></div></div>`;
  };

  const renderCoverControls = () => {
    const slot = $('#coverCtrlSlot');
    if (!slot) return;
    if (!cover) {
      slot.innerHTML = '';
      return;
    }
    slot.innerHTML = `<div class="coverAdjustBox">
      <div class="coverAdjustRow"><small>尺寸适配${coverDim ? ' · ' + esc(coverDim) : ''}</small><div class="coverChips">${join(
        [
          ['cover', '自适应铺满'],
          ['contain', '完整留白'],
        ],
        ([v, l]) =>
          `<button type="button" class="miniChip ${coverFit === v ? 'on' : ''}" data-cfit="${v}">${l}</button>`,
      )}</div></div>
      <div class="coverAdjustRow"><small>构图焦点</small><div class="coverChips">${join(
        [
          ['top', '偏上'],
          ['center', '居中'],
          ['bottom', '偏下'],
        ],
        ([v, l]) =>
          `<button type="button" class="miniChip ${coverPos === v ? 'on' : ''}" data-cpos="${v}">${l}</button>`,
      )}</div></div>
    </div>`;
    slot.querySelectorAll('[data-cfit]').forEach((b) => {
      b.onclick = () => {
        coverFit = b.dataset.cfit;
        renderCoverControls();
        updatePreview();
      };
    });
    slot.querySelectorAll('[data-cpos]').forEach((b) => {
      b.onclick = () => {
        coverPos = b.dataset.cpos;
        renderCoverControls();
        updatePreview();
      };
    });
  };

  const applyPickedCover = (dataUrl, w, h) => {
    cover = dataUrl;
    if (w && h) {
      const ratio = w / h;
      coverDim = ratio > 1.25 ? `横图 ${w}×${h}` : ratio < 0.85 ? `竖图 ${w}×${h}` : `方图 ${w}×${h}`;
      coverFit = 'cover';
      coverPos = ratio < 0.85 ? 'center' : 'center';
    } else {
      coverDim = '已自适应';
    }
    const clearBtn = $('#clearCoverBtn');
    if (clearBtn) clearBtn.hidden = false;
    renderCoverControls();
    updatePreview();
    toast('已导入并自适应卡面底图');
  };

  globalThis.onAccountCoverPicked = (dataUrl, w, h) => {
    applyPickedCover(dataUrl, w, h);
  };

  const pickCoverFile = () => {
    if (typeof Phone !== 'undefined' && typeof Phone.pickAccountCover === 'function') {
      Phone.pickAccountCover();
      return;
    }
    const inp = $('#coverFileInput');
    if (inp) inp.click();
  };

  openSheet(
    a.id ? '编辑账户' : '添加账户',
    () =>
      `<div id="acctLivePreview" class="acctLivePreview"></div>` +
      card(
        field('名称', 'title', a.name) +
          `<label><span>卡号后四位</span><input id="last4" type="text" inputmode="numeric" maxlength="4" placeholder="可不填" value="${esc(a.last4 || '')}"></label>` +
          `<div class="acctBlock"><small class="acctBlkLbl">类型</small><div class="chipWrap" id="kindChips">${join(
            accountKinds,
            ([k, l]) => `<button type="button" class="acctChip ${kind === k ? 'on' : ''}" data-kind="${esc(k)}">${esc(l)}</button>`,
          )}</div></div>` +
          curr(a.currency || 'CNY') +
          field('当前余额', 'bal', a.balance ?? 0, 'number') +
          `<div class="switchRow"><div class="grow"><b>跟踪余额</b><small>记账时余额自动增减，并推演待扣是否充足</small></div><button type="button" id="trackSw" class="switch ${track ? 'checked' : ''}" aria-label="跟踪余额"></button></div>` +
          `<div class="switchRow"><div class="grow"><b>算进净资产</b><small>饭卡、公积金、帮人管的钱可以关掉</small></div><button type="button" id="netSw" class="switch ${inNet ? 'checked' : ''}" aria-label="算进净资产"></button></div>`,
      ) +
      card(
        `<div class="acctBlockHead"><b>图标与银行标识</b><input id="iconFilter" class="miniSearch" placeholder="搜银行/支付…" value=""></div>` +
          `<div class="bankIconGrid" id="bankIconGrid">${join(iconList, (k) =>
            `<button type="button" class="bankIconBtn ${ic === k ? 'on' : ''}" data-ic="${esc(k)}" data-kw="${esc(iconNameOf(k))}" aria-label="${esc(iconNameOf(k))}">${logo(k, 38)}<small>${esc(iconShortOf(k))}</small></button>`,
          )}</div>`,
      ) +
      card(
        `<div class="acctBlockHead"><b>卡面与自定义底图</b><div class="coverBtnGroup"><button type="button" class="miniChip" id="pickCoverBtn">${icon('image')} 相册选图</button><button type="button" class="miniChip" id="clearCoverBtn" ${cover ? '' : 'hidden'}>清除底图</button></div></div>` +
          `<input type="file" id="coverFileInput" accept="image/*" hidden>` +
          `<div id="coverCtrlSlot"></div>` +
          `<div class="choices cardSwatchGrid" id="colorGrid">${join(cardColors, (c, i) =>
            `<button type="button" class="swatchBtn ${!cover && color === i ? 'on' : ''}" data-ci="${i}" aria-label="${esc(cardColorNames[i] || '卡面')}"><i style="background:${c}"></i></button>`,
          )}</div>` +
          `<div class="acctBlock"><small class="acctBlkLbl">卡组织标识</small><div class="chipWrap" id="brandChips">${join(
            cardBrands,
            ([k, l]) => `<button type="button" class="acctChip ${brand === k ? 'on' : ''}" data-brand="${esc(k)}">${esc(l)}</button>`,
          )}</div></div>`,
      ) +
      submit(() => {
        const bal = getMoney('bal');
        if (!val('title') || !val('bal') || !Number.isFinite(bal) || Math.abs(bal) >= 1e10) return warn();
        const l4 = ($('#last4')?.value || '').replace(/\D/g, '').slice(0, 4);
        let id = a.id || uid();
        put(book.methods, {
          ...a,
          id,
          name: val('title'),
          balance: bal,
          color,
          icon: ic,
          kind,
          brand,
          last4: l4,
          currency: val('cur'),
          track,
          inNetWorth: inNet,
          cover,
          coverFit,
          coverPos,
        });
        active = id;
        finish('已保存账户');
      }) +
      (a.id
        ? del(() => {
            if (
              book.methods.length === 1 ||
              [...book.txns, ...book.quick, ...book.subs].some(
                (t) => t.accountId === a.id || t.to === a.id,
              )
            )
              return toast('至少保留一个账户，且不能删除使用中的账户');
            removeOne('methods', a);
          }, '删除账户')
        : ''),
    () => {
      if (a.id && $('#cur')) $('#cur').disabled = true;
      updatePreview();
      renderCoverControls();
      ['title', 'last4', 'bal', 'cur'].forEach((id) => {
        const el = $('#' + id);
        if (el) el.addEventListener('input', updatePreview);
        if (el) el.addEventListener('change', updatePreview);
      });
      const kindWrap = $('#kindChips');
      if (kindWrap) {
        kindWrap.onclick = (e) => {
          const b = e.target.closest('[data-kind]');
          if (!b) return;
          kind = b.dataset.kind;
          kindWrap.querySelectorAll('.acctChip').forEach((x) => x.classList.toggle('on', x === b));
          updatePreview();
        };
      }
      const brandWrap = $('#brandChips');
      if (brandWrap) {
        brandWrap.onclick = (e) => {
          const b = e.target.closest('[data-brand]');
          if (!b) return;
          brand = b.dataset.brand;
          brandWrap.querySelectorAll('.acctChip').forEach((x) => x.classList.toggle('on', x === b));
          updatePreview();
        };
      }
      const trackSw = $('#trackSw');
      if (trackSw) {
        trackSw.onclick = () => {
          track = !track;
          trackSw.classList.toggle('checked', track);
          updatePreview();
        };
      }
      const netSw = $('#netSw');
      if (netSw) {
        netSw.onclick = () => {
          inNet = !inNet;
          netSw.classList.toggle('checked', inNet);
        };
      }
      const iconGrid = $('#bankIconGrid');
      if (iconGrid) {
        iconGrid.onclick = (e) => {
          const b = e.target.closest('[data-ic]');
          if (!b) return;
          ic = b.dataset.ic;
          iconGrid.querySelectorAll('.bankIconBtn').forEach((x) => x.classList.toggle('on', x === b));
          // Smart default card color matching bank brand if no custom cover and creating new
          if (!a.id && !cover) {
            const bankColorIdx = { icbc: 4, boc: 4, cmb: 4, citic: 4, hsbc: 4, abc: 1, psbc: 1, wechat: 1, ccb: 2, alipay: 2, bocom: 0, spdb: 0, cib: 8, cmbc: 8, pingan: 6, ceb: 5 };
            if (bankColorIdx[ic] != null) {
              color = bankColorIdx[ic];
              $('#colorGrid')?.querySelectorAll('.swatchBtn').forEach((s, idx) => s.classList.toggle('on', idx === color));
            }
          }
          updatePreview();
        };
      }
      const iconFilter = $('#iconFilter');
      if (iconFilter && iconGrid) {
        iconFilter.oninput = () => {
          iconQuery = iconFilter.value.trim().toLowerCase();
          iconGrid.querySelectorAll('.bankIconBtn').forEach((b) => {
            const hit = !iconQuery || b.dataset.kw.toLowerCase().includes(iconQuery) || b.dataset.ic.includes(iconQuery);
            b.hidden = !hit;
          });
        };
      }
      const colorGrid = $('#colorGrid');
      if (colorGrid) {
        colorGrid.onclick = (e) => {
          const b = e.target.closest('[data-ci]');
          if (!b) return;
          color = Number(b.dataset.ci);
          colorGrid.querySelectorAll('.swatchBtn').forEach((x) => x.classList.toggle('on', x === b));
          updatePreview();
        };
      }
      const pickBtn = $('#pickCoverBtn');
      if (pickBtn) pickBtn.onclick = pickCoverFile;
      const clearBtn = $('#clearCoverBtn');
      if (clearBtn) {
        clearBtn.onclick = () => {
          cover = '';
          coverDim = '';
          clearBtn.hidden = true;
          renderCoverControls();
          updatePreview();
        };
      }
      const fileInp = $('#coverFileInput');
      if (fileInp) {
        fileInp.onchange = () => {
          const f = fileInp.files?.[0];
          if (!f) return;
          const reader = new FileReader();
          reader.onload = () => {
            const img = new Image();
            img.onload = () => {
              const maxD = 900;
              const scale = Math.min(1, maxD / Math.max(img.width, img.height));
              const w = Math.max(1, Math.round(img.width * scale));
              const h = Math.max(1, Math.round(img.height * scale));
              const cv = document.createElement('canvas');
              cv.width = w;
              cv.height = h;
              cv.getContext('2d').drawImage(img, 0, 0, w, h);
              applyPickedCover(cv.toDataURL('image/jpeg', 0.82), w, h);
            };
            img.src = reader.result;
          };
          reader.readAsDataURL(f);
        };
      }
    },
  );
}
function debtForm(d = {}) {
  openSheet(
    '欠款',
    () =>
      card(
        field('名称', 'title', d.title) +
          field('欠款总额', 'total', d.total, 'number') +
          field('剩余欠款', 'bal', d.balance, 'number') +
          field('还款日', 'date', d.date || now(), 'date'),
      ) +
      submit(() => {
        const totalAmt = getMoney('total');
        const bal = getMoney('bal');
        const dueDate = val('date');
        if (
          !val('title') ||
          !val('bal') ||
          !dueDate ||
          dueDate < '1900-01-01' ||
          dueDate > '2200-12-31' ||
          !ok(totalAmt) ||
          !Number.isFinite(bal) ||
          bal < 0 ||
          bal > totalAmt
        )
          return warn();
        put(book.debts, {
          ...d,
          title: val('title'),
          total: totalAmt,
          balance: bal,
          date: dueDate,
        });
        finish('已更新欠款');
      }) +
      (d.id ? del(() => removeOne('debts', d)) : ''),
  );
}
function rates() {
  openSheet(
    '人民币折算',
    () =>
      '<p>每 1 单位外币折合人民币。初始值为示例，修改后会重算报表，不更改已入账的账户余额。</p>' +
      card(join(Object.keys(symbols).slice(1), (c) => field(c, c, book.rates[c], 'number'))) +
      submit(() => {
        let r = { ...book.rates };
        for (let c of Object.keys(r).slice(1)) {
          if (!ok(+val(c))) return warn();
          r[c] = +val(c);
        }
        book.rates = r;
        finish('汇率已更新');
      }),
  );
}
function booksPage() {
  loadBooks();
  const writable = booksList.filter((b) => !b.isDemo);
  const sample = booksList.find((b) => b.isDemo);
  const itemRow = (b) => {
    const isCur = b.id === bookId;
    const c = cardColors[b.color] || cardColors[0];
    return `<div class="bookItem ${isCur ? 'activeBook' : ''}">${btn(
      `<span class="logo" style="--s:38px;--clr:${esc(c)}"><i>${icon(b.icon || 'wallet')}</i></span>` +
        `<span class="grow"><b>${esc(b.name)}${isCur ? ' <em class="bookBadge">当前</em>' : ''}</b><small>${esc(b.desc || (b.isDemo ? '内置演示数据' : '空白独立账本'))}</small></span>`,
      () => {
        if (b.id === bookId) return closeAll();
        switchBook(b.id);
        toast('已切换到「' + b.name + '」');
      },
      'bookMain',
    )}${b.isDemo ? '' : btn(icon('pencil'), () => editBookForm(b), 'bookEdit', '编辑账本')}</div>`;
  };
  openSheet(
    '账本管理',
    () =>
      submit(() => editBookForm(), '＋ 新建空白账本') +
      label('我的账本', writable.length + ' 本') +
      card(join(writable, itemRow)) +
      (sample ? label('演示账本') + card(itemRow(sample)) : '') +
      '<p>每个账本拥有独立的流水、账户、预算与周期账单，适合拆分管理个人、家庭、副业或项目开销。</p>',
  );
}
function editBookForm(meta = null) {
  let color = meta ? meta.color ?? 0 : 0,
    ic = meta ? meta.icon || 'wallet' : 'briefcase';
  const bookIcons = [
    'wallet',
    'briefcase',
    'shopping-bag',
    'plane',
    'house',
    'utensils',
    'smartphone',
    'landmark',
  ];
  openSheet(
    meta ? '编辑账本' : '新建空白账本',
    () =>
      card(
        field('账本名称', 'bookName', meta ? meta.name : '') +
          field('业务备注', 'bookDesc', meta ? meta.desc : '') +
          label('图标') +
          `<div class="choices">${join(bookIcons, (k) =>
            btn(
              logo(k, 32),
              (e) => {
                ic = k;
                choose(e);
              },
              ic === k ? 'on' : '',
            ),
          )}</div>` +
          label('主题色') +
          `<div class="choices">${join(cardColors, (c, i) =>
            btn(
              `<i style="background:${c}"></i>`,
              (e) => {
                color = i;
                choose(e);
              },
              color === i ? 'on' : '',
            ),
          )}</div>`,
      ) +
      '<p>新建账本为空白账本（默认附带零余额的支付宝、微信、现金账户，可随时增删）。</p>' +
      submit(() => {
        const name = val('bookName');
        const desc = val('bookDesc');
        if (!name) return toast('请输入账本名称');
        if (meta) {
          const err = Phone.updateBook(meta.id, name, ic, color, desc);
          if (err) return toast(err);
          loadBooks();
          closeAll();
          render(true);
          toast('账本信息已更新');
        } else {
          const res = JSON.parse(Phone.createBook(name, ic, color, desc));
          if (res.error) return toast(res.error);
          loadBooks();
          switchBook(res.id);
          toast('已创建并切换到「' + res.name + '」');
        }
      }, meta ? '保存修改' : '创建并切换') +
      (meta && meta.id !== 'personal' && !meta.isDemo
        ? del(() => {
            const err = Phone.deleteBook(meta.id);
            if (err) return toast(err);
            loadBooks();
            if (bookId === meta.id) switchBook('personal');
            else {
              closeAll();
              render(true);
            }
            toast('已删除账本「' + meta.name + '」');
          }, '删除账本')
        : ''),
  );
  function choose(e) {
    let b = e.target.closest('button');
    b.parentElement.querySelector('.on')?.classList.remove('on');
    b.classList.add('on');
  }
}
function updateBadgeLabel() {
  const u = typeof appUpdate === 'object' && appUpdate ? appUpdate : { status: 'idle', currentVersion: '1.0.0' };
  const cur = typeof Updater !== 'undefined' ? Updater.version() : u.currentVersion || '1.0.0';
  const map = {
    checking: '检查中…',
    up_to_date: 'v' + cur + ' · 已是最新',
    update_available: '发现 v' + (u.latestVersion || ''),
    downloading: '下载中 ' + (u.progress || 0) + '%',
    verifying: '校验完整性…',
    ready: '待安装 v' + (u.latestVersion || ''),
    permission_required: '待授权安装',
    auth_required: '需鉴权',
    error: '检查失败',
  };
  return map[u.status] || 'v' + cur;
}
function renderUpdateNotes(raw) {
  const safe = esc(String(raw || '').replace(/\r\n?/g, '\n')).trim();
  if (!safe) return '';
  const fmtInline = (s) => s.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>');
  const lines = safe.split('\n');
  const out = [];
  let inList = false;
  const closeList = () => {
    if (inList) {
      out.push('</ul>');
      inList = false;
    }
  };
  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) {
      closeList();
      continue;
    }
    if (/^###\s+/.test(line)) {
      closeList();
      out.push('<h4>' + fmtInline(line.replace(/^###\s+/, '')) + '</h4>');
    } else if (/^#{1,2}\s+/.test(line)) {
      closeList();
      out.push('<h3>' + fmtInline(line.replace(/^#{1,2}\s+/, '')) + '</h3>');
    } else if (/^[-*]\s+/.test(line)) {
      if (!inList) {
        out.push('<ul>');
        inList = true;
      }
      out.push('<li>' + fmtInline(line.replace(/^[-*]\s+/, '')) + '</li>');
    } else {
      closeList();
      out.push('<p>' + fmtInline(line) + '</p>');
    }
  }
  closeList();
  return '<div class="updNotes">' + out.join('') + '</div>';
}
function renderUpdateSheetBody() {
  const u = typeof appUpdate === 'object' && appUpdate ? appUpdate : { status: 'idle', currentVersion: '1.0.0' };
  const cur = typeof Updater !== 'undefined' ? Updater.version() : u.currentVersion || '1.0.0';
  const hasUpdate = ['update_available', 'downloading', 'verifying', 'ready', 'permission_required'].includes(u.status);
  const busy = u.status === 'checking' || u.status === 'downloading' || u.status === 'verifying';
  const statusText = {
    idle: '点击下方按钮检查是否有新版本',
    checking: '正在连接 RelayHub 检查更新…',
    up_to_date: '当前已是最新版本',
    update_available: '发现新版本 v' + (u.latestVersion || ''),
    downloading: u.message || '正在下载更新包…',
    verifying: '正在校验 SHA-256 完整性…',
    ready: '安装包已校验通过，点击安装',
    permission_required: u.message || '请允许拾票安装未知应用',
    auth_required: u.message || '更新服务需要鉴权',
    error: u.message || '检查更新失败，请稍后重试',
  }[u.status] || '';
  const sizeMb = u.fileSize > 0 ? (u.fileSize / 1048576).toFixed(1) + ' MB' : '';
  return (
    card(
      kvRow('当前版本', 'v' + esc(cur)) +
        kvRow('更新通道', 'RelayHub · stable') +
        kvRow('检查状态', '<span class="updState ' + esc(u.status) + '">' + esc(statusText) + '</span>') +
        (hasUpdate && u.fileName
          ? kvRow(
              '安装包',
              esc(u.fileName) + (sizeMb ? ' · <span class="updSize">' + esc(sizeMb) + '</span>' : ''),
            )
          : ''),
    ) +
    (u.status === 'downloading' || u.status === 'verifying'
      ? `<div class="updBar"><i style="transform:scaleX(${Math.max(0.03, (u.progress || 0) / 100)})"></i></div>`
      : '') +
    (hasUpdate && u.notes ? card(label('更新说明') + renderUpdateNotes(u.notes)) : '') +
    (hasUpdate
      ? btn(
          u.status === 'downloading'
            ? '正在下载 ' + (u.progress || 0) + '%'
            : u.status === 'verifying'
              ? '正在校验完整性…'
              : u.status === 'ready' || u.status === 'permission_required'
                ? '立即安装 v' + esc(u.latestVersion || '')
                : '立即下载并安装 v' + esc(u.latestVersion || ''),
          () => {
            if (!busy && typeof Updater !== 'undefined') Updater.downloadAndInstall();
          },
          'submit',
        ) +
        (u.status === 'downloading'
          ? btn(
              '取消下载',
              () => {
                if (typeof Updater !== 'undefined' && typeof Updater.cancelDownload === 'function') {
                  Updater.cancelDownload();
                } else {
                  toast('当前客户端版本暂不支持取消下载');
                }
              },
              'submit alt',
            )
          : '') +
        (u.downloadUrl
          ? btn(
              '浏览器下载（兜底）',
              () => {
                if (typeof Updater !== 'undefined') Updater.openBrowser();
              },
              'submit alt',
            )
          : '')
      : btn(
          busy ? '正在检查…' : '立即检查更新',
          () => {
            if (!busy && typeof Updater !== 'undefined') Updater.check(false);
          },
          'submit',
        )) +
    '<p>下载前强制拉取 SHA256SUMS.txt 校验完整性，仅信任 HTTPS 官方更新域名。</p>'
  );
}
function updateSheet() {
  openSheet('应用版本与在线更新', () => '<div id="updateSheetLive">' + renderUpdateSheetBody() + '</div>');
}
function pickHomeTile(slotIdx) {
  const prefs = ensurePrefs();
  const cur = prefs.homeTiles[slotIdx] || (slotIdx === 0 ? 'week' : 'gap');
  const other = prefs.homeTiles[slotIdx === 0 ? 1 : 0];
  openSheet(slotIdx === 0 ? '选择左边小卡' : '选择右边小卡', () =>
    card(
      join(HOME_TILE_OPTIONS, ([key, title, desc]) =>
        btn(
          `<span class="grow"><b>${esc(title)}</b><small>${esc(desc)}${key === other ? '（另一侧已选）' : ''}</small></span>${key === cur ? '<span class="setCheck">' + icon('check') + '</span>' : ''}`,
          () => {
            prefs.homeTiles[slotIdx] = key;
            save();
            stack.pop();
            paintSheet();
            render(true);
            toast('已更新首页小卡');
          },
          'setRow' + (key === cur ? ' is-cur' : ''),
        ),
      ),
    ),
  );
}
function settingRow(icName, title, sub, tail, fn) {
  return btn(
    `<span class="setRowIcon">${icon(icName)}</span><span class="grow"><b>${esc(title)}</b>${sub ? '<small>' + esc(sub) + '</small>' : ''}</span><span class="setRowTail">${tail ? '<em>' + tail + '</em>' : ''}${icon('chevron-right')}</span>`,
    fn,
    'setRow',
  );
}
function settingSwitch(icName, title, sub, checked, fn) {
  return btn(
    `<span class="setRowIcon">${icon(icName)}</span><span class="grow"><b>${esc(title)}</b>${sub ? '<small>' + esc(sub) + '</small>' : ''}</span><span class="switch ${checked ? 'checked' : ''}" aria-hidden="true"></span>`,
    fn,
    'setRow setSwitchRow',
  );
}
function reminderSettings() {
  if (demo) return toast('请在个人或业务账本设置提醒');
  openSheet(
    '账单提醒',
    () =>
      card(field('每天提醒时间', 'time', book.reminder || '09:00', 'time')) +
      '<p>有到期账单时发送通知，系统省电可能延后提醒。</p>' +
      submit(() => {
        book.reminder = val('time');
        Phone.reminders();
        save();
        stack.pop();
        paintSheet();
        render(true);
        toast('提醒时间已保存');
      }) +
      btn(
        '关闭提醒',
        () => {
          book.reminder = '';
          save();
          stack.pop();
          paintSheet();
          render(true);
          toast('已关闭提醒');
        },
        'destruct',
      ),
  );
}
function bookkeepingSettings() {
  const buildBody = () => {
    const prefs = ensurePrefs();
    const catBudCount = Object.values(book.catBudgets || {}).filter((v) => v > 0).length;
    const catTotal = typeof allCats === 'function' ? allCats('expense').length + allCats('income').length : 20;
    return (
      label('预算') +
      card(
        settingRow('target', '每月预算', '概览票条、价签和报告会显示剩余与日均', book.budget ? money(book.budget) : '未设置', () =>
          openBudgetKeypad('month', '', () => paintSheet()),
        ) +
          settingRow('layout-grid', '分类预算', '给餐饮、购物等分类单独设上限', catBudCount ? catBudCount + ' 个已设' : '未设置', categoryBudgetsPage) +
          settingRow('calendar-days', '每周预算', '按周过日子用，和每月预算独立核算', book.weekBudget ? money(book.weekBudget) : '未设置', () =>
            openBudgetKeypad('week', '', () => paintSheet()),
          ),
      ) +
      label('从哪天算起') +
      card(
        settingRow('calendar-clock', '一周从哪天开始', '报告按周看、每周预算都从这天算', prefs.weekStart === 0 ? '周日' : '周一', () => {
          prefs.weekStart = prefs.weekStart === 1 ? 0 : 1;
          save();
          render(true);
          paintSheet();
          toast('已切换为从' + (prefs.weekStart === 0 ? '周日' : '周一') + '开始');
        }),
      ) +
      label('账本、分类与周期账单') +
      card(
        settingRow('wallet', '当前账本', '多账本独立管理个人、家庭或项目开支', esc(currentBookMeta().name), booksPage) +
          settingRow('sliders-horizontal', '分类管理', '自定义支出与收入分类名称、颜色和顺序', catTotal + ' 个', () => {
            if (typeof openCategoryManager === 'function') openCategoryManager('expense');
            else toast('可在记一笔页面管理分类');
          }) +
          settingRow('repeat', '周期账单', '固定订阅、房租、话费自动排期提醒', book.subs.length + ' 个', subscriptions) +
          settingRow('sparkles', '随手记', '首页点一下即记的常用高频消费', book.quick.length + ' 项', quickManage),
      )
    );
  };
  openSheet('记账', buildBody);
}
function layoutSettings() {
  const tileTitle = (k) => HOME_TILE_OPTIONS.find((x) => x[0] === k)?.[1] || k;
  const navThemes =
    typeof NavThemes !== 'undefined' && typeof NavThemes.list === 'function' && NavThemes.list().length
      ? NavThemes.list()
      : [{ id: 'glass', name: '液态玻璃', isDefault: true }];
  const hintFor = (themeId, isPaused) =>
    themeId === 'glass'
      ? '默认原版液态玻璃样式 · 极简通透零额外耗电'
      : isPaused
        ? '省电静态展示中 · 关闭省电开关可体验 60fps 交互动效'
        : '点击上方底栏与 ＋ 按钮可实时体验专属粒子交互动效';
  const syncLayoutNavDom = (prefs) => {
    const curEl = $('#layoutNavCur');
    const hintEl = $('#layoutNavHint');
    if (curEl) {
      const name = typeof NavThemes !== 'undefined' && NavThemes.nameOf ? NavThemes.nameOf(prefs.navTheme) : '液态玻璃';
      curEl.textContent = prefs.navTheme === 'glass' ? name + ' · 默认' : name;
    }
    if (hintEl) hintEl.textContent = hintFor(prefs.navTheme, prefs.navPaused);
    document.querySelectorAll('.navOrbBtn[data-theme-id]').forEach((el) => {
      const on = el.dataset.themeId === prefs.navTheme;
      el.classList.toggle('is-on', on);
      el.setAttribute('aria-pressed', on ? 'true' : 'false');
    });
    const sw = $('#layoutNavPauseSw');
    if (sw) sw.classList.toggle('checked', !!prefs.navPaused);
  };
  const buildBody = () => {
    const prefs = ensurePrefs();
    const curName = typeof NavThemes !== 'undefined' && NavThemes.nameOf ? NavThemes.nameOf(prefs.navTheme) : '液态玻璃';
    return (
      label('概览') +
      card(
        `<div class="setHeadBlock"><span class="setRowIcon">${icon('layers')}</span><span class="grow"><b>打开时先看</b><small>往上拉、往下拉，另一半照样在</small></span></div>` +
          `<div class="layoutCardGrid">${join(
            [
              ['ticket', '小票'],
              ['summary', '汇总'],
            ],
            ([k, name]) => {
              const on = prefs.homeFirst === k;
              const preview =
                k === 'ticket'
                  ? `<div class="miniPhone mp-ticket"><span class="mpStub"><i></i><em></em></span><span class="mpSheet"><b></b></span></div>`
                  : `<div class="miniPhone mp-summary"><span class="mpSheet full"><div class="mpTiles"><i></i><i></i></div><div class="mpRow"></div><div class="mpRow short"></div></span></div>`;
              return btn(
                `<div class="miniFrame ${on ? 'on' : ''}">${preview}</div><div class="radioLbl"><i class="radioDot ${on ? 'on' : ''}"></i><span>${name}</span></div>`,
                () => {
                  prefs.homeFirst = k;
                  lastDrawerExpanded = k === 'summary';
                  save();
                  render(true);
                  paintSheet();
                },
                'visualPick',
              );
            },
          )}</div>` +
          settingRow('chart-no-axes-column', '左边小卡', '汇总里并排的两张小卡之一', esc(tileTitle(prefs.homeTiles[0])), () => pickHomeTile(0)) +
          settingRow('wallet', '右边小卡', '在首页长按小卡也能随时换', esc(tileTitle(prefs.homeTiles[1])), () => pickHomeTile(1)),
      ) +
      label('底栏样子', `<span id="layoutNavCur">${esc(prefs.navTheme === 'glass' ? curName + ' · 默认' : curName)}</span>`) +
      card(
        `<div class="navLabPreviewWrap"><div id="layoutNavPreview"></div><small id="layoutNavHint" class="navLabHint">${esc(hintFor(prefs.navTheme, prefs.navPaused))}</small></div>` +
          `<div class="navOrbGrid">${join(navThemes, (t) => {
            const on = prefs.navTheme === t.id;
            return `<button type="button" class="navOrbBtn${on ? ' is-on' : ''}" data-theme-id="${esc(t.id)}" aria-pressed="${on ? 'true' : 'false'}" ${act(() => {
              prefs.navTheme = t.id;
              save();
              syncNav(false);
              if (typeof NavThemes !== 'undefined' && NavThemes.updatePreview) {
                NavThemes.updatePreview(prefs.navTheme, prefs.navPaused);
              }
              syncLayoutNavDom(prefs);
            })}><span class="navOrbWrap"><canvas class="navOrbCanvas" data-orb="${esc(t.id)}"></canvas>${t.isDefault ? '<em class="navOrbDef">默认</em>' : ''}</span><small>${esc(t.name)}</small></button>`;
          })}</div>` +
          `<div class="navPauseDivider"></div>` +
          btn(
            `<span class="setRowIcon">${icon('circle-pause')}</span><span class="grow"><b>底栏动效省电模式</b><small>开启后动境主题定格为静态画面；液态玻璃默认零额外开销</small></span><span id="layoutNavPauseSw" class="switch ${prefs.navPaused ? 'checked' : ''}" aria-hidden="true"></span>`,
            () => {
              prefs.navPaused = !prefs.navPaused;
              save();
              syncNav(false);
              if (typeof NavThemes !== 'undefined' && NavThemes.updatePreview) {
                NavThemes.updatePreview(prefs.navTheme, prefs.navPaused);
              }
              syncLayoutNavDom(prefs);
            },
            'setRow setSwitchRow',
          ),
      ) +
      label('日历') +
      card(
        settingSwitch('droplets', '日历水波光感', '给日历面板注入清澈水面折射光效；关掉更省电，和日历右下角水塞同步', prefs.calPool, () => {
          prefs.calPool = !prefs.calPool;
          save();
          render(true);
          paintSheet();
        }),
      ) +
      '<p>想要最极简省电的体验，可关闭「日历水波光感」并将底栏保持为默认的「液态玻璃」。</p>'
    );
  };
  openSheet('界面布置', buildBody, () => {
    const prefs = ensurePrefs();
    const host = $('#layoutNavPreview');
    if (host && typeof NavThemes !== 'undefined') {
      NavThemes.mountPreview(host, prefs.navTheme, prefs.navPaused, tab);
      document.querySelectorAll('.navOrbCanvas[data-orb]').forEach((cv) => {
        NavThemes.renderOrb(cv, cv.dataset.orb);
      });
    }
  });
}
function appearanceSettings() {
  let demoHidden = true;
  let demoRevTimer = 0;
  const buildDemoAmt = (matKey) => {
    const val = '12,680.00';
    const slots = [...val]
      .map(
        (ch, idx) =>
          `<span class="mkSlot"><span class="mkTrack" style="--d:${idx * 22}ms"><span class="mkFace">${ch}</span><span class="mkFace mkBlank">0</span></span></span>`,
      )
      .join('');
    return `<span class="mkAmt"><em class="mkSym">¥</em><span class="mkStage"><span class="mkDigits">${slots}</span><span class="mkStrokeWrap">${privacyMaterialSvg(matKey)}</span></span></span>`;
  };
  const buildBody = () => {
    const prefs = ensurePrefs();
    return card(
      `<div class="setHeadBlock"><span class="setRowIcon">${icon('moon')}</span><span class="grow"><b>深色模式</b><small>选「跟随系统」时，手机切到深色，拾票也跟着变</small></span></div>` +
        `<div class="themeCardGrid">${join(
          [
            ['system', '跟随系统'],
            ['light', '浅色'],
            ['dark', '深色'],
          ],
          ([k, name]) => {
            const on = prefs.themeMode === k;
            return btn(
              `<div class="themeThumb tt-${k}${on ? ' on' : ''}"><span class="ttStub"><i></i><em></em></span><span class="ttDrawer"><b></b><u></u></span></div><div class="radioLbl"><i class="radioDot ${on ? 'on' : ''}"></i><span>${name}</span></div>`,
              () => {
                prefs.themeMode = k;
                book.dark = resolveDark();
                save();
                render(true);
                paintSheet();
              },
              'visualPick',
            );
          },
        )}</div>` +
        settingRow('layout-grid', '界面布置', '概览首屏、左右小卡、底栏样子、日历水波', '', layoutSettings) +
        settingSwitch('eye-off', '防窥金额隐藏', '仅在「报告」与「钱包」生效；隐藏时左→右笔触涂抹，显现时逐位翻牌', !!book.hide, () => {
          book.hide = !book.hide;
          save();
          render(true);
          paintSheet();
        }) +
        `<div class="pvStyleBox">
          <div class="pvDemoBar ${demoHidden ? 'is-pv-hidden' : ''}" id="apMatDemo">
            <div><small>动效预览（点右侧试效果）</small><div class="pvDemoVal">${buildDemoAmt(prefs.privacyStyle)}</div></div>
            ${btn(icon(demoHidden ? 'eye-off' : 'eye'), () => {
              clearTimeout(demoRevTimer);
              demoHidden = !demoHidden;
              const box = $('#apMatDemo');
              if (!box) return;
              if (demoHidden) {
                box.classList.remove('is-pv-revealing');
                void box.offsetWidth;
                box.classList.add('is-pv-hidden');
              } else {
                box.classList.remove('is-pv-hidden');
                box.classList.add('is-pv-revealing');
                demoRevTimer = setTimeout(() => box.classList.remove('is-pv-revealing'), 780);
              }
              const b = box.querySelector('.privacyCircle');
              if (b) {
                b.classList.toggle('is-hidden', demoHidden);
                b.innerHTML = icon(demoHidden ? 'eye-off' : 'eye');
              }
            }, 'circle privacyCircle' + (demoHidden ? ' is-hidden' : ''), '演示涂抹与翻牌动效')}
          </div>
          <small class="acctBlkLbl">涂抹笔触材质（5 种可选）</small>
          <div class="pvMatGrid">${join(
            typeof PRIVACY_MATERIALS === 'object' ? PRIVACY_MATERIALS : [],
            (m) => {
              const on = prefs.privacyStyle === m.key;
              return btn(
                `<div class="pvMatPreview">${m.svg()}</div><b>${esc(m.name)}</b><small>${esc(m.sub)}</small>`,
                () => {
                  prefs.privacyStyle = m.key;
                  demoHidden = true;
                  save();
                  render(true);
                  paintSheet();
                  setTimeout(() => {
                    const box = $('#apMatDemo');
                    if (box) {
                      box.classList.remove('is-pv-hidden');
                      void box.offsetWidth;
                      box.classList.add('is-pv-hidden');
                    }
                  }, 30);
                },
                'pvStyleCard' + (on ? ' on' : ''),
              );
            },
          )}</div>
        </div>` +
        settingSwitch('sparkles', '震动反馈', '拨刻度尺、按键盘、切换标签时轻轻震一下', !!book.haptic, () => {
          book.haptic = !book.haptic;
          save();
          render(true);
          paintSheet();
        }),
    );
  };
  openSheet('外观', buildBody);
}
function backupSettings() {
  openSheet(
    '数据与备份',
    () =>
      card(
        settingRow('wallet', '多账本管理', '新建、编辑或切换独立账本', esc(currentBookMeta().name), booksPage) +
          settingRow('download', '导出当前账本', '将当前账本导出为明文 JSON 备份文件', 'JSON', () => Phone.backup(true)) +
          settingRow('upload', '导入拾票备份', '从 JSON 文件恢复并替换当前账本', 'JSON', () => Phone.backup(false)),
      ) + '<p>所有账本数据均保存在本机私有存储，导出文件为标准 JSON 格式，可随时离线迁移备份。</p>',
  );
}
function settings() {
  const buildBody = () => {
    const prefs = ensurePrefs();
    const themeLbl = { system: '跟随系统', light: '浅色', dark: '深色' }[prefs.themeMode] || '浅色';
    const curVer = typeof Updater !== 'undefined' ? Updater.version() : '1.1.0';
    return (
      card(
        settingRow('book-open', '记账', '预算、分类、周期账单与起算日', esc(currentBookMeta().name), bookkeepingSettings) +
          settingRow('bell', '账单提醒', '到期前发通知', esc(book.reminder || '关闭'), reminderSettings) +
          settingRow('palette', '外观', '深色模式、界面布置与防窥风格', themeLbl, appearanceSettings),
      ) +
      card(
        settingRow('notebook-pen', '自动记账', '微信、支付宝账单自动识别与规则', autoStatus(), autoPage) +
          settingRow('bot', 'AI 助手', '服务商、模型与密钥', aiStatus(), aiSettings) +
          settingRow('circle-dollar-sign', '汇率', '多币种折合人民币', '人民币', rates),
      ) +
      card(
        settingRow('database', '数据与备份', '导出、导入与多账本管理', '', backupSettings) +
          settingRow('info', '关于', '版本、RelayHub 在线更新', '<span id="settingsUpdateBadge">' + esc(updateBadgeLabel()) + '</span>', updateSheet),
      ) +
      `<p class="setFoot">拾票记账 v${esc(curVer)} · 数据全部保存在本机，隐私尽在掌握。</p>`
    );
  };
  openSheet('设置', buildBody);
}
function restore(raw) {
  try {
    const data = JSON.parse(raw);
    healBookCats(data);
    if (!validBook(data)) throw Error();
    confirmAction(
      '将用备份中的 ' +
        data.txns.length +
        ' 笔流水替换当前「' +
        currentBookMeta().name +
        '」，请确认已导出原有数据。',
      () => {
        book = data;
        focusDate = upcoming()[0]?.date || now();
        finish('导入成功');
      },
      '替换账本',
    );
  } catch (e) {
    toast('无法导入，请选择有效的拾票备份');
  }
}
