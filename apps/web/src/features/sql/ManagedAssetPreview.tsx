import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Modal, Select } from 'antd';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { api } from '../../services/api';
import { ErrorNotice } from '../../components/Page';
import type { components } from '../../services/generated/api';
export function ManagedAssetPreview({ assetId }: { assetId: string }) {
  const { workspace } = useAuth();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [id, setId] = useState('');
  const profiles = useQuery({
    queryKey: ['execution-profiles', workspace!.id],
    enabled: open,
    queryFn: ({ signal }) =>
      api<components['schemas']['ExecutionProfilePage']>('/execution/profiles?size=100', {
        workspace: workspace!.id,
        signal,
      }),
  });
  return (
    <>
      <Button
        onClick={() => {
          setId('');
          setOpen(true);
        }}
      >
        使用执行配置预览
      </Button>
      <Modal
        title="选择资产对应的就绪执行配置"
        open={open}
        onCancel={() => setOpen(false)}
        okButtonProps={{ disabled: !id }}
        onOk={() =>
          navigate(
            `/sql?managedAsset=${encodeURIComponent(assetId)}&profile=${encodeURIComponent(id)}`,
          )
        }
        destroyOnHidden
      >
        <p>选择与资产来源匹配的执行配置，进入 SQL 查询后确认并执行预览。</p>
        <ErrorNotice error={profiles.error} />
        <Select
          aria-label="资产执行配置"
          style={{ width: '100%' }}
          placeholder="选择就绪配置"
          value={id || undefined}
          options={profiles.data?.items
            .filter((p) => p.state === 'READY')
            .map((p) => ({ value: p.id, label: p.name }))}
          onChange={setId}
        />
      </Modal>
    </>
  );
}
