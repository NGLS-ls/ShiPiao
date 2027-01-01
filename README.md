<div align="center">

# 拾票记账 · ShiPiao

**温润纸感 × 离线优先 × 端侧智能自动记账的 Android 独立记账应用**

把每一笔消费与待扣订阅当作一张有温度的实体小票——<br>
本机离线存储、零广告、端侧 **PP-OCRv5** 识别、**13 款动境底栏**、**5 材质涂抹防窥**与**多账本独立管理**。

<p>
  <img alt="Version" src="https://img.shields.io/badge/version-1.1.2-5B62E0?style=flat-square">
  <img alt="Android" src="https://img.shields.io/badge/Android-11%2B%20(API%2030)-168A56?style=flat-square">
  <img alt="Package" src="https://img.shields.io/badge/package-app.shipiao-262938?style=flat-square">
  <img alt="OCR" src="https://img.shields.io/badge/OCR-PP--OCRv5%20ONNX%20Offline-DC714E?style=flat-square">
  <img alt="Storage" src="https://img.shields.io/badge/data-Offline--First-0EA5E9?style=flat-square">
</p>

<p>
  <a href="#实机效果总览">实机截图</a> ·
  <a href="#亮点模块详解">亮点模块</a> ·
  <a href="#端侧自动记账引擎">自动记账</a> ·
  <a href="#隐私与安全设计">隐私安全</a> ·
  <a href="#技术架构">技术架构</a> ·
  <a href="#构建与测试">构建与测试</a> ·
  <a href="#版本演进">版本演进</a>
</p>

</div>

---

## 实机效果总览

> 以下全部截图均采集自 **v1.1.2（`versionCode 13`）Android 真机（1080×2408 / 480dpi）**，使用内置**「示例账本」虚构演示数据**，不含任何真实个人财务信息。

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/images/home-light.jpg" width="100%" alt="浅色票夹首页"><br>
      <sub><b>浅色票夹首页</b> · 扇形票堆 + 日期尺 + 液态玻璃底栏</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/home-dark-dock.jpg" width="100%" alt="深色首页与双鲤幻池底栏"><br>
      <sub><b>深色模式 + 双鲤幻池</b> · 动态锦鲤底栏实时渲染</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/calendar-dark.jpg" width="100%" alt="深色水波日历池"><br>
      <sub><b>深色水波日历池</b> · 折射光影 + 右下角可拔水塞</sub>
    </td>
  </tr>
</table>

---

## 为什么做拾票记账？

大多数记账软件容易走向两个极端：要么是冰冷密集、打开即焦虑的「金融表格」，要么是过度花哨、缺乏秩序感的贴纸工具，同时还伴随着云端强绑、广告干扰与繁琐的手动录入。

**拾票记账**坚持三条产品原则：

1. **温润的「生活拟物」**：每笔消费与周期账单都是一张带半圆撕口与虚线撕裂线的纸质存根；预算条化作 24 段阶梯水位票券；日历是一方带光影折射与排水塞的鹅卵石水池。
2. **彻底的离线优先与隐私可控**：个人账本纯本地保存，禁止系统自动备份与明文流量；无需强制注册登录，不上传整本流水、订单号或凭证截图。
3. **端侧智能，尽可能少动手**：原生集成无障碍节点、系统通知监听与 **PaddleOCR PP-OCRv5 Mobile（ONNX Runtime）** 全离线识别，支持微信、支付宝及阿里系内嵌收银台；同时内置本机问答与可选联网 AI 账本助手。

---

## 亮点模块详解

### 1. 双停靠票夹首页、多账本与手动记账

