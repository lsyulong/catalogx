# 当前验证结果：2026-11-22，真实双数据库 POC

本轮真实服务保持运行，CatalogX 入口 http://127.0.0.1:8088。新空间 `端到端 POC · MySQL 与 PostgreSQL` 已完成 PG/MySQL 元数据、六项资产登记、SwanLake 只读分析、直接源数据插入可见性，以及真实视图依赖的 OpenLineage 接入。完整对象、SQL、验收边界及安全状态见 [本轮 POC 报告](poc-20261122.md)。

- 源插入后的订单数/金额：PG 5 / 141.75，MySQL 4 / 650.00；两种只读配置的写入尝试均拒绝。
- 当前固定 Gravitino dev 主目录契约 157 项，其中两个原始凭据/秘密接口禁止浏览器调用；本轮不将接口入口覆盖等同所有连接器实测。
- 15 个登录后主模块在 1440px/375px 逐页检查无页面横向溢出，800px 标题/按钮与手机导航可达性复核；登录页另查。SQL 单一执行入口、就绪条件、结果图表与资产详情页签已整理。
- 后端检查及 installDist 成功：135 项测试，134 通过、1 条件跳过。前端格式、lint、类型/Vite 构建通过，7 项 Node、17 项 Vitest 通过。
- 花叔 Design 已更新到 3.5.0，旧版备份已删除。
- 安全审查仍有明确未完成项：43 个依赖版本/82 个公告标识尚未全部关闭；Open Code Review AI 审查缺少模型配置，备用 Codex CLI 环境失败；不能宣称独立审查通过或漏洞清零。详见 POC 报告及本地 `out/poc-full-20261122/security-review.txt`。

---

# 当前验证结果：2026-11-21，方案 C 与 MySQL 分析配置

真实 React 前端 16 个路由采用已确认方案 C 和新 Logo。统一组件、响应式导航、当前空间资产搜索、登录与工作台；截图工具使用实际编译产物和离线测试夹具生成 61 张截图，外部请求 0。详见 [界面检查](design/ui-c-20261121/review.md)。

后端补充 MySQL 自动只读挂载、数据库范围、持久化、HTTP 配置及资产预览/补全映射；只追加 V019 迁移，先更新公共契约再生成前端类型。详见 [实现与边界](mysql-execution-20261121.md)。

- 后端 `check :backend:catalogx-server:installDist` 通过，含格式、架构与运行时依赖检查；测试共 131 项，130 通过、1 条件跳过、0 失败。备份恢复用例需要 `CATALOGX_PG_CLIENT_DIR`，本轮未配置该客户端目录。
- 前端格式、ESLint、TypeScript/Vite 通过；Node 7 项、Vitest 15 项通过；Gravitino 固定契约生成检查通过。
- 正式前后端、Gravitino、SwanLake、MySQL、开发 PostgreSQL 保持停止；仅测试临时 PG 与协议测试端。未执行真实组件 POC、浏览器线上 E2E、容量或生产认证验收。本轮没有重新运行全依赖漏洞扫描，不能作为漏洞清零证明。

---

# 历史验证结果：2026-11-15，全模块 UI 与后端职责重构

本轮仅修改代码、编译和隔离验证，**没有启动、更新或连接已有业务服务**。已有 POC 实例未重新部署，新截图不是该运行实例的在线截图。截图使用真实编译页面和明确标注的离线示例数据，不计作真实 Gravitino／SwanLake 端到端验收。

- 16 个主页面全部检查，1440px／375px；加上二级页签、抽屉、弹窗与 600px 短屏，共 57 张截图。预览对外／业务服务请求 0；主页面无横向溢出，4 种窄屏弹窗和短屏菜单边界通过。
- 前端类型、ESLint、Prettier、Vite build；7 项 Node、12 项 DOM 交互检查通过；固定 Gravitino 管理契约清单一致。
- 后端格式、模块边界、依赖锁、运行时依赖、check、installDist 通过；服务器 94 项、Gravitino 插件 11 项、SwanLake 插件 10 项，共 115 项通过，无失败或跳过。内部隔离测试进程结束后退出，不替代业务服务启动。
- 执行配置采用数据库方言策略，保留外层授权、版本和事务边界；当前仍只注册 PostgreSQL，详见[架构记录](adr/0006-catalog-plan-dialects.md)。

