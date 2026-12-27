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
        row('类型', { expense: '支出', income: '收入', transfer: '转账' }[t.type]) +
          row('分类', category(t.category)[0]) +
          row('账户', esc(acc?.name) + (t.to ? ' → ' + esc(account(t.to)?.name) : '')) +
          row('日期', esc(t.time.replace('T', ' ').slice(0, 19))) +
          row('来源', esc(t.source || (t.subId ? '周期账单' : '手动记账'))) +
          (t.note ? row('备注', esc(t.note)) : ''),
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
    pickedMerchant = '';
  draft.time = normTime(draft.time);
  const remember = () => {
    if ($('#note')) draft.note = val('note');
  };
  const result = () => round((expr.match(/[+-]?\d*\.?\d+/g) || []).reduce((t, x) => t + Number(x), 0));
  function tap(k) {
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
      finish('已记 ' + t.title + ' ' + money(n, t.currency), original.id ? null : () => undoTxn(t.id));
      if (k === '再记') entry({ accountId: draft.accountId });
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
  finish('已记 ' + q.title + ' ' + money(q.amount, t.currency), () => undoTxn(t.id));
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
function budgetForm() {
  openSheet(
    '每月预算',
    () =>
      card(field('人民币', 'amt', book.budget, 'number')) +
      '<p>填 0 可关闭预算。</p>' +
      submit(() => {
        let n = getMoney('amt');
        if (n !== 0 && !ok(n)) return warn();
        book.budget = n;
        finish('预算已更新');
      }),
  );
}
function subscriptions() {
  openSheet(
    '周期账单',
    () =>
      submit(catalogPage, '＋ 添加周期账单') +
      card(
        join(book.subs, (s) =>
          line(
            logo(s.icon || s.category, 32) + esc(s.title),
            s.paused ? '已暂停' : md(s.date) + ' · ' + money(s.amount, s.currency),
            () => subDetails(s),
          ),
        ) || empty('暂无周期账单'),
      ),
  );
}
function catalogPage() {
  openSheet(
    '添加周期账单',
    () =>
      '<input id="filter" placeholder="搜索 Claude、网盘、音乐…">' +
      card(line('＋ 自定义账单', '房租、保险等', () => editSub())) +
      join(
        [
          ['AI 工具', 0, 4],
          ['开发与效率', 4, 10],
          ['云存储与娱乐', 10, 18],
        ],
        ([name, start, last]) =>
          label(name) +
          `<div class="catalog">${join(catalog.slice(start, last), ([icon, title, amount, color, currency = 'USD']) => btn(logo(icon, 48) + esc(title.split(' ')[0]), () => editSub({ icon, title, amount, currency })))}</div>`,
      ),
    () => {
      $('#filter').oninput = () =>
        document
          .querySelectorAll('.catalog button')
          .forEach(
            (b) => (b.hidden = !b.textContent.toLowerCase().includes(val('filter').toLowerCase())),
          );
    },
  );
}
function editSub(s = {}) {
  openSheet(
    s.id ? '编辑账单' : '周期账单',
    () =>
      card(
        field('名称', 'title', s.title) +
          field('金额', 'amt', s.amount, 'number') +
          curr(s.currency || 'CNY') +
          select('周期', 'period', Object.entries(periods), s.period || 'monthly') +
          field('下次扣款', 'date', s.date || now(), 'date') +
          accountSelect('acct', s.accountId) +
          catSelect(s.category || 'digital'),
      ) +
      '<p>预估金额可修改。标记已扣后计入支出并推算下期日期。</p>' +
      submit(() => {
        if (
          !val('title') ||
          !ok(getMoney('amt')) ||
          val('date') < '1900-01-01' ||
          val('date') > '2200-12-31'
        )
          return warn();
        put(book.subs, {
          ...s,
          title: val('title'),
          amount: getMoney('amt'),
          currency: val('cur'),
          period: val('period'),
          date: val('date'),
          anchor: val('date') === s.date ? s.anchor : day(val('date')),
          accountId: val('acct'),
          category: val('cat'),
        });
        focusDate = val('date');
        finish('周期账单已保存');
      }),
  );
}
function subDetails(s) {
  openSheet(
    '账单详情',
    () =>
      `<div class="detail" style="--h:${tint(s.icon || s.category)}">${ticket(s)}</div>` +
      `<div class="operations">${
        s.paused
          ? ''
          : btn(icon('badge-check') + '标记已扣', () => {
              settle(s);
              finish('已扣款，下次 ' + md(s.date));
            })
      }
  ${btn(icon(s.paused ? 'play' : 'pause') + (s.paused ? '恢复' : '暂停'), () => {
    s.paused = !s.paused;
    finish(s.paused ? '已暂停' : '已恢复');
  })}${btn(icon('pencil') + '编辑', () => editSub(s))}</div>` +
      card(
        row('周期', periods[s.period]) +
          row('下次扣款', esc(s.date)) +
          row(
            '月均',
            money(value(s) * { monthly: 1, week: 52 / 12, quarter: 1 / 3, year: 1 / 12 }[s.period]),
          ) +
          row('支付账户', esc(account(s.accountId)?.name)),
      ) +
      del(() => removeOne('subs', s), '取消账单'),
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
    ic = a.icon || 'credit-card';
  openSheet(
    a.id ? '编辑账户' : '添加账户',
    () =>
      card(
        field('名称', 'title', a.name) +
          curr(a.currency || 'CNY') +
          field('余额', 'bal', a.balance ?? 0, 'number') +
          select(
            '跟踪余额',
            'track',
            [
              [1, '开启'],
              [0, '关闭'],
            ],
            a.track === false ? 0 : 1,
          ) +
          label('图标') +
          `<div class="choices">${join(
            [
              'credit-card',
              'banknote',
              'circle-dollar-sign',
              'appstore',
              'alipay',
              'wechat',
              'landmark',
              'wallet',
            ],
            (k) =>
              btn(
                logo(k, 32),
                (e) => {
                  ic = k;
                  choose(e);
                },
                ic === k ? 'on' : '',
              ),
          )}</div>` +
          label('卡面') +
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
      submit(() => {
        const bal = getMoney('bal');
        if (!val('title') || !val('bal') || !Number.isFinite(bal) || Math.abs(bal) >= 1e10) return warn();
        let id = a.id || uid();
        put(book.methods, {
          ...a,
          id,
          name: val('title'),
          balance: bal,
          color,
          icon: ic,
          currency: val('cur'),
          track: val('track') === '1',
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
      if (a.id) $('#cur').disabled = true;
    },
  );
  function choose(e) {
    let b = e.target.closest('button');
    b.parentElement.querySelector('.on')?.classList.remove('on');
    b.classList.add('on');
  }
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
      row('当前版本', '<b>v' + esc(cur) + '</b>') +
        row('更新通道', 'RelayHub · stable') +
        row('检查状态', '<span class="updState ' + esc(u.status) + '">' + esc(statusText) + '</span>') +
        (hasUpdate && u.fileName ? row('安装包', esc(u.fileName) + (sizeMb ? ' · ' + sizeMb : '')) : ''),
    ) +
    (u.status === 'downloading' || u.status === 'verifying'
      ? `<div class="updBar"><i style="transform:scaleX(${Math.max(0.03, (u.progress || 0) / 100)})"></i></div>`
      : '') +
    (hasUpdate && u.notes ? card(label('更新说明') + '<pre>' + esc(u.notes) + '</pre>') : '') +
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
function settings() {
  const toggle = (name, key) =>
    line(name, book[key] ? '开启' : '关闭', () => {
      book[key] = !book[key];
      save();
      render(true);
      paintSheet();
    });
  openSheet(
    '设置',
    () =>
      card(
        line('当前账本', esc(currentBookMeta().name), booksPage) +
          line(icon('notebook-pen') + ' 自动记账', autoStatus(), autoPage) +
          line(icon('bot') + ' AI 助手', aiStatus(), aiSettings) +
          line('每月预算', money(book.budget), budgetForm) +
          line('周期账单', book.subs.length + ' 个', subscriptions) +
          line('随手记', '管理', quickManage),
      ) +
      card(
        line('账单提醒', book.reminder || '关闭', () => {
          if (demo) return toast('请在个人或业务账本设置提醒');
          openSheet(
            '账单提醒',
            () =>
              card(field('每天', 'time', book.reminder || '09:00', 'time')) +
              '<p>有到期账单时发送通知，系统省电可能延后提醒。</p>' +
              submit(() => {
                book.reminder = val('time');
                Phone.reminders();
                finish('已设置');
              }) +
              btn(
                '关闭提醒',
                () => {
                  book.reminder = '';
                  finish('已关闭');
                },
                'destruct',
              ),
          );
        }) +
          line('汇率', '人民币', rates) +
          toggle('深色模式', 'dark') +
          toggle('隐藏金额', 'hide') +
          toggle('振动反馈', 'haptic'),
      ) +
      card(
        line('导出当前账本', 'JSON', () => Phone.backup(true)) +
          line('导入拾票备份', 'JSON', () => Phone.backup(false)) +
          line('应用版本与在线更新', '<span id="settingsUpdateBadge">' + esc(updateBadgeLabel()) + '</span>', updateSheet),
      ) +
      '<p>拾票记账 ' +
      esc(typeof Updater !== 'undefined' ? Updater.version() : '1.0.0') +
      '　账本保存在本机，导出文件为明文。</p>',
  );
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
