'use strict';
(function () {
  const bankPalette = {
    icbc: ['工商银行', '#c7161d'],
    abc: ['农业银行', '#009174'],
    ccb: ['建设银行', '#0066b3'],
    boc: ['中国银行', '#b81c22'],
    cmb: ['招商银行', '#ce181e'],
    bocom: ['交通银行', '#1b3b7b'],
    psbc: ['邮储银行', '#007f41'],
    spdb: ['浦发银行', '#1c4ca1'],
    citic: ['中信银行', '#d11f26'],
    pingan: ['平安银行', '#ea5504'],
    cib: ['兴业银行', '#004ea2'],
    ceb: ['光大银行', '#6a2c91'],
    cmbc: ['民生银行', '#006cb7'],
    hsbc: ['汇丰银行', '#db0011'],
    unionpay: ['银联云闪付', '#00447c'],
    huabei: ['花呗白条', '#1677ff'],
    alipay: ['支付宝', '#1677ff'],
    wechat: ['微信支付', '#07c160'],
    appstore: ['Apple Store', '#1d92fe'],
    apple: ['Apple Pay', '#1c1d22'],
  };

  const extraIcons = {
    // Chinese & global bank emblems (crisp recognizable geometric marks)
    'i-icbc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#c7161d"/><circle cx="16" cy="16" r="10.2" stroke="#fff" stroke-width="1.9"/><path d="M11 11.4h10v2.1h-3.9v5h3.9v2.1H11v-2.1h3.9v-5H11v-2.1Z" fill="#fff"/><path d="M9.6 15.1h2.2v1.8H9.6v-1.8Zm10.6 0h2.2v1.8h-2.2v-1.8Z" fill="#fff"/></svg>',
    'i-abc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#009174"/><path d="M16 5.6A10.4 10.4 0 1 0 26.4 16 10.4 10.4 0 0 0 16 5.6Zm0 18A7.6 7.6 0 1 1 23.6 16 7.6 7.6 0 0 1 16 23.6Z" fill="#fff"/><path d="M16 9.5v13M16 14.5l-4-2.8M16 14.5l4-2.8M16 18.2l-3.6-2.4M16 18.2l3.6-2.4" stroke="#fff" stroke-width="2" stroke-linecap="round"/></svg>',
    'i-ccb':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#0066b3"/><path d="M22.6 12.1a8.2 8.2 0 1 0 0 7.8l-2.8-1.9a5 5 0 1 1 0-4l2.8-1.9Z" fill="#fff"/><rect x="13.7" y="13.7" width="4.6" height="4.6" rx="0.8" transform="rotate(45 16 16)" fill="#fff"/><path d="M19.5 11.4 23.4 8.5l2.2 2.2-3.9 2.9-2.2-2.2Z" fill="#fff"/></svg>',
    'i-boc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#b81c22"/><circle cx="16" cy="16" r="9.8" stroke="#fff" stroke-width="2.1"/><rect x="11.6" y="12.2" width="8.8" height="7.6" rx="1.2" stroke="#fff" stroke-width="2"/><path d="M16 6.2v19.6" stroke="#fff" stroke-width="2.1"/></svg>',
    'i-cmb':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#ce181e"/><path d="M8.5 21.5 12.8 10.5l3.2 7.2 3.2-7.2 4.3 11h-2.8l-1.9-5.4-2.8 5.4-2.8-5.4-1.9 5.4H8.5Z" fill="#fff"/><path d="M9.6 22.8h12.8" stroke="#fff" stroke-width="1.8" stroke-linecap="round"/></svg>',
    'i-bocom':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#1b3b7b"/><path d="M12.2 8.2v12.2a4.6 4.6 0 1 0 9.2 0 4.6 4.6 0 0 0-4.6-4.6c-1.8 0-3.3 1-4.1 2.4" stroke="#fff" stroke-width="2.8" stroke-linecap="round"/><circle cx="16.8" cy="20.4" r="1.9" fill="#fff"/></svg>',
    'i-psbc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#007f41"/><path d="M8.2 12.2h15.6l-2.6 2.8H11l-2.8-2.8Zm2 4.5h13.6l-2.6 2.8H12.8l-2.6-2.8Zm2.2 4.4h9.4l-2.2 2.4h-7.2v-2.4Z" fill="#fff"/><path d="M17.2 8.6l-3.4 14.8" stroke="#fff" stroke-width="2.3" stroke-linecap="round"/></svg>',
    'i-spdb':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#1c4ca1"/><path d="M16 7.4 23.6 15l-7.6 7.6L8.4 15 16 7.4Z" stroke="#fff" stroke-width="2.2"/><path d="M16 11.4 20.6 16 16 20.6 11.4 16 16 11.4Z" fill="#fff"/></svg>',
    'i-citic':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#d11f26"/><path d="M10.5 10.5h11v3.2h-7.6v4.6h7.6v3.2h-11v-11Z" fill="#fff"/><rect x="16.4" y="14.6" width="5.2" height="2.8" fill="#ffd2d2"/></svg>',
    'i-pingan':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#ea5504"/><path d="M16 8.2 23.2 22.8h-3.3l-1.5-3.3h-4.8l-1.5 3.3H8.8L16 8.2Zm0 5.4-1.4 3.4h2.8L16 13.6Z" fill="#fff"/></svg>',
    'i-cib':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#004ea2"/><path d="M9.4 19.6c1.5-5.6 6.2-9.2 12.8-9.2-3.4 2.4-5.4 5.2-6.2 9.2h-6.6Z" fill="#fff"/><path d="M13.6 22.4c3.4-.5 6.4-2.5 8.8-5.8-1.4 4.2-4.6 6.6-8.8 5.8Z" fill="#7fc4ff"/></svg>',
    'i-ceb':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#6a2c91"/><circle cx="16" cy="16" r="7.4" stroke="#f5c242" stroke-width="2.6"/><path d="M16 8.6v14.8M9.4 16h13.2" stroke="#fff" stroke-width="2.1" stroke-linecap="round"/></svg>',
    'i-cmbc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#006cb7"/><path d="M9.5 18.6c1.4-4.8 4.6-7.6 9.8-8.2-.8 4.8-3.8 8-9.8 8.2Z" fill="#4cd495"/><path d="M22.5 13.4c-1.4 4.8-4.6 7.6-9.8 8.2.8-4.8 3.8-8 9.8-8.2Z" fill="#fff"/></svg>',
    'i-hsbc':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#fff" stroke="#e4e6ee" stroke-width="1"/><path d="M6.5 16 12 10.5v11L6.5 16Zm19 0L20 10.5v11L25.5 16ZM12 10.5h8L16 14.8l-4-4.3Zm0 11h8L16 17.2l-4 4.3Z" fill="#db0011"/></svg>',
    'i-unionpay':
      '<svg viewBox="0 0 32 32" fill="none"><rect x="2" y="2" width="28" height="28" rx="9" fill="#f7f8fc"/><path d="M6 21.8 9.2 10.2h6.3l-3.2 11.6H6Z" fill="#d9252c"/><path d="M12.6 21.8 15.8 10.2h6.2l-3.2 11.6h-6.2Z" fill="#00447c"/><path d="M19.1 21.8 22.3 10.2h4.2l-3.2 11.6h-4.2Z" fill="#007b84"/></svg>',
    'i-huabei':
      '<svg viewBox="0 0 32 32" fill="none"><circle cx="16" cy="16" r="14" fill="#1677ff"/><path d="M11 11.5h10v2.2H17v2.4h3.5v2.1H17v3.6h-2.4v-3.6H11v-2.1h3.6v-2.4H11v-2.2Z" fill="#fff"/><circle cx="22.4" cy="21.4" r="2.2" fill="#8fd3ff"/></svg>',

    // Card network badges (bottom-right of bank cards)
    'net-unionpay':
      '<svg viewBox="0 0 46 28" fill="none"><path d="M5 24 9.5 4h11L16 24H5Z" fill="#e03037"/><path d="M16.5 24 21 4h11l-4.5 20h-11Z" fill="#005096"/><path d="M28 24 32.5 4H41l-4.5 20H28Z" fill="#008991"/><text x="23" y="17.5" text-anchor="middle" fill="#fff" font-size="8.2" font-weight="800" font-family="sans-serif">银联</text></svg>',
    'net-visa':
      '<svg viewBox="0 0 54 22" fill="none"><text x="27" y="17" text-anchor="middle" fill="currentColor" font-size="17" font-style="italic" font-weight="900" letter-spacing="0.8" font-family="sans-serif">VISA</text></svg>',
    'net-mastercard':
      '<svg viewBox="0 0 40 24" fill="none"><circle cx="14.5" cy="12" r="9.5" fill="#eb001b"/><circle cx="25.5" cy="12" r="9.5" fill="#f79e1b" fill-opacity="0.92"/></svg>',
    'net-amex':
      '<svg viewBox="0 0 48 22" fill="none"><rect x="1" y="1" width="46" height="20" rx="4" fill="#006fcf" stroke="rgba(255,255,255,0.45)" stroke-width="1"/><text x="24" y="14.8" text-anchor="middle" fill="#fff" font-size="10.5" font-weight="800" letter-spacing="0.6" font-family="sans-serif">AMEX</text></svg>',
    'net-jcb':
      '<svg viewBox="0 0 42 24" fill="none"><rect x="2" y="2" width="11.5" height="20" rx="3.5" fill="#0e4c96"/><rect x="15.2" y="2" width="11.5" height="20" rx="3.5" fill="#cc1f2f"/><rect x="28.5" y="2" width="11.5" height="20" rx="3.5" fill="#007b40"/><text x="21" y="15.5" text-anchor="middle" fill="#fff" font-size="9.5" font-weight="800" font-family="sans-serif">JCB</text></svg>',

    // Extra Lucide-style UI icons
    image:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="18" height="18" x="3" y="3" rx="2"/><circle cx="9" cy="9" r="2"/><path d="m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21"/></svg>',
    sparkles:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0 1-.963 0z"/><path d="M20 3v4"/><path d="M22 5h-4"/></svg>',
    target:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="5"/><circle cx="12" cy="12" r="1.5" fill="currentColor"/></svg>',
    layers:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83Z"/><path d="m22 12.5-8.97 4.08a2 2 0 0 1-1.66 0L2 12.5"/><path d="m22 17-8.97 4.08a2 2 0 0 1-1.66 0L2 17"/></svg>',
    'layout-grid':
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="7" height="7" x="3" y="3" rx="1.5"/><rect width="7" height="7" x="14" y="3" rx="1.5"/><rect width="7" height="7" x="14" y="14" rx="1.5"/><rect width="7" height="7" x="3" y="14" rx="1.5"/></svg>',
    lightbulb:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5"/><path d="M9 18h6"/><path d="M10 22h4"/></svg>',
    droplets:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M7 16.3c2.2 0 4-1.83 4-4.05 0-1.16-.57-2.26-1.71-3.19S7.29 6.75 7 5.3c-.29 1.45-1.14 2.84-2.29 3.76S3 11.1 3 12.25c0 2.22 1.8 4.05 4 4.05z"/><path d="M12.56 14.05c1.7 0 3.08-1.42 3.08-3.14 0-.9-.44-1.75-1.32-2.47-.88-.72-1.54-1.8-1.76-2.92-.22 1.12-.88 2.2-1.76 2.92"/></svg>',
    database:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><ellipse cx="12" cy="5" rx="9" ry="3"/><path d="M3 5v14a9 3 0 0 0 18 0V5"/><path d="M3 12a9 3 0 0 0 18 0"/></svg>',
    info:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-4"/><path d="M12 8h.01"/></svg>',
    copy:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="12" height="12" x="9" y="9" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg>',
    'trending-down':
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="22 17 13.5 8.5 8.5 13.5 2 7"/><polyline points="16 17 22 17 22 11"/></svg>',
    'shield-alert':
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z"/><path d="M12 8v4"/><path d="M12 16h.01"/></svg>',
    'sticky-note':
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M16 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V8Z"/><path d="M15 3v4a2 2 0 0 0 2 2h4"/></svg>',
    lock:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="18" height="11" x="3" y="11" rx="2"/><path d="M7 11V7a5 5 0 0 1 10 0v4"/></svg>',
    unlock:
      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="18" height="11" x="3" y="11" rx="2"/><path d="M7 11V7a5 5 0 0 1 9.9-1"/></svg>',
  };

  if (typeof icons === 'object' && icons) {
    Object.assign(icons, extraIcons);
  }
  globalThis.bankPalette = bankPalette;
  globalThis.bankIconKeys = [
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
    'alipay',
    'wechat',
    'unionpay',
    'huabei',
    'appstore',
    'apple',
    'credit-card',
    'banknote',
    'wallet',
    'circle-dollar-sign',
    'landmark',
  ];
})();
