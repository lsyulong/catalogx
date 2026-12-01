# Flink SQL 批作业列级血缘

该执行器在 Flink 2.1.1 环境内读取已解析的 SQL 计划，根据输出列的位置和 Calcite 的列来源信息生成 OpenLineage 事件。Flink 作业成功后，执行器把事件文件提交给 CatalogX。列映射显示在已登记资产的血缘中。

目前支持单条批处理 `INSERT INTO ... SELECT ...`。每个前置 SQL 文件只包含一条 `CREATE CATALOG`、`CREATE DATABASE`、`CREATE TABLE`、`CREATE VIEW`、`USE CATALOG` 或 `USE` 语句。Flink 将表和列名称解析到目录对象。已识别表且列来源不完整时，事件只包含表级关系。列级映射表示输出值依赖，行筛选及分组影响属于数据集级依赖。没有可解析输入表的语句和覆盖写入会在提交前被拒绝。

## 部署与运行

构建镜像。

```powershell
docker build -t catalogx-flink-column-lineage:2.1.1 tools/flink-lineage
```

为 CatalogX 配置专用采集身份及目标工作空间，并登记参与作业的资产。资产完整名称使用 `<命名空间>.<Flink catalog>.<database>.<table>`。每条作业使用一个独立的事件文件名。

在部署方管理的私有环境文件中配置 `FLINK_LINEAGE_NAMESPACE`、`FLINK_LINEAGE_JOB`、`FLINK_LINEAGE_URL` 和 `FLINK_LINEAGE_TOKEN`。URL 指向受信任的 CatalogX `/api/v1/lineage`，使用 HTTPS。仅在隔离的开发环境中可以设置 `FLINK_LINEAGE_ALLOW_HTTP=true`。作业目录须允许容器用户写入事件文件，应由受信任的部署方管理。

```powershell
docker run --rm --network catalogx-network --env-file flink-lineage.env `
  --mount "type=bind,source=D:/flink-job,target=/job" `
  catalogx-flink-column-lineage:2.1.1 run /job/event.json /job/insert.sql /job/source.sql /job/target.sql
```

作业提交前会预留事件文件。若作业成功但提交血缘失败，保留事件文件并重新投递。相同事件的重放沿用原运行 ID。若事件文件为空，先核对 Flink 作业的执行情况，再决定是否以新的事件文件名提交作业。

```powershell
docker run --rm --network catalogx-network --env-file flink-lineage.env `
  --mount "type=bind,source=D:/flink-job,target=/job" `
  catalogx-flink-column-lineage:2.1.1 publish /job/event.json
```
