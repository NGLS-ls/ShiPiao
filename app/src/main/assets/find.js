'use strict';
function matchesSearch(t, q) {
  const num = Number(t.amount);
  return [
    t.title,
    Number.isFinite(num) ? round(num).toFixed(2) : '',
    t.note,
    t.currency,
    account(t.accountId)?.name,
    account(t.to)?.name,
    category(t.category)[0],
    t.time,
    t.source,
  ]
    .join(' ')
    .toLowerCase()
    .includes(q);
}

function search() {
  let query = '',
    scroll = 0,
    first = true;
  const shortcuts = [
    ['plus', '记一笔支出', () => entry()],
    ['banknote', '记一笔收入', () => entry({ type: 'income' })],
    ['arrow-left-right', '账户之间转账', () => entry({ type: 'transfer' })],
    ['calendar-clock', '周期账单', subscriptions],
    ['circle-plus', '添加周期账单', catalogPage],
    ['calendar-days', '打开日历', () => go(1)],
    ['chart-no-axes-column', '查看报告', () => go(2)],
    ['wallet', '钱包', () => go(3)],
    ['bot', '助手', assistant],
    ['book-open', '切换与管理账本', booksPage],
    ['notebook-pen', '自动记账', autoPage],
    ['settings', '设置', settings],
  ];
  openSheet(
    '',
    () =>
      `<div class="findHead"><div>${icon('search')}<input type="search" id="query" placeholder="搜流水、商户或金额" enterkeyhint="search" autocomplete="off" maxlength="100" value="${esc(query)}"></div>${btn('取消', back)}</div><div id="results" class="scroll"></div>`,
    () => {
      const input = $('#query'),
        results = $('#results'),
        base = actions.length;
      const run = () => {
        query = input.value;
        const q = query.trim().toLowerCase();
        actions.length = base;
        const match = (t) => matchesSearch(t, q);
        const tasks = shortcuts.filter((t) => t[1].includes(q)),
          r = q ? records('').filter(match) : [],
          subs = q ? book.subs.filter(match) : [];
        results.innerHTML =
          (tasks.length
            ? label('快捷操作') +
              card(
                join(tasks, ([i, title, fn], n) =>
                  btn(
                    `<i style="--tone:${[212, 152, 218, 20, 20, 245, 240, 162, 24, 175, 210, 240][n % 12]}">${icon(i)}</i>${title}`,
                    fn,
                    'shortcut',
                  ),
                ),
              )
            : '') +
          (subs.length
            ? label('周期账单', subs.length + ' 笔') + join(subs, (t) => receipt(t, true))
            : '') +
          (r.length
            ? label('流水', r.length + ' 笔') +
              join(r.slice(0, 200), (t) => receipt(t)) +
              (r.length > 200 ? empty('仅显示最近 200 笔，请缩小搜索范围') : '')
            : '') +
          (!r.length && !subs.length && !tasks.length ? empty('没有匹配的记录') : '');
        results.scrollTop = 0;
      };
      input.oninput = run;
      input.onkeydown = (e) => {
        if (e.key === 'Enter') {
          e.preventDefault();
          input.blur();
          Phone.keyboard(false);
        }
      };
      results.onscroll = () => {
        if (results.isConnected) scroll = results.scrollTop;
      };
      run();
      results.scrollTop = scroll;
      if (first) {
        first = false;
        input.focus({ preventScroll: true });
        const focusFrame = requestAnimationFrame(() => {
          if (input === document.activeElement) Phone.keyboard(true);
        });
        input.addEventListener('blur', () => cancelAnimationFrame(focusFrame), { once: true });
      }
    },
    'screen find',
  );
}