逐页检查和截图索引见[全模块复核](design/ui-refactor-20261115-r3/review.md)。本轮没有新增依赖、修改公开 API 模型、修改数据库迁移或上游仓库，也未提交／推送。原先安全审计的可选连接器依赖残余结论保持有效，不能把 UI 重构当作漏洞清零证明。

---

以下保留前一轮的运行实例和验证记录：

# 历史验证结果：2026-11-15，UI 重构与本地 POC

本轮使用本地实际 Gravitino、SwanLake、PostgreSQL 和 MySQL。前后端及四个依赖服务保持运行，本地入口 http://127.0.0.1:8088。下方 11 月 14 日及更早的“未启动／未联调”描述是历史记录，不代表当前状态。

| 检查 | 本轮结果 |
| --- | --- |
| 后端 | Java 21 / Gradle 8.10.2：格式、check、模块边界、依赖锁、无 Spring 运行时及 installDist 通过 |
| 后端测试 | 102 项，0 失败／错误／跳过：平台服务 81、Gravitino 插件 11、SwanLake 插件 10。包含真实临时 PG 的事务、权限、迁移和备份恢复 |
| 前端 | OpenAPI 类型生成、严格 TypeScript、ESLint、Prettier、Vite 构建通过；7 项 Node、11 项 DOM 交互测试通过 |
| 浏览器 | 完整测试集 14 项：11 项通过、3 项专用演示夹具未配置而跳过。另用实际 POC 独立验证 PG/MySQL 字段与 PG 查询结果；不把跳过项计作通过 |
| 页面布局 | 15 个路由桌面检查无脚本错误或失败请求；全部在 375px 无页面横向溢出，390px 加载字段表及 1366×600 导航滚动检查通过 |
| 目录链路 | CatalogX → Gravitino → PG / MySQL，读取 Schema、表、字段及登记四个资产；跨目录调用 403、匿名访问 401、凭据脱敏通过 |
| 分析链路 | CatalogX → SwanLake → PostgreSQL，6 行订单总额 1178.20，三区域联表汇总及六行预览日期通过；只读写入拒绝，源表仍为 6 行 |
| 上游构建 | Gravitino headless 完整分发／许可证检查通过，9 个测试任务 6374 通过、4 跳过；SwanLake 148 次测试与严格 Clippy 通过；MCP 329 通过、11 跳过（另 174 子测试通过） |
| 工具 | 3 项 Python 工具测试通过；发布包独立 SHA-256 清单验证另记在本地 release-evidence.json |
| UI 方法 | 沿用同项目已选方向，按花叔 Design 复核导航、操作归属、正文与标签字号及文案；详见[页面复核](design/ui-refactor-20261115/review.md) |

本轮运行镜像：控制台 catalogx-web:poc-0.5.0-20261115-huashu4；后端 catalogx-server:poc-0.5.0-20261115-security2；Gravitino catalogx/gravitino:poc-dev-7178a9e32-security2；SwanLake catalogx/swanlake:poc-dev-0b433ad-security。完整本地镜像 ID 及服务检查保存在忽略目录 services-final.json。两个上游均来自本地 dev 工作树，并非官方已发布版本。新镜像部署后已重跑两种数据库元数据、PG 汇总／预览／写入拒绝链路。

真实数据库：catalogx_poc_20261115，PG sales Schema 和 MySQL 同名数据库各含 customers、orders；仅用合成 POC 数据。源库只读账号由服务端使用，凭据、主密钥、会话和备份均保存在忽略目录，不进入发布包。

