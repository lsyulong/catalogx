export interface SchemaNode {
  type?: string;
  title?: string;
  description?: string;
  format?: string;
  default?: unknown;
  enum?: unknown[];
  'x-suggestions'?: string[];
  properties?: Record<string, SchemaNode>;
  required?: string[];
  items?: SchemaNode;
  oneOf?: SchemaNode[];
  anyOf?: SchemaNode[];
  additionalProperties?: boolean | SchemaNode;
  minimum?: number;
  maximum?: number;
  minItems?: number;
  maxItems?: number;
}
export const jsonDraft = Symbol('catalogx-json-draft');
export function initial(schema: SchemaNode, depth = 0): unknown {
  if (depth > 12) return {};
  if (schema.default !== undefined) return schema.default;
  const variants = schema.oneOf ?? schema.anyOf;
  if (variants?.length) return initial(variants[0], depth + 1);
  if (schema.enum?.length) return schema.enum[0];
  if (schema.type === 'object' || schema.properties)
    return Object.fromEntries(
      Object.entries(schema.properties ?? {})
        .filter(([name, child]) => schema.required?.includes(name) || child.enum?.length === 1)
        .map(([name, child]) => [name, initial(child, depth + 1)]),
    );
  if (schema.type === 'array')
    return Array.from({ length: Math.min(schema.minItems ?? 0, 10) }, () =>
      initial(schema.items ?? {}, depth + 1),
    );
  if (schema.type === 'boolean') return false;
  if (schema.type === 'integer' && schema.format === 'int64') return String(schema.minimum ?? 0);
  if (schema.type === 'integer' || schema.type === 'number') return schema.minimum ?? 0;
  return '';
}
export function unwrap(value: unknown): unknown {
  if (value && typeof value === 'object' && jsonDraft in value)
    return JSON.parse(String(value[jsonDraft]));
  if (Array.isArray(value)) return value.map(unwrap);
  if (value && typeof value === 'object')
    return Object.fromEntries(
      Object.entries(value)
        .filter(([, child]) => child !== undefined)
        .map(([key, child]) => [key, unwrap(child)]),
    );
  return value;
}
export function entries(value: unknown): Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : {};
}
export const fieldLabels: Record<string, string> = {
  name: '名称',
  comment: '说明',
  properties: '属性',
  secretBindings: '密钥绑定',
  secretReferences: '密钥引用',
  type: '类型',
  provider: '连接器',
  columns: '列定义',
  dataType: '数据类型',
  nullable: '允许空值',
  defaultValue: '默认值',
  partitioning: '分区',
  distribution: '分布',
  sortOrders: '排序',
  storageLocation: '存储位置',
  storageLocations: '存储位置',
  updates: '变更项',
  uri: '资源 URI',
  aliases: '别名',
  tags: '标签',
  roles: '角色',
  securableObjects: '授权对象',
  privileges: '权限',
  content: '内容',
  arguments: '参数',
  parameters: '参数',
  value: '值',
  statistics: '统计项',
  metadataObjectType: '对象类型',
  metadataObjectFullName: '对象完整名称',
  metalake: 'Metalake',
  catalog: '目录',
  schema: 'Schema',
  table: '表',
  fileset: '文件集',
  topic: '主题',
  model: '模型',
  function: '函数',
  version: '版本',
  alias: '别名',
  role: '角色',
  user: '用户',
  group: '用户组',
  tag: '标签',
  policy: '策略',
  force: '强制执行',
  cascade: '级联处理',
  details: '详细信息',
  partition: '分区',
  jobId: '作业标识',
  jobTemplate: '作业模板',
  parentSchema: '父 Schema',
  '@type': '变更类型',
  newName: '新名称',
  newComment: '新说明',
  property: '属性名称',
  customCode: '扩展代码',
  className: '实现类',
  implementation: '实现配置',
  returnType: '返回类型',
  deterministic: '确定性函数',
  audit: '变更信息',
  identifiers: '对象列表',
  metalakes: 'Metalake 列表',
  catalogs: '目录列表',
  partitions: '分区列表',
  models: '模型列表',
  users: '用户列表',
  groups: '用户组列表',
  jobs: '作业列表',
  templates: '模板列表',
  createdAt: '创建时间',
  creator: '创建者',
  lastModifiedAt: '修改时间',
  lastModifier: '修改者',
  fullName: '完整名称',
  owner: '所有者',
  userType: '用户类型',
  partitionNames: '分区名称',
  fileName: '文件名称',
  size: '大小',
  offset: '起始位置',
  limit: '数量上限',
  policyType: '策略类型',
  enabled: '启用',
  indexes: '索引',
  indexType: '索引类型',
  indexName: '索引名称',
  fieldNames: '字段列表',
  functionType: '函数类型',
  language: '语言',
  ownerType: '所有者类型',
  ownerName: '所有者名称',
  timestamp: '时间',
  namespace: '命名空间',
  description: '描述',
  status: '状态',
  message: '消息',
  jobTemplateName: '作业模板名称',
  jobType: '作业类型',
  jobConf: '作业配置',
  sparkConf: 'Spark 配置',
  executable: '执行文件',
  shellScripts: '执行脚本',
  resources: '资源',
  mainClass: '主类',
  jarUri: '依赖 URI',
  fieldName: '字段名称',
  functionName: '函数名称',
  position: '位置',
  aliasesToAdd: '新增别名',
  aliasesToRemove: '移除别名',
  grant: '授权',
  revoke: '撤销',
  names: '名称列表',
  partitionsToAdd: '新增分区',
  partitionsToDrop: '删除分区',
  objectType: '对象类型',
  objectFullName: '对象完整名称',
  metadataObjects: '元数据对象',
  required: '必填',
  effect: '效果',
  permissions: '权限',
  queryCatalog: '查询目录别名',
  condition: '条件',
};
export const label = (name: string) => fieldLabels[name] ?? name;
