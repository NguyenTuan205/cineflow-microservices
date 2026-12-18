import { describe, expect, it } from 'vitest';
import {
  formatCalendarDateKey,
  formatDateLabel,
  formatDateTime,
  formatTime,
  formatVnd,
} from './format';

describe('formatVnd', () => {
  it('formats numeric amounts as comma-grouped VND', () => {
    expect(formatVnd(90000)).toBe('90,000 VND');
    expect(formatVnd(180000.0)).toBe('180,000 VND');
    expect(formatVnd(1250000)).toBe('1,250,000 VND');
    expect(formatVnd(0)).toBe('0 VND');
  });

  it('rounds fractional amounts and handles invalid numbers gracefully', () => {
    expect(formatVnd(90000.49)).toBe('90,000 VND');
    expect(formatVnd(90000.5)).toBe('90,001 VND');
    expect(formatVnd(-0.1)).toBe('0 VND');
    expect(formatVnd(Number.NaN)).toBe('0 VND');
  });
});

describe('date and time formatters', () => {
  it('formats ISO timestamps into 24-hour English date-time, date label, and time', () => {
    const sample = '2026-04-12T19:05:00+07:00';
    // Verify time-zone independent structure and exact 24h formatting using UTC
    const utcSample = new Date(Date.UTC(2026, 3, 12, 12, 5, 0)); // Sun, Apr 12 2026 12:05 UTC

    expect(formatDateTime(utcSample, 'UTC')).toBe('Sun, Apr 12 · 12:05');
    expect(formatDateLabel(utcSample, 'UTC')).toBe('Sun, Apr 12');
    expect(formatTime(utcSample, 'UTC')).toBe('12:05');
    expect(formatCalendarDateKey(utcSample, 'UTC')).toBe('2026-04-12');

    // Midnight should use 00:00 (24-hour clock, never 24:00)
    const midnight = new Date(Date.UTC(2026, 3, 13, 0, 0, 0));
    expect(formatDateTime(midnight, 'UTC')).toBe('Mon, Apr 13 · 00:00');
    expect(formatTime(midnight, 'UTC')).toBe('00:00');

    // Offset string parses cleanly in Asia/Ho_Chi_Minh (+07:00)
    expect(formatDateTime(sample, 'Asia/Ho_Chi_Minh')).toBe('Sun, Apr 12 · 19:05');
  });

  it('returns fallback for invalid dates', () => {
    expect(formatDateTime('not-a-date')).toBe('—');
    expect(formatDateLabel('not-a-date')).toBe('—');
    expect(formatTime('not-a-date')).toBe('—');
    expect(formatCalendarDateKey('not-a-date')).toBe('');
  });
});
