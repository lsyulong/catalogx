> 本文件记录较早的真实服务联调阶段。后续新增的完整管理接口、持久分析与当前停止状态以 [第二阶段代码交付](phase2-completion.md) 和 [最新验证记录](verification.md) 为准。

# 第二阶段：真实目录与管理员查询

日期：2026-11-12。本阶段接入两个真实上游服务，不在产品运行代码中使用模拟数据响应。

## 已实现

- 修复登录节流：仅当 TCP 对端位于显式配置的可信代理 CIDR 内，才读取 Nginx 覆盖后的 `X-Real-IP`。本机直连默认不信任转发头。Compose 后端不向宿主暴露 HTTP 端口，仅由 Nginx 转发；网络范围可通过 `CATALOGX_NETWORK_SUBNET` 调整。
- 修复账号截断：`GET /users` 改为有总数的服务端分页/搜索；账号页分页、成员选择器远程搜索，不再依赖固定前 100/200 条。
- Gravitino：目录、Schema、表发现，加载上游表后登记资产。保存 `gravitino://metalake/catalog/schema/table` 来源，重复登记幂等，不能覆盖同名手工资产。V002 新迁移增加来源字段，未修改已应用的 V001。
- SwanLake：Arrow Flight SQL 19 适配器；按账号与工作空间隔离并复用会话，最多 8 个会话范围；同一范围同时 1 项、全局同时 2 项，无排队；每项预览最多 1000 行、100 列、1 MiB 的保守 JSON 大小上限，Arrow 分配器 64 MiB、单消息 16 MiB 上限。
- 管理员 SQL 实验台：提交、状态轮询、取消客户端 RPC、分页结果、示例 SQL；结果仅在内存保留 5 分钟，最多 32 项；重启后失效。
- 查询提交/完成/失败/取消写入持久审计；不将 SQL 文本、结果和上游凭据写入平台审计。

## 查看真实演示

首次从 README 的 `tools/dev.ps1 start` 初始化 `.env`。之后运行：

```powershell
./tools/dev.ps1 stop
./tools/demo.ps1
./tools/dev.ps1 start
```

`demo.ps1` 保留已有平台数据库，在独立 `catalogx_demo` 数据库创建只读服务账号及 100,000 条合成订单；启动固定摘要的 Gravitino 1.2.0 与 SwanLake 镜像、登记 PostgreSQL 目录，并执行真实 Flight SQL 就绪探测。首次 DuckDB 扩展安装/加载允许单独的 240 秒启动预算，交互查询仍采用 15 秒客户端预算。

访问 <http://127.0.0.1:5173>：

1. **发现与接入**：Metalake `catalogx` → 目录 `demo` → Schema `sales`，将 `orders` 登记到默认工作空间。
2. **资产目录**：打开 `orders`，查看完整名称、描述和外部来源。
3. **SQL 实验台**：执行默认区域营收 SQL，或选择订单预览、数据量核对示例。
4. **审计日志**：查看资产登记与查询生命周期。

Gravitino 的 PostgreSQL 目录和 SwanLake 的 PostgreSQL 附加目录指向同一份只读演示数据。`demo` 查询别名由部署脚本显式配置，尚未实现自动把任意 Gravitino 目录转成 SwanLake 挂载。

DuckDB 扩展缓存保存在独立命名卷中，避免容器替换后重复下载。演示数据放在平台 PostgreSQL 实例中的独立数据库；Gravitino 元数据当前保存在容器可写层，容器被替换后可重跑 demo 脚本恢复本地目录。客户环境需配置独立、持久的 Gravitino 元数据存储。

## 权限与运行边界

发现和导入使用平台服务身份，只有平台管理员可发现，上游登记和查询还必须拥有当前工作空间 OWNER 权限。普通工作空间所有者、编辑者和只读成员不能借此使用平台上游凭据。

这不是行列级数据授权实现。SQL 实验台不声称通过 SQL 前缀检查实现安全沙箱；管理员拥有平台服务身份的 SQL 能力。演示 PostgreSQL 账号只有 SELECT 权限，SwanLake 使用 READ_ONLY 附加目录，且无宿主目录挂载。

15 秒是客户端 RPC 预算。取消会取消 gRPC 上下文并丢弃迟到结果；是否停止正在执行的 DuckDB 计算取决于 SwanLake 实现。同一账号/工作空间复用会话；其他账号或工作空间不复用该连接。临时对象可能跨查询存在，服务重启或上游空闲清理后消失，不能作为持久化数据。实验版最多打开 8 个范围，不自动把旧连接转给其他范围；达到上限需由运维协调重启实验服务。上游版本按 TCP 对端标识会话，没有会话显式关闭接口，旧连接由其空闲清理回收。演示使用 60 秒空闲超时及上游约 5 分钟清理周期。

## 验证方式

```powershell
./tools/gradle.ps1 --no-daemon formatJava
./tools/gradle.ps1 --no-daemon check :backend:catalogx-server:installDist
npm --prefix apps/web run format:check
npm --prefix apps/web run lint
npm --prefix apps/web run build
$env:CATALOGX_BROWSER_CHANNEL='msedge'
$env:CATALOGX_E2E_UPSTREAMS='true'
npm --prefix apps/web run test:e2e
```

未启用 `CATALOGX_E2E_UPSTREAMS` 时，两条真实上游浏览器测试明确跳过，其他测试继续运行。CI 配置已包含真实服务初始化，但远端执行结果需以实际 GitHub Actions 为准。
