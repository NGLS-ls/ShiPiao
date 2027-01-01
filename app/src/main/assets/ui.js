'use strict';
const PRIVACY_MATERIALS = [
  {
    key: 'highlighter',
    name: '荧光马克笔',
    sub: '双层半透晕染',
    svg: () =>
      `<svg class="mkSvg" viewBox="0 0 190 36" preserveAspectRatio="none"><path class="mat-hl-outer" d="M11 19 C38 12, 70 23, 102 17 C134 11, 158 21, 179 16" fill="none" stroke-width="22" stroke-linecap="round" opacity="0.86"/><path class="mat-hl-inner" d="M18 19 C44 14, 74 21, 104 17 C134 13, 156 19, 172 17" fill="none" stroke-width="9.5" stroke-linecap="round" opacity="0.84"/><ellipse class="mat-hl-pool" cx="12" cy="19" rx="6" ry="8.5"/><ellipse class="mat-hl-pool" cx="178" cy="16" rx="5.5" ry="8"/></svg>`,
  },
  {
    key: 'sharpie',
    name: '油性记号笔',
    sub: '斜切粗头涂黑',
    svg: () =>
      `<svg class="mkSvg" viewBox="0 0 190 36" preserveAspectRatio="none"><path class="mat-sh-body" d="M10 9.5 C46 7.5, 96 10.5, 146 8.2 L182 7.2 L176 26.8 C132 28.2, 76 25.5, 34 27.6 L4 28.5 Z"/><path class="mat-sh-streak" d="M14 15.2 C58 13.8, 112 16.4, 174 14.2" fill="none" stroke-width="1.35" stroke-linecap="round"/><path class="mat-sh-edge" d="M12 22.4 C62 20.6, 122 22.8, 172 21.4" fill="none" stroke-width="1.1" stroke-linecap="round"/></svg>`,
  },
  {
    key: 'ink',
    name: '宣纸水墨笔',
    sub: '顿笔晕墨飞白',
    svg: () =>
      `<svg class="mkSvg" viewBox="0 0 190 36" preserveAspectRatio="none"><g filter="url(#fInkBleed)"><path class="mat-ink-wash" d="M12 10 C38 6, 86 11, 134 8 C154 7, 170 11, 178 14 C166 25, 128 29, 76 27 C42 26, 16 28, 7 22 C4 16, 6 12, 12 10 Z"/><path class="mat-ink-core" d="M14 12 C38 9, 82 13, 128 11 C146 10, 160 12, 168 15 C154 22, 124 24, 78 23 C46 22, 22 25, 12 21 C8 18, 9 14, 14 12 Z"/></g><path class="mat-ink-dry" d="M150 13.5 C163 13, 174 12.2, 185 11.5" fill="none" stroke-width="2.2" stroke-linecap="round"/><path class="mat-ink-dry" d="M154 18.2 C166 18.4, 176 17.6, 187 17" fill="none" stroke-width="1.5" stroke-linecap="round" stroke-dasharray="18 4 8 3"/><path class="mat-ink-dry" d="M148 22 C160 22.8, 170 22.2, 181 22.5" fill="none" stroke-width="1.2" stroke-linecap="round" stroke-dasharray="12 5 6 4"/></svg>`,
  },
  {
    key: 'crayon',
    name: '纸纹蜡笔',
    sub: '水彩纸颗粒感',
    svg: () =>
      `<svg class="mkSvg" viewBox="0 0 190 36" preserveAspectRatio="none"><g filter="url(#fCrayonTooth)"><path class="mat-cr-base" d="M10 18 C42 13, 80 22, 118 16 C148 12, 166 19, 180 16" fill="none" stroke-width="21" stroke-linecap="round"/><path class="mat-cr-grain" d="M14 19 C48 15, 84 21, 120 17 C150 13, 166 18, 176 16" fill="none" stroke-width="13" stroke-linecap="round" opacity="0.82"/></g><circle class="mat-cr-dust" cx="22" cy="8.5" r="1.2" opacity="0.45"/><circle class="mat-cr-dust" cx="96" cy="28.5" r="1.4" opacity="0.4"/><circle class="mat-cr-dust" cx="164" cy="9" r="1.1" opacity="0.42"/></svg>`,
  },
  {
    key: 'tape',
    name: '和纸涂改带',
    sub: '锯齿撕口胶带',
    svg: () =>
      `<svg class="mkSvg" viewBox="0 0 190 36" preserveAspectRatio="none"><g filter="url(#fTapeShadow)"><path class="mat-tp-body" d="M8 7 L182 5.5 L178.5 10.5 L182.5 15 L178.5 19.5 L182 24.5 L178 29 L6 30.5 L9.5 25.5 L5.5 21 L9.5 16.5 L6 11.5 Z" stroke-width="1.1"/><path class="mat-tp-shine" d="M16 10 L172 8.8 L171 13.5 L15 14.5 Z"/><path class="mat-tp-fiber" d="M24 23 L48 13 M68 24 L92 12 M116 23 L138 12 M154 22 L170 14" fill="none" stroke-width="1.1" stroke-linecap="round"/></g></svg>`,
  },
];
const privacyMaterialSvg = (key) =>
  (PRIVACY_MATERIALS.find((m) => m.key === key) || PRIVACY_MATERIALS[0]).svg();
