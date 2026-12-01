# 产品事实与验收范围

- 本机 Gravitino dev 提交 f3fe94d14，自报 2.0.0-SNAPSHOT；不是已发布的 2.0 版本。管理清单固定提交，157 项主服务 REST 操作，其中密钥/凭据 2 项不向浏览器提供。
- SwanLake dev 提交 0b433ad，Arrow Flight SQL；查询计划依据 Gravitino 目录配置生成只读挂载，不通过 Gravitino 存储业务数据。
- 本轮真实数据源是 MySQL 和 PostgreSQL。一个 CatalogX 工作空间、两个 Gravitino Metalake、两套独立 POC 数据库。
- PostgreSQL 新增数据后 5 条订单、141.75；MySQL 新增数据后 4 条订单、650.00。源端视图与区域聚合均通过 SwanLake 查询。
- Gravitino 的 OpenLineage 接收/转发能力和查询引擎自动采集是不同环节；本轮 POC 生产者读取真实数据库视图定义上报表级关系，不把它表述为 SwanLake 自动 SQL 或列级血缘。

事实来自本地代码、固定 Git 对象、运行实例与接口实测。官方说明参考 [Gravitino 血缘](https://gravitino.apache.org/docs/1.3.1/lineage/lineage/) 和 [DuckDB MySQL 扩展](https://duckdb.org/docs/current/core_extensions/mysql)。本轮不以文档描述替代实际组件验收。