MySQL 本轮验收范围为元数据，未声称 MySQL 托管 SQL 已走通。普通成员 SQL、所有连接器、Oracle/Hive/Kafka、客户 IdP/MFA、TLS/HA、大规模容量及容器 OS 漏洞扫描未完成生产验收。上游安全修复及剩余依赖风险见[安全复核](security-review-20261115.md)。

本轮没有提交、推送或向外部服务发布代码。自动化浏览器使用独立无头会话，用户按 Escape 后未继续控制桌面浏览器。

---

以下为历史结果：

# 历史验证结果：2026-11-14，0.5 候选版

对象：CatalogX 0.5.0-SNAPSHOT。实施与边界见 [实施记录](v1-implementation-status.md)。正式前后端、开发数据库和 Gravitino / SwanLake 未启动；隔离测试使用一次性 PostgreSQL、HTTP / Flight 服务与内存 DOM。

| 检查 | 本轮结果 |
| --- | --- |
| 后端 | Java 21 / Gradle 8.10.2：check、Java 格式、模块边界、依赖锁、禁止 Spring 运行时检查、installDist 全部通过 |
| 后端测试 | 98 项通过，0 失败 / 错误 / 跳过：54 项 PostgreSQL 平台集成、3 项 OIDC、其余服务 / 文件 / 安全和插件协议检查。备份测试显式提供 PostgreSQL 18.3 客户端和 Python 环境，本轮未跳过 |
| 新增覆盖 | 连接密文 / 版本 / 跨空间 / TLS / 具体与全局范围、受限资产与授权 / 审批、私有和共享历史、挂载计划 / 失败重试 / 新会话 / 资产来源、连接撤销后结果拒绝、长扫描恢复 / 完整性 / 配额与审计回滚、保留清理、OIDC 安全与回传退出 |
| 协议边界 | HTTP 目录清单 5000 标识、数据库 1200 对象续扫与原子确认；Flight 批次 / 初始化 / 预算 / 取消 / 活动会话关闭。是隔离协议证据，不是目标引擎吞吐或连接器验收 |
| 数据库 | V008–V018 追加迁移，V001–V007 保留；临时 PostgreSQL 18.3 下迁移、事务和恢复通过，开发库未应用新迁移 |
| 前端 | 生成 OpenAPI 类型、严格 TypeScript、ESLint、Prettier、Vite 构建通过（最终使用锁文件全新 npm ci 后复验）；7 项 Node + 8 项 DOM 交互通过，覆盖凭据空白回显、权限入口、Ctrl+Enter 选区、OIDC StrictMode 单次交换、关系节点可见性和原生 Schema 表单 |
| 依赖 | npm 完整 audit：0 已报告漏洞（含开发依赖）；修复构建依赖 minimatch 公告后完成检查。该结果以当前审计数据库为准，不代表永久无风险 |
| 契约 | Gravitino 1.2.0 固定源摘要和清单漂移检查通过：116 项契约，115 项可调用，1 项原始凭据仅服务端；公共 API 类型已重新生成 |
| 工具 | 3 项 Python 工具测试通过；平台备份 SHA-256、新空库恢复、非空库拒绝、损坏包拒绝和加密凭据恢复已在临时 PG 演练 |
| 部署配置 | 开发与生产 Compose config --quiet 均通过；不启动 Docker daemon、容器或前后端。TLS 证书、只读文件系统和目标镜像尚未实际验收 |
| 浏览器 | Playwright --list 发现 12 个用例，其中包含新连接和运维流程；没有执行浏览器用例，不计作端到端通过 |
| 服务状态 | 本轮完成后核对 5188、5173、8088、15432、8090、4214、4215；无持久服务监听 |

后端分发目录：`backend/catalogx-server/build/install/catalogx-server/`；前端产物：`apps/web/dist/`。原始输出位于 Git 忽略的 `local-data/final-backend.log`、`final-web-*.log`、`web-final-*.log`、`clean-web-*.log`、`python-tests.log`；JUnit 报告位于各模块 `build/reports/tests/test/`。两套 Solon 集成应用以独立 JVM 运行，避免进程级原生注册表污染后一个应用生命周期。