const isPrivacyScope = () => tab === 2 || tab === 3;
const isPrivacyHiddenNow = () => !!(book && book.hide && isPrivacyScope());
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
  kvRow = (k, v = '', cl = '') =>
    `<div class="row kvRow ${cl}"><span class="kvKey">${k}</span><span class="kvVal">${v}</span></div>`,
  label = (a, b = '') => row(`<b>${a}</b>`, `<small>${b}</small>`, 'section'),
  empty = (s) => `<div class="empty">${s}</div>`,
  card = (s) => `<section>${s}</section>`,
  moneyRaw = (n, c = 'CNY', split = false) => {
    const sym = symbols[c] || '';
    let [whole, cent] = Math.abs(round(n)).toFixed(2).split('.');
    let pre = (n < 0 ? '-' : '') + sym;
    whole = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    return split ? `<em>${pre}</em>${whole}<em>.${cent}</em>` : pre + whole + '.' + cent;
  },
  moneyPlain = (n, c = 'CNY') => {
    const sym = symbols[c] || '';
    if (isPrivacyHiddenNow()) return sym + '••••';
    return moneyRaw(n, c, false);
  },
  money = (n, c = 'CNY', split = false) => {
    const sym = symbols[c] || '';
    let [whole, cent] = Math.abs(round(n)).toFixed(2).split('.');
    let sign = n < 0 ? '-' : '';
    let pre = sign + sym;
    whole = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    if (isPrivacyScope()) {
      const style = typeof ensurePrefs === 'function' ? ensurePrefs().privacyStyle : 'highlighter';
      const digitsStr = whole + '.' + cent;
      const decStart = whole.length;
      const slots = [...digitsStr]
        .map((ch, idx) => {
          const isDec = split && idx >= decStart;
          return `<span class="mkSlot${isDec ? ' is-dec' : ''}"><span class="mkTrack" style="--d:${Math.min(idx * 22, 220)}ms"><span class="mkFace">${esc(ch)}</span><span class="mkFace mkBlank" aria-hidden="true">0</span></span></span>`;
        })
        .join('');
      return `<span class="mkAmt${split ? ' is-split' : ''}"><em class="mkSym">${esc(pre)}</em><span class="mkStage"><span class="mkDigits">${slots}</span><span class="mkStrokeWrap" aria-hidden="true">${privacyMaterialSvg(style)}</span></span></span>`;
    }
    return split ? `<em>${pre}</em>${whole}<em>.${cent}</em>` : pre + whole + '.' + cent;
  },
  resolveDark = () => {
    const mode = typeof ensurePrefs === 'function' ? ensurePrefs().themeMode : book?.dark ? 'dark' : 'light';
    if (mode === 'dark') return true;
    if (mode === 'light') return false;
    if (typeof Phone !== 'undefined' && typeof Phone.isSystemDark === 'function') {
      try {
        return !!Phone.isSystemDark();
      } catch (ignored) {}
    }
    return typeof matchMedia === 'function' && matchMedia('(prefers-color-scheme: dark)').matches;
  };
