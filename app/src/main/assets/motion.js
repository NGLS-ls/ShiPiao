'use strict';
let walletOpen = false,
  walletSelected = '',
  rail,
  gesture,
  homeDrawer = null,
  reportRevealObserver = null,
  lastDrawerExpanded = false,
  ignoreTapUntil = 0;
const reduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
const between = (n, a, b) => Math.min(b, Math.max(a, n));

/* ---------- Segmented Pill Sliding Thumb (Open UI 1327194006) ---------- */
function syncPillIndicator(pillEl, animate = false) {
  if (!pillEl) return;
  const thumb = pillEl.querySelector('.pillThumb');
  const activeBtn = pillEl.querySelector('button.current');
  if (!thumb || !activeBtn) return;
  const left = activeBtn.offsetLeft;
  const width = activeBtn.offsetWidth;
  if (!width) return;
  if (!animate || reduced()) {
    thumb.style.transition = 'none';
    thumb.style.width = width + 'px';
    thumb.style.transform = `translate3d(${left}px,0,0)`;
    void thumb.offsetWidth;
    thumb.style.transition = '';
  } else {
    thumb.style.width = width + 'px';
    thumb.style.transform = `translate3d(${left}px,0,0)`;
  }
}
function syncAllPills(root = document) {
  if (!root || typeof root.querySelectorAll !== 'function') return;
  root.querySelectorAll('.pill').forEach((p) => syncPillIndicator(p, false));
}

