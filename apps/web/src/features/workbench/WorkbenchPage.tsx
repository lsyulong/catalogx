import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Empty } from 'antd';
import { Link } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import {
  date,
  ErrorNotice,
  KindTag,
  Page,
  Panel,
  roles,
  WorkspaceRequired,
} from '../../components/Page';
import { DataPlatformGraphic } from '../branding/Brand';
import { Icon } from '../../components/Icon';
import { assetsQuery } from '../assets/queries';
import { auditQuery } from '../audit/queries';
import styles from '../../styles/console.module.css';

export default function WorkbenchPage() {
  const auth = useAuth();
  const client = useQueryClient();
  const canWrite = auth.workspace?.role !== 'VIEWER';
  const assets = useQuery(assetsQuery(auth.workspace?.id, '', 1, 5));
  const audit = useQuery(auditQuery(auth.workspace?.id, 1, 5, canWrite));
  return (
    <Page
      title="工作台"
      subtitle="查看最近更新的资产、空间动态和你的访问角色。"
      actions={
        <Button
          icon={<Icon name="refresh" size={17} />}
          onClick={() => {
            void client.invalidateQueries({ queryKey: ['assets', auth.workspace?.id] });
            void client.invalidateQueries({ queryKey: ['audit', auth.workspace?.id] });
          }}
        >
          刷新概览
        </Button>
      }
    >
      <WorkspaceRequired>
        <section className={styles.workbenchHub} aria-label="目录与分析概览">
          <div className={styles.hubVisual}>
            <div className={styles.hubHeading}>
              <h2>从数据源到 SQL 分析</h2>
            </div>
            <DataPlatformGraphic />
          </div>
          <div className={styles.hubContext}>
            <span className={styles.hubCaption}>
              <Icon name="assets" size={16} />
              当前工作空间
            </span>
            <h2>{auth.workspace?.name}</h2>
            <dl className={styles.hubMetrics}>
              <div>
                <dt>已登记资产</dt>
                <dd>{assets.data?.total ?? '—'} 项</dd>
              </div>
              <div>
                <dt>当前空间角色</dt>
                <dd>{auth.workspace ? roles[auth.workspace.role] : '—'}</dd>
              </div>
              <div>
                <dt>我的工作空间</dt>
                <dd>{auth.session?.workspaces.length ?? 0} 个</dd>
              </div>
              <div>
                <dt>访问范围</dt>
                <dd>当前空间</dd>
              </div>
            </dl>
            <div className={styles.actions}>
              {auth.session?.user.administrator && auth.workspace?.role === 'OWNER' ? (
                <Link to="/sql">打开 SQL 查询</Link>
              ) : (
                <Link to="/assets">浏览资产</Link>
              )}
            </div>
          </div>
        </section>
        <div className={styles.dashboardGrid}>
          <Panel title="近期资产" actions={<Link to="/assets">查看全部资产</Link>} flush>
            <ErrorNotice error={assets.error} />
            {assets.isLoading ? (
              <p className={styles.muted}>正在加载资产…</p>
            ) : assets.data?.items.length ? (
              <div>
                {assets.data.items.map((asset) => (
                  <Link
                    to={`/assets?search=${encodeURIComponent(asset.qualifiedName)}`}
                    className={styles.assetRow}
                    key={asset.id}
                  >
                    <span className={styles.assetIcon}>
                      <Icon name="assets" />
                    </span>
                    <div>
                      <strong>{asset.name}</strong>
                      <small>{asset.qualifiedName}</small>
                    </div>
                    <KindTag kind={asset.kind} />
                    <span className={styles.muted}>{date(asset.updatedAt).split(' ')[0]}</span>
                  </Link>
                ))}
              </div>
            ) : (
              <div className={styles.emptyPanel}>
                <Empty description="当前空间还没有资产" />
                <p>前往资产目录登记资产，或在接入数据中添加来源资产。</p>
              </div>
            )}
          </Panel>
          <Panel
            title="工作空间动态"
            actions={canWrite && <Link to="/audit">查看操作记录</Link>}
            flush
          >
            <ErrorNotice error={audit.error} />
            {!canWrite ? (
              <div className={styles.emptyPanel}>
                <p>编辑者和所有者可以查看变更审计。</p>
              </div>
            ) : audit.data?.items.length ? (
              <div className={styles.activity}>
                {audit.data.items.map((event) => (
                  <div key={event.id}>
                    <span className={styles.activityDot} />
                    <strong>{event.summary}</strong>
                    <small>
                      {event.actorName} · {date(event.occurredAt)}
                    </small>
                  </div>
                ))}
              </div>
            ) : (
              <div className={styles.emptyPanel}>
                <Empty description="暂无操作记录" />
              </div>
            )}
          </Panel>
        </div>
      </WorkspaceRequired>
    </Page>
  );
}
