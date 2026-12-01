import { useEffect, useRef, useState } from 'react';
import { Button, Empty, Input, Modal, Spin } from 'antd';
import type { InputRef } from 'antd';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { ErrorNotice, KindTag } from '../../components/Page';
import { Icon } from '../../components/Icon';
import { assetsQuery } from '../assets/queries';
import styles from './navigation.module.css';

export function WorkspaceSearch({ disabled = false }: { disabled?: boolean }) {
  const { workspace } = useAuth();
  const navigate = useNavigate();
  const input = useRef<InputRef>(null);
  const [open, setOpen] = useState(false);
  const [value, setValue] = useState('');
  const [search, setSearch] = useState('');
  useEffect(() => {
    if (!open) return;
    const timer = window.setTimeout(() => setSearch(value.trim()), 200);
    return () => window.clearTimeout(timer);
  }, [value, open]);
  useEffect(() => {
    if (disabled) return;
    function shortcut(event: KeyboardEvent) {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && workspace) {
        event.preventDefault();
        setOpen((previous) => !previous);
      }
    }
    window.addEventListener('keydown', shortcut);
    return () => window.removeEventListener('keydown', shortcut);
  }, [workspace, disabled]);
  const query = useQuery({
    ...assetsQuery(workspace?.id, search, 1, 8),
    enabled: open && Boolean(workspace),
  });
  function close() {
    setOpen(false);
    setValue('');
    setSearch('');
  }
  return (
    <>
      <Button
        className={styles.trigger}
        icon={<Icon name="search" size={17} />}
        aria-label="搜索当前工作空间资产"
        disabled={!workspace || disabled}
        onClick={() => setOpen(true)}
      >
        <span className={styles.triggerLabel}>搜索资产</span>
        <kbd>Ctrl K</kbd>
      </Button>
      <Modal
        title="搜索工作空间资产"
        open={open}
        onCancel={close}
        footer={null}
        width={620}
        destroyOnHidden
        afterOpenChange={(visible) => visible && input.current?.focus()}
      >
        <p className={styles.scope}>{workspace?.name} · 仅搜索当前空间有权查看的资产</p>
        <Input.Search
          ref={input}
          aria-label="全局资产搜索"
          placeholder="搜索资产名称或完整名称"
          maxLength={120}
          allowClear
          value={value}
          onChange={(event) => setValue(event.target.value)}
          onSearch={(next) => {
            close();
            navigate(`/assets?search=${encodeURIComponent(next.trim())}`);
          }}
        />
        <div className={styles.results} aria-live="polite" aria-busy={query.isFetching}>
          <ErrorNotice error={query.error} />
          {query.isLoading ? (
            <div className={styles.loading}>
              <Spin description="正在搜索资产" />
            </div>
          ) : query.data?.items.length ? (
            <ul>
              {query.data.items.map((asset) => (
                <li key={asset.id}>
                  <Link
                    to={`/assets?search=${encodeURIComponent(asset.qualifiedName)}`}
                    onClick={close}
                  >
                    <span className={styles.resultIcon}>
                      <Icon name="assets" />
                    </span>
                    <span className={styles.resultName}>
                      <strong>{asset.name}</strong>
                      <small>{asset.qualifiedName}</small>
                    </span>
                    <KindTag kind={asset.kind} />
                  </Link>
                </li>
              ))}
            </ul>
          ) : !query.error ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有找到匹配资产" />
          ) : null}
        </div>
        <div className={styles.hint}>Enter 在资产目录中搜索 · Esc 关闭</div>
      </Modal>
    </>
  );
}
