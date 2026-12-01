import { Input, Select } from 'antd';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';
import agentStyles from './semantic.module.css';

type Filter = components['schemas']['SemanticFilter'];
type Ratio = components['schemas']['SemanticRatio'];

export const emptyRatio: Ratio = {
  scope: { field: '', operator: 'EQ', value: '' },
  subset: { field: '', operator: 'GT', value: '' },
};

export function SemanticRatioFields({
  fields,
  ratio,
  onChange,
}: {
  fields: string[];
  ratio: Ratio;
  onChange: (value: Ratio) => void;
}) {
  const fieldOptions = fields.map((value) => ({ label: value, value }));
  return (
    <>
      {(['scope', 'subset'] as const).map((key) => {
        const title = key === 'scope' ? '分母范围' : '分子附加条件';
        const filter = ratio[key];
        function update(value: Partial<Filter>) {
          onChange({ ...ratio, [key]: { ...filter, ...value } });
        }
        return (
          <fieldset key={key} className={agentStyles.filterGroup}>
            <legend>{title}</legend>
            <div className={styles.filterGrid}>
              <Select
                aria-label={title + '字段'}
                placeholder="选择数值字段"
                options={fieldOptions}
                value={filter.field || undefined}
                onChange={(field) => update({ field, value: '' })}
              />
              <Select<Filter['operator']>
                aria-label={title + '运算符'}
                value={filter.operator}
                options={[
                  { label: '等于', value: 'EQ' },
                  { label: '大于', value: 'GT' },
                ]}
                onChange={(operator) => update({ operator })}
              />
              <Input
                aria-label={title + '数值'}
                placeholder="输入数值"
                inputMode="decimal"
                maxLength={32}
                value={filter.value}
                onChange={(event) => update({ value: event.target.value })}
              />
            </div>
          </fieldset>
        );
      })}
    </>
  );
}
