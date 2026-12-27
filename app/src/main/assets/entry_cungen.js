'use strict';
const CG_PALETTE = [
  '#e87a30', '#e4972d', '#eb8364', '#aa7658', '#df5263', '#db4678', '#985fd3', '#6756d1', '#3a82df',
  '#5476b9', '#1f9dc5', '#1badab', '#22a9ac', '#2cb680', '#139c71', '#5b9a22', '#4a6385', '#8c8f96',
];
const CG_ICONS = [
  'tag', 'utensils', 'coffee', 'bus', 'shopping-bag', 'shopping-basket',
  'smartphone', 'phone', 'house', 'cross', 'film', 'book-open',
  'dumbbell', 'users', 'plane', 'briefcase', 'gift', 'mail',
  'undo-2', 'trending-up', 'coins', 'credit-card', 'banknote', 'landmark',
  'star', 'flame', 'cloud', 'sun', 'moon', 'snowflake',
  'palette', 'globe', 'notebook-pen', 'shield-check', 'bell', 'calculator',
];

let activeCgModal = null;

function closeEntryModal() {
  if (!activeCgModal) return false;
  const el = activeCgModal;
  activeCgModal = null;
  if (el._cleanup) el._cleanup();
  el.remove();
  return true;
}

function mountEntryModal(innerHtml, onReady, opts = {}) {
  closeEntryModal();
  const host = aside && !aside.hidden ? aside : document.body;
  const wrap = document.createElement('div');
  wrap.className = 'cgModal' + (opts.center ? ' isCenter' : '');
  wrap.innerHTML = `<div class="cgBackdrop"></div><div class="cgBox ${opts.boxClass || ''}">${innerHtml}</div>`;
  const backdrop = wrap.querySelector('.cgBackdrop');
  backdrop.onclick = () => {
    if (book?.haptic) Phone.haptic();
    closeEntryModal();
  };
  host.appendChild(wrap);
  activeCgModal = wrap;
  if (onReady) onReady(wrap);
  return wrap;
}

/* ==================== 1. Cungen Account Picker Bottom Sheet ==================== */
function openAccountPicker(selectedId, onPick, title = '账户') {
  const rows = join(book.methods, (a) => {
    const isSel = a.id === selectedId;
    const balText =
      a.track === false
        ? '不计余额'
        : a.balance < 0
          ? '欠 ' + money(Math.abs(a.balance), a.currency)
          : money(a.balance, a.currency);
    return `<button type="button" class="cgAcctRow ${isSel ? 'selected' : ''}" data-acct-id="${esc(a.id)}">
      ${logo(a.icon, 36)}
      <span class="cgAcctName">${esc(a.name)}</span>
      <span class="cgAcctBal">${balText}</span>
      ${isSel ? `<span class="cgAcctCheck">${icon('check')}</span>` : ''}
    </button>`;
  });
  mountEntryModal(
    `<div class="cgGrab" aria-hidden="true"></div><h3 class="cgModalTitle">${esc(title)}</h3><div class="cgAcctList">${rows}</div>`,
    (wrap) => {
      wrap.querySelector('.cgAcctList').onclick = (e) => {
        const b = e.target.closest('button[data-acct-id]');
        if (!b) return;
        if (book?.haptic) Phone.haptic();
        const id = b.dataset.acctId;
        closeEntryModal();
        onPick(id);
      };
    },
    { boxClass: 'cgSheetBox' },
  );
}

