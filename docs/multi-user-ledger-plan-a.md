# 拾票记账 · 多人账本能力技术方案（方案 A：轻量自托管同步服务 + 增量 OpLog）

> 状态：调研与架构沉淀（面向 ShiPiao v1.2 多账本底座之后的 Phase 2 / Phase 3 演进）  
> 适用场景：家庭共同开销、情侣/室友日常、小型创业/副业项目团队、结伴旅行 AA 记账

---

## 一、设计目标与约束

拾票记账的核心基因是**本机离线优先（Offline-First）、端侧自动记账、隐私可控、极简轻量化**。多人账本方案必须满足以下硬约束：

1. **零侵入个人私有账本**：个人私密账本默认纯本地存储，永不强制联网或上传；仅用户显式开启「转为共享账本」或「加入共享账本」的特定账本才参与同步。
2. **离线秒开与弱网韧性**：地铁、航班、无网环境下记账体验与单机完全一致；恢复网络后自动静默增量同步，无整文件覆盖丢单风险。
3. **自托管与低运维成本**：采用 **Go 单二进制 + SQLite（WAL 模式）** 轻量同步服务（可与现有自托管 RelayHub 同机部署或独立容器运行），1C1G 低配 VPS 即可稳定支撑百人级协作，无需依赖海外 BaaS。
4. **自动记账隐私防火墙**：端侧自动记账默认只写入本机默认账本或弹出确认卡片；只有用户在确认卡片上**主动选择某个共享账本并点确认**，该笔流水才进入共享账本 OpLog，杜绝私人消费误同步。

---

## 二、总体架构拓扑

```mermaid
flowchart LR
    subgraph Android["拾票 Android 客户端（离线优先）"]
        UI["WebView UI（多账本管理/成员筛选/AA视图）"]
        LocalDB["本地账本文件 ledger_<id>.json\n+ pending_ops_<id>.jsonl"]
        SyncEngine["原生 SyncEngine（增量 Push/Pull + WS监听）"]
        AutoBk["端侧自动记账（确认后按需选共享账本）"]
        UI --> LocalDB
        AutoBk --> LocalDB
        LocalDB <--> SyncEngine
    end

    subgraph Server["ShiPiao Sync Server（Go + SQLite WAL）"]
        API["HTTPS REST API\n/auth /ledgers /ops/push /ops/pull"]
        WS["WebSocket Hub\n实时广播 new_seq 事件"]
        DB[("SQLite WAL\nusers / ledgers / members / op_log")]
        API --> DB
        API --> WS
    end

    SyncEngine <-->|"HTTPS JSON / 增量批处理"| API
    SyncEngine <-->|"WSS 轻量唤醒通知"| WS
```

---

## 三、从整文件快照到增量 OpLog + LWW-CRDT 的数据演进

### 1. 为什么不能直接同步整个 `ledger_<id>.json`？
- 单机模式下 `MainActivity.saveBook()` 通过 `snapshot` 对比防本地并发覆盖，但多人离线各自记一笔后若直接整文件上传，必然发生「后者覆盖前者」或整文件冲突弹窗。
- **核心解法**：引入**仅追加的操作日志（Append-Only OpLog）**，本地仍物化维护 `ledger_<id>.json` 作为快速渲染快照（100% 兼容现有前端渲染与报表计算）。

### 2. 统一操作事件结构（Op Envelope）

```json
{
  "opId": "01JGH7K9M2V3X8Z5P1Q4R6S7T8",
  "ledgerId": "b-m9k2x8a",
  "serverSeq": 412,
  "hlc": "1766740200123-0001-u_alice",
  "actorId": "u_alice",
  "entityType": "txn",
  "entityId": "tx_01JGH7K9...",
  "action": "upsert",
  "payload": {
    "type": "expense",
    "amount": 168.50,
    "currency": "CNY",
    "category": "food",
    "title": "项目聚餐",
    "time": "2026-12-26T19:30",
    "payerId": "u_alice",
    "splits": [
      { "userId": "u_alice", "ratio": 0.5, "amount": 84.25 },
      { "userId": "u_bob", "ratio": 0.5, "amount": 84.25 }
    ]
  },
  "deletedAt": null
}
```

### 3. 冲突消解策略（Deterministic Convergence）
- **新增流水**：每笔交易使用客户端生成的 ULID 作为全局唯一 `entityId`，天然无冲突、可幂等重放。
- **同笔流水并发修改**：使用 **混合逻辑时钟 HLC（`物理毫秒-逻辑计数-actorId`）** 做实体级或字段级 LWW（Last-Write-Wins），所有客户端按同一偏序归约，保证最终强一致。
- **删除语义**：采用**软删除（Tombstone `deletedAt`）**，避免「A 删除、B 离线修改」导致幽灵复活；同步层保留 90 天墓碑后定期压缩。
- **账户余额口径分离**：
  - 共享账本内**不绑定成员个人银行卡余额**（避免泄露私人余额），改为「公共虚拟账户 / 垫付账户」口径；
  - 报表重点呈现：**① 账本总收支与分类构成；② 按成员筛选流水；③ 成员垫付净额与最少转账结算方案**。

---

## 四、成员体系、权限与邀请流程

### 1. 轻量化身份体系
- 支持「设备密钥 + 昵称头像」极速开户（可选绑定邮箱/手机号用于换机找回），避免繁琐实名注册流程。
- 客户端通过短期 Access Token + 长期 Refresh Token（存于 Android Keystore，与现有 `AssistantClient` 同级加密保护）访问同步服务。

