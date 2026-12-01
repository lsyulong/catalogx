# 兼容范围与验收矩阵

## 2026-11-21 代码更新

已补充 MySQL 自动只读挂载计划、显式数据库范围、持久化方言、HTTP 配置与资产预览映射；代码、临时 PostgreSQL 和隔离协议测试通过。真实 MySQL/SwanLake 查询本轮未启动验证，不能将此更新视为真实 MySQL 分析验收，详见 [实现记录](mysql-execution-20261121.md)。

## 2026-11-15 本地 POC 更新

本地源码已构建并完成真实链路：Gravitino → jdbc-postgresql / jdbc-mysql → Schema、表、五列字段；CatalogX 登记四项资产。SwanLake 的 PostgreSQL 只读分析验证六行订单、汇总 1178.20、三组区域汇总、ISO 日期与只读身份拒绝写入。MySQL 自动挂载分析、其他连接器和客户规模容量仍需单独验收。具体源码、镜像和安全边界见 [验证记录](verification.md)。

此文件约束 0.5.0-SNAPSHOT 候选版的对外表述。隔离协议通过不等于所有上游连接器通过，编译通过不等于性能验收。

| 场景 | 当前代码范围 | 仍需真实环境确认 |
| --- | --- | --- |
| Gravitino | 固定 1.2.0 管理契约；115 项可用操作，浏览器原始凭据委派禁用；命名实例与具体目录 / 显式全局范围 | 目标镜像、认证、每个连接器支持的属性和变更语义 |
| SwanLake | Arrow Flight SQL / executeUpdate、连接会话、有限批次、取消请求、持久结果 | 记录实际镜像摘要 / 提交；会话标识、TLS、源端取消、扩展和内存预算 |
| PostgreSQL 来源 | Gravitino jdbc-postgresql → 无密码只读 ATTACH → 每次新会话初始化 → 授权资产预览 | 源只读账号、SSL 证书、权限与网络隔离；锁定引擎扩展版本 |
| MySQL 来源 | Gravitino jdbc-mysql → 显式数据库范围 → 无密码只读 ATTACH → 来源匹配的资产预览；方言与隔离协议测试通过 | 目标 SwanLake 的 MySQL 扩展、源只读账号、TLS/证书、认证凭据配置与真实查询；本轮未做引擎联调 |
| Iceberg / Hive / 文件 / Topic / 模型 / 函数 | Gravitino 原生管理、类型详情与登记；契约内可用操作 | 对应连接器的读写支持；没有把这些对象自动转为 SwanLake 可查询目录 |
| 资源治理 | 空间查看 / 维护授权、申请 / 审批 / 失效 / 撤销，受权限过滤的搜索和关系 | 治理规则同步至来源系统需独立适配；本地标签不冒充上游已生效策略 |
| 普通成员数据查询 | 默认拒绝；没有经验证的用户数据身份时禁止 QUERY / EXPORT 授权 | 必须补充并验证引擎身份委派或独立受限执行环境，不能仅移除管理员判断 |
| OIDC | Code / PKCE S256 / RS256，明确绑定和低权限组映射，回传退出，持久单次票据 | 客户 IdP 的 issuer、同源发现端点、claims、组、MFA / logout 行为；应急管理员演练 |
| 结果存储 | ResultStore 扩展口与服务端受控本地实现、校验、TTL、断点后的已完成结果 | 实际持久卷权限、空间、备份策略；尚无 S3 ResultStore 实现 |
| 恢复与交付 | 平台 PostgreSQL 校验 / 新空库恢复、可选 Gravitino 元数据、版本包 / 校验清单 | 客户备份介质、联合恢复、密钥、证书、生产镜像构建和 RPO / RTO |

## 默认预算

受控分析并发 2、排队 8、超时 60 秒；预览 1000 行 / 1 MiB；导出 100 万行 / 128 MiB；结果保留 24 小时、100 份容量；单批默认 100 行。执行服务内部也有自己的会话 / 内存限额，平台预算不能替代引擎限制。

长目录扫描每任务最多 10 万对象、完整清单每次最多 64 MiB，数据库暂存每空间默认 100 万对象。分批写入、租约续期与检查点恢复避免大快照常驻 JVM。清单必须完整且复核一致，才会生成“来源缺失”观测；不会据此自动删除平台业务资产。单扫描任务对应一个 Schema，多 Schema 由多个任务表达。来源字段投影在显式登记 / 刷新时更新，名称和来源差异由扫描维护。

以上是已实现的可配置预算，不是测得的容量或吞吐承诺。单控制面协调和本地结果路径也不支持直接多副本扩展。

## 可重复验收

使用独立测试空间、独立引擎和独立只读源账号，记录机器规格、数据规模、镜像摘要、配置及成功标准。`tools/benchmark.py` 不会自动启动组件或删除数据；令牌和空间分别通过 `CATALOGX_BENCH_TOKEN`、`CATALOGX_BENCH_WORKSPACE` 注入，来源版本使用 `CATALOGX_BENCH_UPSTREAM_VERSION` 记录。

```powershell
# 仅生成 SQL 文件，不连接 / 写入源数据库；支持 1 万、100 万、1 亿行
python tools/benchmark.py dataset --rows 1000000 --output local-data/benchmark-dataset.sql
# 仅针对隔离测试空间创建平台资产
python tools/benchmark.py --url https://catalogx.test seed --count 10000 --allow-mutations
python tools/benchmark.py --url https://catalogx.test --report local-data/control.json control --requests 1000 --concurrency 8 --pages 20
python tools/benchmark.py --url https://catalogx.test --report local-data/engine.json engine --profile <就绪配置 UUID> --sql-file local-data/aggregate.sql --allow-execution
```

控制面报告包含请求成功分布、p50 / p95 / p99 和吞吐；引擎报告包含排队、初始化、执行和写结果的总耗时、行数、字节与截断状态。不要将总耗时标为纯引擎吞吐。JVM / 容器 CPU、峰值内存、磁盘和源端扫描统计另行通过运维指标及宿主机监控记录。测试失败时保留失败分布，不只统计成功请求。

真实集成至少覆盖：一个关系型源完整接入和轮换、合同要求的湖表或文件源、全新会话和重连、跨空间拒绝、权限撤销、排队 / 超时 / 取消、大结果预算、扫描中断 / 变化 / 重复、OIDC、TLS、磁盘不足、进程重启以及隔离恢复。Playwright 用例只针对隔离部署运行；本轮未启动真实部署，因此尚无这些场景的最新端到端或性能通过记录。
