# CatalogX 代码与 POC 验收记录

2026-11-27 · 测试在独立 Docker 网络与数据卷中运行，使用合成订单、客户和向量数据。

| 验收项 | 状态 | 实测结果 |
| --- | --- | --- |
| Spark 自动血缘 | 通过 | Spark 3.5.9 分组聚合后，OpenLineage 1.29.0 经 Gravitino HTTP 转发写入 CatalogX。读到 `amount → revenue`、`area → area` 和 `area → revenue`。同一事件重放没有重复写入，采集凭据只作用于绑定工作空间。 |
| Flink SQL 自动血缘 | 通过 | Flink 2.1.1 作业产出 150 和 200。Gravitino Flink2 插件的 `START` 提供输入和输出表，CatalogX 在 `COMPLETE` 到达时关联同一运行，显示 `flink_orders → flink_revenue`。此用例验证表级血缘。 |
| DuckLake 检查点 | 通过 | SwanLake 运行真实检查点。CatalogX 显示有效数据库的最近成功时间，以及未挂载数据库的失败状态。已有 SwanLake 状态协议仍可解析，新字段缺失时界面照常显示运行指标。 |
| Iceberg REST + RustFS STS | 开发环境通过 | 在 RustFS 1.0.7 上写入真实 Iceberg 表。Gravitino 发放的短期凭据读到 3 行，读取另一存储桶返回 403。CatalogX 执行配置进入 `READY`，SwanLake 通过只读挂载返回 3 行、合计 60。生产最小权限身份仍待验收。 |
| Gravitino Lance REST 与原生向量 | 部分通过 | Lance Java 12.0.0 写入 3 条向量，Gravitino REST 注册数据集并返回位置和模式，Lance SDK 最近邻查询返回 ID 102。CatalogX 向量查询接口与界面待开发。 |
| PostgreSQL × MySQL 联邦分析 | 回归通过 | 一条 SQL 关联两个真实数据库，按地区得到 150 和 200。撤销第二个数据源后，结果访问被拒绝。 |
| 语义问答 | 回归通过 | 从上游 Gravitino 语义模型解析指标，SwanLake 返回总额 350，并按地区返回 150 和 200。过期计划、无匹配问题和跨空间读取均通过隔离验证。 |

## 运行配置

