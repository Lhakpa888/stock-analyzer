import { describe, expect, it } from 'vitest';
import { formatDate } from './format';

describe('formatDate', () => {
  it('passes ISO date strings through', () => {
    expect(formatDate('2025-12-29')).toBe('2025-12-29');
  });

  it('formats legacy [y, m, d] arrays from older stored job results', () => {
    expect(formatDate([2025, 12, 29])).toBe('2025-12-29');
    expect(formatDate([2025, 1, 2])).toBe('2025-01-02');
  });

  it('renders missing values as an em dash', () => {
    expect(formatDate(null)).toBe('—');
    expect(formatDate(undefined)).toBe('—');
    expect(formatDate([])).toBe('—');
  });
});
