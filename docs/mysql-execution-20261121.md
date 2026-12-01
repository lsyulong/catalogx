# MySQL 分析连接补充（2026-11-21）

本轮在前端方案 C 落地后复查了后端公共接口与执行链。已实现的管理接口继续复用，没有为页面增加空实现。发现并补齐的具体缺口是：原有自动只读挂载支持 PostgreSQL，MySQL 仅有目录元数据接入。

## 最终行为

1. 管理员且为当前空间所有者，选择具体范围的 Gravitino 目录连接与 SwanLake 执行连接。来源为 `jdbc-mysql` 时显式填写数据库；PostgreSQL 不填此字段。
2. 后端通过真实目录插件读取 `loadCatalog`，根据来源提供器选择 `CatalogPlanDialect` 策略。MySQL 校验 JDBC 协议、驱动、来源主机白名单、端口、数据库及 TLS 参数，拒绝凭据内嵌、其他 URL 参数和范围冲突。
3. 生成无密码 `ATTACH … (TYPE mysql, READ_ONLY)` 计划并保存为草稿。计划不复制 Gravitino 的 `jdbc-password`。源只读凭据及证书由执行环境配置；默认关闭的会话初始化仍需部署方确认后启用。
4. 应用计划前重新读取来源配置并核对版本、方言和计划。新会话验证失败则记录 FAILED，可手动重试；成功才变为 READY。执行仍逐会话初始化。
5. MySQL 表预览只接受所选数据库中的已登记来源资产，使用 `"查询别名"."表名"`；PostgreSQL 保持 `"查询别名"."Schema"."表名"`。名称逐段引用，范围不符则拒绝。SQL 自动补全复用同一方言的名称路径和数据库范围，过滤范围外的表。

MySQL 的范围检查约束平台生成的资产预览与挂载计划，不等于对任意管理员 SQL 的通用沙箱。源端必须使用独立只读、限制数据库权限的账号。普通成员 SQL 权限仍不开放。

## 契约与迁移

先更新 `contracts/openapi/catalogx.openapi.json`，新增输入 `sourceSchema`，输出 `sourceProvider/sourceSchema`，已重新生成前端类型。PostgreSQL 旧客户端可继续省略输入字段。

仅追加 Flyway `V019__execution_source_dialect.sql`。现有执行配置回填 `jdbc-postgresql` 和空范围，不改变已有计划；数据库约束要求 MySQL 范围非空。未对开发数据库执行迁移，后续部署按正常 Flyway 升级流程应用。

实现分布：

| 层 | 位置 |
| --- | --- |
| 方言策略与 MySQL 生成/校验 | `backend/catalogx-server/.../runtime/plans/MySqlCatalogPlan.java` |
| 执行生命周期与资产预览 | `backend/catalogx-server/.../runtime/ExecutionProfiles.java` |
| HTTP 字段 | `backend/catalogx-server/.../api/ExecutionController.java` |
| 持久化 | `backend/catalogx-infrastructure/.../MybatisExecutionRepository.java` 与 `ExecutionProfileEntity.java` |
| 前端配置 | `apps/web/src/features/sql/ManagedAnalysis.tsx` |

连接串、SSL 模式、双段表名称和 READ_ONLY 语法参考 [DuckDB 官方 MySQL 扩展说明](https://duckdb.org/docs/2.0/core_extensions/mysql)。实际 SwanLake 内嵌 DuckDB/扩展版本仍应按目标构建验证，不以当前官网版本替代兼容性验收。

## 验证

- MySQL 方言 15 项测试：正确只读计划、无密码、默认端口、数据库范围、危险 URL/参数、驱动与标识符、严格 TLS、引用与范围拒绝。
- 集成测试以 PostgreSQL、MySQL 两种来源运行：临时真实 PostgreSQL 保存配置，真实 HTTP 目录协议测试端返回元数据，HTTP 创建接口验证输入和输出，持久化字段回读，执行插件夹具验证失败/重试/会话清理/READY 与预览拒绝。PostgreSQL 旧请求省略新字段仍成功。
- `./tools/gradle.ps1 check :backend:catalogx-server:installDist` 通过；共 131 项测试，130 通过、1 跳过、0 失败。备份恢复用例因没有配置 `CATALOGX_PG_CLIENT_DIR` 而跳过。包含迁移重放、权限与事务回归；插件测试包含既有协议验证。
- 前端生成类型、格式、ESLint、TypeScript/Vite、7 项 Node 测试和 15 项组件测试通过。

这些属于代码、临时数据库与隔离协议验证。本轮未启动 MySQL、SwanLake、Gravitino 或业务前后端，未重跑历史真实 POC，未测容量。

## 还需单独推进的产品能力

当前管理与单控制面分析范围可继续进入真实组件联调。以下尚不能宣布完成：普通成员数据身份委派与引擎数据隔离、多控制面高可用、S3 ResultStore、其他自动挂载方言。客户 IdP/MFA、目标组件认证、源只读权限、扩展版本和源端取消也需真实环境验收。

这轮没有修改 Gravitino/SwanLake 源码、没有移除安全限制来模拟功能完成，也没有提交或推送代码。
