# 开发约定

每次变更围绕一条可以验证的业务行为展开。先阅读 README 和 `docs/adr/0001-platform-boundaries.md`，遵循模块边界，避免为了预期扩展增加空模块和通用框架。

## 后端

业务规则放在 core，持久化实现放在 infrastructure，HTTP/认证装配放在 server。外部服务只通过插件实现的 SPI 访问。数据库对象不得直接作为 API 返回值。

持久化变更用新的 Flyway 迁移；包含权限、事务、并发或迁移语义的变更必须有真实 PostgreSQL 验证。SQL 使用绑定参数，排序列采用代码中的白名单。错误响应不得暴露 SQL、凭据或堆栈。

```powershell
./gradlew.bat formatJava
./gradlew.bat check :backend:catalogx-server:installDist
```

第一次解析或有意升级依赖时使用 `--write-locks`，检查版本变化后提交相关 lockfile。日常检查不能通过重写锁来隐藏依赖漂移。不同操作系统的嵌入式 PostgreSQL 二进制模块由明确版本的平台选择规则管理。

## 前端与 API

修改 `contracts/openapi/catalogx.openapi.json` 后重新生成类型，页面使用 `services/types.ts` 暴露的类型。功能代码按 feature 聚合；避免在全局状态保存可由 Query 获取的数据，避免把令牌放进 URL。工作空间切换和退出登录必须正确处理缓存。

```powershell
npm --prefix apps/web ci
npm --prefix apps/web run format
npm --prefix apps/web run format:check
npm --prefix apps/web run lint
npm --prefix apps/web run test:unit
npm --prefix apps/web run test:ui
node tools/generate-gravitino.mjs --check
npm --prefix apps/web run build
```

更改登录、工作空间、资产操作或部署时，再运行 README 中的 Playwright 流程。测试会创建数据，仅针对独立开发环境。浏览器没有下载成功时使用已安装的 Edge 通道，不通过增加重试掩盖问题。

## 插件与上游贡献

新增 Provider 时先定义最小能力契约，在独立插件中实现，附 Solon Plugin 描述文件和本地协议契约测试。契约测试不等于真实上游端到端联调；文档中明确区分。

Gravitino/SwanLake 的上游跟踪主分支仅同步上游；长期产品定制留在各自开发分支，贡献使用从合适上游基线创建的临时分支。CatalogX 依赖明确发布版本/提交及协议，不依赖兄弟仓库的未提交内容。

## 提交检查

提交描述说明触发条件、最终行为和验证证据。不得将 `.env`、构建产物或测试截图纳入源码。UI 文案不能把待开发能力描述成已支持，未经基准测试不能声称性能指标。CI 工作流需推送到托管仓库后才实际执行，本地成功不能替代远端执行记录。

## 不启动服务的页面预览

运行前端 build 后，执行 `node tools/preview-ui.mjs`。此工具拦截虚拟 HTTPS 来源的全部请求，以 tests/preview 中的显式夹具渲染实际编译页面；拒绝外部请求，不启动静态服务器或业务服务。截图带离线示例标识，不能当作真实协议验收。默认使用本机 Edge，其他浏览器可通过 CATALOGX_BROWSER_CHANNEL 指定。产物保存到忽略的 out 目录。
