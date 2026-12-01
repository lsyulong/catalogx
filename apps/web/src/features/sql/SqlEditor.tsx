import { useMemo, useRef, useState } from 'react';
import CodeMirror, { EditorState, EditorView, keymap, Prec } from '@uiw/react-codemirror';
import { sql, StandardSQL } from '@codemirror/lang-sql';
import type { SQLNamespace } from '@codemirror/lang-sql';
import { HighlightStyle, syntaxHighlighting } from '@codemirror/language';
import { tags } from '@lezer/highlight';
import { format } from 'sql-formatter';
import { Alert, Button, Space } from 'antd';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';

const editorTheme = EditorView.theme(
  {
    '&': { color: '#d9e9ff', backgroundColor: '#0c233e', fontSize: '14px' },
    '.cm-scroller': { fontFamily: '"Cascadia Code", Consolas, monospace', lineHeight: '1.9' },
    '.cm-content': { padding: '16px 0', caretColor: '#9fe5eb' },
    '.cm-gutters': { color: '#8caccb', backgroundColor: '#0c233e', border: 'none' },
    '.cm-activeLine, .cm-activeLineGutter': { backgroundColor: '#ffffff06' },
    '&.cm-focused .cm-selectionBackground, .cm-selectionBackground, ::selection': {
      backgroundColor: '#31537f',
    },
    '.cm-cursor': { borderLeftColor: '#9fe5eb' },
    '.cm-tooltip': { backgroundColor: '#173655', color: '#e1efff', borderColor: '#54718e' },
  },
  { dark: true },
);
const sqlHighlighting = syntaxHighlighting(
  HighlightStyle.define([
    { tag: [tags.keyword, tags.operatorKeyword], color: '#7ccaff', fontWeight: '600' },
    { tag: tags.string, color: '#a7e7c9' },
    { tag: [tags.number, tags.bool, tags.null], color: '#ffc99a' },
    { tag: tags.comment, color: '#96afca', fontStyle: 'italic' },
    { tag: [tags.operator, tags.punctuation], color: '#b8cde7' },
    { tag: tags.function(tags.variableName), color: '#a7e7c9' },
  ]),
);
export function SqlEditor({
  value,
  onChange,
  onExecute,
  workspaceId,
  profileId,
  disabled = false,
  canExecute = true,
}: {
  value: string;
  onChange: (value: string) => void;
  onExecute: (statement: string) => void;
  workspaceId: string;
  profileId?: string;
  disabled?: boolean;
  canExecute?: boolean;
}) {
  const view = useRef<EditorView | null>(null);
  const [error, setError] = useState('');
  const completions = useQuery({
    queryKey: ['sql-completions', workspaceId, profileId],
    queryFn: ({ signal }) =>
      api<components['schemas']['SqlCompletion'][]>(
        `/analyses/completions${profileId ? `?profileId=${encodeURIComponent(profileId)}` : ''}`,
        { workspace: workspaceId, signal },
      ),
    retry: false,
  });
  const schema = useMemo(() => {
    type Namespace = { [key: string]: Namespace | readonly string[] };
    const root: Namespace = Object.create(null) as Namespace;
    completion: for (const item of completions.data ?? []) {
      root[item.table] = item.columns;
      const parts = item.table.split('.');
      if (parts.length < 2 || parts.some((part) => !part)) continue;
      let node = root;
      for (const part of parts.slice(0, -1)) {
        const existing = node[part];
        if (Array.isArray(existing)) continue completion;
        if (!existing) node[part] = Object.create(null) as Namespace;
        node = node[part] as Namespace;
      }
      node[parts[parts.length - 1]] = item.columns;
    }
    return root as SQLNamespace;
  }, [completions.data]);
  const extensions = useMemo(
    () => [
      sql({ dialect: StandardSQL, schema, upperCaseKeywords: true }),
      sqlHighlighting,
      EditorView.lineWrapping,
      EditorView.contentAttributes.of({ 'aria-label': 'SQL 编辑器' }),
      EditorState.transactionFilter.of((transaction) =>
        transaction.newDoc.length > 10000 ? [] : transaction,
      ),
      Prec.highest(
        keymap.of([
          {
            key: 'Mod-Enter',
            run: (editor) => {
              if (!disabled && canExecute && editor.state.doc.toString().trim()) {
                const selection = editor.state.selection.main;
                onExecute(
                  selection.empty
                    ? editor.state.doc.toString()
                    : editor.state.sliceDoc(selection.from, selection.to),
                );
              }
              return true;
            },
          },
        ]),
      ),
    ],
    [schema, disabled, canExecute, onExecute],
  );
  function execute() {
    const selection = view.current?.state.selection.main;
    onExecute(
      selection && !selection.empty
        ? view.current!.state.sliceDoc(selection.from, selection.to)
        : value,
    );
  }
  return (
    <div className={styles.editorSurface}>
      <Space wrap style={{ marginBottom: 8 }}>
        <Button
          aria-label="执行查询"
          type="primary"
          disabled={disabled || !canExecute || !value.trim()}
          onClick={execute}
        >
          运行 SQL
        </Button>
        <Button
          disabled={disabled}
          onClick={() => {
            try {
              const next = format(value, { language: 'sql', keywordCase: 'upper' });
              if (next.length > 10000) throw new Error();
              onChange(next);
              setError('');
            } catch {
              setError('此语句无法按标准 SQL 格式化，请保留原文。');
            }
          }}
        >
          格式化
        </Button>
        <span>Ctrl/⌘ + Enter 运行选区，未选中时运行全文。</span>
      </Space>
      {error && <Alert type="warning" title={error} closable onClose={() => setError('')} />}
      {completions.isError && <Alert type="warning" title="元数据补全暂不可用，仍可手动编辑 SQL" />}
      <CodeMirror
        value={value}
        height="240px"
        editable={!disabled}
        readOnly={disabled}
        theme={editorTheme}
        extensions={extensions}
        onChange={onChange}
        onCreateEditor={(editor) => {
          view.current = editor;
        }}
        basicSetup={{ lineNumbers: true, foldGutter: true, highlightActiveLine: true }}
      />
    </div>
  );
}
