# 2026-11-21 更新

已完成方案 C 与新 Logo 的真实前端 16 路由落地、公共组件样式与当前空间搜索，并补充后端 MySQL 数据库范围只读挂载与资产预览。参见 [界面检查](design/ui-c-20261121/review.md) 与 [后端补充](mysql-execution-20261121.md)。当前后端检查和安装包构建通过，130 项测试通过、1 项备份恢复条件未满足跳过；前端 7 项 Node、15 项组件测试及构建通过。本轮仅临时隔离测试，正式服务保持停止。

以下为历史阶段记录，其测试数量和当时待办不代表最新状态。

# 2026-11-15 更新

本地构建、真实 PG / MySQL 元数据、PG 查询、前端重构及安全回归记录见 [当前验证](verification.md) 与 [界面规范](design/ui-refactor-20261115/design-spec.md)。以下保留此前代码交付时的边界；其“未启动 / 未执行浏览器”说明描述当时状态。

---

# CatalogX 0.5 实施记录

本轮落实了 C01–C11 中能够在既定单控制面范围内实现的平台代码、页面和隔离验证。保留原清单的完成标准，不把尚未验证的上游能力写成“已支持”。正式前后端、开发数据库、Gravitino 和 SwanLake 保持停止；测试只使用临时数据库、HTTP / Flight 协议服务及 DOM。

| 工作包 | 已编码与验证的内容 | 产品边界与真实环境工作 |
| --- | --- | --- |
| C01 连接 | 命名连接、启停 / 乐观版本、AES-GCM 与 AAD、凭据保留 / 清除 / 轮换、32 个实际存活实例预算、引用计数回收、原生插件工厂、协议检测、管理页面 | 主密钥由部署注入，不自动轮换主密钥。主机白名单与生产 TLS 校验已实现，网络出口和客户认证须部署确认 |
| C02 访问 | 资产 VIEW / MANAGE、受限资源、申请 / 审批 / 有效期 / 撤销，搜索、详情、来源观测和关系节点统一过滤；连接具体目录 / 显式全局范围；空间权限变更立即通知查询 / 同步协调器 | 普通成员 SQL 和 QUERY / EXPORT 授权继续关闭。当前 SwanLake 未验证用户数据身份与文件 / 扩展隔离，不能宣称引擎授权已完成 |
| C03 目录 | 具体目录的 Schema 树、多类型列表 / 详情、表列 / 分区、文件、模型版本、函数、登记与安全投影、字段 / 标签 / 负责人搜索、常用创建 / 修改 / 删除表单、完整管理控制台可选命名实例 | 连接器实际支持范围以上游为准。字段投影由登记 / 刷新更新，扫描维护标识与来源观测。全局管理与具体目录接入分开配置 |
| C04 查询配置 | PostgreSQL 只读挂载计划、源主机 / 驱动 / SSL 检查、无密码 SQL、连接版本绑定、持久状态、手动重试与撤销、新会话初始化、来源匹配的资产预览入口 | 自动计划仅支持 jdbc-postgresql。默认关闭初始化；目标版本的连接会话、扩展和只读源身份必须联调。其他 Gravitino 对象不会自动变成可查询目录 |
| C05 分析协作 | CodeMirror 高亮 / 格式化 / 选中执行 / 快捷键、授权元数据补全、执行计划入口、历史状态 / 时间过滤与实际总耗时、分析目录 / 标签 / 版本 / 分享 / 私有复制 | 分享不授予执行或结果权限。执行器未返回精确错误位置时只显示实际错误，不伪造定位或扫描统计 |
| C06 查询结果 | 并发 / 队列 / 超时 / 行数 / 字节预算、有界 Arrow 批次、持久 PREVIEW / CSV、取消、重启中断、结果清单 / SHA-256 / TTL / 回收、下载前与下载中撤销校验 | 实现受控本地 ResultStore，保留扩展口，未实现 S3 适配；源端取消效果、持久卷与大规模执行需联调 |
| C07 长扫描 | 完整流式清单、数据库暂存、每空间配额、检查点、租约续期、旧执行者围栏、恢复 / 二次清单核对、集合化差异、原子确认、分页动作筛选、历史清理 | 1200 对象恢复 / 确认、5000 标识 HTTP 流、清单不完整、重复与配额回滚均已覆盖。单任务为单 Schema，预算不代表容量承诺 |
| C08 治理关系 | 空间标签 / 负责人 / 认证状态、资源审批、带来源 / 时间的真实关系事件、去重、受权限约束的一跳 SVG 关系图与节点导航；原生上游治理沿管理契约执行 | 本地治理不冒充 Gravitino 已生效策略；没有事件显示空态，没有虚构或推测字段级血缘 |
| C09 身份 | OIDC Code + PKCE S256、RS256 / issuer / aud / azp / nonce / 时效、持久单次状态与票据、显式绑定 / 禁用、低权限开户 / 组映射、回传退出、数据库登录节流、本地应急账号边界 | 按用户确认由 IdP 负责 MFA；客户 IdP claims / logout / MFA 需验收。Sa-Token 会话与执行协调仍为单控制面，不提供 HA 承诺 |
| C10 运维交付 | 真实状态 / 指标 / 脱敏诊断、历史与结果清理、生产初始化校验、TLS 反代、受保护备份 / 哈希 / 新空库恢复、可选 Gravitino 元数据、发布 / 校验 / 升级 / 停止工具、依赖归属清单 | 平台临时 PG 恢复已演练，Docker 配置已静态验证。真实镜像构建、证书、联合恢复与 RPO / RTO 尚未验收；产品许可证仍待决定 |
| C11 验证 | 98 个后端测试、7 个 Node 测试、8 个组件交互测试、3 个 Python 工具测试；完整编译 / 格式 / 架构 / 依赖检查；12 个浏览器用例和容量工具 | 浏览器仅完成用例发现，没有启动前后端运行。远端 CI 尚未执行；真实端到端、生产故障与客户规模容量必须单独记录 |

