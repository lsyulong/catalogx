import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { SourceColumns } from '../../src/features/catalog/SourceColumns';

it('shows native numeric types and literal defaults without nested tables', () => {
  render(
    <SourceColumns
      columns={[
        {
          name: 'revenue',
          type: { type: 'external', catalogString: 'numeric' },
          nullable: true,
          defaultValue: { type: 'literal', dataType: 'null', value: 'NULL' },
        },
        { name: 'region', type: 'varchar(30)', nullable: false },
      ]}
    />,
  );
  expect(screen.getByText('numeric')).toBeTruthy();
  expect(screen.getByText('varchar(30)')).toBeTruthy();
  expect(screen.getByText('NULL')).toBeTruthy();
  expect(screen.getAllByRole('table')).toHaveLength(1);
  expect(screen.queryByText('literal')).toBeNull();
});