备份客户端通过 `CATALOGX_PG_CLIENT_DIR`、Python 通过 `CATALOGX_TEST_PYTHON` 配置；其他环境未配置时备份集成用例会明确跳过，不能沿用本机通过记录。CI 已加入前端交互与工具检查，但尚无远端 CI 运行记录。

未进行真实上游 / 浏览器 / 客户 IdP / MFA / TLS / 大规模容量 / 联合恢复验收。普通成员 SQL、完整 HA、其他自动挂载方言、S3 结果适配仍未支持，见 [兼容矩阵](compatibility-and-capacity.md)。本轮未修改上游仓库、提交 / 推送代码或启动正式服务。

交付包及 SHA-256 校验结果见 Git 忽略的 `local-data/release-evidence.json`，生成命令 `tools/package-release.ps1 -SkipBuild` 使用本轮已通过检查的编译产物；包内包含逐文件校验清单和依赖归属信息。许可证待决定，尚未发布。

---

以下保留历史验证记录：

# 当前验证结果：2026-11-14，第四阶段代码交付

对象：CatalogX 0.4.0-SNAPSHOT。功能与限制见 [第四阶段交付](phase4-completion.md)。本轮没有启动持久平台或真实上游服务。

| 检查 | 本轮结果 |
| --- | --- |
| 后端检查和分发包 | Java 21 / Gradle 8.10.2：check、格式、模块边界、无 Spring 运行时依赖检查、installDist 通过 |
| 后端自动化 | 76 项通过，0 失败/跳过：真实 PostgreSQL 平台集成 44 项，其他服务端业务/安全/调度 16 项，插件协议与校验 16 项 |
| 本轮新增 | 12 项平台集成和 3 项查询执行用例，覆盖身份版本、启停/角色/密码/令牌、审计回滚、管理员与所有者保护、并发操作、查询/扫描迟到结果拦截及清理回调异常 |
| 数据库 | V006 账号生命周期、V007 所有权版本；旧迁移保持原样，真实 PostgreSQL 升级与重复迁移、回滚、并发检查通过 |
| 前端 | OpenAPI 类型生成、严格类型、ESLint、Prettier、Vite 构建通过；7 项 Node 测试通过，包含 3 项跨账号响应隔离测试 |
| 上游契约 | Gravitino 1.2.0 固定文件 SHA-256 与操作清单漂移检查通过；未修改两个上游仓库 |
| 本轮未运行 | 未执行真实上游或浏览器联调，未启动或构建新容器镜像；新增账号浏览器测试为待运行流程，不作为已经完成的联调证明 |

分发包：`backend/catalogx-server/build/install/catalogx-server/`；前端：`apps/web/dist/`。原始日志：被 Git 忽略的 `local-data/phase4-*.log`；JUnit 报告：各模块 `build/reports/tests/test/`。

本轮未向真实开发数据库应用迁移，未更改现有数据卷，未提交或推送代码。生产验收仍需独立环境验证身份接入、客户目录/执行器配置、部署和容量。

---

# 2026-11-14 第三阶段验证（历史记录）

对象：CatalogX 0.3.0-SNAPSHOT。功能、数据语义及限制见 [第三阶段交付](phase3-completion.md)。本轮仅开发、编译与隔离测试，没有启动平台或真实上游服务。