- **扇形票夹与日期尺**：顶部票堆随即将到期的订阅自动染色，支持连续横向拖动与惯性吸附，配合细腻震动反馈。
- **双停靠可拖拽抽屉**：下方账单汇总面板支持折叠/展开 1:1 跟手拖拽、阻尼弹簧速度承接与背景视差缩放，展开后与内部列表无缝嵌套滚动；「打开时先看小票还是汇总」以及左右仪表盘小卡均可自由定制。
- **无限独立多账本**：内置「个人账本」与「示例账本」，可无限新建独立业务/家庭/旅行账本（独立流水、账户、预算、周期账单、随手记与汇率），左上角胶囊一键切换。
- **存根式手动记账**：支出 / 收入 / 转账原地无跳动平滑切换，锯齿撕口视觉、常用快捷消费「常去」、内置计算器数字键盘与「再记」连录体验，点击完成支持出票微弹反馈。

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/home-drawer.jpg" width="88%" alt="展开式首页汇总抽屉"><br>
      <sub><b>展开式汇总抽屉</b> · 月度收支、24 段预算条、随手记、余额不足预警卡与自定义双小卡</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/entry.jpg" width="88%" alt="存根式手动记账"><br>
      <sub><b>存根式手动记账</b> · 支出/收入/转账平滑切换、锯齿撕口与自绘计算键盘</sub>
    </td>
  </tr>
</table>

---

### 2. 水波日历池与周期账单

- **水波光影月/年日历**：日历面板融入柔和折射水波纹，当月待扣与已扣服务图标直观落格；右下角藏着一枚物理**水塞**，点按或进入界面布置即可「放水省电」。下方同步展示当日撕口存根流水。
- **周期账单 / 订阅管理**：汇总每月固定支出与年化总额，内置主流订阅服务目录与品牌图标（AI、云服务、流媒体、影音会员等），支持外币原价显示、自动换算、到期提醒及「到期自动记一笔」开关。

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/calendar-light.jpg" width="88%" alt="浅色水波日历池"><br>
      <sub><b>水波光影日历（浅色）</b> · 服务图标落格、水波池面与当日存根流水</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/recurring-dark.jpg" width="88%" alt="周期账单列表"><br>
      <sub><b>周期账单与订阅管理</b> · 月/年固定支出汇总、多币种原价与扣款倒计时</sub>
    </td>
  </tr>
</table>

---

### 3. 周 / 月 / 年多维报告、预算水位与行动级洞察

- **三维周期无缝切换**：支持 `周 | 月 | 年` 分段弹性滑块，主金额采用等宽主次大小字号拆分（`¥` / 整数 / 小数），右上角柔色趋势胶囊直答「较上期多花还是少花」。
- **24 段阶梯预算水位条与三层预算**：每月总预算、分类预算与独立每周预算齐全；搭配自绘冰蓝金额框数字键盘，告别系统键盘弹起时的界面跳动。
- **近 6 个月收支趋势与合并式「支出去向」**：折线趋势一目了然；`分类 | 商户` 双态切换卡片左侧呈动态绘制环形图，右侧呈现 Top 3 重点，点击即可下钻全部明细与币种分布。
- **行动级「洞察与建议」**：不只堆砌数字，自动识别**同类重叠订阅**（并量化 `每年省 ¥X` 胶囊）、即将续费预警、扣款账户余额不足缺口与消费放缓鼓励。

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/images/report-month.jpg" width="100%" alt="月度报告与近6个月趋势"><br>
      <sub><b>月度报告</b> · 同比趋势胶囊、24 段水位条与 6 个月折线</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/report-donut.jpg" width="100%" alt="支出去向环形图与币种分布"><br>
      <sub><b>支出去向</b> · 分类/商户双态环图、币种占比与固定支出卡</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/report-insights.jpg" width="100%" alt="洞察与建议卡片"><br>
      <sub><b>洞察与建议</b> · 重叠订阅省钱测算、续费与缺口预警</sub>
    </td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/report-week.jpg" width="88%" alt="周度报告与每日收支轨"><br>
      <sub><b>周度报告</b> · 7 天收支轨（含斜纹预计待扣）与独立周预算</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/budget-keypad.jpg" width="88%" alt="自绘预算数字键盘"><br>
      <sub><b>专属预算键盘</b> · 冰蓝聚焦金额框与单手圆角数字面板</sub>
    </td>
  </tr>
</table>

---

### 4. 多币种堆叠钱包与 5 材质防窥隐私

