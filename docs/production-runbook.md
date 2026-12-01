# CatalogX 0.5 候选版部署与恢复

首个交付形态是单客户、单控制面、独立 PostgreSQL 和受控结果卷。Sa-Token 会话、执行协调器仍属于单实例；不要给控制面直接增加副本。本文是操作流程，实际生产证书、引擎和客户 IdP 尚未在本轮运行。

## 构建与安装

需要 JDK 21、Node 22.12+、Python 3.11+；Windows 工具使用 PowerShell 7，容器部署需要支持 `!override` 的 Docker Compose 2.24.4+。版本与镜像摘要见 `deploy/versions/components.yaml`。以下构建命令在源码仓库执行，构建前阅读 `CONTRIBUTING.md`；二进制包解压后从 `release.ps1 verify` 开始。

```powershell
./tools/gradle.ps1 check :backend:catalogx-server:installDist
npm --prefix apps/web ci
npm --prefix apps/web run test:unit
npm --prefix apps/web run test:ui
npm --prefix apps/web run build
./tools/package-release.ps1 -Python python
```

交付工具生成 ZIP、逐文件 SHA256SUMS、第三方依赖清单和版本信息，只从白名单复制产物。它不会打包 `.env`、本地结果、数据库、测试产物或第三方客户端缓存。CatalogX 自身许可证仍需产品负责人确定；依赖清单中未识别或继承的许可证必须在外发前核实，不能把占位归属说明当作已完成法律审查。

解压后以包含 SHA256SUMS 的目录作为 release root，先执行：

```powershell
./tools/release.ps1 verify
```

将 `.env.example` 复制为受保护的外部配置，替换数据库、初始管理员、公开 HTTPS 地址、证书路径和主密钥。凭据主密钥是随机 32 字节的 Base64 值，由密钥系统注入；不要使用示例值。备份主密钥时与数据库备份分开保存。修改主密钥不会自动重加密既有连接，直接替换会导致旧凭据不可解密。

生产模式在数据库与业务 Bean 初始化前校验公开 HTTPS 地址、主密钥和数据库 TLS。默认要求 PostgreSQL `sslmode=verify-full`、上游 HTTPS / Flight TLS，命名连接也受相同限制。只有基础设施已经实现隔离和访问控制时才显式设置 `CATALOGX_PRIVATE_NETWORK_PLAINTEXT=true`。容器内数据库 URL 使用 `CATALOGX_DATABASE_CONTAINER_URL`；随包 PostgreSQL 示例没有自动配置数据库 TLS，须选择受控内网模式或外部 TLS 数据库。

连接主机白名单仅接受准确主机名，不接受任意 URL。还需在部署网络限制这些主机的实际出口及 DNS；应用白名单不能代替网络隔离。Gravitino 具体 Catalog 连接填写固定 Metalake / Catalog。两个范围都显式填写 `*` 才是全局管理连接；它可以管理该来源服务的全部实体，应单独分配来源服务身份。浏览、登记、同步和自动挂载使用具体目录连接。

```powershell
./tools/release.ps1 start -EnvironmentFile D:/secure/catalogx.env
./tools/release.ps1 health -HealthUrl https://catalogx.example/health/ready
./tools/release.ps1 stop -EnvironmentFile D:/secure/catalogx.env
```

这些命令会实际启动或停止服务；本轮只编译和校验，没有执行启动命令。生产反向代理配置在 `deploy/compose/nginx.production.conf`，证书目录须提供 fullchain.pem / privkey.pem。容器文件系统只读，结果数据使用独立持久卷。公开地址、转发头信任网段和证书域名须保持一致。

## 查询身份与挂载

命名查询连接独立于目录连接。首版自动计划只支持 Gravitino `jdbc-postgresql`、PostgreSQL JDBC 驱动以及白名单来源主机。JDBC URL 可包含唯一的 `sslmode` 参数；密码、证书文件路径和任意连接参数不能进入挂载 SQL。引擎侧配置专用只读账号、证书和所需扩展，账号权限及网络限制必须在数据源和执行环境生效。

`CATALOGX_SESSION_INITIALIZATION_ENABLED` 默认 false。确认目标 SwanLake 版本的连接级会话、Arrow Flight SQL executeUpdate、PostgreSQL 扩展和源身份后再开启。每个验证或查询新会话都会执行独立的只读 ATTACH。应用失败可人工核对后重试；进程中断会留下 UNKNOWN / INTERRUPTED 状态。连接版本变更后需要生成新执行配置。旧的目录别名映射不会自动建立挂载。

