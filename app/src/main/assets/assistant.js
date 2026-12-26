'use strict';
const starters = [
  '这个月花了多少？',
  '预算还剩多少？',
  '钱都花哪了？',
  '今天花了多少？',
  '还欠多少？',
  '哪张卡会不够？',
  '下一笔账单？',
  '怎么省钱？',
];
const providers = { deepseek: 'DeepSeek', gemini: 'Gemini', compatible: 'OpenAI 兼容' };
const aiConfig = () => JSON.parse(Online.settings()),
  aiStatus = () => {
    let c = aiConfig();
    return c.enabled ? providers[c.active] : '本机问答';
  };
const callbacks = new Map();
function assistantResult(raw) {
  let data = JSON.parse(raw),
    fn = callbacks.get(data.token);
  callbacks.delete(data.token);
  fn?.(data);
}
function requestAnswer(body, fn) {
  let id = uid();
  callbacks.set(id, fn);
  try {
    Online.send(id, JSON.stringify(body));
  } catch (e) {
    callbacks.delete(id);
    fn?.({ token: id, answer: '', error: '无法调用联网接口' });
  }
}
function aiSettings() {
  let config = aiConfig(),
    id = config.active,
    enable = config.enabled;
  openSheet(
    'AI 助手',
    () => {
      const s = config[id];
      return (
        card(
          select('AI 服务商', 'provider', Object.entries(providers), id) +
            (id === 'compatible'
              ? '<label class="vertical">HTTPS 服务地址<input id="baseURL" type="url" placeholder="https://…/v1" value="' +
                esc(s.url) +
                '"></label>'
              : '') +
            field('模型', 'model', s.model) +
            '<label><span>API Key</span><input id="secret" spellcheck="false" type="password" autocomplete="off" placeholder="' +
            (s.saved ? '已保存，留空不变' : '填写密钥') +
            '"></label>',
        ) +
        '<div id="onlineSwitch"></div><p>本机问答无需密钥。开启后，在助手中发送的问题、近期对话和相关账本摘要将提交给所选服务商，可能产生费用。不会上传整本流水、订单号或凭证图片。密钥由 Android 密钥库加密保护，不随账本导出。</p>' +
        submit(() => store(false), '保存设置') +
        btn('保存并测试连接', () => store(true), 'submit alt') +
        '<p id="testStatus"></p>' +
        (s.saved
          ? btn(
              '移除本服务密钥',
              () =>
                confirmAction('从本机删除 ' + providers[id] + ' 的密钥？', () => {
                  Online.forget(id);
                  config = aiConfig();
                  enable = false;
                  back();
                }),
              'destruct',
            )
          : '')
      );
    },
    () => {
      $('#provider').onchange = () => {
        id = val('provider');
        enable = false;
        paintSheet();
      };
      function switchRow() {
        $('#onlineSwitch').innerHTML = card(
          control('用 ' + providers[id] + ' 回答', '仅在助手中联网', enable, () => {
            enable = !enable;
            switchRow();
          }),
        );
      }
      switchRow();
    },
  );
  function store(test) {
    if (test && !enable) return toast('请先开启联网回答');
    const err = Online.save(
      id,
      id === 'compatible' ? val('baseURL') : '',
      val('model'),
      val('secret'),
      enable,
    );
    if (err) return toast(err);
    config = aiConfig();
    $('#secret').value = '';
    $('#secret').placeholder = config[id].saved ? '已保存，留空不变' : '填写密钥';
    if (!test) {
      back();
      toast('助手设置已保存');
      return;
    }
    let target = $('#testStatus');
    target.textContent = '正在测试连接…';
    requestAnswer(
      { 问题: '请仅回复连接成功。' },
      (r) => (target.textContent = r.error || '已连接 ' + providers[id]),
    );
  }
}
function queryRange(q, today = now()) {
  let monday = shift(today, -((date(today).getDay() + 6) % 7));
  let a = month(today) + '-01',
    b = today,
    n = +today.slice(5, 7) + '月',
    match;
  if (/今天|今日/.test(q)) return [today, today, '今天'];
  if (/昨天|昨日|前天/.test(q)) {
    let s = shift(today, q.includes('前天') ? -2 : -1);
    return [s, s, md(s)];
  }
  if ((match = q.match(/(?:最近|近|过去)(\d{1,3})天/)))
    return [shift(today, 1 - Math.max(1, +match[1])), today, match[0]];
  if (/上周|上星期/.test(q)) return [shift(monday, -7), shift(monday, -1), '上周'];
  if (/这周|本周|这星期/.test(q)) return [monday, today, '本周'];
  if (/上个?月/.test(q)) {
    a = move(a, -1);
    b = end(a);
    n = '上个月';
  } else if (
    (match = q.match(/(?:(\d{4})年)?(\d{1,2})月(?:(\d{1,2})[号日])?/)) &&
    +match[2] > 0 &&
    +match[2] <= 12
  ) {
    a = (match[1] || today.slice(0, 4)) + '-' + pad(match[2]) + '-' + pad(match[3] || 1);
    b = match[3] ? a : end(a);
    n = match[0];
  } else if (/去年|今年|本年/.test(q)) {
    let last = q.includes('去年'),
      year = +today.slice(0, 4) - (last ? 1 : 0);
    a = year + '-01-01';
    b = last ? year + '-12-31' : today;
    n = year + '年';
  }
  return [a, b, n];
}
function ranking(list, fn) {
  let groups = new Map();
  for (const t of list) {
    let k = fn(t);
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(t);
  }
  return [...groups]
    .map(([key, rows]) => ({ key, n: rows.length, amount: sum(rows, value) }))
    .sort((a, b) => b.amount - a.amount);
}
function askLedger(question, today = now()) {
  let q = question.trim().replace(/\s/g, ''),
    [start, last, name] = queryRange(q, today);
  const rows = records('').filter((t) => t.time.slice(0, 10) >= start && t.time.slice(0, 10) <= last),
    out = rows.filter((x) => x.type === 'expense'),
    sp = total(out),
    inc = total(rows, 'income'),
    cats = ranking(out, (x) => category(x.category)[0]),
    bills = schedule(today, shift(today, 29)),
    due = upcoming().filter((t) => t.date < today),
    left = days(end(today), today) + 1;
  const answer = (text, items = [], logos = []) => ({ text, items, logos });
  const lines = (values, fn) => values.map((x) => '· ' + fn(x)).join('\n');
  if (book.hide) return answer('金额已隐藏。请先在概览点眼睛图标显示金额，再使用助手。');
  if (/预算|每天能花|每天可花/.test(q)) {
    if (!book.budget) return answer('还没有设置月预算。可在「钱包 → 设置 → 每月预算」填写。');
    const monthSpend = total(records(month(today))),
      r = round(book.budget - monthSpend);
    return answer(
      `本月预算 ${money(book.budget)}，已花 ${money(monthSpend)}（${Math.round((monthSpend / book.budget) * 100)}%），${r < 0 ? '超出' : '还剩'} ${money(Math.abs(r))}。` +
        (r > 0
          ? `\n含今天还剩 ${left} 天，每天可花 ${money(Math.floor((r * 100) / left) / 100)}。`
          : ''),
      records(month(today)).filter((x) => x.type === 'expense'),
    );
  }
  if (/欠款|还欠|负债|欠了|还款|欠多少/.test(q)) {
    let ds = book.debts.filter((d) => d.balance > 0).sort((a, b) => a.date.localeCompare(b.date)),
      cards = book.methods.filter((a) => a.track !== false && a.balance < 0);
    return answer(
      (ds.length
        ? '登记的欠款共 ' +
          money(sum(ds, (d) => d.balance)) +
          '。\n' +
          lines(ds, (d) => d.title + ' ' + money(d.balance) + '，' + md(d.date) + ' 到期')
        : '没有未结清的登记欠款。') +
        (cards.length
          ? '\n另有负余额账户，未重复计入欠款。\n' +
            lines(cards, (a) => a.name + ' ' + money(a.balance, a.currency))
          : ''),
      [],
      cards.map((a) => a.icon),
    );
  }
  if (/不够|不足|缺口|差多少/.test(q)) {
    let gap = upcoming().filter((s) => shortage(s) > 0);
    return answer(
      gap.length
        ? '按现有余额，以下扣款预计有缺口，合计 ' +
            money(sum(gap, shortage)) +
            '。\n' +
            lines(
              gap.slice(0, 8),
              (s) =>
                md(s.date) +
                ' ' +
                account(s.accountId).name +
                ' · ' +
                s.title +
                '，差 ' +
                money(shortage(s)),
            )
        : '按当前余额，已跟踪账户足够支付下一轮账单。',
      [],
      gap.map((s) => account(s.accountId).icon),
    );
  }
  if (/下一笔|下笔|待扣|订阅|周期账单|要扣|固定支出|到期/.test(q) && !/花了|支出多少/.test(q)) {
    let list = [...due, ...bills];
    return answer(
      list.length
        ? '未来 30 天的账单和逾期待核对项共 ' +
            list.length +
            ' 笔，约 ' +
            money(sum(list, value)) +
            '。\n' +
            lines(
              list.slice(0, 10),
              (s) =>
                md(s.date) +
                ' ' +
                s.title +
                ' ' +
                money(s.amount, s.currency) +
                (s.date < today ? ' · 已到期' : ''),
            )
        : '接下来 30 天没有待扣账单。',
      [],
      list.map((s) => s.icon || s.category),
    );
  }
  if (/净资产|余额|有多少钱/.test(q)) {
    let accounts = book.methods.filter((a) => a.track !== false);
    return answer(
      '净资产 ' +
        money(sum(accounts, (a) => a.balance * fx(a.currency)) - sum(book.debts, (d) => d.balance)) +
        '。\n' +
        lines(accounts, (a) => a.name + ' ' + money(a.balance, a.currency)),
      [],
      accounts.map((a) => a.icon),
    );
  }
  if (/省钱|节省|节流|少花|建议/.test(q)) {
    let thisOut = records(month(today)).filter((t) => t.type === 'expense');
    if (!thisOut.length) return answer('本月还没有支出，记几笔后就可以分析了。');
    let before = move(today, -1),
      prev = records(month(before)).filter((t) => t.time.slice(0, 10) <= before);
    let changes = ranking(thisOut, (t) => t.category)
      .map((g) => ({ ...g, diff: round(g.amount - total(prev.filter((t) => t.category === g.key))) }))
      .sort((a, b) => b.diff - a.diff);
    let g = changes[0],
      other = ranking(thisOut, (t) => t.title || category(t.category)[0]).sort((a, b) => b.n - a.n)[0];
    return answer(
      `本月${category(g.key)[0]}支出 ${money(g.amount)}` +
        (g.diff > 0 ? '，较上月同期多 ' + money(g.diff) : '') +
        `。\n「${other.key}」记了 ${other.n} 笔，共 ${money(other.amount)}。少一次同等消费，约可省 ${money(other.amount / other.n)}。`,
      thisOut.filter((t) => t.category === g.key),
      [g.key],
    );
  }
  if (/花哪|花在|花到哪|去向|最多|排行|分类|大头/.test(q)) {
    const top = ranking(out, (x) => x.title || category(x.category)[0]);
    return answer(
      sp
        ? name +
            '支出 ' +
            money(sp) +
            '，花得最多的是\n' +
            lines(
              cats.slice(0, 3),
              (g) => g.key + ' ' + money(g.amount) + '（' + Math.round((g.amount * 100) / sp) + '%）',
            ) +
            '\n主要消费有 ' +
            top
              .slice(0, 3)
              .map((g) => g.key + '（' + g.n + ' 次）')
              .join('、') +
            '。'
        : name + '没有支出。',
      out,
    );
  }
  const needle = q
    .replace(
      /(?:最近|过去|近)\d+天|(?:\d{4}年)?\d{1,2}月(?:\d{1,2}[日号])?|上个?月|这个?月|本月|这周|上周|本周|今天|昨天|前天|今年|去年|本年|上星期|这星期|今日|昨日|帮我|请问|我|查一?下|帮忙|本周|本日|一共|总共|多少[钱笔次]?|花[了费]?|用了|消费|支出|开销|支出|收入|进账|转账|结余|明细|账单|记录|买了|一笔|了多少|[？?。，！!的在元块钱]/g,
      '',
    )
    .toLowerCase();
  if (needle || /转账/.test(q)) {
    const aliases = {
      外卖: ['外卖', '饿了么', '美团外卖'],
      咖啡: ['咖啡', '星巴克', '瑞幸', '库迪'],
      打车: ['打车', '滴滴', '网约车'],
    };
    const words = Object.hasOwnProperty.call(aliases, needle) ? aliases[needle] : [needle];
    let found = rows.filter((t) => {
      if (
        q.includes('转账')
          ? t.type !== 'transfer'
          : t.type !== (/收入|进账/.test(q) ? 'income' : 'expense')
      )
        return false;
      const fields = [
        t.title,
        t.note,
        category(t.category)[0],
        account(t.accountId)?.name,
        account(t.to)?.name,
      ]
        .join(' ')
        .toLowerCase();
      return words.some((w) => fields.includes(w));
    });
    return answer(
      found.length
        ? name +
            '「' +
            (needle || '转账') +
            '」共 ' +
            found.length +
            ' 笔，合计 ' +
            money(sum(found, value)) +
            '。\n' +
            lines(
              found.slice(0, 4),
              (t) => md(t.time) + ' ' + (t.title || category(t.category)[0]) + ' ' + money(value(t)),
            )
        : name +
            '没有找到「' +
            (needle || '转账') +
            '」的匹配记录。可以试试“上个月咖啡花了多少”或“这周餐饮”。',
      found,
    );
  }
  let period = schedule(start, end(last)).filter((s) => s.date >= today && s.date <= end(today));
  return answer(
    `${name}已记 ${rows.length} 笔，支出 ${money(sp)}，收入 ${money(inc)}，结余 ${money(inc - sp)}。` +
      (period.length && start === month(today) + '-01'
        ? `\n月底前还有 ${period.length} 笔固定支出，约 ${money(sum(period, value))}。`
        : ''),
    rows,
  );
}
function onlineContext(q, reply, chat) {
  let [start, endDate] = queryRange(q),
    rows = records('').filter((t) => t.time.slice(0, 10) >= start && t.time.slice(0, 10) <= endDate);
  return {
    问题: q,
    今天: now(),
    账本: typeof currentBookMeta === 'function' ? currentBookMeta().name : demo ? '示例' : '个人',
    近期问题: chat
      .filter((x) => x.me && x.online)
      .slice(-4, -1)
      .map((x) => x.text),
    区间: [start, endDate],
    本机查询: reply.text.slice(0, 2000),
    支出: total(rows),
    收入: total(rows, 'income'),
    月预算: book.budget,
    分类支出: ranking(
      rows.filter((t) => t.type === 'expense'),
      (x) => category(x.category)[0],
    ),
  };
}
function assistant() {
  const chat = [
    {
      text: '你好，我能帮你翻翻账本。点下面的问题试试，也可以直接问，比如「上个月咖啡花了多少」「这周外卖」。',
    },
  ];
  let busy = false;
  const bubble = (m) =>
    `<div class="bubble ${m.me ? 'mine' : ''}">${m.logos?.length ? '<div class="logos">' + join([...new Set(m.logos)].slice(0, 4), (i) => logo(i, 25)) + '</div>' : ''}${esc(m.text)}${m.items?.length ? btn('查看 ' + m.items.length + ' 笔明细 ' + icon('chevron-right'), () => showList('相关流水', m.items), 'detailLink') : ''}</div>`;
  const scroll = () => {
    const el = $('#chatLog');
    if (el) el.scrollTop = el.scrollHeight;
  };
  function send(q) {
    q = q.trim().slice(0, 350);
    if (busy || !q) return;
    if (needsRefresh) {
      book = readBook(typeof bookId === 'string' ? bookId : demo);
      needsRefresh = false;
    }
    let r = askLedger(q);
    const me = { text: q, me: true },
      online = aiConfig().enabled && !book.hide;
    me.online = online;
    chat.push(me, r);
    $('#ask').value = '';
    const local = r.text;
    if (online) {
      busy = true;
      r.text = '正在核对账本…';
    }
    $('#chatLog').insertAdjacentHTML('beforeend', bubble(me) + bubble(r));
    scroll();
    if (online) {
      let target = $('#chatLog');
      requestAnswer(onlineContext(q, { text: local }, chat), (data) => {
        r.text = data.error ? '已改用本机问答（' + data.error + '）\n' + local : data.answer;
        busy = false;
        if (target.isConnected) {
          target.lastElementChild.outerHTML = bubble(r);
          scroll();
        } else if ($('#chatLog')?.chat === chat) {
          $('#chatLog').innerHTML = join(chat, bubble);
          scroll();
        }
      });
    }
  }
  openSheet(
    '',
    () => `<div class="chatTitle">${circ('arrow-left', back, '返回')}<div class="grow"><h2>助手</h2><small>${aiStatus()} · ${aiConfig().enabled ? '联网回答' : '不联网'} · ${esc(typeof currentBookMeta === 'function' ? currentBookMeta().name : demo ? '示例账本' : '个人账本')}</small></div>${circ('settings', aiSettings, '助手设置')}</div>
 <div class="scroll" id="chatLog">${join(chat, bubble)}</div>
 <div class="chips">${join(starters, (q) => btn(q, () => send(q)))}</div>
 <form id="composer"><input id="ask" autocomplete="off" enterkeyhint="send" placeholder="问问你的账本…" maxlength="350"><button aria-label="发送">${icon('arrow-right')}</button></form>`,
    () => {
      $('#chatLog').chat = chat;
      $('#composer').onsubmit = (e) => {
        e.preventDefault();
        send(val('ask'));
      };
      scroll();
      window.addEventListener('resize', scroll, { once: true });
    },
    'screen chat',
  );
}
