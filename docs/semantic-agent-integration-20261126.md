# CatalogX 语义分析与多来源查询 POC

## 能力边界

CatalogX 使用固定到 Gravitino dev f3fe94d14 的语义模型契约。Gravitino 管理数据集、字段、关联和指标定义。CatalogX 将受支持的指标转换为只读 SQL，通过 SwanLake Flight SQL 执行。页面位于「分析与运行 → 数据问答」。

问答首版支持按指标名或 Gravitino `aiContext.synonyms` 匹配指标，支持单数据集的 SUM、COUNT、AVG、MIN、MAX 聚合，以及一个声明过的分组维度。复杂表达式、日期筛选和多数据集语义编译返回明确提示。模型定义不作为任意 SQL 执行。用户确认前只生成草稿。执行前重读模型并校验草稿指纹、配置状态和版本。成功任务可以从运行记录读取模型、指标和输入来源。直接读取的表或逻辑视图记作查询输入关系。

「SQL 查询」允许额外选择最多三个就绪执行配置，共用同一 SwanLake 连接。发起时记录各来源版本，执行时在同一会话初始化。来源配置版本变更会阻断后续运行或结果读取。普通成员执行依然需要完成下游身份映射和授权闭环。

「运行监控 → 查询引擎」读取部署默认 SwanLake 的会话和延迟指标。对客户端只返回白名单聚合数字。目录创建表单支持在部署里已经安装的 Gravitino 连接器标识，实际可用性由 Gravitino 处理。

## 真实 POC

| 验收路径 | 结果 |
| --- | --- |
| Iceberg REST 表 → Gravitino 创建语义模型 → 问答 → SwanLake | `营收` 合计 350，East 150，West 200 |
| 语义查询来源 | 记录实际输入 `iceberg_poc.sales_iceberg.sales.orders`、模型、指标、计划指纹和运行编号 |
| 语义问答边界 | 拒绝未定义的时间问题、过期指纹和跨工作空间的运行来源读取 |
| PostgreSQL 订单 × MySQL 客户 → 同会话 JOIN | East 150，West 200。拒绝重复目录别名，撤销 MySQL 配置后拒绝读取原查询结果 |
| SwanLake 运行指标 | 返回会话数、累计查询、错误、慢查询、P95/P99，响应字段不包含上游 SQL 或错误原文 |

使用了隔离 Compose 网络及两个新建的只读业务库来源。POC 用的 JDBC 驱动及配置不改变上游仓库。当前挂载和认证配置用于本地测试环境。复现脚本位于本机隔离 POC 目录中，`verify_semantic.py` 验证语义路径，`verify_federated.py` 验证双库联查。前端预览使用编译产物配合离线夹具。

## 待验收或开发

普通成员的端到端身份授权、Spark/Flink 自动采集和列级血缘、Gravitino 词汇表契约适配、通用 LLM 对话、Paimon REST 服务端、Lance 数据与向量检索、生产 Iceberg 凭据委派和 RustFS、DuckLake checkpoint 和维护任务界面仍待后续开发或独立验收。