/* ---------- Page / Calendar / Report Chart Motion (Open UI 1382587954) ---------- */
function animateTabEntry(container) {
  if (reduced() || !container) return;
  if (tab === 0) return; // Home uses dedicated stage + drawer choreography
  const targets = container.querySelectorAll('header, .title, .dateBar, section, .calPanel, .walletDeck');
  targets.forEach((el, idx) => {
    if (idx > 6) return;
    el.animate(
      [
        { opacity: 0.01, transform: 'translate3d(0, 12px, 0)' },
        { opacity: 1, transform: 'translate3d(0, 0, 0)' },
      ],
      {
        duration: 240,
        delay: Math.min(idx * 24, 110),
        easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
        fill: 'backwards',
      },
    );
  });
}
function animateCalendar(dir) {
  if (reduced() || !dir) return;
  const panel = $('.calPanel');
  if (!panel) return;
  panel.animate(
    [
      { opacity: 0.45, transform: `translate3d(${dir * 22}px, 0, 0)` },
      { opacity: 1, transform: 'translate3d(0, 0, 0)' },
    ],
    { duration: 230, easing: 'cubic-bezier(0.22, 1, 0.36, 1)' },
  );
}
function animateReport(dir = 0) {
  if (reduced()) return;
  const body = $('.reportBody');
  if (!body) return;
  if (dir) {
    body.animate(
      [
        { opacity: 0.52, transform: `translate3d(${dir * 18}px, 0, 0)` },
        { opacity: 1, transform: 'translate3d(0, 0, 0)' },
      ],
      { duration: 240, easing: 'cubic-bezier(0.22, 1, 0.36, 1)' },
    );
  }
}
function animateReportCard(el) {
  if (reduced() || !el) return;
  const kind = el.dataset.reveal;
  if (kind === 'budget') {
    animateBudgetCharge(el, true);
    return;
  }
  if (kind === 'weekbars' || kind === 'yearbars') {
    el.querySelectorAll('.barCol').forEach((bar) => {
      const col = Number(bar.dataset.col || 0);
      bar.animate(
        [
          { transform: 'scaleY(0.02)', opacity: 0.35 },
          { transform: 'scaleY(1.03)', opacity: 1, offset: 0.78 },
          { transform: 'scaleY(1)', opacity: 1 },
        ],
        {
          duration: 420,
          delay: Math.min(col * 28, 220),
          easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
          fill: 'backwards',
        },
      );
    });
    return;
  }
  if (kind === 'sixline') {
    el.querySelectorAll('.sixLinePath').forEach((path, idx) => {
      let len = 380;
      try {
        if (typeof path.getTotalLength === 'function') len = Math.max(1, path.getTotalLength());
      } catch {}
      const prevDash = path.style.strokeDasharray;
      path.style.strokeDasharray = `${len.toFixed(1)} ${len.toFixed(1)}`;
      const anim = path.animate(
        [
          { strokeDashoffset: len, opacity: 0.3 },
          { strokeDashoffset: 0, opacity: 1 },
        ],
        {
          duration: 540,
          delay: idx * 75,
          easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
          fill: 'backwards',
        },
      );
      const restore = () => {
        if (path.style) path.style.strokeDasharray = prevDash;
      };
      anim.onfinish = restore;
      anim.oncancel = restore;
    });
    el.querySelectorAll('.sixAreaPath').forEach((area) => {
      area.animate([{ opacity: 0 }, { opacity: 1 }], {
        duration: 420,
        delay: 110,
        easing: 'ease-out',
        fill: 'backwards',
      });
    });
    el.querySelectorAll('.sixNode').forEach((node) => {
      const idx = Number(node.dataset.idx || 0);
      node.animate(
        [
          { opacity: 0, transform: 'scale(0.3)' },
          { opacity: 1, transform: 'scale(1)' },
        ],
        {
          duration: 300,
          delay: 120 + idx * 45,
          easing: 'cubic-bezier(0.22, 1.3, 0.36, 1)',
          fill: 'backwards',
        },
      );
    });
    return;
  }
  if (kind === 'where') {
    el.querySelectorAll('.donutSlice').forEach((slice) => {
      const finalDash = Number(slice.dataset.finalDash || 0);
      const circ = Number(slice.dataset.circ || 310);
      const idx = Number(slice.dataset.idx || 0);
      slice.animate(
        [
          { strokeDasharray: `0 ${circ.toFixed(2)}`, opacity: 0.4 },
          { strokeDasharray: `${finalDash.toFixed(2)} ${circ.toFixed(2)}`, opacity: 1 },
        ],
        {
          duration: 480,
          delay: 35 + Math.min(idx * 38, 220),
          easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
          fill: 'backwards',
        },
      );
    });
    const donutCenter = el.querySelector('.donutCenter');
    if (donutCenter) {
      donutCenter.animate(
        [
          { opacity: 0, transform: 'scale(0.86)' },
          { opacity: 1, transform: 'scale(1)' },
        ],
        { duration: 300, delay: 80, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'backwards' },
      );
    }
    el.querySelectorAll('.meterFill').forEach((fill) => {
      const idx = Number(fill.dataset.idx || 0);
      if (idx > 8) return;
      fill.animate(
        [
          { transform: 'scaleX(0.02)', opacity: 0.4 },
          { transform: 'scaleX(1)', opacity: 1 },
        ],
        {
          duration: 380,
          delay: 50 + idx * 28,
          easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
          fill: 'backwards',
        },
      );
    });
    return;
  }
  if (kind === 'more') {
    animateMoreData(el);
  }
}
function unmountReportReveal() {
  if (reportRevealObserver) {
    reportRevealObserver.disconnect();
    reportRevealObserver = null;
  }
}
function mountReportReveal() {
  unmountReportReveal();
  if (reduced() || !page) return;
  const targets = page.querySelectorAll('[data-reveal]');
  if (!targets.length) return;
  if (typeof IntersectionObserver !== 'function') {
    targets.forEach((el) => animateReportCard(el));
    return;
  }
  const state = new WeakMap();
  reportRevealObserver = new IntersectionObserver(
    (entries) => {
      const nowTs = performance.now();
      entries.forEach((entry) => {
        const el = entry.target;
        const st = state.get(el) || { visible: false, lastAnim: 0 };
        if (entry.isIntersecting) {
          if (!st.visible && nowTs - st.lastAnim > 460) {
            st.lastAnim = nowTs;
            animateReportCard(el);
          }
          st.visible = true;
        } else {
          st.visible = false;
        }
        state.set(el, st);
      });
    },
    { root: page, threshold: 0.16 },
  );
  targets.forEach((el) => reportRevealObserver.observe(el));
}
function animateMoreData(root = page) {
  if (reduced() || !root || typeof root.querySelectorAll !== 'function') return;
  root.querySelectorAll('.moreLine').forEach((path, idx) => {
    let len = 360;
    try {
      if (typeof path.getTotalLength === 'function') len = Math.max(1, path.getTotalLength());
    } catch {}
    const prevDash = path.style.strokeDasharray;
    path.style.strokeDasharray = `${len.toFixed(1)} ${len.toFixed(1)}`;
    const anim = path.animate(
      [
        { strokeDashoffset: len, opacity: 0.35 },
        { strokeDashoffset: 0, opacity: 1 },
      ],
      {
        duration: 480,
        delay: idx * 70,
        easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
        fill: 'backwards',
      },
    );
    const restoreDash = () => {
      if (path.style) path.style.strokeDasharray = prevDash;
    };
    anim.onfinish = restoreDash;
    anim.oncancel = restoreDash;
  });
  root.querySelectorAll('.moreArea').forEach((area) => {
    area.animate(
      [{ opacity: 0 }, { opacity: 1 }],
      { duration: 380, delay: 90, easing: 'ease-out', fill: 'backwards' },
    );
  });
  root.querySelectorAll('.moreDeltaBar').forEach((bar) => {
    const col = Number(bar.dataset.col || 0);
    bar.animate(
      [
        { transform: 'scaleY(0.04)', opacity: 0.35 },
        { transform: 'scaleY(1)', opacity: 1 },
      ],
      {
        duration: 380,
        delay: Math.min(col * 24, 240),
        easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
        fill: 'backwards',
      },
    );
  });
}
function animateBudgetCharge(root = page, force = true) {
  if (!force || reduced() || !root || typeof root.querySelectorAll !== 'function') return;
  root.querySelectorAll('.budget').forEach((el) => {
    const activeSegs = el.querySelectorAll('.budgetSeg.is-on');
    activeSegs.forEach((seg, idx) => {
      const isTip = seg.classList.contains('is-tip');
      seg.animate(
        [
          { transform: 'scaleY(0.18)', opacity: 0.25 },
          { transform: isTip ? 'scaleY(1.22)' : 'scaleY(1.08)', opacity: 1, offset: 0.7 },
          { transform: 'scaleY(1)', opacity: 1 },
        ],
        {
          duration: 320,
          delay: 40 + idx * 14,
          easing: 'cubic-bezier(0.22, 1.15, 0.36, 1)',
          fill: 'backwards',
        },
      );
    });
  });
}

