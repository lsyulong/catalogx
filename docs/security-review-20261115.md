# 安全复核与修复（2026-11-15）

本轮在三个项目的 dev 工作树实施修复，未提交、推送或对外披露。CatalogX 尚无初始提交；Gravitino 基于 7178a9e32047d399b28cef393287ff38aa402b82，SwanLake 基于 0b433ad937b3da28a4ebc1d362f2ac7bc8e970db；两个上游主分支未改动。

结论：CatalogX 已识别问题及本次 PG/MySQL 链路使用的直接依赖完成修复和回归。Gravitino 完整包仍有可选连接器／实验服务及内嵌依赖告警；SwanLake workspace 仍有 SDK／构建链依赖告警，**没有完成全量漏洞清零，不能把此 POC 作为完整分发包的生产安全验收**。

## 应用代码修复

- CatalogX HTTP JSON 明确限制深度 64、字符串 32768、数字 128，拒绝重复键及合法对象后追加第二份 JSON。集成测试验证异常输入不会造成业务修改。
- 读取已保存连接时再次执行目标主机白名单检查，覆盖旧明文连接；更换地址不得隐式转发原连接保存的凭据。允许管理员显式提供新凭据或清除旧凭据后修复配置。
- 目录调用修正 Content-Type，保留版本 Accept；Flight DATE 转换为 ISO 日期。前者解决真实 415／页面空结果，后者解决 DATE 返回类型错误。
- 保留服务端身份、空间成员检查、版本条件及事务内审计；没有以隐藏按钮替代权限。目录返回密码脱敏、跨目录拒绝和匿名拒绝均实际复核。
- 删掉重复入口对应的无用组件和样式；资产详情跳到唯一访问申请表单，查询选择器只读取有权浏览的资产，隐藏资产标识申请不提前读取详情。

## 依赖修复与兼容处理

| 范围 | 本轮使用的关键版本／处理 |
| --- | --- |
| CatalogX | Jackson 2.21.8、Netty BOM 4.2.20.Final、Guava 33.7.2-jre；锁文件同步，保持现有 Java 21 / Solon / MyBatis-Plus 架构 |
| Gravitino HTTP 服务 | Jetty 12.0.41 EE8、javax Servlet 4.0.1；迁移处理器、SSL、错误处理及 Jersey 测试容器，保留 javax 语义 |
| Gravitino 通用依赖 | Jackson 2.21.8（annotations 2.21）、Guava 33.7.2-jre、Kerby 2.1.2、JLine 3.30.17、Nimbus JOSE JWT 10.9 |
| Gravitino 后续审计修复 | Aircompressor 2.0.3、Log4j 2.25.5、HttpClient 5.6.3、Commons Lang 3.18.0、MyBatis 3.6.0／OGNL 3.4.16 |
| Gravitino 兼容修改 | 替换已弃用的 Jackson、Guava、Commons Lang API；按原方法实际委托语义修改。MyBatis 回归改为验证 JDBC 参数实际绑定和值，避免依赖内部 additionalParameters 布局 |
| Gravitino MCP | FastMCP 3.4.10、Authlib 1.9.6 等补丁；Python 下限同步为 3.11，锁文件、容器及文档一致 |
| SwanLake | duckdb 与 libduckdb-sys 精确锁定 1.10506.1（DuckDB 1.5.6），Arrow 58.4.1、Tokio 1.54.1、Zip 9.5.1、zstd-sys 2.1.2 等补丁；精确锁避免误升级到 2.0 引擎／C ABI 不匹配 |
| POC 外置 JDBC | MySQL Connector/J 8.3.0、PostgreSQL JDBC 42.7.14；单独纳入扫描，不因 jar 缺少 pom.properties 而遗漏 |

