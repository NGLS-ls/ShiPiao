'use strict';
const $ = (s) => document.querySelector(s),
  page = $('#page'),
  nav = $('nav'),
  aside = $('aside'),
  esc = (x) =>
    String(x ?? '').replace(
      /[&<>"']/g,
      (k) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[k],
    ),
  icon = (k) => (Object.prototype.hasOwnProperty.call(icons, k) ? icons[k] : icons.wallet),
  join = (a, fn) => a.map(fn).join(''),
  row = (a, b = '', cl = '') => `<div class="row ${cl}">${a}${b}</div>`,
  label = (a, b = '') => row(`<b>${a}</b>`, `<small>${b}</small>`, 'section'),
  empty = (s) => `<div class="empty">${s}</div>`,
  card = (s) => `<section>${s}</section>`,
  money = (n, c = 'CNY', split = false) => {
    if (book.hide) return '••••';
    let [whole, cent] = Math.abs(round(n)).toFixed(2).split('.');
    let pre = (n < 0 ? '-' : '') + (symbols[c] || '');
    whole = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    return split ? `<em>${pre}</em>${whole}<em>.${cent}</em>` : pre + whole + '.' + cent;
  };
let needsRefresh = false;
let actions = [],
  tab = 0,
  prevTab = -1,
  focusDate = now(),
  calDate = now(),
  reportDate = now(),
  yearView = false,
  annual = false,
  active = '',
  stack = [],
  toastTimer,
  sheetCloseTimer,
  reportAnimDir = 0,
  calAnimDir = 0,
  reportMoreMode = 0,
  navMounted = false;
const act = (fn) => `data-a="${actions.push(fn) - 1}"`,
  btn = (html, fn, cl = '', name = '') =>
    `<button type="button" class="${cl}" ${act(fn)} ${name ? 'aria-label="' + esc(name) + '"' : ''}>${html}</button>`,
  circ = (i, fn, n) => btn(icon(i), fn, 'circle', n),
  link = (s, fn) => btn(s + icon('chevron-right'), fn, 'link'),
  line = (title, tail, fn) =>
    btn(`<span>${title}</span><small>${tail} ${icon('chevron-right')}</small>`, fn, 'line'),
  eye = () =>
    btn(
      icon(book.hide ? 'eye-off' : 'eye'),
      () => {
        book.hide = !book.hide;
        save();
        render(true);
      },
      'eye',
      '隐藏或显示金额',
    ),
  pill = (labels, n, fn) =>
    `<div class="pill"><i class="pillThumb" aria-hidden="true"></i>${join(labels, (l, i) => btn(l, () => fn(i), n === i ? 'current' : ''))}</div>`;
document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-a]');
  if (b && !b.disabled) {
    if (book.haptic) Phone.haptic();
    actions[+b.dataset.a]?.(e);
  }
});
function syncNav(animate = true) {
  if (!nav) return;
  if (!navMounted) {
    navMounted = true;
    const names = ['概览', '日历', '报告', '钱包'];
    const ico = ['list-todo', 'calendar-days', 'chart-no-axes-column', 'wallet'];
    nav.innerHTML =
      `<div class="navTrack"><i class="navSlider" aria-hidden="true"></i>${join(
        names,
        (s, i) => `<button type="button" data-tab="${i}" class="${i === tab ? 'selected' : ''}">${icon(ico[i])}<span>${s}</span></button>`,
      )}</div>` +
      `<button type="button" data-nav="entry" class="search quickAdd" aria-label="记一笔">${icon('plus')}</button>`;
    nav.addEventListener('click', (e) => {
      const b = e.target.closest('button');
      if (!b) return;
      if (book?.haptic) Phone.haptic();
      if (b.dataset.nav === 'entry') return entry(tab === 3 && active ? { accountId: active } : {});
      if (b.dataset.tab != null) go(+b.dataset.tab);
    });
  }
  const buttons = nav.querySelectorAll('button[data-tab]');
  buttons.forEach((b, i) => b.classList.toggle('selected', i === tab));
  const slider = nav.querySelector('.navSlider');
  if (slider) {
    if (!animate || (typeof reduced === 'function' && reduced())) {
      slider.style.transition = 'none';
      slider.style.transform = `translate3d(${tab * 100}%,0,0)`;
      void slider.offsetWidth;
      slider.style.transition = '';
    } else {
      slider.style.transform = `translate3d(${tab * 100}%,0,0)`;
    }
  }
}
function logo(key, size = 38) {
  let spec = catalog.find((x) => x[0] === key),
    brand = Object.prototype.hasOwnProperty.call(icons, 'i-' + key),
    catSpec = typeof hasCategory === 'function' && hasCategory(key) ? category(key) : null,
    color =
      spec?.[3] ||
      { alipay: '#1685ff', wechat: '#13b965', appstore: '#1d92fe' }[key] ||
      (catSpec ? catSpec[2] : category(key)[2]),
    bare = [
      'googlegemini',
      'icloud',
      'openai',
      'cloudflare',
      'telegram',
      'spotify',
      'github',
      'appstore',
      'apple',
    ].includes(key),
    svg = brand ? icon('i-' + key) : icon(catSpec ? catSpec[1] : key);
  return `<span class="logo ${brand ? 'brand' : ''} ${key === 'googlegemini' ? 'gem' : ''}" style="--s:${size}px;--clr:${esc(color)}"><i style="${bare ? 'background:transparent;color:' + (key === 'openai' ? '#17181c' : color) : ''}">${svg}</i></span>`;
}
function tint(k) {
  return (
    {
      claude: 14,
      openai: 165,
      spotify: 148,
      icloud: 208,
      telegram: 200,
      github: 220,
      cloudflare: 25,
      googlegemini: 250,
      x: 222,
    }[k] ??
    {
      drink: 20,
      food: 25,
      daily: 153,
      shopping: 341,
      transport: 212,
      telecom: 206,
      housing: 169,
      digital: 246,
    }[k] ??
    217
  );
}
function receipt(t, pending = false) {
  let a = account(t.accountId),
    key = t.icon || t.category,
    isSub = !!t.subId,
    title = t.title || category(t.category)[0],
    time = pending ? t.date : t.time.slice(0, 10),
    info = pending
      ? md(time) + ' · 待扣'
      : (time === now() ? '今天' : md(time)) + ' ' + t.time.slice(11, 19),
    amt = (t.type === 'income' ? '+' : t.type === 'expense' && !isSub ? '-' : '') + money(value(t)),
    tail = t.currency !== 'CNY' ? money(t.amount, t.currency) : category(t.category)[0];
  return btn(
    `<span class="stub" style="--h:${Number(tint(key)) || 0}">${logo(key, 41)}<span class="grow"><b>${esc(title)}</b><small>${esc(info)} ${a ? logo(a.icon, 18) : ''} ${t.source ? '自动' : ''}</small></span>${isSub ? '<i class="stamp">已扣</i>' : ''}<span class="price ${t.type === 'income' ? 'profit' : ''}">${amt}<small>${esc(tail)}</small></span></span>`,
    () => (pending ? subDetails(book.subs.find((s) => s.id === t.id)) : txnDetails(t)),
    'receipt',
  );
}
function showList(title, a, pending = false) {
  openSheet(title, () => join(a, (x) => receipt(x, pending)) || empty('暂无记录'));
}
function toast(text, action, caption = '撤销') {
  clearTimeout(toastTimer);
  let t = $('#toast');
  if (!t) return;
  t.classList.remove('leaving');
  t.hidden = false;
  t.innerHTML =
    icon('circle-check') +
    `<span>${esc(text)}</span>` +
    (action
      ? btn(caption, () => {
          t.hidden = true;
          action();
        })
      : '');
  toastTimer = setTimeout(() => {
    if (typeof reduced === 'function' && reduced()) {
      t.hidden = true;
      return;
    }
    t.classList.add('leaving');
    setTimeout(() => {
      if (t.classList.contains('leaving')) {
        t.hidden = true;
        t.classList.remove('leaving');
      }
    }, 170);
  }, 3200);
}
function openSheet(title, body, ready, cls = '') {
  clearTimeout(sheetCloseTimer);
  aside.classList.remove('closing');
  if (stack.length) stack[stack.length - 1].scroll = $('article')?.scrollTop || 0;
  stack.push({ title, body, ready, cls });
  paintSheet();
}
function paintSheet(instant = false) {
  clearTimeout(sheetCloseTimer);
  const view = stack[stack.length - 1];
  if (aside.contains(document.activeElement)) Phone.keyboard(false);
  if (view) Phone.icons(!book.dark && view.cls.includes('screen'));
  if (!view) {
    const wasVisible = !aside.hidden && aside.innerHTML.trim().length > 0;
    const finishClose = () => {
      aside.classList.remove('closing');
      aside.hidden = true;
      aside.innerHTML = '';
      Phone.icons(!book.dark && tab > 1);
      if (needsRefresh) {
        needsRefresh = false;
        refresh(true);
      }
    };
    if (!instant && wasVisible && !(typeof reduced === 'function' && reduced())) {
      aside.classList.add('closing');
      sheetCloseTimer = setTimeout(finishClose, 165);
    } else {
      finishClose();
    }
    return;
  }
  aside.classList.remove('closing');
  aside.hidden = false;
  aside.innerHTML = `<div class="shade" ${act(closeAll)}></div><article class="${view.cls}">${view.title ? row(circ(stack.length > 1 ? 'chevron-left' : 'x', back, '返回') + `<h2>${esc(view.title)}</h2>`, stack.length > 1 ? circ('x', closeAll, '关闭') : '<i></i>', 'sheetTitle') : ''}${view.body()}</article>`;
  view.ready?.();
  if (typeof syncAllPills === 'function') syncAllPills(aside);
  if (view.scroll) $('article').scrollTop = view.scroll;
}
function closeAll(instant = false) {
  if (typeof closeEntryModal === 'function') closeEntryModal();
  stack = [];
  paintSheet(instant);
}
function back() {
  if (typeof closeEntryModal === 'function' && closeEntryModal()) {
    return true;
  }
  if (
    !stack.length &&
    tab === 3 &&
    (typeof walletHidden === 'undefined' || !walletHidden) &&
    walletOpen &&
    walletSelected
  ) {
    toggleWallet(walletSelected);
    return true;
  }
  if (stack.length) {
    stack.pop();
    paintSheet();
    return true;
  }
  if (tab === 0 && typeof homeDrawer !== 'undefined' && homeDrawer && homeDrawer.snap === 'expanded') {
    const body = $('#drawerBody');
    if (body && body.scrollTop > 12) {
      body.scrollTo({ top: 0, behavior: reduced() ? 'auto' : 'smooth' });
      return true;
    }
    setHomeDrawer('collapsed', true);
    return true;
  }
  if (page.scrollTop > 5) {
    page.scrollTo({ top: 0, behavior: 'smooth' });
    return true;
  }
  if (tab !== 0) {
    go(0);
    return true;
  }
  return false;
}
function confirmAction(text, fn, caption = '确认') {
  openSheet('请确认', () => `<p>${esc(text)}</p>` + btn(caption, fn, 'submit'));
}
function go(i) {
  if (i === tab && tab === 1) {
    calDate = now();
    yearView = false;
  }
  if (i === tab && tab === 3 && !stack.length && typeof toggleWalletHidden === 'function') {
    toggleWalletHidden();
    return;
  }
  if (i === 3 && tab !== 3) {
    walletOpen = !active;
  }
  const switched = i !== tab;
  prevTab = tab;
  tab = i;
  if (tab === 2 && switched) reportAnimDir = 0;
  closeAll(true);
  render(false, switched);
}
function render(keep = false, switchedTab = false) {
  const y = keep ? page.scrollTop : 0;
  const bodyScroll = keep && tab === 0 ? $('#drawerBody')?.scrollTop || 0 : 0;
  if (!stack.length && $('#toast').hidden) actions = [];
  document.body.classList.toggle('dark', book.dark);
  Phone.lightNav(!book.dark);
  Phone.icons(!book.dark && tab > 1);
  page.style.backgroundImage = '';
  if (typeof rail !== 'undefined' && rail) cancelAnimationFrame(rail.frame);
  if (typeof unmountHomeDrawer === 'function') unmountHomeDrawer();
  page.className = ['home', 'calendar', 'report', 'wallet'][tab];
  page.innerHTML = [home, calendar, report, wallet][tab]();
  syncNav(switchedTab || prevTab !== -1);
  page.scrollTop = y;
  if (tab === 0) {
    mountDeck();
    if (typeof mountHomeDrawer === 'function') mountHomeDrawer(keep, bodyScroll);
    if (typeof animateBudgetCharge === 'function') animateBudgetCharge(page, switchedTab || !keep);
  }
  if (tab === 1 && typeof animateCalendar === 'function') animateCalendar(calAnimDir);
  if (tab === 2 && typeof animateReport === 'function') {
    animateReport(reportAnimDir);
    if (typeof animateBudgetCharge === 'function') animateBudgetCharge(page, true);
  }
  if (tab === 3) layoutWallet();
  if (typeof syncAllPills === 'function') syncAllPills(page);
  if (switchedTab && !keep && typeof animateTabEntry === 'function') animateTabEntry(page);
  calAnimDir = 0;
  reportAnimDir = 0;
}
function finish(text, undo) {
  if (!save()) return;
  closeAll();
  render(true);
  if (text) toast(text, undo);
}