- CatalogX 的 `POST /api/v1/lineage` 使用专用采集身份。部署时填写 `CATALOGX_LINEAGE_WORKSPACE`、`CATALOGX_LINEAGE_OWNER` 和 `CATALOGX_LINEAGE_TOKEN_SHA256`。所有者必须处于启用状态，并属于绑定的工作空间。
- Gravitino HTTP sink 的目标为 CatalogX 服务根地址。当前 OpenLineage 客户端按原值转发授权头，因此该版本的 sink 配置填入完整的 `Bearer <采集密钥>`。流经 Gravitino 的事件会由 CatalogX 按已登记资产解析。采集密钥按工作空间绑定，并在接收端仅保存 SHA-256 摘要。
- Flink 在 `START` 提交的输入和输出列表暂存七天，同一工作空间、作业和运行 ID 的空数据集 `COMPLETE` 可以补齐关系。暂存记录由定时维护清理。
- RustFS 用例需要为 Gravitino 的 Iceberg catalog 与 REST 服务安装同版本 AWS 依赖，包括 STS、IAM policy builder 和 SDK 传输依赖。S3 与 STS 端点都指向 RustFS。CatalogX 在开发部署可配置 `CATALOGX_EXECUTION_ICEBERG_ACCESS_DELEGATION=vended_credentials`。更换委派模式后，保存的旧执行配置需要重新应用。[Gravitino 凭据发放](https://gravitino.apache.org/docs/next/security/credential-vending/) · [RustFS IAM](https://docs.rustfs.com/en/security-compliance/iam) · [DuckDB Iceberg 参数](https://duckdb.org/docs/1.5/core_extensions/iceberg/iceberg_options)
- CatalogX 在「运行监控 → 查询引擎」显示 SwanLake 检查点。检测间隔与数据库名单由 SwanLake 部署配置管理。最近成功时间统计当前 SwanLake 实例实际执行的检查点。

## 修复与回归

- Gravitino dev 停止打印事件监听器配置和值，并减少血缘转发日志包含的数据。修复类针对本地发行包依赖编译，在隔离实例启动后重放 Spark 事件，验证新采集凭据未出现在启动日志中。
- SwanLake dev 的容器构建统一入口脚本行尾。以 Windows CRLF 工作树重新构建后，Linux 容器启动并运行真实检查点。SwanLake 启动日志仅记录是否配置初始化 SQL。
- CatalogX 使用临时 PostgreSQL 完成全部 143 项 Java 测试，其中包括备份与恢复。前端构建、格式、Lint 和 25 项测试通过。SwanLake 18 项检查点及状态测试通过。69 个浏览器预览通过，截图使用示例数据。
- 本轮使用阿里巴巴 OpenCode Review 1.14.2 的委托模式识别变更并加载审查规则，按性能、权限、兼容性和失败行为审查三个仓库的本轮差异。

## 待通过的验收项

普通成员以个人源端身份完成查询及撤权验证、Flink 列级血缘、Gravitino 词汇表、通用大模型多轮对话、原生 Paimon REST 服务端、CatalogX Lance 向量检索，以及使用生产身份读 RustFS，仍有代码或验收缺口。发布门槛需要这些用例各有真实环境通过记录。

## 2026-11-28 Lance 向量检索

CatalogX 从限定工作空间和连接取得已登记的 Gravitino 表，以实时表元数据判定 Lance 格式和位置。资产详情只在发现可检索的向量字段及标识字段时显示「向量检索」。Lance worker 只读取部署挂载的仓库。当前范围是共享本地仓库、固定长度 Float32 向量、整数或文本标识字段和 L2 近邻。部署需使用受信任的数据集和只读卷。

可用 `:backend:catalogx-lance-worker:installDist` 构建独立发行目录，使用 `deploy/compose/lance-worker.Dockerfile` 打包。将 `deploy/compose/lance.override.yaml` 叠加到基础 Compose，启用 `app` 和 `lance` profile。设置 `CATALOGX_LANCE_WORKSPACE`、`CATALOGX_LANCE_CONNECTION`、专用 `CATALOGX_LANCE_WORKER_TOKEN` 和宿主机 `CATALOGX_LANCE_WAREHOUSE`。Gravitino 返回的目录路径应位于 worker 配置的 `CATALOGX_LANCE_DATASET_ROOT`。生产部署需提供受信任的 HTTPS worker 端点。

真实容器用例以 Lance Java 12.0.0 写入三条向量，经 Gravitino Lance REST 注册，再用 CatalogX 登记和检索。查询 `[1.1, 1.1]` 的首条为 ID 102，距离约 0.02。覆盖普通成员、跨空间访问、维数不符、超过返回上限，以及客户端提供存储位置。浏览器预览另用示例数据验证同一表单与结果布局。

已完成 Lance 共享本地仓库的 CatalogX 功能闭环。生产对象存储上的向量检索和索引规模仍待验收。普通成员数据查询、Flink 列级血缘、Gravitino 词汇表、通用大模型多轮、原生 Paimon REST 服务端和 RustFS 生产身份的验收状态见上节。

OpenLineage 的 `START` 暂存同时保留事件显式提供的列映射。无数据集的 `COMPLETE` 使用同一个工作空间、作业和运行 ID 的暂存信息完成入库。当前 Flink 实测插件只报告表级关系。Flink 原生输出列映射仍待验收。

本轮使用阿里巴巴 OpenCode Review 1.14.4 的委托模式加载变更与规则，补齐了 worker 的请求时限、连接数和容器网络边界。回归含 145 项 Java 测试、25 项前端测试和 70 个浏览器预览。

## 2026-11-29 智能追问

「数据问答」增加智能追问。首轮用当前 Gravitino 语义模型已登记的指标名称或同义词定位指标，下一轮可以引用上一轮的选择。用户切换工作空间、执行配置或语义模型时，界面清理追问上下文。模型只接收当前问题、上一轮选择和可用指标与维度。CatalogX 从语义定义编译只读 SQL，确认运行时重新校验执行配置、计划指纹和当前权限。

部署时设置 `CATALOGX_SEMANTIC_AGENT_ENDPOINT` 和 `CATALOGX_SEMANTIC_AGENT_MODEL`。端点使用支持 JSON Schema 结构化输出的 `/v1/chat/completions`。生产环境要求 HTTPS 及 `CATALOGX_SEMANTIC_AGENT_TOKEN`。默认部署提供按指标查询，可在同一页面选择使用该方式。

本地容器 POC 使用 llama.cpp、Qwen2.5-1.5B-Instruct Q4_K_M、Gravitino 开发版和 SwanLake 开发版。Gravitino 为 Iceberg 订单表提供语义指标。首轮「总营收是多少？」执行结果为 350。第二轮「按地区拆开看」沿用该指标，得到 East 150 和 West 200。无上下文或引用已不可用指标的追问会要求补充。实测还覆盖了跨空间访问、错误计划指纹和查询来源记录。

OpenCode Review 1.14.4 委托审查与联调发现了模型擅自加分组、返回异常内容及加载图标改变按钮无障碍名称的问题。修复后，服务端按问题中的指标及分组表达限制模型候选值，对异常响应、体积和连接时限做校验。浏览器预览覆盖桌面和窄屏的两轮交互。

待验收项包括普通成员的个人源端身份及撤权、Flink 自动列级血缘、Gravitino 业务词汇表、原生 Paimon REST 服务端、RustFS 的生产最小权限身份，以及 Lance 在对象存储上的检索和索引规模。智能追问目前验收范围为单模型的受控聚合。

## 2026-11-30 可信占比与对象存储检索

「数据问答 → 占比分析」支持同一数据集的计数及去重计数。用户显式选择分母范围和分子附加条件。条件当前支持整数、小数和等于、大于两种运算。CatalogX 通过同一条只读 SQL 计算分子和分母，结果包含两者及百分比。分母为零时，百分比为空。查询记录保存实际 SQL、指标表达式、两个筛选条件、来源资产和语义定义的 SHA-256 指纹。指纹跟随确认和执行，模型变更后旧草稿需重新确认。

真实 Gravitino、Iceberg REST 和 SwanLake 容器用例使用合成客户月数据，包含重复客户和恰好等于金额阈值的边界行。2012 年 2 月消费大于 528.3 的去重客户数为 12,208，同月去重客户数为 18,324，占比 66.62%。同时验收了空分母、字段不在模型、变更条件后的旧指纹及跨工作空间的结果读取。该用例复现文章中的统计口径，使用独立构造的数据。[可信问数原文](https://mp.weixin.qq.com/s/jOG5HGy1odZyXlMvbOpIjg)

Lance worker 支持使用固定 S3 端点和只读身份访问指定存储桶及前缀。叠加 `lance-s3.override.yaml` 时，worker 移除本地仓库挂载并接入 `LANCE_WORKER_S3_NETWORK` 指定的外部网络。设置 `LANCE_WORKER_S3_ROOT`、`LANCE_WORKER_S3_ENDPOINT`、`LANCE_WORKER_S3_REGION` 和专用访问密钥。默认使用 HTTPS。应将该网络限制在可信对象存储，访问策略仅开放所需前缀的列表和读取权限。只有受信任的发布者可以写入被索引的数据集。

RustFS 1.0.7 上的实测数据集包含 65,536 个向量及 16 个分区的 IVF_FLAT 索引。外部数据集经 Gravitino Lance REST 登记，经 CatalogX 查询返回最近的 ID 102 和 103。限定前缀的非 root 身份读取成功，写入及读取同桶其他前缀返回 403。Worker 拒绝前缀外的数据集地址。生产容量、并发及延迟仍需按实际向量维度和客户数据验证。

Iceberg REST 的读写身份分别验收。写目录用非 root 身份写入指定前缀，查询目录共享同一个 Iceberg JDBC 后端并绑定单独的 RustFS 只读身份。最初让写目录发放临时凭据时，凭据仍能写入表前缀。切换到查询目录后，Gravitino 发放的临时凭据可读取元数据和三行数据，写入、访问另一桶及访问同桶其他前缀均返回 403。CatalogX 只配置查询目录，执行配置进入 `READY`，SwanLake 返回 3 行、合计 60。root 只用于初始化测试桶和身份。生产部署仍需换成客户侧的网络、TLS、凭据管理和日志审计配置。[RustFS IAM](https://docs.rustfs.com/en/security-compliance/iam)

### 文章中可继续落地的能力

| 能力 | CatalogX 路径 |
| --- | --- |
| 业务域与指标口径 | 用 Gravitino 域和语义模型限定问数范围。可以增加口径说明、时间粒度、适用范围、指标责任人及审核状态。 |
| 固定口径复用 | 把经审核的指标和筛选定义保存为可重复运行的分析模板，用户只填写模型声明的变量。 |
| 多步证据链 | 当前保存单次执行的 SQL 和语义依据。进一步记录步骤依赖、输入结果版本和筛选变更后的失效范围，支持跨步骤派生。 |
| 候选生成与人工审核 | 从历史 SQL、字段描述和已有模型生成草案。引用字段和表达式由程序校验，审核通过才发布到 Gravitino。 |
| 变更影响 | 利用上游元数据事件和资产血缘找出受影响的指标，提出修订并复跑典型业务问题。 |
| 评测 | 按业务问题分别验证结果、澄清和权限拒绝。记录标准结构、允许的数值误差及重复运行稳定性。 |

## 2026-11-30 Flink SQL 列级血缘

新增独立 Flink 2.1.1 批作业执行器。它从 Flink 已解析的关系计划计算输出值的依赖列，并使用实际 Flink 作业 ID 生成可重放的 OpenLineage 运行标识。作业成功后保存事件，再提交给 CatalogX 的工作空间采集接口。现有资产血缘页面读取同一套关系。执行器使用 Flink 自带的规划器，和 CatalogX 服务分别构建部署。[运行说明](../tools/flink-lineage/README.md)

以真实 CSV 输入执行按地区聚合，输出 North 150、South 200。CatalogX 记录 `area → area` 和 `amount → revenue`。针对显式目标列顺序，最初的实现对 Flink 已对齐的关系计划再次重排，导致列映射对调。改用已解析计划的输出顺序后，两种写法产生相同映射。

隔离环境验证了投递失败时保留事件、向恢复的采集接口重复投递、禁止复用相同事件文件再次执行作业，以及阻止不受支持的覆盖写入。两次真实运行在同一工作空间各产生一条记录，重复投递未增加记录。对照工作空间即使登记同名表也未看到血缘。

本轮验收范围为通过执行器提交的 Flink 批处理 SQL。连续流任务、其他发布方式和关系计划尚无法解析的列来源仍需单独适配。待开发项包括普通成员个人源端身份与撤权、Gravitino 业务词汇表、原生 Paimon REST 服务端。[Gravitino 词汇表设计跟踪](https://github.com/apache/gravitino/issues/14238)