主要依据：[Jetty 安全公告](https://jetty.org/security.html)、[Jetty 12 迁移文档](https://jetty.org/docs/jetty/12/programming-guide/migration/11-to-12.html)、[Jackson 公告](https://github.com/FasterXML/jackson-core/security/advisories/GHSA-7hhh-6rmp-j9qf)、[Netty 公告](https://github.com/netty/netty/security/advisories/GHSA-c4c3-7fpv-j4q5)、[Zip 公告](https://github.com/zip-rs/zip2/security/advisories/GHSA-m665-v7pm-7grj)、[Authlib 公告](https://github.com/authlib/authlib/security/advisories/GHSA-6v38-4h7w-rj9h)。其余版本以实际 Maven／crates 产物和 OSV 条目核对。

## 最终分发物扫描

OSV 查询覆盖 1456 个跨生态去重坐标。下表按项目各自计数，同一坐标可以属于多个项目。它是已知公告匹配，不是渗透测试或完整可达性分析；71 个公告 ID 含不同数据库的别名，不能称为 71 个独立漏洞。

| 范围 | 坐标数 | 仍匹配公告的坐标数 |
| --- | --- | --- |
| CatalogX（Gradle 锁文件 + npm 锁文件） | 458 | 0 |
| Gravitino 完整分发包（含可选连接器与内嵌 Maven 元数据） | 459 | 32 |
| Gravitino MCP 源码 uv.lock | 91 | 0 |
| 外置 MySQL / PostgreSQL JDBC 驱动 | 2 | 0 |
| SwanLake 完整 Cargo workspace 锁文件 | 462 | 5 |

CatalogX 的 458 个坐标包括 121 个 Maven 与 337 个 npm；npm 完整 audit 另报 0。Gravitino 本次 POC 的顶层 libs 及 jdbc-mysql / jdbc-postgresql 目录共 175 个 Maven 坐标未匹配公告。这个范围不包括其他连接器，也没有证明任何未知漏洞不存在。

扫描对象为本轮重新生成的真实压缩包，而非只看版本声明。Gravitino 包 SHA-256：`2ec58202588bf991c2bc0495e62ed158a86a23209f9a870e823a8bf6fbe920ff`，大小 1113351762 字节。完整原始坐标、来源 jar 路径和公告保存在忽略目录 local-data/poc-20261115/security-final-*.json。

## 尚未消除的风险

Gravitino 的 32 个剩余坐标主要位于 Hadoop/Hive/Paimon/Iceberg/Ranger 依赖或实验服务。包含旧 Jackson、Guava、Protobuf、Jetty 9、Kerby、Json Smart、Commons 库和 Aircompressor。部分是被打入第三方 jar 的 shaded 类，部分是可选模块的普通 jar。仅 force 顶层版本不能替换已经嵌入的类；本轮没有删除功能、删掉元数据、屏蔽公告或假定全部误报。

当前只实际启用 MySQL / PG 目录和本地只读查询链路。未来启用上述可选模块前，需升级或重建其上游 bundle、保留许可证与兼容验证，再对实际加载类、认证模式和公告利用条件做复核。完整分发包仍含这些风险，不能直接作为客户生产镜像。

SwanLake 全 workspace 的剩余坐标为 h2 0.3.27、rustls-pemfile 1.0.4、zip 0.6.6、zstd-safe 5.0.2+zstd.1.5.2 和 paste 1.0.15。前四项来自 ADBC 客户端 SDK／构建依赖，不在 Linux 服务端正常运行依赖图；paste 是编译期 proc-macro 的无人维护提示，不应冒充运行时 CVE。SDK 和构建链仍需后续升级，本轮未删掉 SDK 以消除扫描数字。依据为保存的 cargo tree 正常边运行图，不能代替完整构建供应链审计。

## 验证与边界

CatalogX 后端 102 项全通过、无跳过；SwanLake 148 次 Rust 测试及严格 Clippy 全通过；MCP 329 项通过、11 跳过，另有 174 次子测试通过。MCP 使用 Python 3.12.14 实测，下限 3.11 未单独跑矩阵。

Gravitino 9 个相关测试任务共 6378 次用例执行，6374 通过、4 跳过，无失败／错误。包括 common、coreUnitTest、coreH2Test、server-common、server、JDBC common/MySQL/PostgreSQL、Hive metastore common。通过 Spotless、所包含模块的编译、许可证文件检查和完整 headless 分发打包；未执行依赖外部 Docker 的上游集成测试。原生 Web UI、Trino connector 本轮排除，不代表这两者已验收。

服务只绑定本机端口，POC 保留数据卷，源库使用只读账户。这些措施缩小本地试验暴露面，不能替代修复残余依赖。尚未进行容器 OS 基础镜像扫描、完整 SAST/DAST、第三方独立渗透、客户 TLS/IdP/MFA 和全连接器生产验收。正式部署前应以目标镜像 SBOM 重新审计并关闭相关高风险项。