/* ==================== 2. Cungen 2-Step Date & Time Picker ==================== */
function openDateTimePicker(currentIso, onConfirm) {
  const base = String(currentIso || now() + 'T' + timeNow());
  let selDate = base.slice(0, 10);
  if (!/^\d{4}-\d\d-\d\d$/.test(selDate)) selDate = now();
  let viewYear = +selDate.slice(0, 4);
  let viewMonth = +selDate.slice(5, 7);
  const parseUnit = (s, max) => {
    const n = Number(s);
    return Number.isFinite(n) ? Math.min(max, Math.max(0, Math.trunc(n))) : 0;
  };
  let selHour = parseUnit(base.slice(11, 13), 23);
  let selMin = parseUnit(base.slice(14, 16), 59);
  let selSec = parseUnit(base.slice(17, 19), 59);
  let step = 'date'; // 'date' | 'time'
  let monthPickOpen = false;
  let dateEditMode = false;
  let timeMode = 'hour'; // 'hour' | 'minute'
  let timeInputMode = false;
  let dialDragging = false;
  const syncTimeInputs = (box) => {
    if (!box || !timeInputMode) return;
    const ih = box.querySelector('#cgInHour');
    const im = box.querySelector('#cgInMin');
    const is = box.querySelector('#cgInSec');
    if (ih) selHour = parseUnit(ih.value, 23);
    if (im) selMin = parseUnit(im.value, 59);
    if (is) selSec = parseUnit(is.value, 59);
  };

  const boxHtml = () => {
    if (step === 'date') {
      const firstDay = new Date(viewYear, viewMonth - 1, 1);
      const offset = (firstDay.getDay() + 6) % 7;
      const daysCount = new Date(viewYear, viewMonth, 0).getDate();
      const todayStr = now();
      let bodyHtml = '';
      if (dateEditMode) {
        bodyHtml = `<div class="cgDateManual"><label><span>日期 (YYYY-MM-DD)</span><input id="cgManualDate" type="text" inputmode="numeric" maxlength="10" value="${esc(selDate)}" placeholder="2026-12-26"></label></div>`;
      } else if (monthPickOpen) {
        const yearRow = `<div class="cgYearBar"><button type="button" data-yshift="-1">${icon('chevron-left')}</button><b>${viewYear}年</b><button type="button" data-yshift="1">${icon('chevron-right')}</button></div>`;
        const mGrid = `<div class="cgMonthGrid">${join(
          Array.from({ length: 12 }, (_, i) => i + 1),
          (m) => `<button type="button" data-pick-month="${m}" class="${m === viewMonth ? 'on' : ''}">${m}月</button>`,
        )}</div>`;
        bodyHtml = yearRow + mGrid;
      } else {
        const heads = join([...'一二三四五六日'], (w) => `<span>${w}</span>`);
        const blanks = '<i></i>'.repeat(offset);
        const cells = join(
          Array.from({ length: daysCount }, (_, i) => i + 1),
          (d) => {
            const ds = `${viewYear}-${pad(viewMonth)}-${pad(d)}`;
            const cls = (ds === selDate ? 'sel ' : '') + (ds === todayStr ? 'isToday' : '');
            return `<button type="button" class="${cls}" data-pick-date="${ds}">${d}</button>`;
          },
        );
        bodyHtml = `<div class="cgCalGrid">${heads}${blanks}${cells}</div>`;
      }
      return `<div class="cgDtHead">
          <small>记到哪天</small>
          <div class="cgDtHeadline">
            <b>${esc(md(selDate) + weekday(selDate))}</b>
            <button type="button" class="cgIconBtn" data-toggle-date-edit="1" aria-label="手动输入日期">${icon('pencil')}</button>
          </div>
        </div>
        <div class="cgDtSubBar">
          <button type="button" class="cgMonthBtn" data-toggle-month="1">${viewYear}年${viewMonth}月 ▾</button>
          <div class="cgDtArrows">
            <button type="button" data-mshift="-1" aria-label="上个月">${icon('chevron-left')}</button>
            <button type="button" data-mshift="1" aria-label="下个月">${icon('chevron-right')}</button>
          </div>
        </div>
        ${bodyHtml}
        <div class="cgDtActions">
          <button type="button" class="cgTxtBtn muted" data-jump-today="1">今天</button>
          <div class="cgDtRight">
            <button type="button" class="cgTxtBtn" data-dt-cancel="1">取消</button>
            <button type="button" class="cgTxtBtn primary" data-dt-next="1">确定</button>
          </div>
        </div>`;
    }

    // Step 2: Material 3 24-Hour Clock + Keyboard Toggle
    let dialBody = '';
    if (timeInputMode) {
      dialBody = `<div class="cgTimeInputs">
        <div><input id="cgInHour" type="number" inputmode="numeric" min="0" max="23" value="${pad(selHour)}"><small>时</small></div>
        <span class="cgColon">:</span>
        <div><input id="cgInMin" type="number" inputmode="numeric" min="0" max="59" value="${pad(selMin)}"><small>分</small></div>
        <span class="cgColon">:</span>
        <div><input id="cgInSec" type="number" inputmode="numeric" min="0" max="59" value="${pad(selSec)}"><small>秒</small></div>
      </div>`;
    } else {
      const cx = 122,
        cy = 122;
      const isHour = timeMode === 'hour';
      const val = isHour ? selHour : selMin;
      const isInner = isHour && val >= 12;
      const deg = isHour ? (val % 12) * 30 : val * 6;
      const rad = ((deg - 90) * Math.PI) / 180;
      const handR = isInner ? 58 : 92;
      const hx = cx + Math.cos(rad) * handR;
      const hy = cy + Math.sin(rad) * handR;
      let numsHtml = '';
      if (isHour) {
        for (let i = 0; i < 12; i++) {
          const a = ((i * 30 - 90) * Math.PI) / 180;
          const ox = cx + Math.cos(a) * 92;
          const oy = cy + Math.sin(a) * 92;
          const outerLabel = i === 0 ? '00' : String(i);
          numsHtml += `<span class="cgDialNum ${val === i ? 'on' : ''}" style="left:${ox.toFixed(1)}px;top:${oy.toFixed(1)}px">${outerLabel}</span>`;
          const ix = cx + Math.cos(a) * 58;
          const iy = cy + Math.sin(a) * 58;
          const innerVal = i + 12;
          numsHtml += `<span class="cgDialNum inner ${val === innerVal ? 'on' : ''}" style="left:${ix.toFixed(1)}px;top:${iy.toFixed(1)}px">${innerVal}</span>`;
        }
      } else {
        for (let i = 0; i < 12; i++) {
          const m = i * 5;
          const a = ((m * 6 - 90) * Math.PI) / 180;
          const ox = cx + Math.cos(a) * 92;
          const oy = cy + Math.sin(a) * 92;
          numsHtml += `<span class="cgDialNum ${val === m ? 'on' : ''}" style="left:${ox.toFixed(1)}px;top:${oy.toFixed(1)}px">${pad(m)}</span>`;
        }
      }
      dialBody = `<div class="cgDialWrap"><div class="cgDial" id="cgDial">
        <svg viewBox="0 0 244 244" class="cgDialSvg" aria-hidden="true">
          <line id="cgDialHand" x1="${cx}" y1="${cy}" x2="${hx.toFixed(1)}" y2="${hy.toFixed(1)}" stroke="#1668e3" stroke-width="2.2"/>
          <circle cx="${cx}" cy="${cy}" r="4" fill="#1668e3"/>
          <circle id="cgDialKnob" cx="${hx.toFixed(1)}" cy="${hy.toFixed(1)}" r="20" fill="#1668e3"/>
        </svg>
        ${numsHtml}
      </div></div>`;
    }

    return `<div class="cgDtHead">
        <small>几点 · ${esc(md(selDate))}</small>
        <div class="cgTimeBoxes">
          <button type="button" id="cgHourBox" class="cgTimeBox ${timeMode === 'hour' && !timeInputMode ? 'on' : ''}" data-tmode="hour">${pad(selHour)}</button>
          <span class="cgTimeSep">:</span>
          <button type="button" id="cgMinBox" class="cgTimeBox ${timeMode === 'minute' && !timeInputMode ? 'on' : ''}" data-tmode="minute">${pad(selMin)}</button>
        </div>
      </div>
      ${dialBody}
      <div class="cgDtActions">
        <button type="button" class="cgIconBtn" data-toggle-tinput="1" aria-label="切换键盘或表盘输入">${icon(timeInputMode ? 'calendar-clock' : 'keyboard')}</button>
        <div class="cgDtRight">
          <button type="button" class="cgTxtBtn" data-dt-back="1">上一步</button>
          <button type="button" class="cgTxtBtn" data-dt-cancel="1">取消</button>
          <button type="button" class="cgTxtBtn primary" data-dt-ok="1">确定</button>
        </div>
      </div>`;
  };

  let modalWrap = null;
  const paint = () => {
    if (!modalWrap) return;
    dialDragging = false;
    const box = modalWrap.querySelector('.cgBox');
    box.innerHTML = boxHtml();
    bindEvents(box);
  };

  const updateDialVisuals = (box) => {
    if (!box) return;
    const cx = 122,
      cy = 122;
    const isHour = timeMode === 'hour';
    const val = isHour ? selHour : selMin;
    const isInner = isHour && val >= 12;
    const deg = isHour ? (val % 12) * 30 : val * 6;
    const rad = ((deg - 90) * Math.PI) / 180;
    const handR = isInner ? 58 : 92;
    const hx = (cx + Math.cos(rad) * handR).toFixed(1);
    const hy = (cy + Math.sin(rad) * handR).toFixed(1);
    const hand = box.querySelector('#cgDialHand');
    const knob = box.querySelector('#cgDialKnob');
    if (hand) {
      hand.setAttribute('x2', hx);
      hand.setAttribute('y2', hy);
    }
    if (knob) {
      knob.setAttribute('cx', hx);
      knob.setAttribute('cy', hy);
    }
    const hb = box.querySelector('#cgHourBox');
    const mb = box.querySelector('#cgMinBox');
    if (hb) hb.textContent = pad(selHour);
    if (mb) mb.textContent = pad(selMin);
    box.querySelectorAll('.cgDialNum').forEach((el) => {
      const n = Number(el.textContent);
      el.classList.toggle('on', Number.isFinite(n) && n === val);
    });
  };

  const applyDialPoint = (dialEl, clientX, clientY) => {
    const rect = dialEl.getBoundingClientRect();
    if (!rect.width) return;
    const dx = clientX - (rect.left + rect.width / 2);
    const dy = clientY - (rect.top + rect.height / 2);
    const dist = Math.hypot(dx, dy);
    let deg = (Math.atan2(dy, dx) * 180) / Math.PI + 90;
    if (deg < 0) deg += 360;
    const box = modalWrap?.querySelector('.cgBox');
    if (timeMode === 'hour') {
      const h12 = Math.round(deg / 30) % 12;
      const isInner = dist < rect.width * 0.31;
      const nextH = isInner ? h12 + 12 : h12;
      if (nextH !== selHour) {
        selHour = nextH;
        if (book?.haptic) Phone.haptic();
        updateDialVisuals(box);
      }
    } else {
      const nextM = Math.round(deg / 6) % 60;
      if (nextM !== selMin) {
        selMin = nextM;
        updateDialVisuals(box);
      }
    }
  };

  const onDocMouseMove = (ev) => {
    if (!dialDragging || !modalWrap) return;
    const curDial = modalWrap.querySelector('#cgDial');
    if (curDial) applyDialPoint(curDial, ev.clientX, ev.clientY);
  };
  const onDocMouseUp = () => {
    if (!dialDragging) return;
    dialDragging = false;
    if (timeMode === 'hour') {
      timeMode = 'minute';
      paint();
    }
  };

  const bindEvents = (box) => {
    box.onclick = (e) => {
      const t = e.target.closest('button');
      if (!t) return;
      if (book?.haptic) Phone.haptic();
      if (t.dataset.dtCancel) return closeEntryModal();
      if (t.dataset.jumpToday) {
        selDate = now();
        viewYear = +selDate.slice(0, 4);
        viewMonth = +selDate.slice(5, 7);
        dateEditMode = false;
        monthPickOpen = false;
        return paint();
      }
      if (t.dataset.toggleDateEdit) {
        dateEditMode = !dateEditMode;
        monthPickOpen = false;
        return paint();
      }
      if (t.dataset.toggleMonth) {
        monthPickOpen = !monthPickOpen;
        dateEditMode = false;
        return paint();
      }
      if (t.dataset.mshift) {
        viewMonth += +t.dataset.mshift;
        if (viewMonth < 1) {
          viewMonth = 12;
          viewYear--;
        } else if (viewMonth > 12) {
          viewMonth = 1;
          viewYear++;
        }
        return paint();
      }
      if (t.dataset.yshift) {
        viewYear = Math.min(2199, Math.max(1900, viewYear + +t.dataset.yshift));
        return paint();
      }
      if (t.dataset.pickMonth) {
        viewMonth = +t.dataset.pickMonth;
        monthPickOpen = false;
        return paint();
      }
      if (t.dataset.pickDate) {
        selDate = t.dataset.pickDate;
        return paint();
      }
      if (t.dataset.dtNext) {
        if (dateEditMode) {
          const inp = box.querySelector('#cgManualDate');
          const v = inp ? inp.value.trim() : '';
          if (
            !/^\d{4}-\d\d-\d\d$/.test(v) ||
            v < '1900-01-01' ||
            v > '2200-12-31' ||
            iso(date(v)) !== v
          ) {
            return toast('请输入有效日期 (1900–2200)');
          }
          selDate = v;
        }
        step = 'time';
        timeMode = 'hour';
        return paint();
      }
      if (t.dataset.dtBack) {
        syncTimeInputs(box);
        step = 'date';
        return paint();
      }
      if (t.dataset.tmode) {
        syncTimeInputs(box);
        timeMode = t.dataset.tmode;
        timeInputMode = false;
        return paint();
      }
      if (t.dataset.toggleTinput) {
        syncTimeInputs(box);
        timeInputMode = !timeInputMode;
        return paint();
      }
      if (t.dataset.dtOk) {
        syncTimeInputs(box);
        const out = `${selDate}T${pad(selHour)}:${pad(selMin)}:${pad(selSec)}`;
        closeEntryModal();
        onConfirm(out);
      }
    };

    const dial = box.querySelector('#cgDial');
    if (dial) {
      const startPt = (x, y) => {
        dialDragging = true;
        applyDialPoint(dial, x, y);
      };
      const endTouch = () => {
        if (!dialDragging) return;
        dialDragging = false;
        if (timeMode === 'hour') {
          timeMode = 'minute';
          paint();
        }
      };
      dial.addEventListener(
        'touchstart',
        (ev) => {
          if (ev.touches.length !== 1) return;
          if (ev.cancelable) ev.preventDefault();
          startPt(ev.touches[0].clientX, ev.touches[0].clientY);
        },
        { passive: false },
      );
      dial.addEventListener(
        'touchmove',
        (ev) => {
          if (!dialDragging || ev.touches.length !== 1) return;
          if (ev.cancelable) ev.preventDefault();
          applyDialPoint(dial, ev.touches[0].clientX, ev.touches[0].clientY);
        },
        { passive: false },
      );
      dial.addEventListener('touchend', endTouch, { passive: true });
      dial.addEventListener('touchcancel', () => {
        dialDragging = false;
      }, { passive: true });
      dial.addEventListener('mousedown', (ev) => startPt(ev.clientX, ev.clientY));
    }
  };

  modalWrap = mountEntryModal(
    boxHtml(),
    (wrap) => {
      document.addEventListener('mousemove', onDocMouseMove);
      document.addEventListener('mouseup', onDocMouseUp);
      wrap._cleanup = () => {
        dialDragging = false;
        document.removeEventListener('mousemove', onDocMouseMove);
        document.removeEventListener('mouseup', onDocMouseUp);
      };
      bindEvents(wrap.querySelector('.cgBox'));
    },
    { center: true, boxClass: 'cgDtBox' },
  );
}