globalThis.onSystemThemeChanged = () => {
  if (book && typeof ensurePrefs === 'function' && ensurePrefs().themeMode === 'system') {
    render(true);
  }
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
  reportMode = 'month',
  reportWhereMode = 0,
  reportFocusCat = 0,
  pvRevealTimer = 0,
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
  togglePrivacy = () => {
    clearTimeout(pvRevealTimer);
    book.hide = !book.hide;
    save();
    const hidden = !!book.hide;
    if (page && isPrivacyScope()) {
      page.classList.remove('is-pv-settled');
      if (hidden) {
        page.classList.remove('is-pv-revealing');
        void page.offsetWidth;
        page.classList.add('is-pv-hidden');
      } else {
        page.classList.remove('is-pv-hidden');
        page.classList.add('is-pv-revealing');
        pvRevealTimer = setTimeout(() => {
          page.classList.remove('is-pv-revealing');
        }, 780);
      }
      // Sync toggle button visual states & chart axis labels in-place without rebuilding DOM
      page.querySelectorAll('.privacyPill, .privacyCircle').forEach((b) => {
        b.classList.toggle('is-hidden', hidden);
        const ic = b.querySelector('.pvIcon');
        if (ic) ic.innerHTML = icon(hidden ? 'eye-off' : 'eye');
        else if (b.classList.contains('privacyCircle')) b.innerHTML = icon(hidden ? 'eye-off' : 'eye');
        const txt = b.querySelector('.pvTxt');
        if (txt) txt.textContent = hidden ? '已防窥' : '防窥';
      });
      page.querySelectorAll('[data-pv-real]').forEach((el) => {
        el.textContent = hidden ? el.dataset.pvMask || '••' : el.dataset.pvReal;
      });
    } else {
      render(true);
    }
  },
  eye = (variant = 'wallet') => {
    if (variant === 'wallet') {
      return btn(
        `<span class="pvIcon">${icon(book.hide ? 'eye-off' : 'eye')}</span><span class="pvTxt">${book.hide ? '已防窥' : '防窥'}</span>`,
        togglePrivacy,
        'privacyPill walletPv' + (book.hide ? ' is-hidden' : ''),
        book.hide ? '显示钱包金额' : '隐藏钱包金额',
      );
    }
    return btn(
      icon(book.hide ? 'eye-off' : 'eye'),
      togglePrivacy,
      'circle privacyCircle' + (book.hide ? ' is-hidden' : ''),
      book.hide ? '显示报告金额' : '隐藏报告金额',
    );
  },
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
      if (typeof NavThemes !== 'undefined' && typeof NavThemes.triggerRealHit === 'function') {
        NavThemes.triggerRealHit(e, b);
      }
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
  const prefs = typeof ensurePrefs === 'function' ? ensurePrefs() : { navTheme: 'glass', navPaused: false };
  nav.dataset.theme = prefs.navTheme;
  if (typeof NavThemes !== 'undefined' && typeof NavThemes.mountRealNav === 'function') {
    NavThemes.mountRealNav(nav, prefs.navTheme, prefs.navPaused);
  }
}
function logo(key, size = 38) {
  let spec = catalog.find((x) => x[0] === key),
    brand = Object.prototype.hasOwnProperty.call(icons, 'i-' + key),
    bankMeta = typeof bankPalette === 'object' && bankPalette && bankPalette[key],
    isBankEmblem =
      brand &&
      [
        'icbc',
        'abc',
        'ccb',
        'boc',
        'cmb',
        'bocom',
        'psbc',
        'spdb',
        'citic',
        'pingan',
        'cib',
        'ceb',
        'cmbc',
        'hsbc',
        'unionpay',
        'huabei',
      ].includes(key),
    catSpec = typeof hasCategory === 'function' && hasCategory(key) ? category(key) : null,
    color =
      spec?.[3] ||
      bankMeta?.[1] ||
      { alipay: '#1685ff', wechat: '#13b965', appstore: '#1d92fe' }[key] ||
      (catSpec ? catSpec[2] : category(key)[2]),
    bare =
      isBankEmblem ||
      [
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
  return `<span class="logo ${brand ? 'brand' : ''} ${isBankEmblem ? 'bankLogo' : ''} ${key === 'googlegemini' ? 'gem' : ''}" style="--s:${size}px;--clr:${esc(color)}"><i style="${bare ? 'background:transparent;color:' + (key === 'openai' ? '#17181c' : color) : ''}">${svg}</i></span>`;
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
      ? md(time) + ' · 待扣' + (t.period && periods[t.period] ? ' · ' + periods[t.period] : '')
      : (time === now() ? '今天' : md(time)) + ' ' + t.time.slice(11, 16),
    amt = (t.type === 'income' ? '+' : t.type === 'expense' && !isSub ? '-' : '') + money(value(t)),
    tail = t.currency !== 'CNY' ? money(t.amount, t.currency) : esc(category(t.category)[0]);
  return btn(
    `<span class="stub" style="--h:${Number(tint(key)) || 0}">${logo(key, 42)}<span class="grow"><b>${esc(title)}</b><small class="stubMeta"><span>${esc(info)}</span>${a ? `<span class="stubAcct">${logo(a.icon, 16)}<em>${esc(a.name)}</em></span>` : ''}${t.source ? '<em class="stubAuto">自动</em>' : ''}</small></span>${isSub ? '<i class="stamp">已扣</i>' : ''}<span class="price ${t.type === 'income' ? 'profit' : ''}">${amt}<small>${tail}</small></span></span>`,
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
  }, action ? 2800 : 1850);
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
  if (typeof NavThemes !== 'undefined' && typeof NavThemes.unmountPreview === 'function') {
    NavThemes.unmountPreview();
  }
  const view = stack[stack.length - 1];
  if (aside.contains(document.activeElement)) Phone.keyboard(false);
  if (view) Phone.icons(!book.dark && view.cls.includes('screen') && !view.cls.includes('darkHero'));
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
  if (!stack.length && tab === 3 && walletOpen) {
    walletOpen = false;
    layoutWallet(true);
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
  if (i === tab && tab === 3 && !stack.length && typeof toggleWalletStack === 'function') {
    toggleWalletStack();
    return;
  }
  if (i === 3 && tab !== 3) {
    walletOpen = false;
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
  const isDark = resolveDark();
  book.dark = isDark;
  document.body.classList.toggle('dark', isDark);
  Phone.lightNav(!isDark);
  Phone.icons(!isDark && tab > 1);
  page.style.backgroundImage = '';
  if (typeof rail !== 'undefined' && rail) cancelAnimationFrame(rail.frame);
  if (typeof unmountHomeDrawer === 'function') unmountHomeDrawer();
  if (typeof unmountReportReveal === 'function') unmountReportReveal();
  const pvSettled = isPrivacyHiddenNow() ? ' is-pv-hidden is-pv-settled' : '';
  page.className = ['home', 'calendar', 'report', 'wallet'][tab] + pvSettled;
  page.innerHTML = [home, calendar, report, wallet][tab]();
  syncNav(switchedTab || prevTab !== -1);
  page.scrollTop = y;
  if (tab === 0) {
    mountDeck();
    if (typeof mountHomeDrawer === 'function') mountHomeDrawer(keep, bodyScroll);
    if (typeof animateBudgetCharge === 'function') animateBudgetCharge(page, switchedTab || !keep);
  }
  if (tab === 1 && typeof animateCalendar === 'function') animateCalendar(calAnimDir);
  if (tab === 2) {
    if (typeof animateReport === 'function') animateReport(reportAnimDir);
    if (typeof mountReportReveal === 'function') mountReportReveal();
  }
  if (tab === 3) {
    layoutWallet();
  }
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