### 2. 角色权限矩阵（RBAC）

| 操作 | Owner（创建者） | Admin（管理员） | Editor（记账员） | Viewer（只读） |
| :--- | :---: | :---: | :---: | :---: |
| 查看流水/日历/报告 | ✅ | ✅ | ✅ | ✅ |
| 新增流水 / 编辑本人流水 | ✅ | ✅ | ✅ | ❌ |
| 编辑/删除他人流水 | ✅ | ✅ | 可配置 | ❌ |
| 生成/吊销邀请码、移除成员 | ✅ | ✅ | ❌ | ❌ |
| 修改账本名称/预算/解散账本 | ✅ | ❌ | ❌ | ❌ |

### 3. 邀请加入闭环
1. Owner 在「账本管理 → 成员与共享」点击「邀请成员」，服务端签发 **6 位一次性/限时邀请码**（如 `SP-849201`，默认 24 小时有效，可设默认角色）并生成二维码。
2. 被邀请人在拾票「账本管理 → 加入共享账本」输入邀请码或扫码，校验通过后在本地创建对应 `ledger_<id>.json` 并拉取 `serverSeq = 0..latest` 全量 OpLog 还原账本。

---

## 五、核心同步协议（REST + WebSocket）

1. **增量推送 `POST /v1/ledgers/{id}/ops/push`**
   - 请求体：`{ "clientLastSeq": 400, "ops": [ ... ] }`
   - 服务端在 SQLite 事务中按 `opId` 幂等去重写入 `op_log`，分配递增 `serverSeq`，返回 `{ "accepted": [...], "latestSeq": 412 }`，并通过 WebSocket 向同账本在线成员推送 `{ "type": "sync_hint", "ledgerId": "...", "latestSeq": 412 }`。
2. **增量拉取 `GET /v1/ledgers/{id}/ops/pull?afterSeq=400&limit=500`**
   - 客户端收到 `sync_hint`、打开 App（`onResume`）或切入该账本时拉取缺失 OpLog，按 `serverSeq` 顺序归约到本地物化快照，并通过现有 `LedgerBridge.listener` 实时通知 WebView 刷新。
3. **可选端到端加密（E2EE 增强，Phase 3）**
   - 创建共享账本时本地生成 256-bit `LedgerKey`；邀请时通过二维码 Fragment（不经服务端）或非对称公钥交换分发给成员；服务端 `op_log.payload` 仅存 `AES-256-GCM` 密文，实现服务端零知识。

---

## 六、服务端数据库表结构（SQLite WAL 草案）

```sql
CREATE TABLE users (
  id           TEXT PRIMARY KEY,
  nickname     TEXT NOT NULL,
  avatar_color INTEGER NOT NULL DEFAULT 0,
  token_hash   TEXT NOT NULL,
  created_at   INTEGER NOT NULL
);

CREATE TABLE ledgers (
  id          TEXT PRIMARY KEY,
  name        TEXT NOT NULL,
  icon        TEXT NOT NULL,
  color       INTEGER NOT NULL,
  owner_id    TEXT NOT NULL,
  latest_seq  INTEGER NOT NULL DEFAULT 0,
  created_at  INTEGER NOT NULL
);

CREATE TABLE ledger_members (
  ledger_id  TEXT NOT NULL,
  user_id    TEXT NOT NULL,
  role       TEXT NOT NULL, -- owner | admin | editor | viewer
  joined_at  INTEGER NOT NULL,
  PRIMARY KEY (ledger_id, user_id)
);

CREATE TABLE invite_codes (
  code       TEXT PRIMARY KEY,
  ledger_id  TEXT NOT NULL,
  role       TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  max_uses   INTEGER NOT NULL DEFAULT 5,
  used_count INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE op_log (
  ledger_id   TEXT NOT NULL,
  server_seq  INTEGER NOT NULL,
  op_id       TEXT NOT NULL UNIQUE,
  hlc         TEXT NOT NULL,
  actor_id    TEXT NOT NULL,
  entity_type TEXT NOT NULL,
  entity_id   TEXT NOT NULL,
  action      TEXT NOT NULL,
  payload     TEXT NOT NULL,
  created_at  INTEGER NOT NULL,
  PRIMARY KEY (ledger_id, server_seq)
);
```

---

## 七、分阶段落地里程碑

| 阶段 | 目标与交付物 | 预计工作量 |
| :--- | :--- | :--- |
| **Phase 1（已完成 · v1.2）** | 单机多账本索引 `ledgers.json` + 独立账本文件 `ledger_<id>.json` + 自动记账默认账本与确认弹窗临时切换 | 已在本次迭代落地 |
| **Phase 2（多人共享 MVP）** | ① 独立仓库搭建 Go + SQLite `shipiao-sync` 服务与 Docker 部署包；② 客户端新增 `SyncEngine`（OpLog 队列 + Push/Pull + WS 唤醒）；③ 账本管理新增「开启共享 / 邀请码加入 / 成员筛选」 | 约 5–7 人日 |
| **Phase 3（AA 分摊与安全加固）** | ① 流水增加 `payerId` 与 `splits`（均摊/比例/定额）；② 新增「谁欠谁」最小转账路径结算卡片；③ 可选账本级 E2EE 端到端加密与成员操作审计日志 | 约 4–5 人日 |
