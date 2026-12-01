import { Avatar, Button, Result, Select } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { NavLink, Navigate, Outlet, useLocation, useRouteError } from 'react-router-dom';
import { useAuth } from './auth';
import { ErrorNotice, Loading, roles } from '../components/Page';
import { Icon } from '../components/Icon';
import { Brand } from '../features/branding/Brand';
import { WorkspaceSearch } from '../features/navigation/WorkspaceSearch';
import styles from '../styles/console.module.css';

const links = [
  { path: '/', icon: 'home', name: '工作台' },
  { path: '/assets', icon: 'assets', name: '资产目录' },
  { path: '/services', icon: 'services', name: '数据连接', admin: true },
  { path: '/discovery', icon: 'services', name: '接入数据', admin: true },
  { path: '/catalog', icon: 'assets', name: '数据源目录', admin: true },
  { path: '/governance', icon: 'audit', name: '标签与权限', admin: true },
  { path: '/operations', icon: 'services', name: '运行监控', admin: true },
  { path: '/sync', icon: 'services', name: '数据源同步', admin: true },
  { path: '/sql', icon: 'sql', name: 'SQL 查询', admin: true },
  { path: '/semantic', icon: 'sql', name: '数据问答', admin: true },
  { path: '/analyses', icon: 'sql', name: '已保存分析' },
  { path: '/members', icon: 'users', name: '成员与访问' },
  { path: '/audit', icon: 'audit', name: '审计日志' },
  { path: '/workspaces', icon: 'settings', name: '工作空间设置' },
  { path: '/account', icon: 'settings', name: '账号安全' },
  { path: '/users', icon: 'settings', name: '账号管理', admin: true },
];
const groups = [
  { name: '数据工作', icon: 'assets', paths: ['/', '/assets'] },
  { name: '接入与目录', icon: 'services', paths: ['/services', '/discovery', '/catalog', '/sync'] },
  { name: '分析与运行', icon: 'sql', paths: ['/sql', '/semantic', '/analyses', '/operations'] },
  {
    name: '管理',
    icon: 'settings',
    paths: ['/members', '/governance', '/audit', '/workspaces', '/account', '/users'],
  },
];
export function Layout() {
  const auth = useAuth();
  const location = useLocation();
  const navigation = useRef<HTMLElement>(null);
  const currentGroup = groups.find((group) => group.paths.includes(location.pathname))?.name;
  const [expanded, setExpanded] = useState(currentGroup);
  const [mobileOpen, setMobileOpen] = useState(false);
  const menuButton = useRef<HTMLButtonElement>(null);
  const sidebar = useRef<HTMLElement>(null);
  useEffect(() => setExpanded(currentGroup), [currentGroup]);
  useEffect(() => setMobileOpen(false), [location.pathname, auth.workspace?.id]);
  useEffect(() => {
    const media = window.matchMedia('(max-width: 760px)');
    const resize = () => {
      if (!media.matches) setMobileOpen(false);
    };
    media.addEventListener('change', resize);
    return () => media.removeEventListener('change', resize);
  }, []);
  useEffect(() => {
    if (!mobileOpen) return;
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    sidebar.current?.querySelector<HTMLButtonElement>('button')?.focus();
    function keydown(event: KeyboardEvent) {
      if (event.key === 'Escape') setMobileOpen(false);
      if (event.key !== 'Tab') return;
      const items = [...(sidebar.current?.querySelectorAll<HTMLElement>('a,button') ?? [])].filter(
        (node) => node.getClientRects().length > 0,
      );
      const first = items[0],
        last = items[items.length - 1];
      if (event.shiftKey && document.activeElement === first) {
        event.preventDefault();
        last?.focus();
      } else if (!event.shiftKey && document.activeElement === last) {
        event.preventDefault();
        first?.focus();
      }
    }
    window.addEventListener('keydown', keydown);
    return () => {
      document.body.style.overflow = previousOverflow;
      window.removeEventListener('keydown', keydown);
      menuButton.current?.focus();
    };
  }, [mobileOpen]);
  useEffect(() => {
    const nav = navigation.current;
    const active = nav?.querySelector('[aria-current="page"]');
    if (!nav || !active) return;
    const bounds = nav.getBoundingClientRect();
    const item = active.getBoundingClientRect();
    if (item.top < bounds.top) nav.scrollTop += item.top - bounds.top;
    else if (item.bottom > bounds.bottom) nav.scrollTop += item.bottom - bounds.bottom;
  }, [location.pathname, auth.session?.user.id, expanded]);
  if (!auth.authenticated) return <Navigate to="/login" replace />;
  if (auth.loading) return <Loading />;
  if (auth.error)
    return (
      <div className={styles.page}>
        <ErrorNotice error={auth.error} />
        <Button onClick={() => void auth.refreshSession()}>重试</Button>
      </div>
    );
  if (!auth.session) return <Navigate to="/login" replace />;
  if (auth.session.mustChangePassword && location.pathname !== '/account')
    return <Navigate to="/account" replace />;
  const title = links.find((l) => l.path === location.pathname)?.name ?? '数据工作空间';
  return (
    <div className={styles.shell}>
      <a href="#main-content" className={styles.skipLink}>
        跳到主要内容
      </a>
      {mobileOpen && (
        <button
          className={styles.mobileBackdrop}
          aria-label="关闭导航"
          onClick={() => setMobileOpen(false)}
        />
      )}
      <aside
        id="workspace-navigation"
        ref={sidebar}
        className={`${styles.sidebar} ${mobileOpen ? styles.sidebarOpen : ''}`}
        aria-label="工作空间导航"
        role={mobileOpen ? 'dialog' : undefined}
        aria-modal={mobileOpen || undefined}
      >
        <Button
          type="text"
          className={styles.mobileClose}
          icon={<Icon name="close" />}
          aria-label="关闭导航菜单"
          onClick={() => setMobileOpen(false)}
        />
        <NavLink
          to="/"
          className={styles.brand}
          aria-label="CatalogX 工作台"
          onClick={() => setMobileOpen(false)}
        >
          <Brand />
        </NavLink>
        <div className={styles.workspaceBox}>
          <span className={styles.workspaceIcon}>{auth.workspace?.name.slice(0, 1) ?? 'C'}</span>
          <div>
            <strong>{auth.workspace?.name ?? '尚无工作空间'}</strong>
            <small>{auth.workspace ? roles[auth.workspace.role] : '等待加入'}</small>
          </div>
        </div>
        <nav ref={navigation} aria-label="主导航" className={styles.sidebarNav}>
          {groups.map((group) => {
            const items = links.filter(
              (link) =>
                group.paths.includes(link.path) &&
                (!link.admin || auth.session?.user.administrator),
            );
            if (!items.length) return null;
            return (
              <div className={styles.navSection} key={group.name}>
                <button
                  className={styles.navSectionToggle}
                  title={group.name}
                  aria-label={group.name}
                  aria-expanded={expanded === group.name}
                  aria-controls={`nav-${group.name}`}
                  onClick={() => setExpanded(expanded === group.name ? undefined : group.name)}
                >
                  <Icon name={group.icon} />
                  <span>{group.name}</span>
                  <span className={styles.navChevron}>
                    <Icon name="down" size={14} />
                  </span>
                </button>
                <div id={`nav-${group.name}`} hidden={expanded !== group.name}>
                  {items.map((link) => (
                    <NavLink
                      key={link.path}
                      to={link.path}
                      onClick={() => setMobileOpen(false)}
                      end={link.path === '/'}
                      title={link.name}
                      className={({ isActive }) =>
                        `${styles.navItem} ${isActive ? styles.navActive : ''}`
                      }
                    >
                      <Icon name={link.icon} />
                      <span>{link.name}</span>
                    </NavLink>
                  ))}
                </div>
              </div>
            );
          })}
        </nav>
        <footer className={styles.sidebarFooter}>数据工作空间</footer>
      </aside>
      <div className={styles.content} inert={mobileOpen}>
        <header className={styles.topbar}>
          <Button
            ref={menuButton}
            type="text"
            className={styles.menuButton}
            icon={<Icon name="menu" />}
            aria-label="展开导航菜单"
            aria-expanded={mobileOpen}
            aria-controls="workspace-navigation"
            onClick={() => setMobileOpen(true)}
          />
          <div className={styles.breadcrumb}>
            <Icon name="assets" size={17} />
            <span>{auth.workspace?.name ?? '工作空间'}</span>
            <span>/</span>
            <strong>{title}</strong>
          </div>
          <div className={styles.topbarActions}>
            <WorkspaceSearch
              key={`${auth.session.user.id}:${auth.workspace?.id}`}
              disabled={mobileOpen}
            />
            <Select
              aria-label="切换工作空间"
              showSearch={{ optionFilterProp: 'label' }}
              value={auth.workspace?.id}
              style={{ width: 170 }}
              options={auth.session.workspaces.map((w) => ({ label: w.name, value: w.id }))}
              onChange={auth.chooseWorkspace}
              placeholder="选择工作空间"
            />
            <Avatar style={{ background: '#eaf0ff', color: '#2445a8' }}>
              {auth.session.user.displayName.slice(0, 1)}
            </Avatar>
            <span className={styles.userName}>{auth.session.user.displayName}</span>
            <Button type="text" onClick={() => void auth.logout().catch(() => undefined)}>
              退出
            </Button>
          </div>
        </header>
        <main
          key={`${auth.session.user.id}:${auth.workspace?.id}`}
          id="main-content"
          className={styles.main}
        >
          <Outlet />
        </main>
      </div>
    </div>
  );
}
export function RouteError() {
  const error = useRouteError();
  const stale =
    error instanceof Error &&
    /dynamically imported module|Loading chunk|module script/i.test(error.message);
  return (
    <Result
      status="error"
      title={stale ? '页面版本已更新' : '页面暂时无法打开'}
      subTitle={
        stale ? '请刷新页面，加载最新版本后重试。' : '请刷新重试；如果问题持续，请联系管理员。'
      }
      extra={
        <>
          <Button type="primary" onClick={() => window.location.reload()}>
            刷新页面
          </Button>
          <Button href="/">返回工作台</Button>
        </>
      }
    />
  );
}
