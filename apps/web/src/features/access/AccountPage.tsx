import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, App, Button, Descriptions, Form, Input, Popconfirm, Space, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { api } from '../../services/api';
import type { PublicUser } from '../../services/types';
import styles from '../../styles/console.module.css';
import { ErrorNotice, Page, Panel } from '../../components/Page';

export default function AccountPage() {
  const auth = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const [passwordForm] = Form.useForm();
  const profile = useQuery({
    queryKey: ['profile', auth.session?.user.id],
    queryFn: ({ signal }) => api<PublicUser>('/auth/profile', { signal }),
  });
  const rename = useMutation({
    mutationFn: ({ displayName }: { displayName: string }) =>
      api<PublicUser>('/auth/profile', {
        method: 'PUT',
        body: { displayName, version: profile.data?.version },
      }),
    onSuccess: (value) => {
      client.setQueryData(['profile', auth.session?.user.id], value);
      void auth.refreshSession();
      void client.invalidateQueries({ queryKey: ['users'] });
      void message.success('显示名称已更新');
    },
  });
  function signedOut() {
    passwordForm.resetFields();
    auth.clearSession();
    void message.success('安全设置已更新，请重新登录');
  }
  const password = useMutation({
    gcTime: 0,
    mutationFn: (body: { currentPassword: string; newPassword: string }) =>
      api('/auth/password', { method: 'POST', body }),
    onSuccess: signedOut,
  });
  const revoke = useMutation({
    mutationFn: () =>
      api('/auth/revoke', { method: 'POST', body: { version: profile.data?.version } }),
    onSuccess: signedOut,
  });
  const required = Boolean(auth.session?.mustChangePassword);
  return (
    <Page title="账号安全" subtitle="更新个人资料、修改密码或退出所有设备。">
      {required && (
        <Alert
          type="warning"
          showIcon
          title="请先修改初始或重置密码"
          description="完成改密并重新登录后，即可进入工作空间。"
          style={{ marginBottom: 20 }}
        />
      )}
      <ErrorNotice error={profile.error} />
      <div className={styles.settingsGrid}>
        <div className={styles.stack}>
          <Panel title="个人资料">
            {profile.isLoading && <p role="status">正在加载个人资料…</p>}
            {profile.data && (
              <>
                <Descriptions
                  column={1}
                  items={[
                    { key: 'username', label: '用户名', children: profile.data.username },
                    {
                      key: 'role',
                      label: '平台角色',
                      children: <Tag>{profile.data.administrator ? '平台管理员' : '普通账号'}</Tag>,
                    },
                  ]}
                />
                <ErrorNotice error={rename.error} />
                <Form
                  key={profile.data.version}
                  layout="vertical"
                  initialValues={{ displayName: profile.data.displayName }}
                  onFinish={(value) => rename.mutate(value)}
                  style={{ maxWidth: 480 }}
                >
                  <Form.Item
                    name="displayName"
                    label="显示名称"
                    rules={[{ required: true, max: 80, whitespace: true }]}
                  >
                    <Input disabled={required} />
                  </Form.Item>
                  <Button
                    htmlType="submit"
                    type="primary"
                    disabled={required}
                    loading={rename.isPending}
                  >
                    保存个人资料
                  </Button>
                </Form>
              </>
            )}
          </Panel>
          <Panel title="登录会话" description="撤销当前账号在所有设备上的登录。">
            <ErrorNotice error={revoke.error} />
            <p>
              撤销后，包括当前页面在内的所有会话都需重新登录。查询和扫描会收到取消请求；停止时间由执行引擎决定。
            </p>
            <Space>
              <Popconfirm
                title="撤销本人的全部登录会话？"
                description="当前页面也将退出。"
                okText="撤销并退出"
                onConfirm={() => revoke.mutateAsync().catch(() => undefined)}
              >
                <Button danger disabled={!profile.data} loading={revoke.isPending}>
                  撤销全部会话
                </Button>
              </Popconfirm>
            </Space>
          </Panel>
        </div>
        <div>
          {' '}
          {profile.data?.authenticationType === 'OIDC' ? (
            <Alert type="info" title="密码及 MFA 由企业身份源管理" style={{ marginBottom: 20 }} />
          ) : (
            <Panel title="修改密码">
              <p>修改后所有登录会话失效，需重新登录。正在执行的查询和扫描会收到取消请求。</p>
              <ErrorNotice error={password.error} />
              <Form
                form={passwordForm}
                layout="vertical"
                onFinish={(value) =>
                  password.mutate({
                    currentPassword: value.currentPassword,
                    newPassword: value.newPassword,
                  })
                }
                style={{ maxWidth: 480 }}
              >
                <Form.Item
                  name="currentPassword"
                  label="当前密码"
                  rules={[{ required: true, max: 128 }]}
                >
                  <Input.Password autoComplete="current-password" />
                </Form.Item>
                <Form.Item
                  name="newPassword"
                  label="新密码"
                  rules={[
                    { required: true, min: 12, max: 128, message: '请输入 12–128 字符的新密码' },
                  ]}
                >
                  <Input.Password autoComplete="new-password" />
                </Form.Item>
                <Form.Item
                  name="confirmPassword"
                  label="确认新密码"
                  dependencies={['newPassword']}
                  rules={[
                    { required: true },
                    ({ getFieldValue }) => ({
                      validator: (_, value) =>
                        value === getFieldValue('newPassword')
                          ? Promise.resolve()
                          : Promise.reject(new Error('两次新密码不一致')),
                    }),
                  ]}
                >
                  <Input.Password autoComplete="new-password" />
                </Form.Item>
                <Button htmlType="submit" type="primary" loading={password.isPending}>
                  修改密码并重新登录
                </Button>
              </Form>
            </Panel>
          )}
        </div>
      </div>
    </Page>
  );
}
