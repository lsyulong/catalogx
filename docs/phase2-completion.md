# 第二阶段代码交付：目录管理与 SQL 分析

日期：2026-11-12；CatalogX 0.2.0-SNAPSHOT。

本轮按要求停止 CatalogX 前端、后端、开发 PostgreSQL、Gravitino 与 SwanLake，保留数据卷。完成代码和本地构建验证后继续保持停止。自动化测试只创建并关闭隔离的临时数据库及协议测试服务，不连接开发数据库或真实上游。

## 实现范围

| 入口 | 已实现的能力 | 边界 |
| --- | --- | --- |
| 目录与多类型资产 | Metalake、目录、Schema、表/列、分区、文件集/文件、Topic、函数、模型/版本/别名/URI；创建、查询、变更、删除由对应上游契约决定 | 固定 Gravitino 1.2.0，58 个资源操作；具体连接器可能拒绝未实现的功能 |
| 治理与授权 | 标签、策略、统计、角色、用户、用户组、权限授予/撤销、所有权、血缘事件上报 | 48 个操作；平台成员角色与上游数据权限没有自动等价映射；血缘上报不等于已实现血缘图查询 |
| 作业与运维 | 作业模板、提交、列表、详情、取消 | 9 个操作；实际执行器、计算集群与上游作业配置由部署环境提供 |
| 发现与接入 | 表、文件集、Topic、模型的发现及来源登记；重复登记幂等，同名其他来源不能被覆盖 | 登记保存元数据引用，未实现后台全量同步；函数通过目录管理维护 |
| SQL 工作室 | Flight SQL 执行、取消客户端请求、分页、CSV 导出、图表预览、最多 8 个草稿标签 | 仅平台管理员且为当前空间 OWNER；不将平台服务凭据授予普通成员 |
| 分析资源库 | 私有保存分析、更新、删除、SQL 检索、持久执行历史、乐观版本控制 | 私有范围为账号与工作空间；查询结果与历史分别管理 |
| 查询映射 | 工作空间中的 Gravitino Metalake/目录到 SwanLake 查询目录别名映射；资产预览 SQL 生成 | 显式映射，不假设两边目录名称相同；每个 SQL 标识符独立引用、转义；仍需在 SwanLake 配置实际可查询目录 |
| 会话管理 | 账号/空间隔离、复用、查看、释放空闲客户端连接 | 释放后临时对象可能丢失；上游 TCP 会话记录仍由其空闲清理机制回收 |
| 变更记录 | 变更意图先持久化，成功/失败/结果未知状态及审计；管理员人工核对 | 上游操作与本地数据库不构成分布式事务；超时不会盲目重试 |

管理适配器使用官方契约生成的操作白名单、路径/参数校验和结构化表单。浏览器不能指定任意 URL、请求方法或认证头。115 个可调用操作提供真实 HTTP 实现，不是模拟成功响应。原始凭据委派接口始终拒绝浏览器调用；服务配置和认证仍保留在服务端。官方契约之外的 2.0 开发分支功能不在此次交付范围。

## 数据与执行语义

- V001、V002 保持不变；新增 V003 查询/保存分析/操作记录，V004 查询目录映射。
- 分析、映射及查询/管理状态变更与对应审计共享事务。更新、删除有空间与版本条件；私有分析和执行历史额外限定账号。
- SQL 文本写入私有分析/历史表，不写入审计；管理变更记录不保存请求正文或凭据。上游响应中的敏感键和常见 URL 凭据被脱敏。
- 单实例协调器全局最多 2 项查询、同一账号/空间最多 1 项；8 个客户端会话范围；结果最多 1000 行、100 列、保守 JSON 预算 1 MiB，Arrow 分配器 64 MiB、单消息 16 MiB。
- 单项客户端 RPC 预算 15 秒。取消会停止客户端等待并拒绝迟到结果；不保证 SwanLake 内部计算立即中断。结果内存保留 5 分钟、最多 32 项；重启后历史可查，结果需重新执行。失去执行进程的 RUNNING 记录在读取详情时恢复为 INTERRUPTED。
- CSV 按 RFC 4180 引用并处理电子表格公式前缀，导出的是本次预览结果。图表仅绘制当前页前 40 行，精确值以结果表字符串为准。
- 管理表单的 int64 使用十进制字符串编辑，服务端转为精确整数；响应大整数和小数以字符串展示，避免浏览器舍入。
- 管理请求正文 32 KiB、响应 2 MiB、完整请求 8 秒预算；非幂等变更不自动重试。传输失败或 5xx 导致的未知结果需核对上游后处理。

## 代码位置

```text
backend/catalogx-spi/                 MetadataProvider / QueryProvider，纯 Java 契约
backend/catalogx-core/.../analysis/   分析持久化端口和权限规则
backend/catalogx-core/.../assets/     目录管理、资产发现登记和变更协调
backend/catalogx-infrastructure/      MyBatis-Plus 实现、事务、V003 / V004
backend/catalogx-server/              HTTP API、查询调度、CSV 导出
plugins/catalogx-gravitino-*/         白名单 HTTP 调用、校验、限长、脱敏
plugins/catalogx-swanlake-*/          Flight SQL、会话与结果预算
apps/web/src/features/catalog/       契约表单、管理结果和变更核对
apps/web/src/features/sql/           SQL、资源库、查询映射、图表
contracts/upstream/gravitino/        官方版本契约与归属文件
tools/generate-gravitino.mjs          离线生成与漂移检查
```

公开模型先写入 `contracts/openapi/catalogx.openapi.json`，前端 `api.d.ts` 从它生成。插件契约不依赖 Solon；装配仍使用 Solon 原生 Plugin，无第二套容器。平台保持模块化单体，未将上游源码或 SDK 类型泄漏进 core。

## 验证与后续联调

本轮验证记录见 [verification.md](verification.md)。可在所有持久服务停止时执行：

```powershell
./tools/gradle.ps1 --no-daemon check :backend:catalogx-server:installDist
node tools/generate-gravitino.mjs --check
npm --prefix apps/web run test:unit
npm --prefix apps/web run format:check
npm --prefix apps/web run lint
npm --prefix apps/web run build
```

协议测试核对 HTTP 方法、上下文路径、身份头、请求结构、脱敏、失败语义，以及 Flight 流、空值、大整数、期限和会话释放。PostgreSQL 测试核对迁移、版本竞争、权限与审计事务。这些检查不替代真实 Gravitino/SwanLake、各连接器/作业执行器和浏览器的本轮联调；此次按要求没有重新启动它们，也没有重跑浏览器 E2E。

后续真实环境验收需配置 Gravitino 服务身份、SwanLake 可访问目录和查询映射，再逐项验证实际使用的连接器与执行器。SSO、普通成员上游身份委派、生产容量/备份演练仍属于后续交付项，不包含在“支持上游 API”这一表述中。
