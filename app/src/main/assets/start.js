'use strict';
let bookId = 'personal',
  booksList = [],
  appUpdate = { status: 'idle', currentVersion: '1.0.0', progress: 0, message: '' },
  lastUpdateCheckAt = 0,
  updateCheckTimer = 0;
const UPDATE_OK_COOLDOWN_MS = 30 * 60 * 1000;
const UPDATE_ERR_COOLDOWN_MS = 2 * 60 * 1000;
const UPDATE_PROMPTED_KEY = 'shipiao_update_prompted_v';
function maybeCheckUpdates(delayMs = 0) {
  if (typeof Updater === 'undefined') return;
  const st = appUpdate && appUpdate.status;
  if (st === 'checking' || st === 'downloading' || st === 'verifying' || st === 'ready' || st === 'permission_required') {
    return;
  }
  const cooldown = st === 'error' || st === 'auth_required' ? UPDATE_ERR_COOLDOWN_MS : UPDATE_OK_COOLDOWN_MS;
  if (lastUpdateCheckAt > 0 && Date.now() - lastUpdateCheckAt < cooldown) return;
  if (updateCheckTimer) clearTimeout(updateCheckTimer);
  updateCheckTimer = setTimeout(() => {
    updateCheckTimer = 0;
    lastUpdateCheckAt = Date.now();
    try {
      Updater.check(true);
    } catch (ignored) {}
  }, Math.max(0, delayMs));
}
function updateState(raw) {
  try {
    appUpdate = JSON.parse(raw);
  } catch (e) {
    return;
  }
  if (appUpdate.status === 'up_to_date' || appUpdate.status === 'update_available') {
    lastUpdateCheckAt = Date.now();
  }
  const slot = $('#updateSlot');
  if (slot && typeof renderHomeUpdateBtn === 'function') {
    const existingArc = appUpdate.status === 'downloading' ? slot.querySelector('.updateCircle.is-progress .updRingArc') : null;
    const existingPct = existingArc ? slot.querySelector('.updateCircle.is-progress .updPct') : null;
    if (existingArc && existingPct) {
      const pct = Math.max(0, Math.min(100, Math.round(Number(appUpdate.progress) || 0)));
      existingArc.setAttribute('stroke-dashoffset', String(+(103.67 * (1 - pct / 100)).toFixed(2)));
      existingPct.textContent = pct + '%';
      const btnEl = slot.querySelector('.updateCircle');
      if (btnEl) btnEl.setAttribute('aria-label', '正在下载更新 ' + pct + '%');
    } else {
      slot.innerHTML = renderHomeUpdateBtn();
    }
  }
  const tools = $('#homeTools');
  if (tools && typeof hasActiveUpdate === 'function') {
    tools.classList.toggle('hasUpdate', hasActiveUpdate());
  }
  const live = $('#updateSheetLive');
  if (live && typeof renderUpdateSheetBody === 'function') {
    live.innerHTML = renderUpdateSheetBody();
  }
  const badge = $('#settingsUpdateBadge');
  if (badge && typeof updateBadgeLabel === 'function') {
    badge.textContent = updateBadgeLabel();
  }
  if (
    appUpdate.status === 'update_available' &&
    appUpdate.silent &&
    appUpdate.latestVersion &&
    typeof tab !== 'undefined' &&
    tab === 0 &&
    Array.isArray(stack) &&
    stack.length === 0 &&
    !(typeof homeDrawer === 'object' && homeDrawer && homeDrawer.dragging) &&
    typeof updateSheet === 'function'
  ) {
    let seenVer = '';
    try {
      seenVer = localStorage.getItem(UPDATE_PROMPTED_KEY) || '';
    } catch (ignored) {}
    if (seenVer !== appUpdate.latestVersion) {
      try {
        localStorage.setItem(UPDATE_PROMPTED_KEY, appUpdate.latestVersion);
      } catch (ignored) {}
      updateSheet();
    }
  }
}
function insets() {
  let root = document.documentElement.style;
  root.setProperty('--top', Phone.top() + 'px');
  root.setProperty('--bottom', Phone.bottom() + 'px');
  if (typeof remeasureHomeDrawer === 'function') remeasureHomeDrawer();
}
function loadBooks() {
  try {
    booksList = JSON.parse(Phone.books());
  } catch (e) {
    booksList = [
      { id: 'personal', name: '个人账本', icon: 'wallet', color: 0, desc: '日常个人收支', isDemo: false },
      { id: 'demo', name: '示例账本', icon: 'book-open', color: 2, desc: '内置演示数据', isDemo: true },
    ];
  }
  return booksList;
}
function currentBookMeta() {
  return (
    booksList.find((b) => b.id === bookId) || {
      id: bookId,
      name: demo ? '示例账本' : '个人账本',
      icon: demo ? 'book-open' : 'wallet',
      color: 0,
      desc: '',
      isDemo: !!demo,
    }
  );
}
function normalizeBookId(idOrDemo) {
  if (typeof idOrDemo === 'boolean') return idOrDemo ? 'demo' : 'personal';
  return idOrDemo || 'personal';
}
function readBook(idOrDemo) {
  const id = normalizeBookId(idOrDemo);
  const isSample = id === 'demo';
  let raw = Phone.readBook ? Phone.readBook(id) : Phone.read(isSample);
  if (raw === 'ERROR') throw Error('读取账本失败');
  if (raw) return JSON.parse(raw);
  const data = initial(isSample);
  let error = Phone.saveBook ? Phone.saveBook(id, JSON.stringify(data)) : Phone.save(isSample, JSON.stringify(data));
  if (error) throw Error(error);
  return data;
}
function save() {
  let error = Phone.saveBook
    ? Phone.saveBook(bookId, JSON.stringify(book))
    : Phone.save(demo, JSON.stringify(book));
  if (error) {
    try {
      book = readBook(bookId);
    } catch (e) {
      toast('刷新账本失败：' + e.message);
      return false;
    }
    closeAll();
    render(true);
    toast(error);
    return false;
  }
  return true;
}
function switchBook(idOrDemo) {
  const id = normalizeBookId(idOrDemo);
  loadBooks();
  let nextBook;
  try {
    nextBook = readBook(id);
  } catch (e) {
    if (book) {
      toast('切换账本失败：' + e.message);
      return false;
    }
    throw e;
  }
  bookId = id;
  demo = id === 'demo';
  book = nextBook;
  if (Phone.chooseBook) Phone.chooseBook(id);
  else Phone.choose(demo);
  active = '';
  walletOpen = true;
  walletSelected = '';
  focusDate =
    (demo ? upcoming().find((t) => t.icon === 'claude')?.date : null) || upcoming()[0]?.date || now();
  calDate = reportDate = now();
  yearView = annual = false;
  reportMode = 'month';
  reportWhereMode = 0;
  reportFocusCat = 0;
  go(0);
  return true;
}
let lastDay = now(),
  lastPending = -1;
