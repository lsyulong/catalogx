import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import {
  App,
  Button,
  Drawer,
  Form,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
} from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel, WorkspaceRequired } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';
type S = components['schemas'];
export default function TeamAnalyses() {
  const { workspace, session } = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const [page, setPage] = useState(1);
  const [search, setSearch] = useState('');
  const [editing, setEditing] = useState<S['TeamAnalysis'] | null>(null);
  const [versions, setVersions] = useState<S['TeamAnalysis'] | null>(null);
  const [versionPage, setVersionPage] = useState(1);
  const [form] = Form.useForm<S['AnalysisSharingInput']>();
  const query = useQuery({
    queryKey: ['team-analyses', workspace?.id, page, search],
    enabled: Boolean(workspace),
    queryFn: ({ signal }) =>
      api<S['TeamAnalysisPage']>(
        `/analyses/library?page=${page}&search=${encodeURIComponent(search)}`,
        { workspace: workspace!.id, signal },
      ),
  });
  const history = useQuery({
    queryKey: ['analysis-versions', workspace?.id, versions?.id, versionPage],
    enabled: Boolean(versions),
    queryFn: ({ signal }) =>
      api<S['TeamAnalysisPage']>(`/analyses/library/${versions!.id}/versions?page=${versionPage}`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const refresh = () => {
    void client.invalidateQueries({ queryKey: ['team-analyses', workspace?.id] });
    void client.invalidateQueries({ queryKey: ['analysis-versions', workspace?.id] });
  };
  const share = useMutation({
    mutationFn: (values: S['AnalysisSharingInput']) =>
      api(`/analyses/library/${editing!.id}/sharing`, {
        workspace: workspace!.id,
        method: 'PUT',
        body: { ...values, version: editing!.version },
      }),
    onSuccess: () => {
      setEditing(null);
      refresh();
    },
  });
  const copy = useMutation({
    mutationFn: (item: S['TeamAnalysis']) =>
      api(`/analyses/library/${item.id}/copy`, { workspace: workspace!.id, method: 'POST' }),
    onSuccess: () => {
      refresh();
      void message.success('已复制为自己的私有分析');
    },
  });
  const remove = useMutation({
    mutationFn: (item: S['TeamAnalysis']) =>
      api(`/analyses/saved/${item.id}?version=${item.version}`, {
        method: 'DELETE',
        workspace: workspace!.id,
      }),
    onSuccess: () => {
      refresh();
      void client.invalidateQueries({ queryKey: ['analysis-library', workspace!.id] });
    },
  });
  return (
    <Page title="已保存分析" subtitle="整理私有和共享 SQL，查阅版本。运行查询仍需具备执行权限。">
      <WorkspaceRequired>
        <Panel title="团队分析" flush>
          <div className={styles.toolbar}>
            <Input.Search
              aria-label="搜索分析"
              allowClear
              placeholder="搜索名称、目录或标签"
              onSearch={(value) => {
                setSearch(value);
                setPage(1);
              }}
              style={{ width: 360 }}
            />
            <span className={styles.muted}>共 {query.data?.total ?? 0} 份分析</span>
          </div>
          <ErrorNotice error={query.error ?? copy.error ?? remove.error} />
          <Table
            scroll={{ x: 1000 }}
            rowKey="id"
            dataSource={query.data?.items}
            loading={query.isLoading}
            pagination={{
              current: page,
              total: query.data?.total,
              pageSize: 20,
              onChange: setPage,
              hideOnSinglePage: true,
              showSizeChanger: false,
            }}
            columns={[
              { title: '分析', dataIndex: 'name' },
              { title: '目录', dataIndex: 'folder' },
              {
                title: '标签',
                dataIndex: 'tags',
                render: (tags: string[]) => tags.map((tag) => <Tag key={tag}>{tag}</Tag>),
              },
              {
                title: '范围',
                render: (_, item: S['TeamAnalysis']) => (
                  <Tag>{item.shared ? '空间分享' : '私有'}</Tag>
                ),
              },
              { title: '版本', dataIndex: 'version' },
              {
                title: '操作',
                render: (_, item: S['TeamAnalysis']) => (
                  <Space wrap>
                    {session?.user.administrator && workspace?.role === 'OWNER' && (
                      <Link to={`/sql?analysis=${encodeURIComponent(item.id)}`}>
                        在 SQL 查询中打开
                      </Link>
                    )}
                    <Button
                      onClick={() => {
                        setVersions(item);
                        setVersionPage(1);
                      }}
                    >
                      查看与版本
                    </Button>
                    <Button onClick={() => copy.mutate(item)}>复制到私有分析</Button>
                    {item.actorId === session?.user.id && (
                      <Popconfirm
                        title="删除这份保存的分析？"
                        onConfirm={() => remove.mutateAsync(item).catch(() => undefined)}
                      >
                        <Button danger>删除</Button>
                      </Popconfirm>
                    )}
                    {item.actorId === session?.user.id && (
                      <Button
                        onClick={() => {
                          share.reset();
                          form.resetFields();
                          form.setFieldsValue(item);
                          setEditing(item);
                        }}
                      >
                        分享与分类
                      </Button>
                    )}
                  </Space>
                ),
              },
            ]}
            expandable={{
              expandedRowRender: (item) => (
                <Typography.Paragraph
                  code
                  copyable={{ text: item.sql }}
                  style={{ whiteSpace: 'pre-wrap' }}
                >
                  {item.sql}
                </Typography.Paragraph>
              ),
            }}
          />
        </Panel>
        <Drawer
          title={versions?.name ?? '分析版本'}
          open={versions !== null}
          onClose={() => setVersions(null)}
          width={850}
          destroyOnHidden
        >
          <p>共享读者仅能看到明确分享过的版本；私有历史不会随一次分享而公开。</p>
          <ErrorNotice error={history.error} />
          <Table
            rowKey="version"
            dataSource={history.data?.items}
            pagination={{
              current: versionPage,
              total: history.data?.total,
              pageSize: 20,
              onChange: setVersionPage,
              hideOnSinglePage: true,
              showSizeChanger: false,
            }}
            columns={[
              { title: '版本', dataIndex: 'version' },
              { title: '更新时间', dataIndex: 'updatedAt' },
              {
                title: 'SQL',
                dataIndex: 'sql',
                render: (value) => (
                  <Typography.Paragraph
                    copyable={{ text: value }}
                    style={{ whiteSpace: 'pre-wrap' }}
                  >
                    {value}
                  </Typography.Paragraph>
                ),
              },
            ]}
          />
        </Drawer>
        <Modal
          title="分享与分类"
          open={editing !== null}
          onCancel={() => setEditing(null)}
          onOk={() => form.submit()}
          confirmLoading={share.isPending}
          destroyOnHidden
        >
          <ErrorNotice error={share.error} />
          <Form form={form} layout="vertical" onFinish={(values) => share.mutate(values)}>
            <Form.Item name="folder" label="分析目录">
              <Input maxLength={200} />
            </Form.Item>
            <Form.Item name="tags" label="标签">
              <Select mode="tags" />
            </Form.Item>
            <Form.Item name="shared" label="向空间成员分享 SQL" valuePropName="checked">
              <Switch />
            </Form.Item>
          </Form>
        </Modal>
      </WorkspaceRequired>
    </Page>
  );
}
