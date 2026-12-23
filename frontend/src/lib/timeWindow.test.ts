import { describe, expect, it } from 'vitest';
import { presetOf, windowLabel, windowOfPreset, windowOffsetText } from './timeWindow';

describe('timeWindow', () => {
  it('should recognise presets whatever the seconds format', () => {
    expect(presetOf('09:00:00', '12:00:00')).toBe('MORNING');
    expect(presetOf('15:00', '18:00')).toBe('EVENING');
    expect(presetOf(null, null)).toBe('ANY');
    expect(presetOf('10:00', '13:00')).toBeNull();
  });

  it('should map a preset back to its window', () => {
    expect(windowOfPreset('NOON')).toEqual({ start: '12:00', end: '15:00' });
    expect(windowOfPreset('ANY')).toBeNull();
  });

  it('should label windows and offsets', () => {
    expect(windowLabel('09:00:00', '12:00:00')).toBe('09:00–12:00');
    expect(windowLabel(null, '12:00')).toBeNull();
    expect(windowOffsetText(0)).toBe('aralıkta');
    expect(windowOffsetText(-12)).toBe('12 dk erken');
    expect(windowOffsetText(25)).toBe('25 dk geç');
  });
});
