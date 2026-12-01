import { useState } from 'react';
import { AutoComplete, Button, Checkbox, Input, InputNumber, Select, Space } from 'antd';
import { entries, initial, jsonDraft, label } from './schema-utils';
import type { SchemaNode } from './schema-utils';
import styles from '../../styles/console.module.css';

interface Props {
  schema: SchemaNode;
  value: unknown;
  onChange: (value: unknown) => void;
  name?: string;
  depth?: number;
}
function JsonInput({ value, onChange }: Pick<Props, 'value' | 'onChange'>) {
  const raw =
    value && typeof value === 'object' && jsonDraft in value
      ? String(value[jsonDraft])
      : JSON.stringify(value ?? {}, null, 2);
  let valid = true;
  try {
    JSON.parse(raw);
  } catch {
    valid = false;
  }
  return (
    <>
      <Input.TextArea
        aria-label="结构化配置"
        rows={5}
        value={raw}
        status={valid ? undefined : 'error'}
        onChange={(event) => onChange({ [jsonDraft]: event.target.value })}
        style={{ fontFamily: 'Consolas, monospace' }}
      />
      {!valid && <small style={{ color: '#c23b3b' }}>请输入有效 JSON，修正后才能提交。</small>}
    </>
  );
}
export function SchemaInput({ schema, value, onChange, name = '', depth = 0 }: Props) {
  const variants = schema.oneOf ?? schema.anyOf;
  const [variant, setVariant] = useState(() =>
    Math.max(
      0,
      variants?.findIndex((branch) =>
        Object.entries(branch.properties ?? {}).some(
          ([key, child]) => child.enum?.length === 1 && entries(value)[key] === child.enum[0],
        ),
      ) ?? 0,
    ),
  );
  if (depth > 10) return <JsonInput value={value} onChange={onChange} />;
  const detected =
    variants?.findIndex((branch) =>
      Object.entries(branch.properties ?? {}).some(
        ([key, child]) => child.enum?.length === 1 && entries(value)[key] === child.enum[0],
      ),
    ) ?? -1;
  const selected = detected >= 0 ? detected : Math.min(variant, (variants?.length ?? 1) - 1);
  if (variants?.length)
    return (
      <div>
        <Select
          aria-label="配置类型"
          value={selected}
          style={{ width: '100%', marginBottom: 10 }}
          options={variants.map((branch, index) => ({
            value: index,
            label: branch.title ?? String(branch.enum?.[0] ?? `配置 ${index + 1}`),
          }))}
          onChange={(index) => {
            setVariant(index);
            onChange(initial(variants[index]));
          }}
        />
        <SchemaInput
          key={selected}
          schema={variants[selected] ?? variants[0]}
          value={value}
          onChange={onChange}
          name={name}
          depth={depth + 1}
        />
      </div>
    );
  if (schema['x-suggestions'])
    return (
      <AutoComplete
        aria-label={label(name)}
        options={schema['x-suggestions'].map((option) => ({ value: option }))}
        placeholder="输入部署中可用的连接器标识"
        value={typeof value === 'string' ? value : ''}
        onChange={onChange}
        style={{ width: '100%' }}
      />
    );
  if (schema.enum)
    return (
      <Select
        aria-label={label(name)}
        value={schema.enum.findIndex((item) => item === value)}
        style={{ width: '100%' }}
        options={schema.enum.map((item, index) => ({ label: String(item), value: index }))}
        onChange={(index) => onChange(schema.enum![index])}
      />
    );
  const type = schema.type ?? (schema.properties ? 'object' : '');
  if (type === 'object' && schema.properties) {
    const object = entries(value);
    return (
      <div style={{ borderLeft: '2px solid #e8edf5', paddingLeft: 12 }}>
        {Object.entries(schema.properties).map(([key, child]) => {
          const required = schema.required?.includes(key) || child.enum?.length === 1;
          const included = Object.prototype.hasOwnProperty.call(object, key);
          return (
            <div key={key} style={{ marginBottom: 14 }}>
              <div style={{ marginBottom: 6 }} title={child.description}>
                {required ? (
                  <strong>
                    {label(key)} <span style={{ color: '#c23b3b' }}>*</span>
                  </strong>
                ) : (
                  <Checkbox
                    checked={included}
                    onChange={(event) => {
                      const next = { ...object };
                      if (event.target.checked) next[key] = initial(child);
                      else delete next[key];
                      onChange(next);
                    }}
                  >
                    {label(key)}
                  </Checkbox>
                )}
              </div>
              {(required || included) && (
                <SchemaInput
                  schema={child}
                  value={object[key]}
                  onChange={(next) => onChange({ ...object, [key]: next })}
                  name={key}
                  depth={depth + 1}
                />
              )}
            </div>
          );
        })}
      </div>
    );
  }
  if (type === 'object' && schema.additionalProperties) {
    const object = entries(value);
    const child =
      typeof schema.additionalProperties === 'object'
        ? schema.additionalProperties
        : { type: 'string' };
    return (
      <Space direction="vertical" style={{ width: '100%' }}>
        {Object.entries(object).map(([key, item], index) => (
          <div key={index} className={styles.propertyGrid}>
            <Input
              aria-label="属性名"
              value={key}
              onChange={(event) => {
                const next = { ...object };
                delete next[key];
                next[event.target.value] = item;
                onChange(next);
              }}
            />
            <SchemaInput
              schema={child}
              name={key}
              value={item}
              onChange={(next) => onChange({ ...object, [key]: next })}
              depth={depth + 1}
            />
            <Button
              danger
              onClick={() => {
                const next = { ...object };
                delete next[key];
                onChange(next);
              }}
            >
              移除
            </Button>
          </div>
        ))}
        <Button
          onClick={() => {
            let key = 'property';
            let index = 1;
            while (key in object) key = `property${index++}`;
            onChange({ ...object, [key]: initial(child) });
          }}
        >
          添加属性
        </Button>
      </Space>
    );
  }
  if (type === 'array') {
    const items = Array.isArray(value) ? value : [];
    return (
      <Space direction="vertical" style={{ width: '100%' }}>
        {items.map((item, index) => (
          <div key={index} style={{ border: '1px solid #e4eaf3', borderRadius: 6, padding: 10 }}>
            <Button
              size="small"
              danger
              style={{ marginBottom: 8 }}
              onClick={() => onChange(items.filter((_, position) => position !== index))}
            >
              移除第 {index + 1} 项
            </Button>
            <SchemaInput
              schema={schema.items ?? {}}
              value={item}
              name={name}
              onChange={(next) =>
                onChange(items.map((old, position) => (position === index ? next : old)))
              }
              depth={depth + 1}
            />
          </div>
        ))}
        <Button
          disabled={items.length >= Math.min(schema.maxItems ?? 200, 200)}
          onClick={() => onChange([...items, initial(schema.items ?? {})])}
        >
          添加一项
        </Button>
      </Space>
    );
  }
  if (type === 'boolean')
    return (
      <Checkbox checked={Boolean(value)} onChange={(event) => onChange(event.target.checked)}>
        启用
      </Checkbox>
    );
  if (type === 'integer' && schema.format === 'int64')
    return (
      <InputNumber<string>
        aria-label={label(name)}
        stringMode
        precision={0}
        value={String(value ?? '0')}
        style={{ width: '100%' }}
        onChange={onChange}
      />
    );
  if (type === 'integer' || type === 'number')
    return (
      <InputNumber
        aria-label={label(name)}
        style={{ width: '100%' }}
        value={value as number}
        min={schema.minimum}
        max={schema.maximum}
        precision={type === 'integer' ? 0 : undefined}
        onChange={onChange}
      />
    );
  if (type === 'string')
    return name !== 'token-provider' &&
      /password|secret|token|authorization|private.?key|access.?key/i.test(name) ? (
      <Input.Password
        aria-label={label(name)}
        autoComplete="new-password"
        value={String(value ?? '')}
        onChange={(event) => onChange(event.target.value)}
      />
    ) : (
      <Input
        aria-label={label(name)}
        value={String(value ?? '')}
        onChange={(event) => onChange(event.target.value)}
      />
    );
  return <JsonInput value={value} onChange={onChange} />;
}