| 检查 | 本轮结果 |
| --- | --- |
| 后端完整检查与分发 | Java 21 / Gradle 8.10.2，check 与 installDist 通过，包含格式、模块边界、运行时依赖检查 |
| 后端自动化 | 61 项通过、0 失败/跳过；平台真实 PostgreSQL 集成 32 项，其他服务端业务/调度/安全 13 项，插件协议与校验 16 项 |
| 新增同步场景 | 10 项集成用例覆盖完整扫描、确认前无登记、业务描述保留、缺失不删除、陈旧版本与空间隔离、冲突阻断、事务回滚、并发确认一次、租约恢复、取消/部分失败、调度及执行身份失效、重叠计划和跨类型范围 |
| 迁移 | 新增 V005；V001–V004 保持原样；真实 PostgreSQL 升级、重复迁移、校验和拒绝测试通过 |
| 前端 | OpenAPI 生成、严格类型、ESLint、Prettier、Vite 生产构建通过；4 项现有 Node 单元测试通过 |
| 生产依赖与源码 | npm 生产依赖审计 0 项已报告漏洞；源码候选未发现本地实际凭据，构建产物已包含 V005 迁移 |
| 上游契约 | 固定 Gravitino 1.2.0 文件与 SHA-256、生成清单漂移检查通过；115 个管理操作及凭据阻断边界保持不变 |
| 当前服务 | 本地应用 PID 记录为空，应用端口无监听；本机 Docker API 不可用，本轮未启动 Docker 或任何容器，没有修改数据卷 |
| 验证边界 | 没有执行本轮真实 Gravitino/SwanLake 联调或浏览器 E2E；新增真实目录同步浏览器流程已加入测试代码，待隔离联调运行。未构建或启动新容器镜像 |

后端分发包：`backend/catalogx-server/build/install/catalogx-server/`；前端：`apps/web/dist/`。原始检查日志：被 Git 忽略的 `local-data/phase3-*.log`；JUnit 报告：各模块 `build/reports/tests/test/`。

本轮没有选择新的产品许可证，没有修改两个兄弟上游仓库，没有提交或推送代码。调度、账号认证与查询执行仍按当前单实例控制面的限制交付。

---

# 2026-11-12 第二阶段验证（历史记录）

对象：CatalogX 0.2.0-SNAPSHOT。新增功能与限制见 [交付说明](phase2-completion.md)。本轮只构建、测试代码，前后端、开发数据库、Gravitino 和 SwanLake 均保持停止；没有使用旧容器运行状态替代本轮验收。

| 检查 | 本轮结果 |
| --- | --- |
| 后端检查、编译和分发包 | Java 21 / Gradle 8.10.2；格式、模块边界、无 Spring 运行时依赖检查和 installDist 通过 |
| 后端自动化 | 51 项通过，0 失败/跳过：真实 PostgreSQL 平台集成 22；调度/CSV/目录业务/注册表/可信代理/节流 13；Gravitino 协议与校验 9；Flight 协议与 SwanLake 状态 7 |
| 数据库 | 临时 PostgreSQL 18.3：V001 到 V004 升级与重放、校验和变更拒绝；分析与审计一起回滚；版本条件、账号/空间过滤和查询终态 CAS |
| Gravitino 契约 | 官方 1.2.0 固定文件及 SHA-256 校验、离线生成清单漂移检查通过；116 个操作，115 个可调用、1 个原始凭据操作拒绝浏览器调用 |
| 插件与业务协议 | 方法/路径/上下文前缀/身份头、请求结构、脱敏、大整数/小数精度、失败与未知状态；Flight 空值/整数、期限、会话容量及定向释放通过 |
| 前端 | OpenAPI 生成、严格类型、ESLint、Prettier 与 Vite 生产构建通过；4 项 Node 单元测试通过 |
| npm 生产依赖 | 审计时点 0 项已报告漏洞；未把开发依赖审计结果混同为生产审计 |
| 服务状态 | 本地应用进程记录为空；CatalogX web/server/db、Gravitino、SwanLake 容器均 Exited；保留数据卷 |
| 本轮未执行 | 未重启真实 Gravitino/SwanLake 或平台，未构建新容器镜像，未跑浏览器 E2E；下列历史联调结果不代表新增功能完成真实联调 |

后端分发包位于 `backend/catalogx-server/build/install/catalogx-server/`，前端静态产物位于 `apps/web/dist/`。原始检查日志在被 Git 忽略的 `local-data/platform-*.log`，JUnit 报告在各模块 `build/reports/tests/test/`。

本轮未修改两个兄弟上游仓库，没有提交、推送或启动交付物。首次实际运行时仍需配置并验收真实服务身份、连接器、作业执行器、SwanLake 目录和平台查询映射。

