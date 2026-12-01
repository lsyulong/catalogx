import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Form, InputNumber, Modal, Select, Space } from 'antd';
import { ErrorNotice, Loading } from '../../components/Page';
import { api, ApiError } from '../../services/api';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export function ScanSettings({ workspaceId, taskId }: { workspaceId: string; taskId: string }) {
  const [open, setOpen] = useState(false);
  const settings = useQuery({
    queryKey: ['scan-settings', workspaceId, taskId],
    enabled: open,
    queryFn: async () => {
      try {
        return await api<S['ScanSettings']>(`/sync/tasks/${taskId}/scan-settings`, {
          workspace: workspaceId,
        });
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
    retry: false,
  });
  const connections = useQuery({
    queryKey: ['connections', workspaceId, 'scan'],
    enabled: open,
    queryFn: ({ signal }) =>
      api<S['ConnectionPage']>('/connections?size=100', { workspace: workspaceId, signal }),
  });
  const save = useMutation({
    mutationFn: (body: S['ScanSettingsInput']) =>
      api(`/sync/tasks/${taskId}/scan-settings`, {
        method: 'PUT',
        workspace: workspaceId,
        body: { ...body, version: settings.data?.version ?? 0 },
      }),
    onSuccess: () => {
      setOpen(false);
      void settings.refetch();
    },
  });
  return (
    <>
      <Button
        type="link"
        onClick={() => {
          save.reset();
          setOpen(true);
        }}
      >
        分批扫描配置
      </Button>
      <Modal
        title="分批扫描与检查点"
        open={open}
        onCancel={() => setOpen(false)}
        footer={null}
        destroyOnHidden
      >
        <p>
          连接的目录管理范围须与此任务一致。流式清单最多 10
          万对象；一次执行超时后可恢复已采集详情，最后重新核对完整清单。
        </p>
        <ErrorNotice error={settings.error ?? connections.error ?? save.error} />
        {settings.isLoading ? (
          <Loading />
        ) : (
          settings.isSuccess && (
            <Form
              key={settings.data?.version ?? 'new'}
              initialValues={{
                connectionId: settings.data?.connectionId,
                maxObjects: settings.data?.maxObjects ?? 10000,
                timeoutSeconds: settings.data?.timeoutSeconds ?? 600,
              }}
              layout="vertical"
              onFinish={(values) => save.mutate(values as S['ScanSettingsInput'])}
            >
              <Form.Item name="connectionId" label="目录连接" rules={[{ required: true }]}>
                <Select
                  options={connections.data?.items
                    .filter(
                      (c) =>
                        c.provider === 'gravitino' &&
                        c.enabled &&
                        c.scopeMetalake &&
                        c.scopeCatalog &&
                        c.scopeMetalake !== '*' &&
                        c.scopeCatalog !== '*',
                    )
                    .map((c) => ({ value: c.id, label: c.name }))}
                />
              </Form.Item>
              <Form.Item name="maxObjects" label="对象预算" rules={[{ required: true }]}>
                <InputNumber min={1} max={100000} />
              </Form.Item>
              <Form.Item
                name="timeoutSeconds"
                label="每次执行的秒数预算"
                rules={[{ required: true }]}
              >
                <InputNumber min={30} max={3600} />
              </Form.Item>
              <Button type="primary" htmlType="submit" loading={save.isPending}>
                保存配置
              </Button>
            </Form>
          )
        )}
      </Modal>
    </>
  );
}
export function ScanProgress({
  workspaceId,
  runId,
  state,
  onChange,
}: {
  workspaceId: string;
  runId: string;
  state: string;
  onChange: () => void;
}) {
  const progress = useQuery({
    queryKey: ['scan-progress', workspaceId, runId],
    queryFn: async () => {
      try {
        return await api<S['ScanProgress']>(`/sync/runs/${runId}/progress`, {
          workspace: workspaceId,
        });
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
    refetchInterval: state === 'SCANNING' ? 1500 : false,
    retry: false,
  });
  const resume = useMutation({
    mutationFn: () => api(`/sync/runs/${runId}/resume`, { method: 'POST', workspace: workspaceId }),
    onSuccess: onChange,
  });
  return (
    <>
      <ErrorNotice error={progress.error ?? resume.error} />
      {progress.data && (
        <Space>
          <span>
            阶段{' '}
            {(
              {
                INVENTORY: '枚举对象',
                DETAILS: '采集详情',
                VERIFY: '核对清单',
                READY: '差异就绪',
                COMPLETE: '已完成',
              } as Record<string, string>
            )[progress.data.phase] ?? progress.data.phase}{' '}
            · 清单 {progress.data.discovered} · 已采集 {progress.data.processed}
          </span>
          {['INTERRUPTED', 'FAILED'].includes(state) && (
            <Button loading={resume.isPending} onClick={() => resume.mutate()}>
              从检查点恢复
            </Button>
          )}
        </Space>
      )}
    </>
  );
}