/* ==================== 3. Cungen Category Manager & Editor ==================== */
function openCategoryEditor(type, editKey, onSaved) {
  const isNew = !editKey;
  const spec = isNew ? ['', 'tag', CG_PALETTE[1]] : category(editKey);
  let nameVal = spec[0];
  let iconVal = spec[1] || 'tag';
  let colorVal = spec[2] || CG_PALETTE[0];
  const isBuiltIn = !isNew && Object.prototype.hasOwnProperty.call(categories, editKey);
  const usedCount = isNew ? 0 : catUsageCount(editKey);
  const catsObj = ensureCats();
  const isHidden = !isNew && catsObj.hidden.includes(editKey);

  const renderHtml = () => {
    const title = isNew ? (type === 'income' ? '新加收入分类' : '新加支出分类') : '编辑分类';
    const swatches = join(
      CG_PALETTE,
      (clr) =>
        `<button type="button" class="cgSwatch ${clr.toLowerCase() === colorVal.toLowerCase() ? 'on' : ''}" data-clr="${esc(clr)}" style="--sw:${esc(clr)}" aria-label="颜色">${clr.toLowerCase() === colorVal.toLowerCase() ? icon('check') : ''}</button>`,
    );
    const iconBtns = join(
      CG_ICONS,
      (ic) =>
        `<button type="button" class="cgIconCell ${ic === iconVal ? 'on' : ''}" data-ic="${esc(ic)}" style="${ic === iconVal ? 'background:' + esc(colorVal) + ';color:#fff' : ''}" aria-label="${esc(ic)}">${icon(ic)}</button>`,
    );
    const footerHint =
      !isNew && (usedCount > 0 || isBuiltIn)
        ? `<p class="cgCatHint">${usedCount > 0 ? `已有 ${usedCount} 处引用，不能删除。` : '内置分类不能删；'}不想再用就藏起来，以前的账照常显示</p>`
        : '';
    const leftAction = isNew
      ? ''
      : usedCount > 0 || isBuiltIn
        ? `<button type="button" class="cgCatDanger" data-cat-toggle-hide="1">${isHidden ? '恢复显示' : '藏起来'}</button>`
        : `<button type="button" class="cgCatDanger" data-cat-del="1">删除</button>`;
    return `<div class="cgGrab" aria-hidden="true"></div>
      <h3 class="cgModalTitle">${title}</h3>
      <div class="cgCatPreview">
        <span class="logo" id="cgPrevLogo" style="--s:62px;--clr:${esc(colorVal)}"><i>${icon(iconVal)}</i></span>
        <b id="cgPrevName">${esc(nameVal || '起个名字')}</b>
      </div>
      <div class="cgEdSec"><small>名字</small><input id="cgCatName" class="cgNameInput" maxlength="6" value="${esc(nameVal)}" placeholder="比如：宠物、房贷、奶茶（最多 6 个字）"></div>
      <div class="cgEdSec"><small>颜色</small><div class="cgSwatches">${swatches}</div></div>
      <div class="cgEdSec"><small>图标（左右滑看更多）</small><div class="cgIconGrid">${iconBtns}</div></div>
      ${footerHint}
      <div class="cgCatFoot">${leftAction}<button type="button" class="submit cgCatSave" data-cat-save="1">保存</button></div>`;
  };

  const syncEditorVisuals = (box) => {
    const pvLogo = box.querySelector('#cgPrevLogo');
    if (pvLogo) {
      pvLogo.style.setProperty('--clr', colorVal);
      const inner = pvLogo.querySelector('i');
      if (inner) inner.innerHTML = icon(iconVal);
    }
    box.querySelectorAll('button[data-clr]').forEach((b) => {
      const on = b.dataset.clr.toLowerCase() === colorVal.toLowerCase();
      b.classList.toggle('on', on);
      b.innerHTML = on ? icon('check') : '';
    });
    box.querySelectorAll('button[data-ic]').forEach((b) => {
      const on = b.dataset.ic === iconVal;
      b.classList.toggle('on', on);
      b.style.background = on ? colorVal : '';
      b.style.color = on ? '#fff' : '';
    });
  };

  const bind = (wrap) => {
    const box = wrap.querySelector('.cgBox');
    const nameInput = box.querySelector('#cgCatName');
    if (nameInput) {
      nameInput.oninput = () => {
        nameVal = nameInput.value.trim();
        const pv = box.querySelector('#cgPrevName');
        if (pv) pv.textContent = nameVal || '起个名字';
      };
    }
    box.onclick = (e) => {
      const sw = e.target.closest('button[data-clr]');
      if (sw) {
        if (book?.haptic) Phone.haptic();
        colorVal = sw.dataset.clr;
        syncEditorVisuals(box);
        return;
      }
      const ic = e.target.closest('button[data-ic]');
      if (ic) {
        if (book?.haptic) Phone.haptic();
        iconVal = ic.dataset.ic;
        syncEditorVisuals(box);
        return;
      }
      if (e.target.closest('[data-cat-toggle-hide]')) {
        const c = ensureCats();
        if (isHidden) {
          c.hidden = c.hidden.filter((k) => k !== editKey);
          toast('已恢复显示');
        } else {
          if (visibleCats(type).length <= 1) return toast('至少保留一个可见分类');
          if (!c.hidden.includes(editKey)) c.hidden.push(editKey);
          toast('已藏起来，以前记的账照常显示');
        }
        save();
        closeEntryModal();
        if (onSaved) onSaved();
        return;
      }
      if (e.target.closest('[data-cat-del]')) {
        if (isBuiltIn || catUsageCount(editKey)) return toast('分类仍在使用，可选择隐藏');
        const c = ensureCats();
        if (visibleCats(type).length <= 1 && !isHidden) return toast('至少保留一个可见分类');
        c[type] = c[type].filter((k) => k !== editKey);
        c.hidden = c.hidden.filter((k) => k !== editKey);
        delete c.custom[editKey];
        save();
        closeEntryModal();
        toast('已删除分类');
        if (onSaved) onSaved();
        return;
      }
      if (e.target.closest('[data-cat-save]')) {
        const finalName = (box.querySelector('#cgCatName')?.value || '').trim();
        if (!finalName) return toast('请先起个分类名字');
        const c = ensureCats();
        let key = isNew ? 'cat_' + uid() : editKey;
        while (isNew && (c.custom[key] || Object.prototype.hasOwnProperty.call(categories, key))) {
          key = 'cat_' + uid();
        }
        c.custom[key] = [finalName.slice(0, 6), iconVal, colorVal];
        if (!c[type].includes(key)) c[type].push(key);
        if (isNew) c.hidden = c.hidden.filter((k) => k !== key);
        save();
        closeEntryModal();
        toast(isNew ? '已新增分类 ' + finalName : '已保存分类');
        if (onSaved) onSaved(key);
      }
    };
  };

  mountEntryModal(renderHtml(), bind, { boxClass: 'cgSheetBox cgCatEdBox' });
}