/* ---------- Home Two-Detent Draggable Drawer (Cungen Replica + Open UI 1547541080) ---------- */
function unmountHomeDrawer() {
  if (!homeDrawer) return;
  cancelAnimationFrame(homeDrawer.frame);
  if (homeDrawer.cleanup) homeDrawer.cleanup();
  homeDrawer = null;
}
function remeasureHomeDrawer() {
  if (!homeDrawer || !homeDrawer.el || !homeDrawer.el.isConnected) return;
  const head = $('.homeHead');
  const stage = $('#stage');
  if (!head || !stage) return;
  const topOffset = Math.max(68, head.offsetHeight + 2);
  homeDrawer.el.style.top = topOffset + 'px';
  const stageH = stage.offsetHeight || Math.round(window.innerHeight * 0.43);
  homeDrawer.collapsedY = Math.max(160, Math.min(stageH, window.innerHeight - topOffset - 210));
  applyDrawerY(homeDrawer.snap === 'expanded' ? 0 : homeDrawer.collapsedY);
}
function applyDrawerY(y) {
  const d = homeDrawer;
  if (!d || !d.el) return;
  d.y = y;
  const maxY = Math.max(1, d.collapsedY);
  const rawProgress = 1 - y / maxY;
  const progress = between(rawProgress, 0, 1);
  d.el.style.transform = `translate3d(0,${y.toFixed(2)}px,0)`;
  const radius = Math.round(32 - progress * 4);
  d.el.style.borderRadius = `${radius}px ${radius}px 0 0`;
  if (d.stage) {
    const scale = 1 - progress * 0.085;
    const shiftY = -progress * 18;
    const alpha = Math.max(0.06, 1 - progress * 0.92);
    d.stage.style.transform = `translate3d(0,${shiftY.toFixed(2)}px,0) scale(${scale.toFixed(4)})`;
    d.stage.style.opacity = alpha.toFixed(3);
    d.stage.style.pointerEvents = progress > 0.65 ? 'none' : 'auto';
  }
}
function setHomeDrawer(targetSnap, animate = true, initialVelocity = 0) {
  const d = homeDrawer;
  if (!d) return;
  cancelAnimationFrame(d.frame);
  const expanded = targetSnap === 'expanded';
  d.snap = targetSnap;
  lastDrawerExpanded = expanded;
  d.el.dataset.state = targetSnap;
  if (d.handle) d.handle.setAttribute('aria-expanded', String(expanded));
  const targetY = expanded ? 0 : d.collapsedY;
  if (!expanded && d.body) d.body.scrollTop = 0;

  if (!animate || reduced() || Math.abs(d.y - targetY) < 0.5) {
    applyDrawerY(targetY);
    return;
  }

  // Real damped harmonic spring solver (stiffness 360, damping 33, mass 1)
  // Carries finger release velocity naturally and stays 100% interruptible mid-flight.
  let pos = d.y;
  let vel = between(initialVelocity * 1000, -3200, 3200); // px/sec
  const stiffness = 360;
  const damping = 33;
  let prev = performance.now();

  function stepSpring(ts) {
    if (d !== homeDrawer || tab !== 0) return;
    const dt = Math.min(0.032, Math.max(0.001, (ts - prev) / 1000));
    prev = ts;
    const force = -stiffness * (pos - targetY) - damping * vel;
    vel += force * dt;
    pos += vel * dt;
    applyDrawerY(pos);
    if (Math.abs(pos - targetY) < 0.45 && Math.abs(vel) < 12) {
      applyDrawerY(targetY);
      return;
    }
    d.frame = requestAnimationFrame(stepSpring);
  }
  d.frame = requestAnimationFrame(stepSpring);
}
function mountHomeDrawer(keep = false, savedScroll = 0) {
  unmountHomeDrawer();
  const el = $('#homeDrawer');
  const body = $('#drawerBody');
  const handle = $('#drawerHandle');
  const head = $('.homeHead');
  const stage = $('#stage');
  if (!el || !body || !head || !stage) return;

  const measure = () => {
    const topOffset = Math.max(68, head.offsetHeight + 2);
    el.style.top = topOffset + 'px';
    const stageH = stage.offsetHeight || Math.round(window.innerHeight * 0.43);
    const maxCollapse = Math.max(160, Math.min(stageH, window.innerHeight - topOffset - 210));
    return maxCollapse;
  };

  const collapsedY = measure();
  const defaultExp = typeof ensurePrefs === 'function' && ensurePrefs().homeFirst === 'summary';
  const startExpanded = keep ? lastDrawerExpanded : defaultExp;
  lastDrawerExpanded = startExpanded;
  homeDrawer = {
    el,
    body,
    handle,
    stage,
    collapsedY,
    y: startExpanded ? 0 : collapsedY,
    snap: startExpanded ? 'expanded' : 'collapsed',
    frame: 0,
    drag: null,
    cleanup: null,
  };
  el.dataset.state = homeDrawer.snap;
  if (handle) handle.setAttribute('aria-expanded', String(startExpanded));
  applyDrawerY(homeDrawer.y);
  if (startExpanded && savedScroll > 0) body.scrollTop = savedScroll;

  const onResize = () => {
    if (!homeDrawer || !homeDrawer.el.isConnected) return;
    homeDrawer.collapsedY = measure();
    applyDrawerY(homeDrawer.snap === 'expanded' ? 0 : homeDrawer.collapsedY);
  };
  const onHandleClick = (e) => {
    if (performance.now() < ignoreTapUntil) return;
    e.stopPropagation();
    if (book.haptic) Phone.haptic();
    setHomeDrawer(homeDrawer.snap === 'expanded' ? 'collapsed' : 'expanded', true);
  };
  const onTouchStart = (e) => {
    if (!homeDrawer || e.touches.length !== 1) return;
    const t = e.touches[0];
    cancelAnimationFrame(homeDrawer.frame);
    const inHoriz = !!e.target.closest('.horizontal');
    const onHandle = !!e.target.closest('.handle');
    homeDrawer.drag = {
      startX: t.clientX,
      startY: t.clientY,
      lastY: t.clientY,
      lastTime: e.timeStamp,
      vy: 0, // px/ms, positive = dragging down, negative = dragging up
      startDrawerY: homeDrawer.y,
      mode: onHandle ? 'drawer' : 'pending', // 'pending' | 'drawer' | 'scroll' | 'horizontal'
      inHoriz,
      moved: false,
    };
  };
  const onTouchMove = (e) => {
    const d = homeDrawer;
    if (!d || !d.drag || e.touches.length !== 1) return;
    const g = d.drag;
    const t = e.touches[0];
    const dx = t.clientX - g.startX;
    const dy = t.clientY - g.startY; // >0 pulling down, <0 pulling up
    const dt = Math.max(4, e.timeStamp - g.lastTime);
    const stepDy = t.clientY - g.lastY;

    if (g.mode === 'pending') {
      if (Math.abs(dx) < 6 && Math.abs(dy) < 6) return;
      if (g.inHoriz && Math.abs(dx) >= Math.abs(dy)) {
        g.mode = 'horizontal';
        return;
      }
      if (Math.abs(dx) > Math.abs(dy) * 1.25) {
        g.mode = 'horizontal';
        return;
      }
      // Decide drawer vs inner scroll
      if (d.snap === 'collapsed') {
        g.mode = 'drawer';
        g.startY = t.clientY;
        g.startDrawerY = d.y;
      } else {
        // Expanded: pulling down at scrollTop <= 0 hands off to drawer; otherwise inner scroll
        if (dy > 0 && d.body.scrollTop <= 1) {
          g.mode = 'drawer';
          g.startY = t.clientY;
          g.startDrawerY = d.y;
        } else {
          g.mode = 'scroll';
        }
      }
    }

    // Seamless mid-gesture handoff from inner scroll back to drawer when hitting top
    if (g.mode === 'scroll' && d.body.scrollTop <= 0 && stepDy > 1) {
      g.mode = 'drawer';
      g.startY = t.clientY;
      g.startDrawerY = d.y;
    }

    if (g.mode !== 'drawer') {
      g.lastY = t.clientY;
      g.lastTime = e.timeStamp;
      return;
    }

    if (e.cancelable) e.preventDefault();
    g.moved = true;
    g.vy = 0.55 * g.vy + 0.45 * (stepDy / dt);
    g.lastY = t.clientY;
    g.lastTime = e.timeStamp;

    let rawY = g.startDrawerY + (t.clientY - g.startY);
    // Rubber-band resistance past 0 (top) and collapsedY (bottom)
    if (rawY < 0) rawY = rawY * 0.2;
    else if (rawY > d.collapsedY) rawY = d.collapsedY + (rawY - d.collapsedY) * 0.22;
    applyDrawerY(rawY);
  };
  const onTouchEnd = (e) => {
    const d = homeDrawer;
    if (!d || !d.drag) return;
    const g = d.drag;
    d.drag = null;
    if (g.mode !== 'drawer' || !g.moved) {
      if (d.y !== 0 && d.y !== d.collapsedY) setHomeDrawer(d.snap, true);
      return;
    }
    ignoreTapUntil = performance.now() + 220;
    const stale = e.timeStamp - g.lastTime > 90;
    const vy = stale ? 0 : g.vy; // negative = flick UP, positive = flick DOWN
    const threshold = d.collapsedY * 0.3;
    let nextSnap = d.snap;
    if (vy < -0.38) nextSnap = 'expanded';
    else if (vy > 0.38) nextSnap = 'collapsed';
    else if (d.snap === 'collapsed') {
      nextSnap = d.collapsedY - d.y > threshold ? 'expanded' : 'collapsed';
    } else {
      nextSnap = d.y > threshold ? 'collapsed' : 'expanded';
    }
    if (nextSnap !== d.snap && book.haptic) Phone.haptic();
    setHomeDrawer(nextSnap, true, vy);
  };

  if (handle) handle.addEventListener('click', onHandleClick);
  el.addEventListener('touchstart', onTouchStart, { passive: true });
  el.addEventListener('touchmove', onTouchMove, { passive: false });
  el.addEventListener('touchend', onTouchEnd, { passive: true });
  el.addEventListener('touchcancel', onTouchEnd, { passive: true });
  window.addEventListener('resize', onResize);

  homeDrawer.cleanup = () => {
    if (handle) handle.removeEventListener('click', onHandleClick);
    el.removeEventListener('touchstart', onTouchStart);
    el.removeEventListener('touchmove', onTouchMove);
    el.removeEventListener('touchend', onTouchEnd);
    el.removeEventListener('touchcancel', onTouchEnd);
    window.removeEventListener('resize', onResize);
  };
}

