import { Result } from 'antd';
import { useAuth } from '../../app/auth';
import { Page, WorkspaceRequired } from '../../components/Page';
import { SourceExplorer } from './SourceExplorer';

export default function DiscoveryPage() {
  const { session, workspace } = useAuth();
  if (!session?.user.administrator || (workspace && workspace.role !== 'OWNER'))
    return <Result status="403" title="需要平台管理员及工作空间所有者权限" />;
  return (
    <Page title="接入数据" subtitle="从来源目录查找对象，选中后登记到当前空间。">
      <WorkspaceRequired>
        <SourceExplorer />
      </WorkspaceRequired>
    </Page>
  );
}