- **堆叠卡包与账户管理**：储蓄卡、信用卡、花呗白条、虚拟卡、钱包、现金、Apple Store 等多种类型与主流银行/支付图标；支持左右滑切换主卡、点击展开完整卡包、多币种（CNY / USD / EUR / GBP / JPY / HKD / TRY / TWD / KRW / SGD / AUD / CAD）汇率折算及周期扣款缺口预警。
- **涂抹防窥 × 逐位翻牌**：在「报告」与「钱包」页轻点防窥按钮，金额将以**左 → 右真实笔触涂抹隐藏**，揭开时则以**逐位翻牌（Split-Flap）**动画还原；内置 **5 种手绘级涂抹材质**：`荧光马克笔`、`油性记号笔`、`宣纸水墨笔`、`纸纹蜡笔`、`和纸涂改带`。

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/images/wallet.jpg" width="100%" alt="多币种堆叠钱包"><br>
      <sub><b>堆叠卡包</b> · 净资产折算、缺口提示与快捷转账调余额</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/wallet-privacy.jpg" width="100%" alt="钱包防窥涂抹效果"><br>
      <sub><b>实时防窥态</b> · 笔触涂抹遮罩，给别人看手机更安心</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/privacy-materials.jpg" width="100%" alt="5 种防窥涂抹材质"><br>
      <sub><b>5 种笔触材质</b> · 马克笔 / 记号笔 / 水墨 / 蜡笔 / 和纸胶带</sub>
    </td>
  </tr>
</table>

---

### 5. 三段式设置、外观定制与 13 款动境底栏

- **清晰克制的设置信息架构**：收敛为「日常与感官」「连接与智能」「数据与关于」三组白卡，每行自带实时状态摘要（当前账本、提醒状态、主题模式、自动记账状态、本机/AI 服务商、本位币与 RelayHub 版本检查状态）。
- **所见即所得外观定制**：三态深色模式斜切缩略图（跟随系统 / 浅色 / 深色）、首页默认停靠态（小票 / 汇总）与左右小卡槽位定制。
- **13 款底栏材质与动境主题**：默认零额外开销的**液态玻璃**，以及 12 款 Canvas 实时绘制的交互式动境主题——`水墨山水`、`引力星环`、`海上列车`、`深海浮光`、`落樱神社`、`极光雪境`、`金龙流焰`、`森间萤火`、`熔岩雷暴`、`莲灯夜渡`、`双鲤幻池`、`落日音浪`。同时提供**底栏动效省电模式**与**日历水波光感开关**，颜值与续航兼得。

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/images/settings.jpg" width="100%" alt="三段式设置主页"><br>
      <sub><b>设置主页</b> · 三段式心智分区与实时状态徽标</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/appearance.jpg" width="100%" alt="外观与深色模式选择"><br>
      <sub><b>外观设置</b> · 可视化三态深色切换与防窥实时预览</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/images/dock-themes.jpg" width="100%" alt="13 款动境底栏主题"><br>
      <sub><b>13 款动境底栏</b> · 12 款动态意境 + 液态玻璃与省电模式</sub>
    </td>
  </tr>
</table>

---

### 6. 端侧自动记账与 AI 账本助手

- **本机自动记账中心**：可指定默认入账账本，并开关「确认弹窗选择账本」，在悬浮确认卡片里临时切换目标账本与联动账户；内置识别记录、商户记忆与**账单截图补记**（支持系统分享至「拾票 · 账单识别」及快捷设置磁贴「拾票 · 识别账单」）。
- **双模 AI 账本助手**：默认**本机问答（完全不联网）**即可查收支、预算、欠款、缺口与待扣账单，并直达明细；按需开启 DeepSeek / Gemini / OpenAI 兼容 HTTPS 接口进行自然语言洞察，密钥由 **Android Keystore** 加密保护，不随账本导出。

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/auto-bookkeeping.jpg" width="88%" alt="端侧自动记账配置页"><br>
      <sub><b>自动记账配置</b> · 默认账本、商户记忆、截图补记与微信/支付宝来源</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/assistant.jpg" width="88%" alt="AI 账本助手对话"><br>
      <sub><b>账本助手</b> · 零联网本机问答直达明细，可选 Keystore 加密联网 AI</sub>
    </td>
  </tr>