/* ---------- Wallet Card Deck ---------- */
function toggleWalletStack() {
  if (book.methods.length <= 1) return;
  walletOpen = !walletOpen;
  layoutWallet(true);
  if (page.scrollTop > 40) page.scrollTo({ top: 0, behavior: reduced() ? 'auto' : 'smooth' });
}
function layoutWallet(animate = false) {
  const deck = $('.walletDeck');
  if (!deck) return;
  const selected = Math.max(0, book.methods.findIndex((a) => a.id === active)),
    count = book.methods.length;
  if (count <= 1) walletOpen = false;
  if (!walletOpen) walletSelected = active;
  const group = $('.selectedDetails');
  const toggleBtn = $('.walletToggle');
  const rows = records('').filter((t) => t.accountId === active || t.to === active),
    current = rows.filter((t) => month(t.time) === month(now()));
  const accountName = account(active).name;
  $('#accountSummary').innerHTML =
    card(
      line(esc(accountName) + ' · 本月支出', money(total(current)), () =>
        showList(accountName, current),
      ),
    ) +
    label(
      '最近流水',
      link('全部 ' + rows.length + ' 笔', () => showList(accountName, rows)),
    ) +
    (join(rows.slice(0, 3), (t) => receipt(t)) || empty('暂无流水'));

  if (toggleBtn) toggleBtn.textContent = walletOpen ? '收起卡包 ▴' : '展开卡包 ▾';
  if (animate && !reduced()) deck.classList.add('moving');
  deck.classList.toggle('unfolded', walletOpen);
  group.classList.toggle('folded', walletOpen);
  group.setAttribute('aria-hidden', String(walletOpen));

  const cardH = 186;
  const stripStep = 62;
  const stripH = 68;
  const collapsedHeight = count > 1 ? 286 : cardH;
  const expandedHeight = count > 1 ? 198 + Math.max(0, count - 2) * stripStep + stripH : cardH;
  deck.style.height = (walletOpen ? expandedHeight : collapsedHeight) + 'px';

  deck.querySelectorAll('.full').forEach((el, i) => {
    const distance = (i - selected + count) % count;
    const front = distance === 0;
    const order = count - distance;
    let y;
    let scale;
    let height;
    let zIndex;
    if (front) {
      // Selected card ALWAYS stays pinned at the very top in both collapsed & expanded modes
      y = 0;
      scale = 1;
      height = cardH;
      zIndex = count + 2;
    } else if (walletOpen) {
      // Moderate expansion: remaining cards cascade cleanly underneath with full key info exposed
      y = 198 + (distance - 1) * stripStep;
      scale = 1;
      height = stripH;
      zIndex = distance;
    } else {
      // Compact stack underneath the selected top card
      y = 204 + Math.max(0, 5 - distance) * 8;
      scale = 1 - 0.018 * Math.min(6, distance);
      height = 58;
      zIndex = order;
    }
    el.style.zIndex = zIndex;
    el.style.transform = `translateY(${y}px) scale(${scale})`;
    el.style.height = height + 'px';
    el.style.transitionDelay = Math.max(0, distance - 1) * Math.min(18, 84 / Math.max(1, count)) + 'ms';
    el.classList.toggle('buried', !front);
    el.style.pointerEvents = !walletOpen && distance > 1 ? 'none' : 'auto';
  });
  if (animate && !walletOpen && !reduced())
    group.animate(
      [
        { opacity: 0, transform: 'translateY(18px)' },
        { opacity: 1, transform: 'none' },
      ],
      { duration: 300, easing: 'cubic-bezier(0.22, 1, 0.36, 1)' },
    );
}
function toggleWallet(id) {
  if (book.methods.length === 1) return showList(account(id).name, records(''));
  if (walletOpen || active !== id) {
    active = id;
    walletOpen = false;
  } else {
    walletOpen = true;
  }
  layoutWallet(true);
  if (!walletOpen && page.scrollTop > $('.walletDeck').offsetTop - 40)
    page.scrollTo({ top: 0, behavior: reduced() ? 'auto' : 'smooth' });
}