page.addEventListener('contextmenu', (e) => {
  const pt = e.target.closest('#homePriceTag');
  if (pt) {
    e.preventDefault();
    if (typeof openBudgetKeypad === 'function') openBudgetKeypad('month');
    else budgetForm();
    return;
  }
  const tile = e.target.closest('.homeTile[data-tile-slot]');
  if (tile) {
    e.preventDefault();
    if (typeof pickHomeTile === 'function') pickHomeTile(+tile.dataset.tileSlot);
    return;
  }
  const target = e.target.closest('.quick');
  if (!target) return;
  e.preventDefault();
  const index = Array.from(page.querySelectorAll('.quick')).indexOf(target);
  if (book.quick[index]) quickEdit(book.quick[index]);
});
function refresh(changed) {
  if (!book) return;
  loadBooks();
  if (!changed) maybeCheckUpdates(400);
  if (stack.length) {
    needsRefresh = true;
    if (stack[stack.length - 1].cls.includes('autoSync')) repaintAuto();
    if (changed) toast('账本已有新记录，关闭当前窗口后刷新');
    return;
  }
  let old = JSON.stringify(book);
  book = readBook(bookId);
  const count = Phone.pending();
  if (old !== JSON.stringify(book) || lastDay !== now() || changed || lastPending !== count) {
    lastDay = now();
    lastPending = count;
    render(true);
  }
}
try {
  insets();
  loadBooks();
  if (typeof Updater !== 'undefined') {
    try {
      appUpdate = JSON.parse(Updater.state());
    } catch (ignored) {}
    maybeCheckUpdates(1200);
  }
  readBook('personal');
  switchBook(Phone.currentBook ? Phone.currentBook() : Phone.demo());
} catch (e) {
  page.textContent = '打开拾票失败　' + e.message;
}