</table>

---

## 端侧自动记账引擎

拾票记账原生内置了一套**完全在端侧运行**的三通道自动记账引擎（`app.shipiao.autobk`），不依赖任何第三方云端 OCR 接口：

```mermaid
flowchart LR
    subgraph Sources["支付与账单来源"]
        WX["微信支付<br/>(支付完成页 / 红包 / 账单详情)"]
        ALI["支付宝<br/>(支付页 / 交易与退款通知)"]
        EMB["阿里系 12 宿主内嵌 MSP 收银台<br/>(淘宝/天猫/饿了么/闲鱼/高德/飞猪等)"]
    end

    subgraph Engine["端侧识别引擎 (100% 本机)"]
        A11Y["无障碍节点采集<br/>(O(1) 宿主围栏 + 状态机)"]
        NL["系统通知监听<br/>(含系统级 Push 委托通知)"]
        OCR["PP-OCRv5 Mobile<br/>(ONNX Runtime 全离线 DBNet+SVTR)"]
        RULE["规则引擎 + 去重缓存<br/>(交易单号 / 疑似重复 / 商户记忆)"]
    end

    subgraph Output["核对与入账"]
        UI["悬浮确认卡<br/>(可选入账账本 / 账户联动)"]
        BOOK["目标本地账本<br/>(平衡更新账户余额)"]
    end

    WX --> A11Y & NL & OCR
    ALI --> A11Y & NL & OCR
    EMB --> A11Y & OCR
    A11Y & NL & OCR --> RULE --> UI --> BOOK
```

核心工程能力：
- **PP-OCRv5 全离线中文识别**：随包集成 `ch_PP-OCRv5_det_mobile.onnx`（4.8 MB）与精简版 `ch_PP-OCRv5_rec_mobile.onnx`（16.6 MB），基于 **ONNX Runtime Mobile** 完成 DBNet 检测 + 动态宽高比批处理 SVTR 识别，截图即用即焚、绝不落盘。
- **阿里系内嵌收银台支持**：针对淘宝、天猫、饿了么、闲鱼、高德地图、飞猪、菜鸟、1688、淘特、钉钉、`com.antgroup.aijk.android`、通义 12 个宿主应用中的 4 类 Alipay MSP Activity（`MspContainerActivity`、`MspUniRenderActivity`、`MspWebActivity`、`FlyBirdWindowActivity`），采用 **O(1) 宿主白名单围栏**，非收银台页面零节点读取、零截图。
- **生物识别付款链路加固**：支持支付宝三方指纹付款后极短闪现确认页的捕获、挂起看门狗、会话级迟到 OCR 守卫与有界已投递会话集合去重。
- **账单截图补记与系统入口**：支持多选账单列表/详情截图批量识别、从微信/相册直接分享至「拾票 · 账单识别」、以及下拉控制中心快捷磁贴「拾票 · 识别账单」。
- **微信钱包连续核账（可选）**：用户显式开启后，在进入微信「服务 → 钱包 → 账单/零钱」会话内按需补漏并保持严格权限边界。

---

## 隐私与安全设计

| 维度 | 设计与防护策略 |
| --- | --- |
| **数据存储** | 离线优先本机 JSON 存储，设置 `android:allowBackup="false"`，支持用户手动导出/导入备份 |
| **网络策略** | 禁用明文 HTTP（`usesCleartextTraffic="false"`），默认不申请 `ACCESS_NETWORK_STATE`；个人记账核心路径完全零联网 |
| **AI 助手** | 默认纯本机问答；联网模式仅发送问题与相关摘要（不上传整本流水、订单号与图片）；API Key 由 **Android Keystore** 加密存储且不随账本导出 |
| **WebView 安全** | 启用严格 CSP（`default-src 'none'; script-src 'self'`），禁用任意远程脚本与外部图片加载 |
| **自动记账围栏** | 应用版本确认机制、内嵌宿主签名与 Activity 白名单校验、OCR 图片内存即用即毁、示例账本隔离防误写 |
| **在线更新（RelayHub）** | 仅允许受信任 HTTPS 域名与固定路径前缀，执行路径规范化防穿越、`SHA256SUMS.txt` 校验、APK `versionCode` 防降级校验与前台节流静默检查 |

