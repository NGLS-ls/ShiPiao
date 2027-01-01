'use strict';
const autoState = () => JSON.parse(Automation.state());
const ready = (x) =>
  !!(x.enabled && x.ready &&
    ((x.wx && x.wxVersion && x.wxTrusted) || (x.ali && x.aliVersion && x.aliTrusted)) &&
    ((x.a11y && (x.nodes || x.ocr)) || ((x.connected || x.a11y) && x.notify)));
function captureStatus(x) {
  if (!x.enabled) return '已暂停';
  if (x.wx && x.wxVersion && !x.wxTrusted) return '微信需确认版本';
  if (x.ali && x.aliVersion && !x.aliTrusted) return '支付宝需确认版本';
  if (x.ali && x.aliVersion && x.aliTrusted && (Number(x.embeddedUntrustedCount) || 0) > 0)
    return '内嵌宿主需复核';
  if (!ready(x)) return '请检查权限和来源';
  if (!x.a11y || !(x.nodes || x.ocr)) return '仅通知可用';
  return x.ocr ? '页面 OCR 可用' : '页面文字可用';
}
const autoStatus = () => {
  let x = autoState();
  if (
    x.enabled &&
    ((x.wx && x.wxVersion && !x.wxTrusted) ||
      (x.ali && x.aliVersion && !x.aliTrusted) ||
      (x.ali && x.aliVersion && x.aliTrusted && (Number(x.embeddedUntrustedCount) || 0) > 0))
  )
    return captureStatus(x);
  return x.pending ? x.pending + ' 笔待核对' : !x.enabled ? '未启用' : ready(x) ? '已启用' : '待配置';
};
function control(title, note, on, fn) {
  return btn(
    `<span>${esc(title)}${note ? '<small>' + esc(note) + '</small>' : ''}</span><i class="switch ${on ? 'checked' : ''}"></i>`,
    fn,
    'control',
    title + (on ? ' 已开启' : ' 已关闭'),
  );
}
function repaintAuto() {
  const panel = $('article.autoSync');
  if (!panel) return;
  let y = panel.scrollTop;
  panel.querySelector('.live').innerHTML = stack[stack.length - 1].content();
  panel.scrollTop = y;
}
function autoScreen(title, content) {
  openSheet(title, () => '<div class="live">' + content() + '</div>', null, 'autoSync');
  stack[stack.length - 1].content = content;
}
function autoPage() {
  autoScreen('自动记账', () => {
    let cfg = autoState();
    function toggle(k, title, note) {
      return control(title, note, cfg[k], () => {
        const change = () => {
          Automation.set(k, !cfg[k]);
          if (k === 'enabled' && !cfg.enabled && !cfg.post) Phone.reminders();
          repaintAuto();
        };
        if (k === 'enabled' && !cfg.enabled && demo)
          return confirmAction(
            '自动记账不会写入示例账本。切换至「' + (cfg.defaultLedgerName || '个人账本') + '」并启用识别，示例账本会保留。',
            () => {
              switchBook(cfg.defaultLedger || 'personal');
              change();
              settings();
              autoPage();
            },
            '切换并启用',
          );
        if (k === 'ocr' && !cfg.ocr)
          return confirmAction(
            '将对已确认来源的支付结果和微信红包详情进行本机截图识别。Android 11–13 使用整屏截图，请避免显示其他敏感内容。图片不会保存。',
            () => {
              back();
              change();
            },
            '开启端侧 OCR',
          );
        if (k === 'walletCompat' && !cfg.walletCompat)
          return confirmAction(
            '需授权使用情况访问。进入微信「服务 → 钱包 → 账单」后，最多 60 秒内在本机核对近期应用切换。系统未提供应用窗口时，会在连续打开微信网页后尝试整屏 OCR，可能包含列表或其他钱包页面。图片和使用记录不保存，识别后需核对入账。',
            () => {
              back();
              change();
              if (!cfg.usage) Automation.permission('usage');
            },
            '开启兼容模式',
          );
        if (k === 'walletSession' && !cfg.walletSession)
          return confirmAction(
            '从微信「服务 → 钱包 → 账单/零钱」进入后，连续核账不限时。切屏或锁屏暂停识别，10 分钟内直接返回时重新核验。vivo/小米等机型请在系统电池管理中允许拾票后台运行以防冻结。图片和使用记录不保存，入账仍需确认。',
            () => {
              back();
              change();
            },
            '开启连续核账',
          );
        if (k === 'popup' && cfg.popup)
          return confirmAction(
            '仅有已绑定账户、交易单号和近期交易时间的支付成功记录或微信红包可直接写入「' +
              (cfg.defaultLedgerName || '个人账本') + '」。通知、截图、缺少凭证和疑似重复仍需核对。',
            () => {
              back();
              change();
            },
            '直接入账',
          );
        change();
      });
    }
    let permissions = [
      ['a11y', '无障碍服务'],
      ['listener', '通知使用权'],
      ['post', '发送通知'],
      ['overlay', '悬浮窗'],
      ['power', '电池优化豁免'],
    ];
    function pickDefaultLedger() {
      const list = cfg.ledgers || [{ id: 'personal', name: '个人账本' }];
      openSheet(
        '选择默认入账账本',
        () =>
          card(
            join(list, (l) =>
              line(
                esc(l.name),
                l.id === cfg.defaultLedger ? '当前默认' : '设为默认',
                () => {
                  Automation.defaultLedger(l.id);
                  back();
                  repaintAuto();
                  toast('自动记账默认入账「' + l.name + '」');
                },
              ),
            ),
          ) +
          submit(() => {
            back();
            editBookForm();
          }, '＋ 新建空白账本') +
          '<p>自动识别到的交易将默认写入所选账本；如开启下方「确认弹窗选择账本」，入账前仍可临时切换。</p>',
      );
    }
    const embeddedHosts = Array.isArray(cfg.embeddedHosts) ? cfg.embeddedHosts : [];
    const untrustedHosts = embeddedHosts.filter((h) => h && !h.trusted);
    const embeddedUntrustedCount = Math.max(Number(cfg.embeddedUntrustedCount) || 0, untrustedHosts.length);
    const approveEmbedded = () => {
      if (!cfg.aliTrusted) {
        return toast('请先确认支付宝版本');
      }
      if (typeof Automation === 'undefined' || typeof Automation.approveEmbeddedHosts !== 'function') {
        return toast('当前客户端版本暂不支持宿主确认');
      }
      const count = Number(Automation.approveEmbeddedHosts());
      if (!Number.isFinite(count) || count <= 0) {
        toast('未确认到可信内嵌宿主版本，请先确认支付宝或检查宿主应用');
      } else {
        toast('已确认 ' + count + ' 个内嵌收银台宿主版本');
      }
      repaintAuto();
    };
    const embeddedHostRow = () => {
      if (!embeddedHosts.length) return '';
      const srcList = untrustedHosts.length ? untrustedHosts : embeddedHosts;
      const sampleNames = srcList
        .slice(0, 2)
        .map((h) => h.label || h.pkg)
        .filter(Boolean)
        .join('、');
      const more = srcList.length > 2 ? '等' : '';
      const hostHint = sampleNames ? sampleNames + more : '';
      if (embeddedUntrustedCount > 0) {
        const sub = (hostHint ? hostHint + ' · ' : '') + embeddedUntrustedCount + ' 个需复核版本';
        return btn(
          `<span>内嵌收银台宿主<small class="autoWarnSub">${esc(sub)}</small></span><em class="autoApprovePill">确认宿主版本</em>`,
          approveEmbedded,
          'control autoEmbeddedRow is-warn',
          '确认内嵌收银台宿主版本',
        );
      }
      const sub = (hostHint ? hostHint + ' · ' : '') + '共 ' + embeddedHosts.length + ' 个已确认';
      return line(
        `内嵌收银台宿主<small>${esc(sub)}</small>`,
        '已确认',
        () => toast('已信任：' + embeddedHosts.map((h) => h.label || h.pkg).filter(Boolean).join('、')),
      );
    };
    return (
      card(
        toggle(
          'enabled',
          '自动记账',
          '默认写入「' + (cfg.defaultLedgerName || '个人账本') + '」，支付识别在本机完成',
        ) +
          line('默认入账账本', esc(cfg.defaultLedgerName || '个人账本'), pickDefaultLedger) +
          toggle('pickLedger', '确认弹窗选择账本', '开启后在悬浮确认卡片中可临时切换入账账本'),
      ) +
      card(
        line(
          icon('list-todo') + ' 识别记录',
          cfg.pending ? cfg.pending + ' 笔待核对' : '查看全部',
          historyPage,
        ) + line(icon('tag') + ' 商户记忆', cfg.rules + ' 条', rulesPage) +
          line(icon('upload') + ' 账单截图补记', '可多选', () => Automation.pickBillImages()),
      ) +
      '<p>选择微信、支付宝等账单列表或详情截图，也可分享至「拾票 · 账单识别」。本机逐笔识别，核对后批量入账。</p>' +
      (cfg.enabled && (cfg.nodes || cfg.ocr) && !cfg.a11y
        ? card(line('页面识别已暂停', '连接无障碍服务', () => Automation.permission('a11y')))
        : '') +
      (cfg.enabled && cfg.wx && cfg.wxVersion && !cfg.wxTrusted
        ? '<p class="autoWarn">微信识别已暂停。请点下方「微信」，核对当前版本后恢复识别。</p>' : '') +
      (cfg.enabled && cfg.ali && cfg.aliVersion && !cfg.aliTrusted
        ? '<p class="autoWarn">支付宝识别已暂停。请点下方「支付宝」，核对当前版本后恢复识别。</p>' : '') +
      (cfg.ali && cfg.aliVersion && cfg.aliTrusted && embeddedUntrustedCount > 0
        ? `<section class="autoAlertCard">${line(
            `<span class="autoAlertTitle">内嵌收银台宿主需复核（${embeddedUntrustedCount} 个）</span>`,
            '确认宿主版本',
            approveEmbedded,
          )}</section>`
        : '') +
      label('支付来源', captureStatus(cfg)) +
      card(toggleSource('wx', '微信', 'wechat') + toggleSource('ali', '支付宝', 'alipay') + embeddedHostRow()) +
      '<p>请确认本人安装的应用及版本。首次使用、签名或版本变化后需重新确认。微信红包请打开详情页，核对本人实收或发出金额。</p>' +
      label('识别与入账') +
      card(
        toggle('nodes', '支付页面', '识别支付结果、账单和微信红包详情') +
          toggle('notify', '支付通知', '识别微信、支付宝的收付款凭证') +
          toggle('ocr', '离线 OCR', '在支持的支付、账单和红包详情页截图识别') +
          (cfg.walletCompat || (cfg.wx && cfg.ocr)
            ? toggle('walletCompat', '微信账单兼容模式',
                !cfg.wx || !cfg.ocr ? '需同时开启微信来源和离线 OCR' : '从微信「我 → 服务 → 钱包 → 账单」进入') : '') +
          (cfg.walletCompat ? toggle('walletSession', '连续核账',
              cfg.walletSession ? '切屏或锁屏后，10 分钟内直接返回可恢复' : '当前仅在进入服务后 60 秒内自动识别') : '') +
          (cfg.walletCompat ? line('使用情况访问', cfg.usage ? '已授权 · 管理' : '去授权', () => Automation.permission('usage')) : '') +
          toggle('popup', '确认后入账', '确认时可改金额、分类、账本和账户') +
          toggle('duplicate', '重复账单二次确认', '同额疑似重复需核对，关闭后跳过短时回显') +
          line('重复检测时间', cfg.seconds + ' 秒', () =>
            openSheet(
              '重复检测时间',
              () =>
                card(field('秒数（3–60）', 'seconds', cfg.seconds, 'number')) +
                submit(() => {
                  let n = +val('seconds');
                  if (!Number.isInteger(n) || n < 3 || n > 60) return toast('请输入 3 至 60 的整数');
                  Automation.seconds(n);
                  back();
                }),
            ),
          ) +
          toggle('balance', '同步更新钱包余额', '仅更新已开启余额跟踪的账户'),
      ) +
      label('系统权限') +
      card(
        join(permissions, ([k, n]) =>
          line(n, cfg[k] ? '已开启' : '去设置', () => Automation.permission(k)),
        ),
      ) +
      '<p>识别支付页面需要无障碍服务，读取支付通知需要通知使用权。Android 13 及以上若提示「受限设置」，请先在系统「应用信息 → 右上角菜单 → 允许受限设置」放行后再开启。小米/vivo/OPPO/三星/华为机型请关闭省电休眠并在多任务界面锁定后台。</p>' +
      (cfg.ocr ? '<p>若账单详情没有弹卡，可在控制中心添加「拾票 · 识别账单」，停在详情页点一次。' +
        '无法确认窗口时，可选已有截图补记。图片仅在本机识别，核对后入账。</p>' : '') +
      card(
        line('识别自检', '文本与 OCR', testPanel) +
          line('本机诊断日志', cfg.log ? '已开启' : '已关闭', logPage),
      ) +
      '<p>' +
      (cfg.ready ? '目标账本已就绪' : '目标账本尚未就绪') +
      ' · ' +
      (cfg.enabled ? '总开关已开启' : '总开关已关闭') +
      '</p>'
    );
    function toggleSource(k, n, ic) {
      const version = cfg[k + 'Version'];
      const trusted = cfg[k + 'Trusted'];
      const desc = version ? version + (trusted ? ' · 已确认' : ' · 点按确认版本') : '未安装或不可见';
      return control(n, desc, !!(cfg[k] && trusted), () => {
        if (!version) return toast('请先安装' + n);
        if (!trusted) return confirmAction(
          '请确认本机的' + n + ' ' + version + ' 来自可信渠道。拾票将记录当前签名与版本，变更后暂停识别。',
          () => {
            back();
            if (!Automation.approveSource(k)) toast('无法读取应用签名');
            repaintAuto();
          }, '确认并启用' + n);
        Automation.set(k, !cfg[k]);
        repaintAuto();
      }).replace('<span>', '<span>' + logo(ic, 28));
    }
  });
}
function cleanup(k, text, key = '') {
  confirmAction(
    text,
    () => {
      Automation.clear(k, key);
      back();
    },
    '确认删除',
  );
}
function historyPage() {
  autoScreen('识别记录', () => {
    let rows = JSON.parse(Automation.history()),
      pending = (r) => ['pending', 'failed'].includes(r.status);
    rows.sort((a, b) => Number(pending(b)) - Number(pending(a)));
    return rows.length
      ? card(
          join(rows, (r) => {
            const date = new Date(r.time),
              extra = r.dup ? '疑似重复 · ' : '',
              status = { pending: '待确认', saved: '已入账', ignored: '已忽略', failed: '点按重试' }[
                r.status
              ];
            return btn(
              `<span>${esc(r.title || r.category)}<small>${md(iso(date))} ${esc(r.source)} · ${esc(r.channel)}</small></span><span class="right">${r.type === 'expense' ? '-' : ''}${money(r.amount)}<small>${extra}${status}</small></span>`,
              () => (pending(r) ? Automation.review(r.id) : toast(status)),
              'control',
            );
          }),
        ) +
          btn(
            '清空识别记录',
            () => cleanup('history', '将删除所有识别记录，包括待确认项。已入账流水会保留。'),
            'destruct',
          )
      : empty('暂无识别记录');
  });
}
function rulesPage() {
  autoScreen('商户记忆', () => {
    let rows = JSON.parse(Automation.rules());
    return (
      '<p>确认交易时修改的分类、账户和名称会用于同一商户的后续识别。点按单条可删除。</p>' +
      (rows.length
        ? card(
            join(rows, ([k, title, cat, acct, scope]) =>
              line(esc(title || k), esc([scope, cat, acct].filter(Boolean).join(' · ')), () =>
                cleanup('rule', '删除「' + (title || k) + '」的记忆？', k),
              ),
            ),
          ) + btn('清空商户记忆', () => cleanup('rules', '删除全部商户记忆？'), 'destruct')
        : empty('暂无商户记忆'))
    );
  });
}
function explainCaptureLog(entry) {
  if (/\[BILL_SAMPLE_MS(?: \d{1,5}){3}\]$/.test(entry))
    return entry.replace(/\[BILL_SAMPLE_MS (\d{1,5}) (\d{1,5}) (\d{1,5})\]$/, '进入后 $1 毫秒请求取帧，取帧与校验 $2 毫秒，版式检查与识别 $3 毫秒');
  if (/\[BILL_TIMING_MS \d{1,5} \d{1,5}\]$/.test(entry))
    return entry.replace(/\[BILL_TIMING_MS (\d{1,5}) (\d{1,5})\]$/, '命中前等待 $1 毫秒，本次读取与解析 $2 毫秒');
  if (/\[BILL_FRAME_MS \d{1,5}\]$/.test(entry))
    return entry.replace(/\[BILL_FRAME_MS (\d{1,5})\]$/, '账单详情事件到确认卡首帧 $1 毫秒');
  if (/\[PACKET_FRAME_MS \d{1,5}\]$/.test(entry))
    return entry.replace(/\[PACKET_FRAME_MS (\d{1,5})\]$/, '红包详情事件到确认卡首帧 $1 毫秒');
  const reasons = {
    BILL_OPEN: '已进入原生账单详情',
    BILL_CONTAINER: '已进入可能显示账单的窗口',
    BILL_WAIT_FIELDS: '未获取账单特征，等待页面加载或主动识别',
    BILL_TITLE_READY: '支付宝原生账单标题和正文容器已就绪',
    BILL_SKIP_PAGE: '列表或非详情页，已暂停本页的重复识别',
    BILL_NODE_MATCH: '账单页面字段已匹配',
    BILL_EVENT_MATCH: '账单事件字段已匹配',
    BILL_MANUAL: '已从控制中心请求单次账单识别',
    BILL_NO_WINDOW: '未取得有效账单窗口，请分享截图补记',
    WX_WALLET_WATCH: '已开始核对微信钱包路径',
    WX_WALLET_PAUSE: '已暂停微信核账，等待返回原路径',
    WX_WALLET_RESUME: '已重新核验微信钱包路径',
    WX_WALLET_END: '微信核账已结束，停止检查',
    WX_WALLET_LOADING: '微信网页仍在加载',
    WX_WALLET_UNCHANGED: '切回的账单与已识别内容完全一致，跳过重复识别',
    WX_WALLET_DISCARD: '前台或权限复核未通过，已丢弃本次画面和结果',
    WX_WALLET_WINDOW_SKIP: '未能核实前台窗口，未截图',
    WX_WALLET_READY: '还未定位到完整账单版式',
    WX_WALLET_FAST: '已通过账单字段快速识别',
    WX_WALLET_SHOT: '微信账单兼容模式已请求本机识别',
    WX_WALLET_BLOCKED: '窗口状态不安全或截图不可用，已停止本次识别',
    WX_WALLET_MISS: '未匹配单笔已完成的微信账单',
    WX_WALLET_FIELDS: '画面尚未包含完整的微信账单字段',
    WX_WALLET_STATUS: '未读到已完成的交易状态',
    WX_WALLET_SKIP: '已跳过列表或不适合识别的页面',
    WX_WALLET_RETRY: '同一微信页面仍在前台，补查账单',
    WX_WALLET_HIT: '微信账单兼容模式已识别，等待核对',
    BILL_OCR_EMPTY: '账单画面未读到文字',
    BILL_OCR_MISS: '已读到文字，尚未匹配账单',
    BILL_OCR_MATCH: '已识别账单金额和方向',
    DETAIL_LEFT: '页面已切换，停止识别',
    DETAIL_ROOT_UNAVAILABLE: '暂时读不到详情窗口',
    DETAIL_OCR_BLOCKED: '当前窗口不满足安全截图条件',
    DETAIL_OCR_ERROR: '本机 OCR 运行失败',
    HIT_DUP: '疑似重复，请核对后再入账',
    PACKET_PREVIEW: '红包封面，等待详情页',
    PACKET_OPEN: '已进入红包详情页',
    PACKET_NO_WINDOW: '详情页没有有效的窗口编号',
    PACKET_ROOT_UNAVAILABLE: '暂时读不到详情窗口',
    PACKET_LEFT: '页面已切换，停止识别',
    PACKET_OCR_BLOCKED: '当前窗口不满足安全截图条件',
    PACKET_LATE_READ: '红包信息尚不完整，正在最后一次复查',
    PACKET_OCR_ERROR: '本机 OCR 运行失败',
    PACKET_OCR_EMPTY: '画面中未识别出文字',
    PACKET_OCR_MISS: '已读到文字，尚未匹配红包信息',
    PACKET_OCR_MATCH: '已识别红包金额和方向',
    OCR_ERR: '系统截图失败',
    SERVICE_CONNECTED: '无障碍服务已连接',
    SERVICE_DISCONNECTED: '无障碍服务已断开',
    DEDUP: '已拦截重复触发',
    PAY_ARMED: '已进入支付流程，等待支付完成',
    PAY_OPEN: '已进入支付结果容器',
    PAY_DIALOG_PAUSE: '检测到密码或加载弹窗，已暂停识别并在关闭后自动恢复',
    PAY_RESUMED: '弹窗已关闭，恢复检测支付完成页',
    PAY_SECURE_WAIT: '支付安全页受系统保护，等待支付完成后继续检测',
    PAY_SUCCESS_NODE: '支付完成页文字已匹配',
    PAY_SUCCESS_OCR: '支付完成页端侧识别已命中',
    PAY_DRAFT_STASHED: '已暂存收银台金额，等待支付完成确认',
    PAY_DRAFT_CONFIRMED: '已结合收银台金额与支付成功提示生成核对卡',
    PAY_BIO_CHAIN_CONFIRMED: '检测到已完成指纹付款闭环，已弹出待确认核对卡',
    PAY_OCR_READY: '支付完成页尚未就绪，跳过本次识别',
    PAY_OCR_MISS: '支付完成页未匹配完整金额',
    PAY_DEFERRED: '支付保护页屏蔽悬浮窗，离开后将自动弹出核对卡',
    PAY_RECONCILED: '账单详情已关联刚入账的支付完成记录，跳过重复弹窗',
    NOTIFY_NO_AMOUNT: '支付通知未含金额，需开启微信/支付宝通知显示详情',
    NOTIFY_MISS: '收到支付相关通知但未匹配消费记录',
  };
  return entry.replace(/\[([A-Z_]+)\]$/, (tag, key) => reasons[key] || tag);
}
function logPage() {
  autoScreen('本机诊断日志', () => {
    let cfg = autoState(),
      logs = JSON.parse(Automation.logs());
    return (
      card(
        control('记录本机日志', '仅保存本机事件类型、时间和耗时', cfg.log, () => {
          Automation.set('log', !cfg.log);
          repaintAuto();
        }),
      ) +
      (logs.length
        ? card('<pre>' + esc(logs.map(explainCaptureLog).join('\n')) + '</pre>') +
          btn('清空日志', () => cleanup('logs', '删除本机诊断日志？'), 'destruct')
        : empty('暂无日志'))
    );
  });
}
function testPanel() {
  openSheet(
    '识别自检',
    () =>
      card(
        select(
          '支付来源',
          'testSource',
          [
            ['wx', '微信'],
            ['ali', '支付宝'],
          ],
          'wx',
        ) +
          '<textarea id="testText" rows="5" maxlength="3000">支付成功\n瑞幸咖啡\n¥18.50\n交易单号：420000248820261224001</textarea>',
      ) +
      row(...['收到红包', '发出红包'].map((label, i) =>
        btn(label + '示例', () => {
          $('#testSource').value = 'wx';
          $('#testText').value = i
            ? '发出的红包\n1个红包共8.88元\n等待对方领取'
            : '微信红包\n1.23元\n已存入零钱\n3个红包共88.00元\n领取记录\n60.00元';
          Automation.testText(val('testText'), false);
        }, 'submit alt'))) +
      submit(() => Automation.testText(val('testText'), val('testSource') === 'ali'), '解析文本') +
      btn(
        '运行离线 OCR 自检',
        () => {
          $('#testInfo').textContent = '正在识别…';
          Automation.testOcr();
        },
        'submit alt',
      ) +
      '<div id="testInfo"></div><p>自检使用示例数据，只有在预览中确认后才会写入所选账本。</p>',
  );
}
function testResult(raw) {
  const data = JSON.parse(raw),
    target = $('#testInfo');
  if (!target) return;
  target.innerHTML =
    card('<pre>' + esc(data.info) + '</pre><b>' + esc(data.label) + '</b>') +
    (data.id ? submit(() => Automation.review(data.id), '预览确认卡片') : '');
}