SQL 当前仅供平台管理员且为空间 OWNER 使用。SwanLake 未验证按用户的数据身份、文件访问和扩展隔离，因此普通成员 QUERY / EXPORT 授权保持不可用。平台资源审批只授予目录查看或维护权限。分享 SQL 不分享执行身份或历史结果。

## 企业登录

配置 OIDC issuer、client ID、client secret、精确 redirect URI。身份源须声明 Code、PKCE S256、RS256；发现的端点必须与 issuer 同源。回调为 `/api/v1/auth/oidc/callback`，回传退出为 `/api/v1/auth/oidc/backchannel-logout`。MFA 在身份源强制执行，本地系统不自行宣称已满足某个认证强度。

组映射是 JSON 数组：`[{"group":"analysts","workspaceId":"实际空间 UUID","role":"VIEWER"}]`，仅允许 VIEWER / EDITOR。不会根据邮箱自动绑定账号或授予管理员；需提升权限时走本地明确授权。保留一个独立受控的本地应急管理员。OIDC 用户不能通过本地改密入口设置密码。平台退出清除本地登录，IdP 全局退出需要身份源的 back-channel logout 配合。

## 健康、指标和故障

- `/health/live` 表示进程存活，`/health/ready` 表示数据库控制面就绪；不代表所有上游可用。
- 管理员 `/api/v1/operations/status`、`metrics`、`diagnostics` 提供实际预算、队列、存储和脱敏诊断 ZIP。Prometheus 抓取需管理员凭据及受控网络，告警规则样例见 `deploy/monitoring/alerts.yaml`。
- 诊断不包含 `.env`、明文凭据、SQL、数据行或个人审计内容。保存关联请求 ID，排查具体依赖时使用空间连接的协议检测。
- 导出预算默认 100 万行 / 128 MiB，批次有界；这约束结果输出，不代表引擎只扫描这些数据。默认结果保留 24 小时；本地结果卷必须持久化且只允许服务账号访问。
- 控制面异常退出后，运行中任务标为中断，要求用户重新提交；不会自动重放任意 SQL。取消表示平台已发出客户端取消请求，源端是否停止须在真实引擎核实。
- 历史默认 30 天、审计 365 天、分析版本每份最多保留最近 100 个；待核对的上游 PENDING / UNKNOWN 操作不会按成功历史自动清除。备份恢复后需重新登录。

## 备份、恢复与升级

需要 PostgreSQL 同主版本或兼容版本的 pg_dump、pg_restore、psql、createdb。工具通过环境传递数据库密码，不读取 `.env`，不把密码放进命令参数。平台结果行、源数据库实际业务数据、对象存储、企业 IdP 与主密钥不自动纳入平台元数据备份。

```powershell
python tools/admin.py backup D:/protected/catalogx-backup.zip --pg-dump D:/pgsql/bin/pg_dump.exe
python tools/admin.py verify D:/protected/catalogx-backup.zip --expected-sha256 <另存的归档哈希>
python tools/admin.py restore D:/protected/catalogx-backup.zip --database catalogx_restore_new --create-database --expected-sha256 <另存的归档哈希> --pg-restore D:/pgsql/bin/pg_restore.exe --psql D:/pgsql/bin/psql.exe --createdb D:/pgsql/bin/createdb.exe
```

Windows 归档和暂存目录设置当前账号 ACL；其他系统使用 0700 / 0600。归档有逐文件大小与 SHA-256，恢复检查路径、重复成员、链接和容量。工具仅恢复至新建或已有空库，拒绝对已有业务表的数据库恢复，不执行 DROP / clean。目标操作账号需有创建库或写入空库权限。

Gravitino PostgreSQL 使用 `CATALOGX_GRAVITINO_DATABASE_URL/USERNAME/PASSWORD` 和 `backup --include-gravitino`；文件型元数据先停写，再用 `--gravitino-data` 指定离线目录并添加 `--gravitino-offline`。执行配置可通过 `--execution-config` 单独纳入，禁止选择 `.env`，应人工确认其密级。恢复含这些组件的归档时必须指定各自新目标，或显式 `--platform-only`。具体参数以 `python tools/admin.py <命令> --help` 为准。

升级前停止写入、生成并异地保存备份及归档哈希，完成隔离恢复和目标版本迁移演练。`release.ps1 upgrade` 强制校验所给备份，Flyway 只追加迁移。回退不是直接换回旧二进制：若新迁移不向后兼容，应恢复升级前备份到独立数据库并切换配置，同时评估备份后新增数据。已提交的源系统变更不会随平台库回退。

首批客户上线仍需记录真实恢复耗时、备份时间点、数据核验和切换结果，才能承诺 RPO / RTO。
