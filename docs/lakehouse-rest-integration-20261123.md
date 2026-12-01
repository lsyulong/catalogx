# CatalogX 湖仓 REST 协议接入与连接器管理

验证使用本地 Gravitino dev `f3fe94d14`、SwanLake dev `0b433ad` 和此前构建的 CatalogX 后端镜像。独立 Compose 项目使用专用网络和数据卷，端口只在容器网络内开放。Iceberg 使用 PostgreSQL catalog 后端和共享文件卷。

## 真实 POC 结果

| 能力 | 已通过 | 仍待验收 |
| --- | --- | --- |
| Gravitino Iceberg REST | 辅助服务通过动态配置映射 `iceberg_poc/sales_iceberg`。PyIceberg 0.12.0 建 namespace、建表、写入数据并提交快照 | RustFS、生产身份与临时凭据委派、Spark/Trino 兼容矩阵 |
| CatalogX 与 Iceberg | 已有 `getIcebergRestServiceUri` 操作。通过主目录 API 识别同一个 Iceberg catalog 和表字段 | 独立端点诊断、自动创建查询配置 |
| SwanLake 与 Iceberg | DuckDB `iceberg` 扩展预挂载 REST 目录。CatalogX 的部署默认连接通过 Flight SQL 查到 2 行 / 300，追加后查到 3 行 / 350 | CatalogX 受控执行配置的自动挂载、源端只读角色和凭据隔离 |
| Gravitino Lance REST | 设置 Metalake，根 namespace 请求初始化后 readiness 返回 200。创建和列出子 namespace、schema-only Arrow IPC 建表与描述成功，表版本 1 | Lance 文件数据读写、向量查询、CatalogX 专用入口 |
| CatalogX 与 Paimon | 用 Gravitino 的 `lakehouse-paimon` 文件系统后端建表。CatalogX 通过 Gravitino 读到 `id` 与 `amount` 字段 | Paimon REST 服务端、Flink/Spark 数据读写、SwanLake 的 Paimon 查询 |

Iceberg 表 `sales.orders` 的快照 ID 从 `8604403863388079429` 改为 `2261920623283035098`，对应 CatalogX 执行 ID 为 `6c9b1a11-26c2-41ca-a423-9ef77f1e407d` 与 `0ccff918-3d0d-4060-9327-d6ce96436059`。追加后重新创建 Gravitino 容器并登记 catalog，仍能读取同一个 PostgreSQL catalog 后端保存的快照。SwanLake 首次安装 DuckDB 扩展超过默认查询时限，缓存预热后通过。发行镜像应预装与实际 DuckDB 版本和平台匹配的已核验扩展。

Lance 本地快照的 readiness 在首次有效 namespace 请求前返回 503。通过根 namespace 请求完成初始化后恢复。带 record batch 的建表请求返回 406，schema-only Arrow IPC 请求成功。Paimon 原生表由 Gravitino 接口建成，Paimon REST 协议尚未参与这一步。

