import type { Dispatch, SetStateAction } from 'react';
import { Alert, Button, Card, Checkbox, Input, Space } from 'antd';
import { ErrorNotice } from '../../components/Page';
import type { MetadataManifest, MetadataOutcome } from '../../services/types';
import { DocumentView } from './DocumentView';
import { SchemaInput } from './SchemaInput';
import type { connectorTemplates } from './connectorTemplates';
import { operationTitle } from './operation-names';
import { initial, label, type SchemaNode } from './schema-utils';

interface Props {
  operation: MetadataManifest['operations'][number];
  template?: (typeof connectorTemplates)[number];
  path: Record<string, string>;
  setPath: Dispatch<SetStateAction<Record<string, string>>>;
  queryValues: Record<string, unknown>;
  setQueryValues: Dispatch<SetStateAction<Record<string, unknown>>>;
  body: unknown;
  setBody: (value: unknown) => void;
  error: Error | null;
  pending: boolean;
  owner: boolean;
  outcome?: MetadataOutcome;
  onRun: () => void;
  onPreflight?: () => void;
}

export function CatalogOperationCard({
  operation,
  template,
  path,
  setPath,
  queryValues,
  setQueryValues,
  body,
  setBody,
  error,
  pending,
  owner,
  outcome,
  onRun,
  onPreflight,
}: Props) {
  return (
    <div style={{ display: 'grid', gap: 16 }}>
      <Card title={operationTitle(operation.id)}>
        {template && operation.id === 'createCatalog' && (
          <Alert
            type="info"
            showIcon
            title={template.name + ' · 目录配置'}
            description={template.description}
            style={{ marginBottom: 12 }}
          />
        )}
        {!operation.readOnly && (
          <Alert
            type="warning"
            showIcon
            title="此操作会变更来源系统，请确认目标对象与连接范围。"
            style={{ marginBottom: 16 }}
          />
        )}
        <Space direction="vertical" style={{ width: '100%' }}>
          {operation.parameters
            .filter((item) => item.location === 'path')
            .map((parameter) => (
              <div key={parameter.name}>
                <label style={{ display: 'block', marginBottom: 6 }}>
                  {label(parameter.name)} *
                </label>
                <Input
                  aria-label={label(parameter.name)}
                  value={path[parameter.name] ?? ''}
                  onChange={(event) =>
                    setPath((old) => ({ ...old, [parameter.name]: event.target.value }))
                  }
                />
              </div>
            ))}
          {operation.parameters
            .filter((item) => item.location === 'query')
            .map((parameter) => (
              <div key={parameter.name}>
                <Checkbox
                  checked={parameter.name in queryValues}
                  onChange={(event) =>
                    setQueryValues((old) => {
                      const next = { ...old };
                      if (event.target.checked)
                        next[parameter.name] = initial(parameter.schema as SchemaNode);
                      else delete next[parameter.name];
                      return next;
                    })
                  }
                >
                  {label(parameter.name)}
                  {parameter.required && ' *'}
                </Checkbox>
                {parameter.name in queryValues && (
                  <SchemaInput
                    schema={parameter.schema as SchemaNode}
                    name={parameter.name}
                    value={queryValues[parameter.name]}
                    onChange={(value) =>
                      setQueryValues((old) => ({ ...old, [parameter.name]: value }))
                    }
                  />
                )}
              </div>
            ))}
          {Object.keys(operation.bodySchema).length > 0 && (
            <SchemaInput
              key={operation.id}
              schema={operation.bodySchema as SchemaNode}
              value={body}
              onChange={setBody}
            />
          )}
          <ErrorNotice error={error} />
          <Space wrap>
            <Button
              type="primary"
              disabled={!owner || !operation.available}
              loading={pending}
              onClick={onRun}
            >
              {operation.readOnly ? '读取对象' : '提交变更'}
            </Button>
            {onPreflight && (
              <Button disabled={!owner || pending} onClick={onPreflight}>
                测试目录配置
              </Button>
            )}
          </Space>
          {!owner && <span>需要当前工作空间所有者权限</span>}
        </Space>
      </Card>
      {outcome && (
        <Card title={operationTitle(outcome.operationId)}>
          <DocumentView value={outcome.response.document} />
        </Card>
      )}
    </div>
  );
}
