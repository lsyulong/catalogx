export const connectorTemplates = [
  {
    id: 'postgresql',
    name: 'PostgreSQL',
    provider: 'jdbc-postgresql',
    description: '读取数据库、Schema、表与字段。可用受控连接创建 SQL 执行配置。',
    properties: { 'jdbc-uri': '', 'jdbc-user': '', 'jdbc-password': '' },
  },
  {
    id: 'mysql',
    name: 'MySQL',
    provider: 'jdbc-mysql',
    description: '读取库、表与字段。创建 SQL 执行配置时需要指定 MySQL 数据库。',
    properties: { 'jdbc-uri': '', 'jdbc-user': '', 'jdbc-password': '' },
  },
  {
    id: 'iceberg',
    name: 'Iceberg',
    provider: 'lakehouse-iceberg',
    description: '接入 Iceberg REST 目录。表可登记为资产，查询取决于执行端配置。',
    properties: { 'catalog-backend': 'rest', uri: '', warehouse: '' },
  },
  {
    id: 'paimon',
    name: 'Paimon',
    provider: 'lakehouse-paimon',
    description: '通过 Gravitino 接入现有 Paimon REST 服务，浏览目录和表结构。',
    properties: {
      'catalog-backend': 'rest',
      uri: '',
      warehouse: '',
      'token-provider': 'bear',
      token: '',
    },
  },
];
