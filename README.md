# CatalogX

CatalogX 是面向统一数据目录与分析协作的平台。当前为 **0.5 交付候选版**：新增命名连接与加密凭据、资源审批、目录详情与常用任务、只读执行计划、受控持久结果、长目录续扫、团队分析、实际事件血缘、OIDC、运维与备份工具。普通成员 SQL 保持禁用；已完成本地 PostgreSQL / MySQL 元数据与 PostgreSQL 只读查询 POC。客户身份源、生产部署与容量仍需验收。

界面已按选定方案 C 与新 Logo 完成真实前端改造，见 [全模块界面检查](docs/design/ui-c-20261121/review.md)。MySQL 自动只读挂载已补充代码与隔离测试，真实引擎联调待执行，见 [后端补充](docs/mysql-execution-20261121.md)。本轮范围及验证见 [实施记录](docs/v1-implementation-status.md)、[验证记录](docs/verification.md)、[部署恢复手册](docs/production-runbook.md) 和 [兼容与容量矩阵](docs/compatibility-and-capacity.md)。历史阶段记录保留其当时版本边界。

Gravitino 负责外部目录、元数据和治理，SwanLake 负责查询执行。二者独立部署。当前管理接口固定 Gravitino 1.2.0，提供 115 个管理操作；原始凭据接口不向浏览器开放。SQL 工作室支持保存分析、持久查询历史、CSV、会话释放和显式目录映射。真实部署仍需配置连接器、服务身份、执行器及查询目录。

2026-11-15 曾构建并启动本地 CatalogX、PostgreSQL、MySQL 和两个上游服务，供隔离 POC 验证；历史工作台地址为 http://127.0.0.1:8088。2026-11-21 本轮保持服务停止，原有数据卷保留，凭据不写入文档。新增账号与交接流程见 [第四阶段交付](docs/phase4-completion.md)，同步流程见 [第三阶段交付](docs/phase3-completion.md)，管理与分析能力见 [第二阶段交付](docs/phase2-completion.md)，本地构建和测试证据见 [验证记录](docs/verification.md)。

## 技术栈

| 层次 | 选择 |
| --- | --- |
| 控制台 | React 19、TypeScript 5.9、Vite 8、React Router Data Mode、TanStack Query、Ant Design 6 |
| 服务端 | Java 21、Gradle 8.10.2、Solon 4.1.1 |
| 平台业务数据 | PostgreSQL、MyBatis-Plus Solon 插件 3.5.17、HikariCP |
| 身份与权限 | Sa-Token 1.46.0、工作空间 OWNER / EDITOR / VIEWER |
| 数据库迁移 | Flyway 13.12.1，启动时校验并迁移 |
| 扩展 | 纯 Java SPI 契约、Solon 原生 Plugin 装配与生命周期 |
| 验证 | JUnit 5、真实临时 PostgreSQL、Playwright、ESLint、Prettier、Google Java Format |

精确依赖见 `gradle/libs.versions.toml`、各模块 `gradle.lockfile` 和 `apps/web/package-lock.json`；部署镜像摘要见 `deploy/versions/components.yaml`。

## 工程结构

```text
apps/web/                              React 控制台，按业务功能组织
backend/
  catalogx-spi/                        零第三方依赖的扩展契约
  catalogx-core/                       业务模型、权限规则、服务、持久化端口
  catalogx-infrastructure/             MyBatis-Plus、事务、Flyway、密码哈希
  catalogx-server/                     Solon 启动、HTTP API、Sa-Token、插件注册表
plugins/
  catalogx-gravitino-solon-plugin/      Gravitino HTTP 适配
  catalogx-swanlake-solon-plugin/       SwanLake 状态与 Flight SQL 适配
contracts/openapi/                    平台 API 契约，生成前端类型
contracts/upstream/gravitino/          固定版本官方契约与管理清单生成依据
deploy/compose/                       PostgreSQL 与应用容器部署
docs/adr/                             架构决策
tools/dev.ps1                         本地开发启动、停止、状态
```

依赖方向、扩展方式和权限边界见 [架构决策](docs/adr/0001-platform-boundaries.md)。

## 本地启动（Windows）

准备 Java 21、Node.js 22.23.2、PowerShell 7 和可用的 Docker Desktop。在仓库根目录运行：

```powershell
./tools/dev.ps1 start
```

首次启动会生成被 Git 忽略的 `.env`，包含随机数据库密码与管理员密码，然后启动 PostgreSQL、构建服务端、安装前端依赖并启动应用。

- 控制台：<http://127.0.0.1:5173>
- 就绪检查：<http://127.0.0.1:5188/health/ready>
- 数据库：`127.0.0.1:15432/catalogx`；可通过 `CATALOGX_POSTGRES_PORT` 调整端口，同时调整 JDBC URL。
- 管理员默认用户名：`admin`；密码在本地 `.env` 的 `CATALOGX_BOOTSTRAP_PASSWORD`。
- 日志与进程记录：`local-data/`。

管理员引导只在用户表为空时执行；修改 `.env` 不会重置已有密码。不要提交 `.env`，不要把开发环境直接当作客户生产环境。

```powershell
./tools/dev.ps1 status
./tools/dev.ps1 stop
```

停止脚本只处理本工程启动并校验身份的应用进程，保留数据库和数据卷。不要使用 `docker compose down -v` 清理需要保留的数据。

脚本优先使用本机**精确版本**的 Gradle 8.10.2，否则使用 Wrapper。Wrapper 已配置分发包 SHA-256；如果所在网络无法访问其 GitHub 重定向，可安装官方 Gradle 8.10.2。当前本机验证使用已安装的 Gradle，未把 Wrapper 下载失败当作验证通过。

