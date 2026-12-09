import type { ReactNode } from 'react';
import './DataTable.css';

export interface Column<T> {
  key: string;
  header: string;
  render: (row: T) => ReactNode;
  /** The row's title when the table is shown as cards; it has no label there. */
  primary?: boolean;
  align?: 'start' | 'end';
  /** Hide the label in card layout, for example for an actions column. */
  bareInCards?: boolean;
  className?: string;
}

export interface DataTableProps<T> {
  caption: string;
  columns: Column<T>[];
  rows: T[];
  rowKey: (row: T) => string;
  rowClassName?: (row: T) => string | undefined;
}

/**
 * A table on wide screens and a list of cards on narrow ones. The explicit roles keep the
 * table semantics that some browsers drop when the CSS changes `display`.
 */
export function DataTable<T>({ caption, columns, rows, rowKey, rowClassName }: DataTableProps<T>) {
  return (
    <div className="table-wrap">
      <table className="table" role="table">
        <caption className="visually-hidden">{caption}</caption>
        <thead role="rowgroup">
          <tr role="row">
            {columns.map((column) => (
              <th
                key={column.key}
                scope="col"
                role="columnheader"
                className={[column.align === 'end' && 'table__cell--end', column.className].filter(Boolean).join(' ') || undefined}
              >
                {column.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody role="rowgroup">
          {rows.map((row) => (
            <tr key={rowKey(row)} role="row" className={rowClassName?.(row)}>
              {columns.map((column) => (
                <td
                  key={column.key}
                  role="cell"
                  data-label={column.primary || column.bareInCards ? undefined : column.header}
                  className={
                    [
                      column.primary && 'table__cell--primary',
                      column.bareInCards && 'table__cell--bare',
                      column.align === 'end' && 'table__cell--end',
                      column.className,
                    ]
                      .filter(Boolean)
                      .join(' ') || undefined
                  }
                >
                  {column.render(row)}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
