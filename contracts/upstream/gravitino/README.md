# Gravitino 上游契约

当前契约固定到本地 Gravitino dev 对应的提交 [f3fe94d14](https://github.com/lsyulong/gravitino/tree/f3fe94d14c400f99683478638a7df3bd44324221/docs/open-api)，上游自报版本为 `2.0.0-SNAPSHOT`，不是已发布的 2.0 版本。`2.0.0-dev-f3fe94d14/` 从该提交的 Git 对象提取 YAML 引用闭包和 LICENSE、NOTICE，未复制未提交修改。构建不依赖兄弟目录存在。

历史 [v1.2.0 契约](https://github.com/apache/gravitino/tree/v1.2.0/docs/open-api) 保留在 `1.2.0/` 供升级差异核对。

`checksums.sha256` 记录这些上游文件的 SHA-256。生成器只读取本地契约，不在构建时访问外部地址。根文档摘要也写入管理能力清单。升级时应单独审查上游版本、请求/响应差异及适配测试，再重新生成清单。

```powershell
npm --prefix apps/web ci
node tools/generate-gravitino.mjs
node tools/generate-gravitino.mjs --check
```

产物为 `plugins/catalogx-gravitino-solon-plugin/src/main/resources/gravitino-operations.json`：157 个操作、155 个可调用管理操作、2 个仅服务端使用的密钥/凭据操作。新增数据域、语义模型、视图、批量管理、服务健康等类别；旧版已移除的策略关联操作不再展示。插件分发包包含当前快照的 LICENSE、NOTICE。

此清单覆盖主目录服务 REST 契约，不包含独立部署的 Iceberg/Lance REST、维护服务或 IdP API。操作入口存在不代表所有连接器实现均支持它；本轮真实联调范围是 MySQL、PostgreSQL，未把 Hive、Kafka、模型服务或 Spark 作业标为已验收。
