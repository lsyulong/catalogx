# 全模块复核结果

沿用花叔 Design 已确认方向，在真实 React 页面完成布局与文案迭代。所有截图由本轮 Vite 编译产物生成，浏览器请求全部拦截到测试夹具；没有启动、更新或连接业务服务。截图顶部均标注“离线界面预览／示例数据”，不作为真实上游功能验收。

| 主页面 | 本轮检查／调整 | 截图 |
| --- | --- | --- |
| 登录 | 品牌、平台账号与企业登录入口、移动端品牌显示 | desktop-login.png / mobile-login.png |
| 工作台 | 资产与动态分区、概览刷新、最近资产跳转 | desktop-workbench.png / mobile-workbench.png |
| 资产目录 | 筛选与表格同一工作面、详情与登记抽屉 | desktop-assets.png / mobile-assets.png |
| 发现与接入 | 来源选择、Schema 导航、对象与字段详情 | desktop-discovery.png / mobile-discovery.png |
| 来源目录管理 | 目标连接／对象／操作分组、结构表单与确认记录 | desktop-catalog.png / mobile-catalog.png |
| 治理与授权 | 管理范围、角色策略表单、上游影响提示 | desktop-governance.png / mobile-governance.png |
| 目录同步 | 任务与历史、预算说明、差异确认和配置弹窗 | desktop-sync.png / mobile-sync.png |
| SQL 工作室 | 标题在页签上方、编辑器工作面、历史筛选只属于历史、两种连接模式 | desktop-sql.png / mobile-sql.png |
| 分析资源库 | 搜索与分析表、版本和分享弹窗 | desktop-analyses.png / mobile-analyses.png |
| 作业与运维 | 平台运行／上游作业、预算分区与诊断入口 | desktop-operations.png / mobile-operations.png |
| 访问管理 | 成员／资源权限独立页签、权限申请与审批 | desktop-members.png / mobile-members.png |
| 审计日志 | 操作记录面板、表格滚动和分页 | desktop-audit.png / mobile-audit.png |
| 连接与服务 | 空间连接与默认服务分区、凭据说明下沉到配置弹窗 | desktop-services.png / mobile-services.png |
| 工作空间设置 | 空间表与所有权交接分区 | desktop-workspaces.png / mobile-workspaces.png |
| 账号安全 | 资料与会话、改密表单双栏布局及窄屏堆叠 | desktop-account.png / mobile-account.png |
| 账号管理 | 账号／企业身份／平台审计分离，搜索归属账号工作面 | desktop-users.png / mobile-users.png |

共 16 个主页面的 1440px 与 375px 检查；另检查二级页签、详情抽屉、配置弹窗、空状态、未配置身份源以及 1366×600 短屏。总共 57 张页面截图，覆盖账号身份分区、SQL 结果与默认连接、同步差异、资产血缘、资源申请、连接及成员表单。页面均无整体横向溢出；表格在自身区域滚动。未处理的预览请求为 0，业务服务请求为 0。短屏侧栏最后一项可见，四种窄屏弹窗／抽屉保持在视口内。

通用组件：Page、Panel 统一标题／说明／操作／内容；列表采用相同筛选与表格层级；隐藏单页分页；保留所有权限和业务状态。复核 SchemaInput、DocumentView、SourceObservation、AssetGovernance、LineageGraph、ScanSettings／Progress、AnalysisLibrary、ManagedLibrary、CatalogBindings、SqlEditor、ResultChart、ManagedAssetPreview、OwnershipTransfer、OidcEntry 等二级组件。属性表单在窄屏由多列转为单列；图表标签至少 12px；删除不再使用的样式。

验证：前端 format:check、ESLint、严格类型与 Vite build；7 项 Node 和 12 项交互测试；Gravitino 固定契约清单检查。后端 Java 格式、架构边界、依赖锁、运行时依赖检查、check 和 installDist；115 项测试全部通过、0 跳过。新增账号页签隔离测试和 13 个数据库方言安全用例。

截图总览：out/ui-refactor-20261115-r3/overview.png；全分辨率画廊：同目录 gallery.html。工具：node tools/preview-ui.mjs，依赖已编译的 apps/web/dist 和已安装 Edge，可通过 CATALOGX_BROWSER_CHANNEL 指定浏览器。测试数据只位于 apps/web/tests/preview，不进入生产 bundle 的功能代码。

花叔 Design 的 Python 体检因本机没有 Python Playwright 而跳过；工程现有 Node Playwright 负责实际截图与尺寸检查，没有把跳过项计作通过。Form 来自内容：范围选择领先于操作，账号搜索与账号表同面板，身份绑定独立呈现，SQL 历史筛选只作用于历史页面。
