import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { CountdownTimer } from './CountdownTimer';

describe('CountdownTimer', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-18T10:00:00.000Z'));
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('formats MM:SS, ticks down, transitions to warning and expired, and fires onExpire once', () => {
    const onExpire = vi.fn();
    const expiresAt = '2026-12-18T10:02:02.000Z'; // 2m 02s remaining

    render(<CountdownTimer expiresAt={expiresAt} onExpire={onExpire} warningThresholdSeconds={120} />);

    const timer = screen.getByRole('timer');
    expect(timer).toHaveTextContent('02:02');
    expect(timer).toHaveAttribute('data-state', 'normal');
    expect(onExpire).not.toHaveBeenCalled();

    // Advance 2 seconds -> 02:00 (enters warning state)
    act(() => {
      vi.advanceTimersByTime(2000);
    });
    expect(timer).toHaveTextContent('02:00');
    expect(timer).toHaveAttribute('data-state', 'warning');
    expect(onExpire).not.toHaveBeenCalled();

    // Advance 120 seconds -> 00:00 (expired, fires onExpire once)
    act(() => {
      vi.advanceTimersByTime(120_000);
    });
    expect(timer).toHaveTextContent('00:00');
    expect(timer).toHaveAttribute('data-state', 'expired');
    expect(onExpire).toHaveBeenCalledTimes(1);

    // Further time passing must stay clamped at 00:00 and not re-fire onExpire
    act(() => {
      vi.advanceTimersByTime(5000);
    });
    expect(timer).toHaveTextContent('00:00');
    expect(onExpire).toHaveBeenCalledTimes(1);
  });

  it('clamps already-expired timestamps to 00:00 and fires onExpire once', () => {
    const onExpire = vi.fn();
    render(<CountdownTimer expiresAt="2026-12-18T09:59:00.000Z" onExpire={onExpire} />);

    const timer = screen.getByRole('timer');
    expect(timer).toHaveTextContent('00:00');
    expect(timer).toHaveAttribute('data-state', 'expired');
    expect(onExpire).toHaveBeenCalledTimes(1);

    act(() => {
      vi.advanceTimersByTime(3000);
    });
    expect(onExpire).toHaveBeenCalledTimes(1);
  });

  it('handles unparseable expiresAt timestamps safely and fires onExpire at most once', () => {
    const onExpire = vi.fn();
    const { rerender } = render(<CountdownTimer expiresAt="not-a-date" onExpire={onExpire} />);

    expect(screen.getByRole('timer')).toHaveTextContent('00:00');
    expect(onExpire).toHaveBeenCalledTimes(1);

    rerender(<CountdownTimer expiresAt="still-invalid" onExpire={onExpire} />);
    expect(onExpire).toHaveBeenCalledTimes(1);
  });
});