/* ---------- Home Ticket Fan & Date Ruler ---------- */
function mountDeck() {
  if (rail) cancelAnimationFrame(rail.frame);
  let byDay = new Map();
  for (let item of [...upcoming(), ...records('')]) {
    let key = item.date || item.time.slice(0, 10);
    if (!byDay.has(key)) byDay.set(key, []);
    byDay.get(key).push(item);
  }
  const base = focusDate;
  const marks = [...new Set([...byDay.keys(), base])].sort().map((s) => days(s, base));
  rail = {
    base,
    marks,
    byDay,
    frame: 0,
    position: 0,
    dateIndex: null,
    cards: new Map(),
    deck: $('.deck'),
    ruler: $('.ruler'),
  };
  rail.ruler.onclick = (e) => {
    const btnEl = e.target.closest('button');
    if (btnEl && performance.now() > ignoreTapUntil) glide(Number(btnEl.dataset.day));
  };
  drawRail(0);
}
function openTicket() {
  if (performance.now() < ignoreTapUntil) return;
  let items = rail.byDay.get(focusDate) || [];
  if (!items.length) return catalogPage();
  const t = items[0];
  if (items.length > 1) return openSheet(md(focusDate), () => join(items, (x) => receipt(x, !x.time)));
  if (t.time) txnDetails(t);
  else subDetails(t);
}
function makeFace(s) {
  let list = rail.byDay.get(s) || [],
    t = list[0];
  if (!t)
    return `<div class="ticket blank">${logo('calendar-clock', 54)}<b>添加周期账单</b><small>${md(s)}</small><div class="tear"></div><strong>${icon('plus')}</strong></div>`;
  if (list.length === 1) return ticket({ ...t, date: s });
  return `<div class="ticket"><span class="multi">${join(list.slice(0, 3).reverse(), (v, i) => `<span style="transform:rotate(${-16 + i * 8}deg)">${logo(v.icon || v.category, 64)}</span>`)}</span><b>${esc(t.title || category(t.category)[0])} 等 ${list.length} 笔</b><small>${md(s)} ${weekday(s)}</small><div class="tear"></div><strong>${money(
    sum(
      list.filter((x) => x.type !== 'transfer'),
      value,
    ),
    'CNY',
    true,
  )}</strong><small>查看当天明细</small></div>`;
}
function drawRail(p) {
  let { marks, base, byDay, deck, ruler, cards } = rail;
  rail.position = p;
  let a = 0,
    b = marks.length - 1;
  while (b - a > 1) {
    let mid = (a + b) >> 1;
    if (marks[mid] <= p) a = mid;
    else b = mid;
  }
  let progress = marks.length === 1 ? 0 : between((p - marks[a]) / (marks[b] - marks[a]), 0, 1);
  let index = a + progress,
    main = Math.round(index),
    dateIndex = Math.round(p);
  focusDate = shift(base, marks[main]);
  const hue = (k) => {
    let t = byDay.get(shift(base, marks[k]))?.[0];
    return t ? tint(t.icon || t.category) : 212;
  };
  if (rail.dateIndex !== dateIndex) {
    const old = rail.dateIndex;
    rail.dateIndex = dateIndex;
    let here = shift(base, dateIndex),
      title = $('#distance'),
      dayEl = $('#dayLabel');
    title.textContent = when(here);
    dayEl.textContent = weekday(here) + ' · ' + md(here);
    if (old != null && !reduced()) {
      for (let el of [title, dayEl])
        el.animate(
          [
            { transform: 'translateY(' + (old < dateIndex ? 6 : -6) + 'px)', opacity: 0.62 },
            { transform: 'none', opacity: 1 },
          ],
          { duration: 138 },
        );
    }
    ruler.innerHTML = join(
      Array.from({ length: 13 }, (_, i) => i + dateIndex - 6),
      (n) => {
        let s = shift(base, n);
        return `<button data-day="${n}" aria-label="${md(s)}" class="${n === dateIndex ? 'chosen' : ''}"><i></i>${day(s) === 1 ? +s.slice(5, 7) + '月' : day(s)}${byDay.has(s) ? '<b></b>' : ''}</button>`;
      },
    );
  }
  ruler.style.transform = 'translate3d(' + ((dateIndex - p) * 100) / 13 + '%,0,0)';
  let h1 = hue(a),
    h2 = hue(b);
  page.style.setProperty('--h', String(progress < 0.5 ? h1 : h2));
  const shade = (h, l, s) => {
    let m = (h % 360) / 30,
      k = (n) => (n + m) % 12;
    return [0, 8, 4].map(
      (n) => 255 * (l - s * Math.min(l, 1 - l) * Math.max(-1, Math.min(k(n) - 3, 9 - k(n), 1))),
    );
  };
  const mix = (l, s) => {
    let x = shade(h1, l, s),
      y = shade(h2, l, s);
    return 'rgb(' + x.map((v, i) => Math.round(v + (y[i] - v) * progress)).join(',') + ')';
  };
  page.style.backgroundImage = book.dark
    ? 'linear-gradient(' + mix(0.2, 0.35) + ',var(--bg) 69%)'
    : 'linear-gradient(' +
      mix(0.28, 0.43) +
      ',' +
      mix(0.48, 0.53) +
      ' 32%,' +
      mix(0.72, 0.71) +
      ' 53%,var(--bg) 83%)';
  const drawerEl = $('.drawer');
  if (drawerEl) {
    drawerEl.style.backgroundImage = book.dark
      ? ''
      : 'linear-gradient(' + mix(0.87, 0.88) + ',#fffaf7 205px,var(--bg) 370px)';
  }
  for (let [k, node] of cards)
    if (Math.abs(k - main) > 4) {
      node.remove();
      cards.delete(k);
    }
  for (let k = main - 4; k <= main + 4; k++) {
    let diff = k - index,
      depth = Math.abs(diff),
      d = Math.min(depth, 4.6);
    let node = cards.get(k);
    if (!node) {
      node = document.createElement('div');
      node.className = 'fan';
      let valid = k >= 0 && k < marks.length;
      node.style.setProperty('--h', String(valid ? hue(k) : [203, 150, 31, 353, 230][Math.abs(k) % 5]));
      node.innerHTML = valid ? makeFace(shift(base, marks[k])) : '<div class="ticket"></div>';
      cards.set(k, node);
      deck.appendChild(node);
    }
    node.style.zIndex = String(500 - Math.round(100 * d));
    node.style.transform = `translate3d(0,${Math.min(d, 1) * 6 + d * 2.5}%,0) rotate(${diff * 5.2}deg) scale(${1 - 0.012 * d})`;
    node.style.opacity = String(between(5 - depth, 0, 1));
    node.style.setProperty('--show', String(between(1 - depth * 1.35, 0, 1)));
  }
  if (rail.current !== main) {
    if (rail.current != null && book.haptic) Phone.haptic();
    rail.current = main;
  }
}
function glide(target) {
  const state = rail;
  cancelAnimationFrame(state.frame);
  let from = state.position,
    begin = performance.now(),
    duration = between(220 + Math.abs(target - from) * 32, 235, 480);
  if (reduced() || Math.abs(from - target) < 0.001) return drawRail(target);
  function frame(t) {
    if (state !== rail || tab !== 0) return;
    let u = between((t - begin) / duration, 0, 1),
      v = 1 - Math.pow(1 - u, 3);
    drawRail(from + (target - from) * v);
    if (u < 1) state.frame = requestAnimationFrame(frame);
  }
  state.frame = requestAnimationFrame(frame);
}
function nearest(p) {
  let m = rail.marks;
  return m.reduce((best, v) => (Math.abs(v - p) < Math.abs(best - p) ? v : best), m[0]);
}
page.addEventListener(
  'touchstart',
  (e) => {
    const t = e.touches[0],
      el = e.target,
      ruler = el.closest('.scale'),
      deck = !ruler && el.closest('#stage');
    gesture = {
      x: t.clientX,
      y: t.clientY,
      last: t.clientX,
      time: e.timeStamp,
      velocity: 0,
      deck,
      ruler,
      calendar: el.closest('.calPanel'),
      wallet: el.closest('.walletDeck'),
      drag: false,
    };
    if ((deck || ruler) && rail) {
      cancelAnimationFrame(rail.frame);
      gesture.p = rail.position;
    }
  },
  { passive: true },
);
page.addEventListener(
  'touchmove',
  (e) => {
    let g = gesture;
    if (!g || (!g.deck && !g.ruler) || !rail) return;
    const t = e.touches[0],
      dx = g.x - t.clientX,
      dy = g.y - t.clientY;
    if (!g.drag && Math.abs(dx) < Math.max(6, Math.abs(dy))) return;
    g.drag = true;
    let dt = Math.max(8, e.timeStamp - g.time);
    g.velocity = 0.5 * g.velocity + (0.5 * (g.last - t.clientX)) / dt;
    g.time = e.timeStamp;
    g.last = t.clientX;
    const unit = page.clientWidth / (g.deck ? 7 : 9),
      m = rail.marks;
    drawRail(between(g.p + dx / unit, m[0] - 0.32, m[m.length - 1] + 0.32));
  },
  { passive: true },
);
function endGesture(e) {
  let g = gesture;
  gesture = null;
  if (!g) return;
  const t = e.changedTouches[0],
    dx = g.x - t.clientX,
    dy = g.y - t.clientY;
  if ((g.deck || g.ruler) && rail) {
    if (g.drag) {
      ignoreTapUntil = performance.now() + 300;
      let speed = e.timeStamp - g.time > 100 ? 0 : g.velocity;
      let dest = nearest(rail.position + between((speed * 100) / (page.clientWidth / 9), -6, 6));
      if (Math.abs(dx) > 32 && dest === nearest(g.p)) {
        const m = rail.marks;
        dest = m[between(m.indexOf(dest) + Math.sign(dx), 0, m.length - 1)];
      }
      glide(dest);
    } else if (rail.position !== nearest(rail.position)) glide(nearest(rail.position));
  }
  if (Math.abs(dx) > 34 && Math.abs(dx) > Math.abs(dy)) {
    if (g.calendar) step(Math.sign(dx));
    if (g.wallet && !walletOpen) {
      const arr = book.methods;
      toggleWallet(
        arr[(arr.findIndex((x) => x.id === active) + Math.sign(dx) + arr.length) % arr.length].id,
      );
    }
  }
}
page.addEventListener('touchend', endGesture);
page.addEventListener('touchcancel', () => {
  if (gesture?.drag && rail) glide(nearest(rail.position));
  gesture = null;
});
