import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Descriptions, Result, Select, Table, Tag } from 'antd';
import { Link } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';
import { newQuestion } from './question-draft';
import { SemanticQuestionEditor } from './SemanticQuestionEditor';
import agentStyles from './semantic.module.css';

type S = components['schemas'];
const terminal = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED', 'INTERRUPTED', 'EXPIRED']);
const choices = (values: string[]) => values.map((value) => ({ label: value, value }));

export default function SemanticPage() {
  const { session, workspace } = useAuth();
  if (!session?.user.administrator || workspace?.role !== 'OWNER')
    return <Result status="403" title="需要平台管理员和工作空间所有者权限" />;
  return <SemanticWorkspace key={workspace.id} workspace={workspace.id} />;
}

function SemanticWorkspace({ workspace }: { workspace: string }) {
  const [profileId, selectProfile] = useState('');
  const [schema, selectSchema] = useState('');
  const [model, selectModel] = useState('');
  const [questionDraft, setQuestionDraft] = useState(() => newQuestion());
  const [analysisId, setAnalysisId] = useState('');
  const filter = new URLSearchParams({ profileId, schema, model });
  const profiles = useQuery({
    queryKey: ['semantic', workspace, 'profiles'],
    queryFn: ({ signal }) =>
      api<S['ExecutionProfilePage']>('/execution/profiles?size=100', { workspace, signal }),
  });
  const schemas = useQuery({
    queryKey: ['semantic', workspace, profileId, 'schemas'],
    enabled: Boolean(profileId),
    queryFn: ({ signal }) => api<string[]>(`/semantic/schemas?${filter}`, { workspace, signal }),
  });
  const models = useQuery({
    queryKey: ['semantic', workspace, profileId, schema, 'models'],
    enabled: Boolean(profileId && schema),
    queryFn: ({ signal }) => api<string[]>(`/semantic/models?${filter}`, { workspace, signal }),
  });
  const context = useQuery({
    queryKey: ['semantic', workspace, profileId, schema, model],
    enabled: Boolean(profileId && schema && model),
    queryFn: ({ signal }) =>
      api<S['SemanticModelContext']>(`/semantic/model?${filter}`, { workspace, signal }),
  });
  const plan = useMutation({
    mutationFn: async ({
      body,
      turn,
    }: {
      body: S['SemanticQuestion'];
      turn?: S['SemanticTurnInput'];
    }): Promise<S['SemanticTurnDraft']> => {
      if (turn) {
        return api<S['SemanticTurnDraft']>('/semantic/turn', {
          method: 'POST',
          workspace,
          body: turn,
        });
      }
      const draft = await api<S['SemanticPlan']>('/semantic/plan', {
        method: 'POST',
        workspace,
        body,
      });
      return { status: 'DRAFT', question: body, plan: draft };
    },
  });
  const run = useMutation({
    mutationFn: (body: S['SemanticRunInput']) =>
      api<S['ManagedRun']>('/semantic/runs', { method: 'POST', workspace, body }),
  });
  function resetPlan() {
    plan.reset();
    run.reset();
    setAnalysisId('');
  }
  function resetModelContext() {
    setQuestionDraft(newQuestion());
    resetPlan();
  }
  const profileOptions =
    profiles.data?.items
      .filter((profile) => profile.state === 'READY')
      .map((profile) => ({ label: profile.name, value: profile.id })) ?? [];
  function generateDraft() {
    const { mode, question } = questionDraft;
    const body = {
      profileId,
      schema,
      model,
      question,
      dimension: mode === 'metric' ? questionDraft.dimension : '',
      ratio: mode === 'ratio' ? questionDraft.ratio : undefined,
    };
    const turn =
      mode === 'agent' && context.data?.agentEnabled
        ? { profileId, schema, model, question, previous: questionDraft.previous }
        : undefined;
    setAnalysisId('');
    plan.mutate(
      { body, turn },
      {
        onSuccess: (value) => {
          const previous = value.selection;
          if (previous)
            setQuestionDraft((draft) => (draft.mode === 'agent' ? { ...draft, previous } : draft));
        },
      },
    );
  }
  const draft = plan.data?.plan;
  const resolvedQuestion = plan.data?.question;

  return (
    <Page title="数据问答" subtitle="基于 Gravitino 语义指标提问，确认 SQL 后由 SwanLake 运行。">
      <Panel title="选择语义模型">
        <ErrorNotice error={profiles.error ?? schemas.error ?? models.error ?? context.error} />
        <div className={styles.filterGrid}>
          <label className={styles.field}>
            <span>已就绪执行配置</span>
            <Select
              aria-label="已就绪执行配置"
              placeholder="选择执行配置"
              value={profileId || undefined}
              loading={profiles.isFetching}
              options={profileOptions}
              notFoundContent="暂无已就绪配置"
              onChange={(value) => {
                selectProfile(value);
                selectSchema('');
                selectModel('');
                resetModelContext();
              }}
            />
          </label>
          <label className={styles.field}>
            <span>Schema</span>
            <Select
              aria-label="模型所在 Schema"
              placeholder="选择 Schema"
              disabled={!profileId}
              value={schema || undefined}
              options={choices(schemas.data ?? [])}
              loading={schemas.isFetching}
              onChange={(value) => {
                selectSchema(value);
                selectModel('');
                resetModelContext();
              }}
            />
          </label>
          <label className={styles.field}>
            <span>语义模型</span>
            <Select
              aria-label="语义模型"
              placeholder="选择模型"
              disabled={!schema}
              value={model || undefined}
              options={choices(models.data ?? [])}
              loading={models.isFetching}
              notFoundContent="此 Schema 下暂无语义模型"
              onChange={(value) => {
                selectModel(value);
                resetModelContext();
              }}
            />
          </label>
        </div>
        {!profiles.isPending && !profileOptions.length && (
          <Link to="/sql">前往 SQL 查询配置执行连接</Link>
        )}
      </Panel>
      {context.data && (
        <div className={agentStyles.workspace}>
          <SemanticQuestionEditor
            context={context.data}
            draft={questionDraft}
            onChange={(value) => {
              setQuestionDraft(value);
              resetPlan();
            }}
            onGenerate={generateDraft}
            running={run.isPending}
            planning={plan.isPending}
            clarifying={plan.data?.status === 'CLARIFY'}
            error={plan.error ?? run.error}
          />
          <Panel title={context.data.name} description={context.data.description}>
            <dl className={agentStyles.sources}>
              {context.data.datasets.map((dataset) => (
                <div key={dataset.name}>
                  <dt>{dataset.name}</dt>
                  <dd>{dataset.source}</dd>
                </div>
              ))}
            </dl>
            {context.data.relationships.length > 0 && (
              <ul className={agentStyles.relationships} aria-label="模型定义的关联">
                {context.data.relationships.map((item) => (
                  <li key={item.name}>
                    <strong>{item.name}</strong>
                    <span>
                      {item.from}（{item.fromColumns.join('、')}） → {item.to}（
                      {item.toColumns.join('、')}）
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </Panel>
        </div>
      )}
      {draft && resolvedQuestion && (
        <Panel
          title={draft.metric}
          description={draft.description}
          actions={
            <Button
              type="primary"
              aria-label="确认并运行"
              loading={run.isPending}
              disabled={Boolean(analysisId) || plan.isPending}
              onClick={() =>
                run.mutate(
                  { question: resolvedQuestion, fingerprint: draft.fingerprint },
                  { onSuccess: (value) => setAnalysisId(value.id) },
                )
              }
            >
              确认并运行
            </Button>
          }
        >
          <p className={agentStyles.origin}>{draft.source}</p>
          {draft.scope && (
            <Descriptions
              size="small"
              column={1}
              items={[
                { key: 'scope', label: '分母范围', children: <code>{draft.scope}</code> },
                { key: 'subset', label: '分子附加条件', children: <code>{draft.subset}</code> },
              ]}
            />
          )}
          <pre className={agentStyles.sql}>{draft.sql}</pre>
        </Panel>
      )}
      {analysisId && <SemanticResult workspace={workspace} id={analysisId} />}
    </Page>
  );
}

function SemanticResult({ workspace, id }: { workspace: string; id: string }) {
  const job = useQuery({
    queryKey: ['semantic', workspace, id, 'status'],
    queryFn: ({ signal }) => api<S['ManagedRun']>(`/execution/runs/${id}`, { workspace, signal }),
    refetchInterval: (query) =>
      query.state.status === 'error' || terminal.has(query.state.data?.state ?? '') ? false : 1000,
  });
  const source = useQuery({
    queryKey: ['semantic', workspace, id, 'source'],
    enabled: job.data?.state === 'SUCCEEDED',
    queryFn: ({ signal }) =>
      api<S['SemanticSource']>(`/semantic/runs/${id}/source`, { workspace, signal }),
  });
  const results = useQuery({
    queryKey: ['semantic', workspace, id, 'results'],
    enabled: job.data?.state === 'SUCCEEDED',
    queryFn: ({ signal }) =>
      api<S['QueryResult']>(`/execution/runs/${id}/results?page=1&size=100`, { workspace, signal }),
  });
  const status = job.data?.state;
  const result = results.data;
  const ratioFields = result
    ? ['numerator', 'denominator', 'percentage'].map((field) =>
        result.columns.findIndex((column) => column.name === field),
      )
    : [];
  const ratioRow =
    source.data?.scope && ratioFields.every((position) => position >= 0)
      ? result?.data.items[0]
      : undefined;
  const [numerator, denominator, percentage] = ratioRow
    ? ratioFields.map((position) => ratioRow[position])
    : [];
  return (
    <Panel
      title="查询结果与来源"
      actions={
        <Tag color={status === 'SUCCEEDED' ? 'green' : 'default'}>
          {status === 'SUCCEEDED' ? '已完成' : '查询任务'}
        </Tag>
      }
    >
      <div className={styles.stack}>
        <ErrorNotice error={job.error ?? source.error ?? results.error} />
        {job.data?.message && <p>{job.data.message}</p>}
        {results.data?.truncated && <Tag color="gold">结果达到预览上限</Tag>}
        {ratioRow ? (
          <>
            <dl className={agentStyles.ratioResult}>
              <div>
                <dt>占比</dt>
                <dd>{percentage == null ? '—' : percentage + '%'}</dd>
              </div>
              <div>
                <dt>分子</dt>
                <dd>{numerator ?? '—'}</dd>
              </div>
              <div>
                <dt>分母</dt>
                <dd>{denominator ?? '—'}</dd>
              </div>
            </dl>
            {denominator === '0' && <p className={agentStyles.hint}>分母为 0，无法计算占比。</p>}
          </>
        ) : (
          result && (
            <Table
              pagination={false}
              size="small"
              scroll={{ x: 'max-content' }}
              columns={results.data.columns.map((column, index) => ({
                title: column.name,
                key: index,
                render: (_, row: { values: Array<string | null> }) => row.values[index] ?? '—',
              }))}
              dataSource={results.data.data.items.map((values, index) => ({ id: index, values }))}
              rowKey="id"
            />
          )
        )}
        {source.data && (
          <Descriptions
            size="small"
            column={{ xs: 1, md: 2 }}
            items={[
              { key: 'run', label: '运行编号', children: id },
              { key: 'metric', label: '语义指标', children: source.data.metric },
              { key: 'model', label: '语义模型', children: source.data.model },
              ...(source.data.expression
                ? [
                    {
                      key: 'expression',
                      label: '指标表达式',
                      children: <code>{source.data.expression}</code>,
                    },
                  ]
                : []),
              ...(source.data.definitionHash
                ? [
                    {
                      key: 'definition',
                      label: '语义定义指纹',
                      children: (
                        <code className={agentStyles.origin}>{source.data.definitionHash}</code>
                      ),
                    },
                  ]
                : []),
              ...(source.data.scope
                ? [
                    { key: 'scope', label: '分母范围', children: <code>{source.data.scope}</code> },
                    {
                      key: 'subset',
                      label: '分子附加条件',
                      children: <code>{source.data.subset}</code>,
                    },
                  ]
                : []),
              {
                key: 'source',
                label: '实际读取的来源',
                children: source.data.assetId ? (
                  <Link to={`/assets?search=${encodeURIComponent(source.data.source)}`}>
                    {source.data.source}
                  </Link>
                ) : (
                  source.data.source
                ),
              },
            ]}
          />
        )}
      </div>
    </Panel>
  );
}
