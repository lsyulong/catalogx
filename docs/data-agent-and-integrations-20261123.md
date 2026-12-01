# CatalogX 集成缺口与 Data Agent 调研

2026-11-23。以本地 Gravitino dev `f3fe94d14`、SwanLake dev `0b433ad` 和 11 月 22 日双数据库 POC 为基线。上游文档用于理解能力，项目覆盖以本地代码和验收结果为准。

## 各组件的职责与优先级

| 顺序 | 需要交付的能力 | 组件职责 | 验收条件 |
| --- | --- | --- | --- |
| 已有 | PG、MySQL 两源接入 | Gravitino 读目录及字段。SwanLake 通过 Flight SQL 执行，CatalogX 负责空间、映射、查询记录和结果 | 两源各自读元数据并查询，源表插入后查询可见，来源只读身份生效 |
| 本轮 | 原生视图发现及登记 | 调用 Gravitino 的 `listViews`、`loadView`，支持的连接器可登记 `VIEW` 并显示输出字段 | HTTP 契约、工作空间访问以及字段投影回归测试。Hive 等具体连接器的实际验收单列 |
| 本轮 | 从共享分析恢复 SQL | CatalogX 根据当前空间及共享状态读取分析，在 SwanLake 工作室载入草稿 | 私有、共享、取消共享分别校验。仍须选执行配置并点击运行 |
| P0 | 用户级查询身份与会话边界 | CatalogX 校验成员与执行权限。SwanLake 部署验证隔离会话、来源身份、可用扩展、外部访问范围和资源配额 | 多角色正反用例、权限撤销生效、服务重启和会话回收。通过前沿用管理员和空间所有者入口 |
| P1 | 语义模型接入分析场景 | Gravitino 保存语义模型、字段关联和指标，CatalogX 按空间编排可用模型与已审定查询 | 在固定 Gravitino 版本验证模型读取与更新、关联有效性、指标与结果可追溯 |
| P1 | PG/MySQL 同一语句联邦查询 | CatalogX 定义同一执行配置的多来源白名单和版本，SwanLake 挂载并运行关联 | 同一会话内 JOIN 两个来源，匹配源端对照结果，检查连接中断、超时、撤销和跨来源权限 |
| P1 | 执行事件与血缘 | Gravitino 可接收 OpenLineage，也有 Spark 采集组件。SwanLake 需提供可信的运行和来源证据，CatalogX 将证据关联到查询与资产 | 真实运行 ID 和输入来源可追溯。持久化作业才生成输出资产关系。当前 POC 已验证视图定义上报 |
| P2 | 连接器和运维验收 | 以客户要用的 Hive、Iceberg、Lance 或其他来源为单位验证，补完整分发依赖治理与故障恢复 | 逐个给出目录、权限、查询三列结果。验证备份恢复、负载、升级兼容和实际启用组件的依赖风险 |

Gravitino 主目录操作入口现有 157 项清单。目录是否支持视图、治理策略能否下发，以及查询引擎是否执行相应授权，需要分别验证。最新开发快照包含语义模型契约，可用它承载业务定义，再让 CatalogX 决定如何提供给分析人员和 Agent。SwanLake 上游把自身定义为 DuckDB 支持的 Arrow Flight SQL 服务。它适合承担查询执行，业务指标、问答评测和用户授权仍由平台统一编排。[Gravitino 语义模型](https://apache.googlesource.com/gravitino/+/refs/heads/main/docs/semantic-models.md) · [Gravitino 血缘](https://gravitino.apache.org/docs/1.3.1/lineage/lineage/) · [SwanLake 概览](https://swanlake.io/docs/overview/)

## Data Agent 的首个场景

建议做「营收问答」这一条主线。数据管理员为某个空间选定可用的资产和执行配置，再定义营收的统计口径、关联键、时间字段和允许的维度。分析人员问「本月各区域实收多少」，页面展示匹配的指标、来源与统计时间，生成 SQL 草稿。用户确认执行后，复用现有查询、图表、审计和查询结果保留策略。

Databricks Genie 把表说明、关系、示例和受信任的 SQL 函数作为问答上下文。Snowflake 把问题和已验证 SQL 配对，并允许追踪模型是否使用了已验证查询。CatalogX 可以借鉴这两个产品的做法，先让营收等指标有明确口径和可对照的预期结果，再扩大 Agent 的查询范围。[Databricks Genie 概念](https://docs.databricks.com/aws/en/genie-agents/concepts) · [Snowflake Verified Query Repository](https://docs.snowflake.com/en/user-guide/views-semantic/verified-query-repository)

### 可交付流程

1. 维护一组已审核的问题、指标定义、支持的参数和预期结果。记录模型或 SQL 的版本，以便定位口径变化。
2. 按当前用户和空间加载允许使用的指标、字段和关联。将敏感数据、连接信息和缓存分区纳入既有访问边界。
3. 问题命中审核模板时绑定类型化参数。存在歧义时请用户选择口径。模型参与时只生成待检查的提案，服务端验证来源、查询权限和预算。
4. 展示来源、统计口径和可审查 SQL。确认后沿用 CatalogX 的执行配置，让 SwanLake 执行。回答引用实际结果与运行 ID。
5. 用已审核样本比较结果正确性、拒绝率、查询延迟和成本。分开记录错口径、表字段变更、缺权限、执行错误和结果截断。

首轮建议覆盖营收总额、按区域和按日期的三个问题族，再用同名字段、退款口径、权限差异和空结果验证边界。现有分析资源库可作为已审核 SQL 的维护入口基础。审核发布的权限、模型接入、问答界面和评测数据集属于下一批实现。