function openCategoryManager(initialType = 'expense') {
  let mgrType = initialType === 'income' ? 'income' : 'expense';
  const buildList = () => {
    const vis = visibleCats(mgrType);
    const hid = hiddenCats(mgrType);
    const visHtml = join(vis, (k) => {
      const sp = category(k);
      const cnt = catUsageCount(k);
      return `<div class="cgCatRow" data-cat-key="${esc(k)}">
        <button type="button" class="cgCatRowMain" data-edit-cat="${esc(k)}">
          ${logo(k, 42)}
          <span class="grow"><b>${esc(sp[0])}</b><small>记过 ${cnt} 笔</small></span>
        </button>
        <span class="cgDragHandle" data-drag-cat="${esc(k)}" aria-label="拖动排序">${icon('grip-vertical')}</span>
      </div>`;
    });
    const hidHtml = hid.length
      ? `<div class="cgHidLabel">已藏起来（${hid.length} 个）</div>` +
        join(hid, (k) => {
          const sp = category(k);
          const cnt = catUsageCount(k);
          return `<div class="cgCatRow isHiddenRow">
            <button type="button" class="cgCatRowMain" data-edit-cat="${esc(k)}">
              ${logo(k, 38)}
              <span class="grow"><b>${esc(sp[0])}</b><small>记过 ${cnt} 笔</small></span>
            </button>
            <button type="button" class="cgRestoreBtn" data-restore-cat="${esc(k)}">恢复</button>
          </div>`;
        })
      : '';
    return visHtml + hidHtml;
  };

  const wireList = () => {
    const listEl = $('#cgCatList');
    if (!listEl) return;
    listEl.innerHTML = buildList();

    listEl.onclick = (e) => {
      const restore = e.target.closest('button[data-restore-cat]');
      if (restore) {
        if (book?.haptic) Phone.haptic();
        const k = restore.dataset.restoreCat;
        const c = ensureCats();
        c.hidden = c.hidden.filter((x) => x !== k);
        save();
        toast('已恢复显示');
        return wireList();
      }
      const ed = e.target.closest('button[data-edit-cat]');
      if (ed) {
        if (book?.haptic) Phone.haptic();
        openCategoryEditor(mgrType, ed.dataset.editCat, () => wireList());
      }
    };

    // Real touch-drag reordering on the 6-dot handle
    let dragState = null;
    listEl.ontouchstart = (e) => {
      const handle = e.target.closest('.cgDragHandle');
      if (!handle || e.touches.length !== 1) return;
      const rowEl = handle.closest('.cgCatRow');
      if (!rowEl) return;
      if (book?.haptic) Phone.haptic();
      dragState = { rowEl, startY: e.touches[0].clientY };
      rowEl.classList.add('dragging');
    };
    listEl.ontouchmove = (e) => {
      if (!dragState || e.touches.length !== 1) return;
      if (e.cancelable) e.preventDefault();
      const y = e.touches[0].clientY;
      const rows = [...listEl.querySelectorAll('.cgCatRow:not(.isHiddenRow)')];
      for (const other of rows) {
        if (other === dragState.rowEl) continue;
        const r = other.getBoundingClientRect();
        const mid = r.top + r.height / 2;
        if (y < mid && dragState.rowEl.compareDocumentPosition(other) & Node.DOCUMENT_POSITION_PRECEDING) {
          listEl.insertBefore(dragState.rowEl, other);
          if (book?.haptic) Phone.haptic();
          break;
        } else if (y > mid && dragState.rowEl.compareDocumentPosition(other) & Node.DOCUMENT_POSITION_FOLLOWING) {
          listEl.insertBefore(dragState.rowEl, other.nextSibling);
          if (book?.haptic) Phone.haptic();
          break;
        }
      }
    };
    const finishDrag = () => {
      if (!dragState) return;
      dragState.rowEl.classList.remove('dragging');
      dragState = null;
      const newOrder = [...listEl.querySelectorAll('.cgCatRow:not(.isHiddenRow)')]
        .map((el) => el.dataset.catKey)
        .filter(Boolean);
      const c = ensureCats();
      const hiddenOfType = c[mgrType].filter((k) => c.hidden.includes(k));
      c[mgrType] = [...newOrder, ...hiddenOfType.filter((k) => !newOrder.includes(k))];
      save();
    };
    listEl.ontouchend = finishDrag;
    listEl.ontouchcancel = finishDrag;
  };

  openSheet(
    '',
    () => `<div class="cgMgrTop">${row(
      circ('arrow-left', back, '返回'),
      circ('plus', () => openCategoryEditor(mgrType, null, () => wireList()), '新建分类'),
    )}</div>
    <div class="scroll cgMgrScroll">
      <h1 class="cgMgrTitle">分类</h1>
      <p class="cgMgrDesc">记一笔时选的分类。点一下改名字、图标和颜色，按住右边的把手拖动排顺序；用不上的可以藏起来，以前记的账照常显示。</p>
      <div class="cgMgrTabs">${pill(['支出', '收入'], mgrType === 'income' ? 1 : 0, (i) => {
        const next = i === 1 ? 'income' : 'expense';
        if (next === mgrType) return;
        mgrType = next;
        const pWrap = $('.cgMgrTabs .pill');
        if (pWrap) {
          pWrap.querySelectorAll('button').forEach((b, idx) => b.classList.toggle('current', idx === i));
          syncPillIndicator(pWrap, true);
        }
        wireList();
      })}</div>
      <div class="cgCatList" id="cgCatList"></div>
    </div>`,
    () => {
      wireList();
      const pWrap = $('.cgMgrTabs .pill');
      if (pWrap) syncPillIndicator(pWrap, false);
    },
    'screen catMgr',
  );
}
