import { describe, expect, it } from 'vitest';
import { formatWhen } from './format';

describe('formatWhen', () => {
  const now = new Date('2026-12-07T09:00:00Z');   // İstanbul 12:00

  it('should show only the clock for today in the depot time zone', () => {
    expect(formatWhen('2026-12-07T05:25:00Z', now)).toBe('08:25');
  });

  it('should add the date for another day', () => {
    expect(formatWhen('2026-11-27T20:54:00Z', now)).toBe('27.11.2026 23:54');
  });

  it('should use the depot day, not UTC, near midnight', () => {
    // 6 Aralık 21:30 UTC = 7 Aralık 00:30 İstanbul: bugün.
    expect(formatWhen('2026-12-06T21:30:00Z', now)).toBe('00:30');
  });
});