## 代码位置

```text
backend/catalogx-spi          ProviderFactory / InventoryProvider / QueryProvider 流式能力
backend/catalogx-core         connections / execution / governance / analysis / sync / identity / operations
backend/catalogx-infrastructure
  persistence/mybatisplus     实体、版本与作用域 SQL、业务和审计事务
  results / security          LocalResultStore、AES-GCM
  resources/db/migration      V008–V018，本轮仅追加，V001–V007 保留
backend/catalogx-server
  api                         连接、治理、执行、身份、运维 API
  runtime                     实例租约、只读计划、查询、长扫描、资产投影
  security / operations       OIDC、认证边界、生产校验、指标与清理
plugins                       Gravitino HTTP / streaming inventory；SwanLake Flight SQL
apps/web/src/features         connections / access / catalog / governance / sql / analyses / login / users / operations
contracts/openapi             公共契约及生成类型的来源
tools                         admin.py、benchmark.py、license-report.py、package-release.ps1、release.ps1
deploy                        固定镜像、开发 / 生产 Compose、TLS 反代、告警规则
```

仍使用 Java 21 + Gradle + Solon 原生插件 + MyBatis-Plus + Sa-Token + Flyway；前端 React + TypeScript + Vite + Ant Design。没有引入 Spring、第二插件容器或为了展示而硬编码生产数据。未修改两个上游仓库，没有提交、推送或自动发布。

本轮代码候选版可以进入真实组件联调。普通成员数据身份、多实例高可用、其他自动挂载方言和 S3 结果适配属于明确未支持的能力，不能把它们归为“只需配置即可上线”。部署、配置与恢复步骤见 [运维手册](production-runbook.md)，首批连接器与容量标准见 [兼容矩阵](compatibility-and-capacity.md)。
