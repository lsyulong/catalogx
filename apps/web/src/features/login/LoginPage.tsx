import { OidcEntry } from './OidcEntry';
import { Alert, Button, Form, Input } from 'antd';
import { useState } from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { Brand, DataPlatformGraphic } from '../branding/Brand';
import styles from '../../styles/console.module.css';

export default function LoginPage() {
  const auth = useAuth();
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  if (auth.authenticated && auth.session) return <Navigate to="/" replace />;
  async function login(values: { username: string; password: string }) {
    setError('');
    setPending(true);
    try {
      await auth.login(values.username, values.password);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '登录失败');
    } finally {
      setPending(false);
    }
  }
  return (
    <div className={styles.login}>
      <div className={styles.loginStory}>
        <div className={styles.loginBrand}>
          <Brand />
        </div>
        <div className={styles.loginStoryContent}>
          <h2>
            查找数据资产，
            <br />用 SQL 回答问题。
          </h2>
          <p>浏览来源目录、查看字段与血缘，并运行分析查询。</p>
          <div className={styles.loginArtwork}>
            <DataPlatformGraphic />
          </div>
        </div>
        <small>CatalogX · 数据工作空间</small>
      </div>
      <div className={styles.loginPanel}>
        <div className={styles.loginCard}>
          <div className={styles.loginMobileBrand}>
            <Brand />
          </div>
          <h1>登录 CatalogX</h1>
          <p>使用平台账号进入工作空间。</p>
          {error && <Alert title={error} type="error" showIcon style={{ marginBottom: 24 }} />}
          <Form
            layout="vertical"
            requiredMark={false}
            onFinish={(values: { username: string; password: string }) => void login(values)}
          >
            <Form.Item
              name="username"
              label="用户名"
              rules={[{ required: true, message: '请输入用户名' }]}
            >
              <Input size="large" autoComplete="username" maxLength={64} placeholder="输入用户名" />
            </Form.Item>
            <Form.Item
              name="password"
              label="密码"
              rules={[{ required: true, message: '请输入密码' }]}
            >
              <Input.Password
                size="large"
                autoComplete="current-password"
                maxLength={128}
                placeholder="输入密码"
              />
            </Form.Item>
            <Button type="primary" htmlType="submit" size="large" block loading={pending}>
              登录工作空间
            </Button>
          </Form>
          <OidcEntry />
          <small>开通账号或重置密码，请联系平台管理员。</small>
        </div>
      </div>
    </div>
  );
}