---

# 前一轮真实环境验证（历史记录）

第二阶段代码与容器交付物已验证，功能与运行边界见 [第二阶段说明](phase2.md)。该轮使用 <http://127.0.0.1:8088>；这些服务已在本轮按要求停止。

| 检查 | 本次结果 |
| --- | --- |
| 后端检查与分发包 | Java 21 / Gradle 8.10.2，38 项测试全部通过；其中平台 PostgreSQL 集成 18 项，注册表/查询调度/可信代理/节流 9 项，Gravitino 协议 5 项，Flight 协议 4 项，SwanLake 状态 2 项 |
| 审查问题回归 | 可信代理客户端分桶、直连不能伪造转发头；205 个账号跨页/搜索并分配工作空间均通过 |
| 真实目录 | Gravitino 1.2.0 读取独立 PostgreSQL 演示库的 sales.orders，来源登记和重复登记已验证 |
| 真实查询 | 固定摘要的 SwanLake 镜像、Arrow Flight SQL 19，100,000 条合成订单的区域聚合与明细预览通过 |
| 连接复用 | 同一账号/空间连续执行 17 次真实查询，状态均成功，上游会话数量没有随每次查询持续增长 |
| 浏览器 | 7 条完整流程全部通过，使用 Edge、无自动重试；运行对象为 Nginx 静态包 + Java 容器 + 真实 PostgreSQL/Gravitino/SwanLake |
| 前端 | 严格类型、生产构建、ESLint、Prettier 通过；npm 生产依赖审计报告 0 项漏洞 |
| 部署 | 镜像构建和就绪检查通过；8088 HTTP 200，后端经 Nginx 的 /health/ready 返回 UP；后端 HTTP 不直接暴露宿主端口 |
| 仓库 | 源码候选未发现本地实际密码；未修改两个上游仓库 |

查询取消验证覆盖客户端 RPC 取消和迟到结果不发布，不等于保证上游 DuckDB 计算立即停止。SQL 入口仅面向平台管理员且要求工作空间 OWNER，普通成员的数据权限映射尚未完成。完整运行限制见第二阶段说明。

本轮修复了冷启动扩展下载影响首次交互查询的问题：启动脚本单独探测 SQL 就绪，扩展缓存使用持久命名卷。还修复了生产页面中加载图标影响按钮可访问名称的问题，为执行/取消操作设置稳定标签。Gravitino 响应具有流式大小限制与包含响应体的总时间限制。

远端 GitHub Actions 尚未执行。原始日志在 local-data/phase2-*.log；浏览器截图在 apps/web/test-results/，包括 discovery.png、sql.png、workbench.png、workbench-mobile.png。测试创建的账号、工作空间和审计记录仅用于本地演示与验证。

---

以下为第一阶段的历史验证记录。

# 工程基础版验证记录

日期：2026-11-11。对象：本地 `D:/git_repo/catalogx`，0.1.0-SNAPSHOT。

这是第一阶段平台基础能力的工程验证，不是完整商业版本验收，也不是性能基准测试。

## 环境与结果

| 检查 | 本次结果 |
| --- | --- |
| 后端编译/格式/模块边界/运行时依赖检查 | 通过；Java 21.0.12、已安装 Gradle 8.10.2 |
| 后端自动化测试 | 24 项通过：16 项平台集成、3 项注册表/节流、5 项插件协议测试 |
| PostgreSQL 集成 | 使用真实临时 PostgreSQL 18.3，测试自行初始化和关闭；没有用 H2 或 Mock 代替事务 |
| 前端格式/ESLint/严格类型/生产构建 | 通过；Node 22.23.2、TypeScript 5.9.3 |
| npm 生产依赖审计 | 0 项已报告漏洞；这是本次审计时点结果 |
| 容器镜像与启动 | 服务端、前端均从本机构建产物成功制作镜像，非 root 运行；PostgreSQL 18.6 容器已运行 |
| 容器就绪接口 | `GET http://127.0.0.1:8088/health/ready` 返回 200 / UP |
| 本地开发脚本 | 已实测 stop/start；重新构建并启动本机服务后，5173 返回 200、5188 就绪状态 UP；保留数据库数据 |
| 浏览器端到端 | 4 项全部通过，运行于容器生产静态包/Nginx/真实后端/真实 PostgreSQL；使用本机 Edge 通道，无自动重试 |
| 页面检查 | 已检查 1366px 桌面和 390px 手机工作台截图，手机无横向溢出 |
| 敏感配置 | `.env`、日志、进程记录、测试结果、依赖目录被 Git 忽略；Docker 构建上下文使用允许列表 |
| 上游仓库 | 本轮未修改 Gravitino/SwanLake 源码，工作区检查仍干净 |