资料：[Gravitino Iceberg REST](https://gravitino.apache.org/docs/next/iceberg-rest-service/) · [端点发现](https://gravitino.apache.org/docs/next/api/rest/get-iceberg-rest-service-uri/) · [Gravitino Lance REST](https://gravitino.apache.org/docs/next/lance-rest-service/) · [DuckDB 1.5 Iceberg 参数](https://duckdb.org/docs/1.5/core_extensions/iceberg/iceberg_options)

## 复跑与下一轮验收

本次隔离环境的 [Compose 文件](D:/git_repo/catalogx/local-data/iceberg-poc-20261123-647dd666/compose.yaml) 和 [验证脚本](D:/git_repo/catalogx/local-data/iceberg-poc-20261123-647dd666/verify.py) 位于本地忽略目录。进入该目录使用同目录的私有 `poc.env`。已有测试项目复跑会查询已存在的三行。使用新 Compose project name 和各自独立的测试凭据可重做初始写入与追加。若首次查询遇到扩展下载超时，等扩展安装完再复跑。

```powershell
docker compose --env-file poc.env -p cx-irc-poc-647dd666 up -d db gravitino catalogx swanlake
docker compose --env-file poc.env -p cx-irc-poc-647dd666 run --rm --no-deps verify
docker compose --env-file poc.env -p cx-irc-poc-647dd666 stop
```

下一轮用 RustFS 的专用 bucket 和 prefix 替换文件卷。分别验收服务端 FileIO、写入客户端和 SwanLake 对同一对象的访问。覆盖证书和 S3 路径式寻址，再用 Gravitino auxiliary + dynamic provider 验证目录授权。对象存储访问、仅可读身份、凭据到期、撤销和快照可见性需要分别通过。Spark、Trino 可作为独立客户端读取同一个 Iceberg warehouse。引擎原生 REST 客户端和 Gravitino 引擎插件应分别记录结果。[RustFS 文档](https://docs.rustfs.com/en)

## 连接器中心与安装

本地 `-bin-all` 镜像实际包含 JDBC MySQL/PostgreSQL、Hive、Kafka、Glue、Iceberg、Paimon、Hudi、通用湖仓、文件集、模型，以及 ClickHouse、Doris、StarRocks、OceanBase、Hologres。标准分发与 `-all` 包的贡献连接器范围不同。JDBC 驱动和云 FileIO bundle 仍可能需要单独部署。本次 PostgreSQL 驱动取自同一镜像的 Paimon lib，放到 Iceberg catalog 和 Iceberg REST 各自的类路径后通过。[Gravitino 构建](https://gravitino.apache.org/docs/how-to-build/) · [分发目录和驱动配置](https://gravitino.apache.org/docs/next/gravitino-server-config/)

| 类型 | 执行位置 | CatalogX 页面操作 |
| --- | --- | --- |
| Gravitino provider，例如 `lakehouse-iceberg` | Gravitino 目录包 | 创建 catalog 实例并探测元数据 |
| Iceberg/Lance/Paimon 协议服务 | Auxiliary 或独立进程 | 绑定端点、warehouse 或 namespace，并探测协议 |
| DuckDB 扩展、Spark/Flink/Trino 连接器 | 相应引擎 | 核对版本，验证读写范围和实际执行 |
| CatalogX Solon Provider | CatalogX 后端部署产物 | 封装产品使用的 API，继续使用 ProviderFactory 与 Solon 生命周期 |

首版在「连接与服务」增加**连接器中心**。用户选择目标实例、连接器和配置模板。页面按实际证据显示包是否部署、缺少的驱动、协议是否可达、元数据是否可读、查询是否已验收。当前 OpenAPI 枚举决定表单可枚举值，无法代表运行实例完整的包清单。应用应将发行包清单与实际探测结合。管理员管理服务级版本，工作空间绑定已有连接。

安装体验可参考 Airbyte 的配置和测试页面，也可参考 Kafka Connect 将插件部署在实际 worker 的方式。自托管首版输出可审查的 Compose/Helm 变更，走已有的部署流程。托管版再用受管镜像、固定版本与签名构件实现安装、升级和回滚。代码装配发生在运行这些组件的服务，避免网页按钮把任意 JAR 搬到在线 CatalogX JVM。[Airbyte](https://docs.airbyte.com/platform/connector-development/connector-builder-ui/overview) · [Kafka Connect](https://docs.confluent.io/platform/7.8/connect/install.html)

## Paimon REST 辅助插件设计

Gravitino 当前有原生 `lakehouse-paimon`，也有 `catalog-backend=rest` 的客户端实现，开发版文档列出 bearer 和 DLF。缺的是面向 Flink/Spark 提供 **Paimon REST 协议服务端**。参考项目的 Paimon 协议层依赖其 core、存储、Spring Boot 和 JPA 体系，使用 Paimon 2.1.0。本地 Gravitino dev 锁定 Paimon 1.2.0。公开页面未找到可确认的移植许可。本轮参考分层与测试范围，未移植参考项目源码。[参考仓库](https://github.com/melin/lakehouse-rest-catalog) · [Paimon 模块依赖](https://github.com/melin/lakehouse-rest-catalog/blob/main/lakehouse-rest-spring-parent/lakehouse-rest-protocol-paimon/pom.xml) · [Paimon REST 规范](https://paimon.apache.org/docs/2.1/concepts/rest/rest-api/) · [Gravitino Paimon](https://gravitino.apache.org/docs/next/lakehouse-paimon-catalog/)

| 路线 | 实施方式 | 适用情况 |
| --- | --- | --- |
| 独立服务接入 | 使用已有或获授权的 Paimon REST 实例，Flink/Spark 直接连接 REST。Gravitino 复用 `lakehouse-paimon + rest`，CatalogX 继续走 Gravitino 管理资产 | 快速确认版本协议和客户已有环境 |
| Gravitino auxiliary | 独立的 `paimon/paimon-rest-server` Gradle 模块，实现 `GravitinoAuxiliaryService`，随可选发行包加载。复用 Jetty/Jersey、目录 dispatcher、认证授权与审计 | CatalogX 自托管发行需要统一部署、认证、授权 |

建议先验收独立服务的 1.2 客户端兼容性，随后按官方协议实现辅助插件。首版划分为三部分：

1. **协议层**提供独立 `/paimon/v1`、health、配置协商和 namespace/table 路由。warehouse 解析到版本化的 Metalake/catalog 映射。明确标出服务实现的端点，拒绝把自己的 REST 端点再当作同一 catalog 的后端。
2. **目录与提交层**复用 Gravitino 普通目录对象和授权。快照与提交采用版本匹配的 Paimon API，单独验收并发、重复请求、提交失败与恢复。首批交付后加分区、快照可选操作、分支和标签。
3. **CatalogX 与执行层**把 Paimon 资产发现、元数据和审计继续走 Gravitino。连接器中心展示协议健康、warehouse、版本与引擎验收情况。首批用 Flink 写、Spark 读，检查 CatalogX 与引擎看到同一对象。SwanLake 目前只验收了 Iceberg 路径。若必须经 SwanLake 读取 Paimon，可评估 Paimon 发布 Iceberg 表示，先验证版本、更新、删除和快照语义。[Paimon 发布 Iceberg 表示](https://paimon.apache.org/docs/master/iceberg/rest-catalog/)

验收顺序为真实 Paimon REST 客户端建库建表 → Flink 写入两批数据 → Spark 复查行数与聚合 → CatalogX 读取同一表字段 → 验证未授权访问被拒绝 → RustFS 和恢复验证。每轮固定服务协议、Paimon 库、Flink/Spark/Scala 的版本组合。
## 2026-11-26 实现与验证

连接器中心从「数据连接」进入。PostgreSQL、MySQL、Iceberg REST 和 Paimon REST 提供目录模板。管理员且为当前工作空间所有者时，可以选择限定到单一目录的连接，调用 `loadCatalog` 和 `listSchemas` 检查元数据。模板走现有 Gravitino 托管操作，连接器由部署安装。界面上的元数据验证结果对应当前选定的目录。

### Iceberg 查询

隔离开发环境配置 `CATALOGX_SESSION_INITIALIZATION_ENABLED=true`，并设置以下三个参数。生产环境需完成服务间认证和凭据委派后再接入此流程。

| 参数 | POC 值 |
| --- | --- |
| `CATALOGX_EXECUTION_ICEBERG_ENDPOINT` | `http://gravitino:9001/iceberg` |
| `CATALOGX_EXECUTION_ICEBERG_METALAKE` | `iceberg_poc` |
| `CATALOGX_EXECUTION_ICEBERG_CATALOG` | `sales_iceberg` |

在「数据连接」建立限定到该目录的 Gravitino 连接和 SwanLake Flight SQL 连接。在「SQL 查询」创建执行配置，填写查询别名并应用。SwanLake 需要初始化与实际 DuckDB 版本匹配的 Iceberg 扩展，并能访问目录端点与表文件。首次扩展下载可能超过应用验证时限，POC 使用预热后的缓存。验证结果为执行配置 `READY`，`sales_irc.sales.orders` 共 3 行，金额合计 350，`duckdb_databases()` 报告该挂载为只读。端点或目录范围被移除及变更后，已保存的挂载计划会在执行前被拒绝。

### Paimon REST 客户端

通过真实 Gravitino dev 和独立的 Paimon 1.2 REST 协议测试服务验证了配置测试、建立目录、列出 Schema 和表、读取字段，以及前端响应不会返回配置时的令牌。当前 Paimon 1.2 依赖发现的认证 factory 标识是 `bear`，目录模板使用该值。服务端插件、真实外部服务上的数据提交和并发、Flink/Spark 读写、SwanLake 查询仍分别待实现或验收。

复现脚本在本地隔离 POC 目录。Iceberg 使用 `managed.override.yaml` 和 `verify_managed.py`，Paimon 使用 `paimon-test.override.yaml` 和 `verify_paimon_rest.py`。测试会创建独立的工作空间。私有环境变量和测试令牌由部署注入。