---

## 技术架构

```mermaid
flowchart TB
    subgraph UI["WebView 前端层 (app/src/main/assets)"]
        Pages["pages.js / forms.js / entry_cungen.js<br/>首页抽屉 · 日历 · 报告 · 钱包 · 周期 · 录入"]
        Visual["style.css / update.css / cungen_polish.css<br/>SVG 票据 · 5 材质防窥 · 动效系统"]
        Dock["nav_themes.js<br/>13 款 Canvas 动境底栏引擎"]
        Logic["ledger.js / ui.js / find.js / automation.js / assistant.js<br/>多账本计算 · 搜索 · 设置 · 助手"]
    end

    subgraph Native["Android 原生层 (Java 17 · API 30–35)"]
        Main["MainActivity / Reminder<br/>WebView 桥接 · 多账本持久化 · 到期提醒"]
        AutoBk["app.shipiao.autobk<br/>无障碍 · 通知监听 · PP-OCRv5 · 悬浮确认卡"]
        Import["BillImageImport / BillTileService<br/>分享识别 · 快捷磁贴"]
        AI["AssistantClient<br/>Keystore 密钥管理 · HTTPS 转发"]
        Upd["RelayHubUpdater / RelayHubUpdateCore<br/>安全更新校验 · 静默检测"]
    end

    UI <-->|"JS Bridge"| Native
```

<details>
<summary><b>展开查看关键目录结构</b></summary>

```text
ShiPiao/
├── app/src/main/
│   ├── AndroidManifest.xml              # 权限声明、宿主 <queries>、分享别名与快捷磁贴
│   ├── assets/
│   │   ├── index.html                   # 严格 CSP 入口与 SVG 笔触滤镜定义
│   │   ├── pages.js / forms.js          # 首页、日历、报告、钱包、设置、周期账单与表单
│   │   ├── entry_cungen.js              # 存根式记一笔录入交互
│   │   ├── nav_themes.js                # 液态玻璃 + 12 款实时 Canvas 动境底栏
│   │   ├── bank_icons.js / icons.js     # 银行卡、支付渠道、订阅品牌与通用 SVG 图标
│   │   ├── ledger.js / motion.js        # 多账本核算引擎与 GPU 动效编排
│   │   ├── cungen_polish.css / update.css / style.css
│   │   ├── automation.js / assistant.js / find.js / start.js
│   │   └── ppocrv5/                     # 离线 PP-OCRv5 检测与识别 ONNX 模型
│   └── java/app/shipiao/
│       ├── MainActivity.java            # 主容器、账本读写与系统桥接
│       ├── AssistantClient.java         # AI 联网客户端与 Keystore 密钥保护
│       ├── RelayHubUpdater.java         # 应用内在线更新状态机与安装调度
│       ├── RelayHubUpdateCore.java      # 纯 JVM 可测的 URL/SemVer/SHA-256/防降级核心
│       ├── BillImageImport.java         # 账单截图分享与批量导入解析
│       ├── Reminder.java                # 开机恢复与到期账单通知提醒
│       └── autobk/                      # 自动记账引擎（无障碍/通知/OCR/规则/悬浮确认）
├── tests/                               # JS 回归、账本计算、Java 规则与探针测试
├── docs/                                # 架构方案、UI 拆解手册、复盘记录与 README 实机图
│   └── images/                          # 本文展示的 v1.1.2 真机优化截图
└── test.ps1                             # 一键全量自测脚本
```

</details>

---

## 版本演进

