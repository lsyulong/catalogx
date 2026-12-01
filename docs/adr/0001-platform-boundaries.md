# ADR 0001：平台边界与扩展机制

状态：已采纳；日期：2026-11-11。

CatalogX 自己维护账号、工作空间、资产业务描述、授权关系和审计。Gravitino 是外部目录服务，SwanLake 是外部查询服务。两者仍是独立系统，CatalogX 的业务数据库不冒充数据湖或查询引擎。

## 模块依赖

```mermaid
flowchart TD
  Web[React 控制台] -->|HTTP / OpenAPI| Server[server：认证与 API]
  Server --> Core[core：业务规则与持久化端口]
  Server --> Infra[infrastructure：数据库适配]
  Infra --> Core
  Core --> SPI[spi：纯 Java 能力契约]
  Server --> SPI
  G[Gravitino Solon Plugin] --> SPI
  S[SwanLake Solon Plugin] --> SPI
  Server -.运行时装配.-> G
  Server -.运行时装配.-> S
  Infra --> PG[(CatalogX PostgreSQL)]
  G --> Gravitino[独立 Gravitino 服务]
  S --> SwanLake[独立 SwanLake 服务]
```

SPI 不依赖 Solon 或厂商库。core 不依赖持久化实现或 Web 框架。infrastructure 实现 core 的端口，server 是组合根。CatalogRepository 负责账号、空间与资产；AnalysisRepository 负责查询历史、保存分析、目录映射和上游操作记录。两者共享数据库事务与审计边界。

## 插件

采用 Solon 官方 Plugin 生命周期和 `META-INF/solon/*.properties` 描述文件，启动时向 ProviderRegistry 注册实现，停机时关闭网络资源。宿主显式提供配置和注册表，Provider 契约本身保持纯 Java。

本版本没有额外引入 `ServiceLoader` 工厂和 PluginContext 容器，也不支持热插拔。未来如果需要非 Solon 宿主，可以在新的组合根使用同一 SPI；无需现在增加第二套发现机制。不要将 Java SPI 契约与必须使用 JDK ServiceLoader 混为一谈。

ProviderDescriptor 声明实际实现的能力。Gravitino 声明 SERVICE_HEALTH、CATALOG_DISCOVERY、METADATA_ADMIN；已配置 Flight 地址的 SwanLake 声明 SERVICE_HEALTH、SQL_QUERY。目录预览不会自动导入平台资产，也不意味着查询执行已接通。

## 持久化与权限

- Flyway 在数据源发布给 Mapper 前完成校验与迁移，迁移失败则启动失败并关闭连接池。
- 业务变更、审计写入共享 Solon 事务；测试通过数据库触发器制造审计写入失败验证回滚。
- 资产更新/删除同时约束 workspace、id、version、deleted；陈旧版本返回 409，不跨空间修改对象。
- 平台管理员负责账号与服务配置；工作空间数据仍需当前成员关系，不提供隐式跨空间绕过。
- Sa-Token 处理登录状态；权限提供器实时读取成员角色，使撤销无需等待令牌过期。
- 密码使用带随机盐的 PBKDF2；HTTP DTO 不包含密码哈希，密码入参的 toString 已脱敏。

上游数据权限映射尚未实现。当前用平台级服务账号访问上游，目录预览只向平台管理员开放；不能据此宣称实现行列级权限、租户级上游隔离或任意 SQL 安全控制。

## 前端与部署

React Router 使用 Data Mode 的 SPA，按页面懒加载；TanStack Query 管理服务端状态，key 包含工作空间。后端 API DTO 由 OpenAPI 约束，前端类型自动生成。

当前为单实例模块化单体，减少第一批客户交付的部署成本。查询执行通过插件调用独立引擎，不在控制面 JVM 内嵌引擎。按真实负载决定是否拆分查询网关、任务执行器或共享会话存储。

生产发布前仍需补齐 SSO/MFA、共享会话、上游身份映射、备份恢复演练和容量测试。没有测得性能数据前不设定宣传指标。

## 2026-11-12 实施补充

已完成只读目录发现与来源登记、管理员 Flight SQL 实验台。查询会话以账号与工作空间为范围复用，当前上限 8 个范围，全局 2 项并发、同范围 1 项；结果有行/列/字节/时间预算和临时保留期限。普通成员的上游权限映射仍未完成。具体交互与运行边界见 [第二阶段说明](../phase2.md)。

## 第二阶段管理契约与分析持久化

管理契约固定 Gravitino 1.2.0；官方 OpenAPI 在仓库内固定版本，离线生成操作白名单和结构化表单。允许调用的操作不能改变 URL、方法或服务身份。原始凭据接口不开放浏览器。变更意图先落库，上游调用后确认；未知结果人工核对，不使用自动重试模拟跨系统原子提交。

查询历史与保存分析持久化，结果维持有限内存缓存。当前仍为单实例执行协调；失去内存状态的历史不能冒充有可读取结果，重启后进行 INTERRUPTED 恢复。目录查询映射是显式配置，名称相同不构成可查询保证。具体能力与限制见 [第二阶段交付](../phase2-completion.md)。

## 2026-11-14：目录同步与差异确认

新增独立的 SyncRepository 端口，管理同步任务、运行记录、差异及来源观测。运行层只读扫描上游，完整读取后生成待确认计划；确认是本地数据库事务，检查资产和观测版本，登记新增并记录审计。上游名称/描述保存在独立观测中，本地业务描述保留；来源缺失不触发删除。

任务配置和记录持久化，Solon 管理扫描器与定时器。每进程一个扫描线程，不建立第二套插件容器或通用工作流引擎。数据库限制每任务一个扫描/待确认运行，并以租约和状态条件阻止旧工作线程发布迟到结果；这不代表整个 CatalogX 已支持多实例部署。具体预算及验收边界见 [第三阶段交付](../phase3-completion.md)。

## 2026-11-14：平台身份生命周期

账号业务版本与凭据版本分别负责并发控制和登录态失效。Sa-Token Token-Session 绑定内部凭据版本，数据库逐请求核对；核心模型不依赖认证框架。AccountSessions 端口在账号事务提交后触发运行时清理，清理失败也不使旧凭据重新有效。

账号敏感变更、管理员保护和唯一启用所有者保护使用数据库管理锁串行检查，变更与平台审计同事务。所有权转移采用工作空间独立版本，保持成员主键稳定，在同一事务中交接角色并写空间审计；原所有者保留编辑者权限。

SQL 会话按账号、空间、凭据版本隔离，查询发布前和扫描检查点重新验证身份。自助改密、强制改密与账号停用属于平台控制面；没有替代真实上游的用户身份与数据权限。当前认证会话仍为单实例内存存储，详见 [第四阶段交付](../phase4-completion.md)。
