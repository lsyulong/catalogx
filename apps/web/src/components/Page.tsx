import { Alert, Empty, Spin, Tag } from 'antd';
import { useId, type ReactNode } from 'react';
import { useAuth } from '../app/auth';
import styles from '../styles/console.module.css';

export const roles = { OWNER: '所有者', EDITOR: '编辑者', VIEWER: '只读成员' };
export const kinds: Record<string, string> = {
  TABLE: '数据表',
  VIEW: '视图',
  FILESET: '文件集',
  TOPIC: '消息主题',
  MODEL: '模型',
  FUNCTION: '函数',
};
export const executionStates: Record<string, string> = {
  DRAFT: '待配置',
  APPLYING: '验证中',
  READY: '可用',
  REVOKED: '已撤销',
  QUEUED: '排队中',
  RUNNING: '执行中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消',
  INTERRUPTED: '已中断',
  EXPIRED: '已过期',
};
export function Page({
  title,
  subtitle,
  actions,
  children,
  embedded = false,
}: {
  title: string;
  subtitle: string;
  actions?: ReactNode;
  children: ReactNode;
  embedded?: boolean;
}) {
  const Heading = embedded ? 'h2' : 'h1';
  return (
    <section className={embedded ? styles.embeddedPage : styles.page}>
      <div className={styles.pageHeader}>
        <div>
          <Heading>{title}</Heading>
          <p>{subtitle}</p>
        </div>
        {actions && <div className={styles.actions}>{actions}</div>}
      </div>
      <div className={styles.pageBody}>{children}</div>
    </section>
  );
}
export function Panel({
  title,
  description,
  actions,
  children,
  flush = false,
  level = 2,
}: {
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  children: ReactNode;
  flush?: boolean;
  level?: 2 | 3;
}) {
  const id = useId();
  const Heading = level === 3 ? 'h3' : 'h2';
  return (
    <section className={styles.panel} aria-labelledby={id}>
      <header className={styles.panelHeader}>
        <div>
          <Heading id={id}>{title}</Heading>
          {description && <p>{description}</p>}
        </div>
        {actions && <div className={styles.actions}>{actions}</div>}
      </header>
      <div className={`${styles.panelBody} ${flush ? styles.panelFlush : ''}`}>{children}</div>
    </section>
  );
}
export function ErrorNotice({ error }: { error: Error | null }) {
  return error ? (
    <Alert type="error" showIcon title={error.message} style={{ marginBottom: 20 }} />
  ) : null;
}
export function WorkspaceRequired({ children }: { children: ReactNode }) {
  const { workspace } = useAuth();
  return workspace ? children : <Empty description="你还没有加入工作空间，请联系平台管理员" />;
}
export function Loading() {
  return (
    <div className={styles.loading}>
      <Spin description="正在加载" />
    </div>
  );
}
export function KindTag({ kind }: { kind: string }) {
  return (
    <Tag color={kind === 'TABLE' ? 'blue' : kind === 'MODEL' ? 'purple' : 'default'}>
      {kinds[kind] ?? kind}
    </Tag>
  );
}
export function date(value: string) {
  return new Date(value).toLocaleString('zh-CN', { hour12: false });
}