## 开发与检查

以下命令在仓库根目录执行；Windows 使用 `./gradlew.bat`，Linux/macOS 使用 `sh ./gradlew`。网络受限且已安装相同版本时可将 Wrapper 换成 `gradle`。

```powershell
./gradlew.bat check :backend:catalogx-server:installDist
npm --prefix apps/web ci
npm --prefix apps/web run format:check
npm --prefix apps/web run lint
npm --prefix apps/web run test:unit
node tools/generate-gravitino.mjs --check
npm --prefix apps/web run build
```

`check` 包含模块检查、Java 格式检查、无 Spring 运行时依赖检查和真实 PostgreSQL 集成测试。测试数据库由测试自身创建、销毁，不使用 `.env` 中的开发数据库；首次需下载对应操作系统的 PostgreSQL 二进制包。

```powershell
./gradlew.bat formatJava
npm --prefix apps/web run format
```

API 先改 `contracts/openapi/catalogx.openapi.json`，然后运行 `npm --prefix apps/web run generate:api`；生成的 `api.d.ts` 随源码提交，禁止手改。`build` 也会重新生成并进行严格类型检查。

浏览器测试需要已启动的独立开发实例，会创建测试用户、工作空间、资产和审计数据，**不要对客户环境执行**。

```powershell
Set-Location apps/web
npx playwright install chromium
npm run test:e2e
```

若浏览器下载受限，可使用已安装的 Edge：`$env:CATALOGX_BROWSER_CHANNEL='msedge'`。容器部署时设置 `$env:CATALOGX_WEB_URL='http://127.0.0.1:8088'`。测试截图在 `apps/web/test-results/`。

## 容器运行

Dockerfile 使用已经构建好的服务端分发包和前端静态文件，确保交付物与本机检查一致。先停止本地应用进程，保留 PostgreSQL，然后执行：

```powershell
./tools/dev.ps1 stop
./gradlew.bat :backend:catalogx-server:installDist
npm --prefix apps/web run build
docker compose --env-file .env -f deploy/compose/compose.yaml --profile app up -d --build
```

启动后的默认容器访问地址为 <http://127.0.0.1:8088>；本轮交付保持停止。使用同一份 `.env` 与 PostgreSQL 数据卷。镜像采用非 root 用户；默认端口仅绑定本机。生产交付还需要独立配置域名/TLS、数据库备份、密钥管理和运维策略。

## 第一阶段已实现

- 登录、退出、用户创建；PBKDF2 密码哈希，API 不返回密码哈希。
- 工作空间创建、成员与角色管理，服务端逐请求检查成员权限。
- 资产元数据登记、详情、分页搜索、修改、逻辑删除；版本冲突返回 409。
- 业务变更与审计在同一个数据库事务提交；审计分页查询。
- 控制台工作台、资产目录、访问管理、账号管理、审计、连接与服务页面。
- 原生 Solon 插件加载、能力声明、配置状态、真实 HTTP 健康检查；Gravitino 目录预览。
- OpenAPI 类型生成、依赖锁定、代码格式检查、CI 配置、容器部署文件。

## 第二阶段已实现

已修复可信代理登录限流与账号截断问题，提供 Gravitino 1.2 的目录资源、治理授权与作业管理；接入多类型资产登记和管理员 SQL 工作室。分析保存、查询历史、导出、会话释放、目录映射和上游变更核对均已实现。代码清单与验收边界见 [第二阶段交付](docs/phase2-completion.md)。

## 第三阶段已实现

目录同步任务、异步只读扫描、定时差异生成、确认登记、来源变化/缺失观测、冲突阻断、运行历史、取消、租约恢复及身份失效暂停。确认与审计共享事务，不覆盖业务描述或自动删除缺失资产。使用范围及预算见 [第三阶段交付](docs/phase3-completion.md)。

## 第四阶段已实现

账号启停、平台角色、重置/自助改密、首次登录改密、凭据版本与会话撤销、账号安全页、平台级账号审计、空间所有权转移、最后管理员和唯一启用所有者保护。查询和扫描加入凭据隔离与撤销后的执行检查。边界见 [第四阶段交付](docs/phase4-completion.md)。

## 后续阶段

详细工作包、依赖顺序和“代码完成”标准见 [V1 待开发清单](docs/v1-code-backlog.md)。其中明确区分基础补齐、按规模增强及企业选配，不把候选代码通过检查等同于真实环境验收通过。

1. 在实际连接器、作业执行器与身份配置下，完成新增管理流程和分析流程的真实环境验收。
2. 根据客户规模扩展当前 Schema 扫描的分页能力、历史归档、共享结果存储与多实例执行协调。
3. 建立平台权限与上游数据权限的对应关系，再向普通成员开放 SQL 工作室。
4. 补充 SSO/MFA、共享认证会话、备份恢复与容量测试。

目前平台会话和登录节流为单实例内存实现；服务重启后需重新登录。账号列表采用服务端分页与搜索，成员选择器支持远程搜索。插件使用管理员配置的服务地址与凭据，没有按工作空间隔离上游身份；目录预览因此只向平台管理员开放。没有进行数据规模或性能基准测试。

本仓库尚未选择 CatalogX 自身的开源许可证；第三方组件保留各自许可。上游仓库独立同步、独立贡献，本仓库通过版本和协议集成。

本次实测结果及边界见 [验证记录](docs/verification.md)，开发规范见 [CONTRIBUTING.md](CONTRIBUTING.md)。
