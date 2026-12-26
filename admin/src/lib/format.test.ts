import { expect, it } from 'vitest';
import { formatDateTime, formatNumber, formatTime } from './format';

it('writes times and numbers as Turkey reads them, whatever the browser speaks and wherever it is', () => {
  const at = Date.UTC(2026, 11, 26, 20, 1);
  expect(formatTime(at)).toBe('23:01');
  expect(formatDateTime(at)).toBe('26.12.2026 23:01');
  expect(formatNumber(12_345)).toBe('12.345');
});
