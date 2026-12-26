# 拾票记账 1.0.0

独立离线优先 Android 记账应用，包名 `app.shipiao`，最低 Android 11（API 30）。前端基于 Android WebView + SVG + CSS/WAAPI，端侧原生集成无障碍、通知监听与 ML Kit 中文离线 OCR 自动记账引擎。

## 核心能力（v1.0.0）

- **首页双停靠抽屉与票夹交互**：顶部票夹与日期尺支持连续横向拖动与惯性吸附；下方账单总计面板采用覆盖式双停靠可拖拽抽屉（折叠/展开），支持 1:1 跟手拖拽、背景缩放淡出视差、阻尼谐振弹簧速度承接与展开后内部列表无缝嵌套滚动。
- **多账本独立管理**：内置「个人账本」与「示例账本」，支持新建无限空白业务账本（独立流水、账户、预算、周期账单、随手记、欠款与汇率），首页左上角常驻切换胶囊一键切换与管理。
- **端侧自动记账**：支持微信与支付宝双来源、无障碍节点 + 通知监听 + ML Kit 中文离线 OCR 三通道兜底识别、去重与疑似重复二次确认、商户记忆与余额同步；支持指定默认入账账本，并可在设置中开关「确认弹窗选择账本」以在悬浮确认卡片临时切换入账账本与联动账户。
- **报告图表动效与流畅交互**：月/年分段弹性滑块、SVG 多段环形图顺时针绘制、柱状图与分类排行进度条 GPU 错峰展开、底部导航栏滑动胶囊；手动记账切换分类与收支类型支持原地无跳动平滑过渡。
- **日历、周期账单与钱包**：月/年日历视图、周期账单自动推算与欠缺预警、多账户堆叠卡面展开与外币汇率折算、全屏搜索与本机/可选联网 AI 助手（DeepSeek / Gemini / OpenAI 兼容，密钥由 Android Keystore 加密保护）。
- **多人账本演进方案**：详见 [docs/multi-user-ledger-plan-a.md](docs/multi-user-ledger-plan-a.md)（轻量自托管 Go + SQLite WAL 同步服务 + 增量 OpLog 架构设计）。

## 构建与测试

需要 JDK 17、Android SDK 36、Node.js 和 PowerShell（使用仓库内 Gradle 8.13 Wrapper）：

```powershell
# 运行 JS / 账本计算 / Java 自动记账规则 / 助手全量自测
powershell -ExecutionPolicy Bypass -File .\test.ps1

# 编译 Debug APK（产物位于 app/build/outputs/apk/debug/app-debug.apk）
$env:JAVA_HOME = 'D:\dev\jdk\17'
.\gradlew.bat :app:assembleDebug
```
