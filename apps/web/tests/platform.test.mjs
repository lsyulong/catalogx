import test from 'node:test';
import assert from 'node:assert/strict';
import { initial, unwrap, jsonDraft } from '../src/features/catalog/schema-utils.ts';
import { newDraft, restoreDrafts } from '../src/features/sql/drafts.ts';

test('schema defaults select the discriminated request and only required properties', () => {
  const value = initial({
    type: 'object',
    required: ['updates'],
    properties: {
      updates: {
        type: 'array',
        minItems: 1,
        items: {
          oneOf: [
            {
              type: 'object',
              required: ['@type', 'name'],
              properties: {
                '@type': { type: 'string', enum: ['rename'] },
                name: { type: 'string' },
              },
            },
          ],
        },
      },
      comment: { type: 'string' },
    },
  });
  assert.deepEqual(value, { updates: [{ '@type': 'rename', name: '' }] });
});

test('advanced JSON drafts stay editable and malformed drafts cannot be submitted', () => {
  const input = { properties: { [jsonDraft]: '{"k":"v"}' }, unused: undefined };
  assert.deepEqual(unwrap(input), { properties: { k: 'v' } });
  assert.throws(() => unwrap({ updates: [{ [jsonDraft]: '{broken' }] }), SyntaxError);
  assert.deepEqual(unwrap({ updates: [null, false, 0, ''] }), { updates: [null, false, 0, ''] });
});

test('int64 defaults remain decimal strings for exact form editing', () => {
  assert.equal(initial({ type: 'integer', format: 'int64' }), '0');
  assert.equal(
    initial({
      type: 'object',
      required: ['version'],
      properties: { version: { type: 'integer', format: 'int64' } },
    }).version,
    '0',
  );
});

test('schema defaults preserve explicit false and bound recursive structures', () => {
  assert.equal(initial({ type: 'boolean' }), false);
  assert.equal(initial({ type: 'boolean', default: true }), true);
  assert.deepEqual(initial({ properties: { active: { type: 'boolean' } }, required: ['active'] }), {
    active: false,
  });
  const nested = { type: 'object', required: ['child'], properties: {} };
  nested.properties.child = nested;
  let value = initial(nested);
  for (let i = 0; i < 13; i++) value = value.child;
  assert.deepEqual(value, {});
});

test('restoring SQL drafts bounds tabs and text and rejects invalid query identifiers', () => {
  assert.equal(restoreDrafts('{broken').length, 1);
  const values = Array.from({ length: 12 }, (_, i) => ({
    ...newDraft(),
    key: `draft-${i}`,
    maxRows: 20000,
    queryId: '../cross-scope',
  }));
  const drafts = restoreDrafts(JSON.stringify(values));
  assert.equal(drafts.length, 8);
  assert.equal(drafts[0].maxRows, 1000);
  assert.equal(drafts[0].queryId, '');
  assert.equal(
    restoreDrafts(JSON.stringify([{ key: 'x', sql: 'a'.repeat(10001) }]))[0].sql,
    'SELECT 1 AS ready',
  );
});
