import { Button, Input, Segmented, Select, Space } from 'antd';
import { ErrorNotice, Panel } from '../../components/Page';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';
import { emptyRatio, SemanticRatioFields } from './SemanticRatioFields';
import { newQuestion, type QuestionDraft } from './question-draft';
import agentStyles from './semantic.module.css';

type S = components['schemas'];
type Mode = QuestionDraft['mode'];
const choices = (values: string[]) => values.map((value) => ({ label: value, value }));

interface Props {
  context: S['SemanticModelContext'];
  draft: QuestionDraft;
  onChange: (draft: QuestionDraft) => void;
  onGenerate: () => void;
  running: boolean;
  planning: boolean;
  clarifying: boolean;
  error: Error | null;
}

export function SemanticQuestionEditor({
  context,
  draft,
  onChange,
  onGenerate,
  running,
  planning,
  clarifying,
  error,
}: Props) {
  const { question } = draft;
  const useRatio = draft.mode === 'ratio';
  const agentAvailable = context.agentEnabled === true;
  const useAgent = draft.mode === 'agent' && agentAvailable;
  const previous = draft.mode === 'agent' ? draft.previous : undefined;
  const dimensions = [...new Set(context.datasets.flatMap((item) => item.dimensions))];
  const ratioOptions = context.ratioOptions ?? [];
  const ratioFields = ratioOptions.find((item) => item.metric === question)?.fields ?? [];
  const ratioComplete =
    draft.mode === 'ratio' &&
    [draft.ratio.scope, draft.ratio.subset].every(
      (filter) => ratioFields.includes(filter.field) && Boolean(filter.value.trim()),
    );
  return (
    <Panel title="指标问答">
      <div className={styles.stack}>
        {(agentAvailable || ratioOptions.length > 0) && (
          <Segmented<Mode>
            aria-label="提问方式"
            value={draft.mode}
            options={[
              { label: '按指标查询', value: 'metric' },
              ...(agentAvailable ? [{ label: '智能追问', value: 'agent' as const }] : []),
              ...(ratioOptions.length ? [{ label: '占比分析', value: 'ratio' as const }] : []),
            ]}
            onChange={(value) => onChange(newQuestion(value))}
          />
        )}
        {!useRatio && (
          <p className={agentStyles.hint}>
            {useAgent
              ? '输入自然语言问题。平台会识别当前模型里的指标和分组维度。'
              : '选择指标，或输入模型中登记的指标名或同义词。'}
          </p>
        )}
        {!useRatio && (
          <Space wrap>
            {context.metrics.map((metric) => (
              <Button
                key={metric.name}
                onClick={() => onChange({ ...draft, question: metric.name })}
              >
                {metric.name}
              </Button>
            ))}
          </Space>
        )}
        {useRatio ? (
          <>
            <label className={styles.field}>
              <span>计数指标</span>
              <Select
                aria-label="计数指标"
                placeholder="选择计数指标"
                options={choices(ratioOptions.map(({ metric }) => metric))}
                value={question || undefined}
                onChange={(question) => onChange({ ...draft, question, ratio: emptyRatio })}
              />
            </label>
            {ratioFields.length > 0 && (
              <SemanticRatioFields
                fields={ratioFields}
                ratio={draft.ratio}
                onChange={(ratio) => onChange({ ...draft, ratio })}
              />
            )}
          </>
        ) : (
          <label className={styles.field}>
            <span>问题</span>
            <Input
              aria-label="问题"
              placeholder={
                useAgent ? (previous ? '例如，按地区拆开看' : '例如，总营收是多少？') : '例如，营收'
              }
              value={question}
              maxLength={200}
              onChange={(event) => onChange({ ...draft, question: event.target.value })}
            />
          </label>
        )}
        {useAgent
          ? previous && (
              <div className={agentStyles.continuation}>
                <div className={agentStyles.selection}>
                  <span>追问上下文</span>
                  <strong>{previous.metric}</strong>
                  <span>{previous.dimension || '汇总'}</span>
                </div>
                <Button type="link" size="small" onClick={() => onChange(newQuestion('agent'))}>
                  开始新问题
                </Button>
              </div>
            )
          : draft.mode === 'metric' && (
              <label className={styles.field}>
                <span>分组维度（可选，最多显示 100 组）</span>
                <Select
                  aria-label="分组维度"
                  value={draft.dimension || undefined}
                  allowClear
                  placeholder="汇总值"
                  options={choices(dimensions)}
                  onChange={(dimension) => onChange({ ...draft, dimension: dimension ?? '' })}
                />
              </label>
            )}
        <Space wrap>
          <Button
            type="primary"
            aria-label="生成查询草稿"
            disabled={!question.trim() || (useRatio && !ratioComplete) || running}
            loading={planning}
            onClick={onGenerate}
          >
            生成查询草稿
          </Button>
        </Space>
        {clarifying && (
          <p role="status" className={agentStyles.hint}>
            请补充要查看的指标或分组维度，例如「总营收」或「按地区看总营收」。
          </p>
        )}
        <ErrorNotice error={error} />
      </div>
    </Panel>
  );
}