## 自动化测试覆盖的行为

平台集成测试验证登录/退出、账号创建、工作空间隔离、跨空间对象访问、只读成员拒绝写入、角色实时撤销、所有者保护、资产逻辑删除、唯一约束、绑定参数、分页边界、非法输入、乐观锁并发竞争、业务变更与审计原子提交、OpenAPI 返回字段一致性。

Flyway 验证包含首次建表、重复迁移、V2 升级（含 PostgreSQL dollar-quoted 函数）及已应用脚本校验和被改动时拒绝继续。连接池随应用关闭。

插件测试使用本地 HTTP 协议桩核对 Gravitino 就绪接口、目录发现路径/响应、认证头、异常响应及 SwanLake 状态接口。这些用例**没有启动真实 Gravitino/SwanLake 服务**。

浏览器测试覆盖：

1. 登录、资产登记/详情/修改/审计/移除及资产页刷新。
2. 只读角色的界面控制和服务端拒绝写入。
3. 真实能力边界提示、退出后清除访问及直接打开受保护路由。
4. 工作空间切换时的查询缓存隔离、桌面与手机布局。

测试会在开发数据库留下带测试标识的账号、工作空间和审计记录。浏览器测试不应连接客户数据环境。

## 验证中修复的问题

- TypeScript 7 候选版本超出当前 ESLint 适配范围，固定到已经联合验证的 TypeScript 5.9.3。
- 拒绝带请求体的请求时，需要正确处理 HTTP 连接中的剩余请求体。已在限长范围内预读 API 写入请求，并关闭错误响应连接；增加连续 12 次拒绝写入与后续读取的回归验证。
- Nginx 的 `/assets/` 静态目录与 SPA `/assets` 页面路由冲突。将构建资源迁到 `/static/`，增加资产页刷新回归；容器版 4 项测试已全部通过。
- Gradle 跨项目依赖解析移回拥有该配置的模块任务，检查时没有该类配置解析警告。
- Windows 预留端口段影响 PostgreSQL 初始映射，开发默认改为可配置的 15432。

## 验证边界

Gradle Wrapper 的 JAR 校验值已核对，分发包 SHA-256 已配置；当前网络下 Wrapper 分发包下载的 GitHub 重定向不可用，因此本次成功构建使用本机相同版本 Gradle。未将 Wrapper 下载过程写成成功。

Playwright Chromium 下载受当前网络影响，本次使用已安装的 Edge 执行。CI 中配置了 Chromium 安装与独立容器测试，但**尚未推送到远端或执行 GitHub Actions**。Windows 本机测试通过、Linux 容器应用启动通过；没有宣称 Ubuntu CI 原生测试矩阵已经执行。

尚未验证/实现：真实 Gravitino 与 SwanLake 的目录和身份桥接、Flight SQL 执行/取消/限流、上游数据权限映射、共享会话、SSO、备份恢复、压力测试和客户部署验收。平台当前会话与节流为单实例设计。

原始本机日志在被 Git 忽略的 `local-data/verification-*.log`，JUnit 报告在各模块 `build/reports/tests/test/`，浏览器报告与截图在 `apps/web/playwright-report/`、`apps/web/test-results/`。这些是本次运行证据，不作为源码提交。