| 版本 | 核心里程碑 |
| --- | --- |
| **v1.1.2** | 支付宝内嵌收银台签名与宿主围栏安全加固、有界会话级去重、Updater 取消竞态与缓存锁保护、轻量性能优化、客观 UI 修复与「记一笔」完成出票微弹 |
| **v1.1.1** | 打通支付宝三方指纹付款链路、阿里系 12 宿主内嵌 MSP 收银台识别、挂起看门狗与系统级 Push 委托通知解析（交易提醒 / 退款提醒） |
| **v1.1.0** | 全面升级三段式设置架构、外观与界面布置可视化定制、**13 款动境底栏**、**5 材质涂抹防窥 + 逐位翻牌**、周/月/年三维报告与行动级洞察、分类预算与专属数字键盘、银行卡图标与周期账单重构 |
| **v1.0.9** | 修复第三方微信支付识别、支付宝 MSP 白名单与首页毛玻璃在线更新进度按钮 |
| **v1.0.8** | 支付完成页前置识别、24 段阶梯预算水位条（多米诺动效）、前台节流静默更新检测与按版本单次闲置提示 |
| **v1.0.6–1.0.7** | 微信账单状态机与亚秒级 OCR 优化、微信钱包连续核账（可选）及 Android 11–16 主流厂商与折叠屏兼容加固 |
| **v1.0.0** | 独立离线优先底座：双停靠抽屉票夹、无限多账本、端侧自动记账、多币种钱包、报告动效与双模 AI 助手 |

---

## 构建与测试

环境要求：**JDK 17**、**Android SDK 36**（`minSdk 30` / `targetSdk 35`）、**Node.js** 与 **PowerShell**（仓库内置 Gradle 8.13 Wrapper）。

```powershell
# 1. 运行全量自测（JS 回归 / 账本计算 / Java 自动记账规则 / RelayHub 核心 / 助手）
powershell -ExecutionPolicy Bypass -File .\test.ps1

# 2. 编译 Debug APK（产物位于 app/build/outputs/apk/debug/app-debug.apk）
$env:JAVA_HOME = 'D:\dev\jdk\17'
.\gradlew.bat :app:assembleDebug

# 3. 可选：构建并存测试包（不覆盖正式 app.shipiao 数据）
.\gradlew.bat :app:assembleDebug "-PappIdSuffix=.dev"

# 4. 构建 Release APK（仅打包 arm64-v8a，需提前通过环境变量注入签名）
$env:KEYSTORE_PATH = 'path\to\release.jks'
$env:STORE_PASSWORD = '***'
$env:KEY_ALIAS = '***'
$env:KEY_PASSWORD = '***'
.\gradlew.bat :app:assembleRelease
```

---

## 延伸文档与路线图

- **多人账本同步方案（规划中）**：[docs/multi-user-ledger-plan-a.md](docs/multi-user-ledger-plan-a.md) —— 面向家庭/情侣/旅行 AA/小团队的轻量自托管 Go + SQLite WAL 增量 OpLog + HLC/LWW 同步架构设计，严守「零侵入个人私密账本」与「自动记账隐私防火墙」约束。
- **UI/UX 设计研究手册**：[docs/cungen-ui-design-study.md](docs/cungen-ui-design-study.md) —— 温润纸感拟物、视觉 Design Token、信息架构与微交互拆解。
- **自动记账复盘与修复记录**：[docs/autobk-review-fixes.md](docs/autobk-review-fixes.md) —— 多轮实机边界问题排查、安全加固与验证沉淀。

---

## 致谢与第三方资产

- UI 图标与品牌图标许可声明见 [`app/src/main/assets/lucide-static-LICENSE.txt`](app/src/main/assets/lucide-static-LICENSE.txt) 与 [`app/src/main/assets/simple-icons-LICENSE.txt`](app/src/main/assets/simple-icons-LICENSE.txt)。
- 端侧离线 OCR 基于 **PaddleOCR PP-OCRv5 Mobile** 模型与 **ONNX Runtime Mobile**（`com.microsoft.onnxruntime:onnxruntime-android:1.32.0`）。
