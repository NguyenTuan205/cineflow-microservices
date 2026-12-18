import { useEffect, useRef, useState } from 'react';
import { Clock } from 'lucide-react';

export type CountdownState = 'normal' | 'warning' | 'expired';

export interface CountdownTimerProps {
  expiresAt: string | Date;
  onExpire?: () => void;
  warningThresholdSeconds?: number;
  label?: string;
  className?: string;
}

function getTargetTimestamp(expiresAt: string | Date): number {
  return expiresAt instanceof Date ? expiresAt.getTime() : Date.parse(expiresAt);
}

function computeRemainingSeconds(targetMs: number): number {
  if (!Number.isFinite(targetMs)) {
    return 0;
  }
  return Math.max(0, Math.ceil((targetMs - Date.now()) / 1000));
}

function formatMMSS(totalSeconds: number): string {
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

const STATE_CLASSES: Record<CountdownState, string> = {
  normal: 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-primary)]',
  warning:
    'border-[var(--status-warning)] bg-[var(--status-warning-soft)] text-[var(--status-warning)]',
  expired:
    'border-[var(--status-danger)] bg-[var(--status-danger-soft)] text-[var(--status-danger)]',
};

export function CountdownTimer({
  expiresAt,
  onExpire,
  warningThresholdSeconds = 120,
  label,
  className = '',
}: CountdownTimerProps) {
  const targetMs = getTargetTimestamp(expiresAt);
  const [remainingSeconds, setRemainingSeconds] = useState<number>(() =>
    computeRemainingSeconds(targetMs)
  );
  const onExpireRef = useRef(onExpire);
  onExpireRef.current = onExpire;
  const expiredFiredForRef = useRef<number | null>(null);

  useEffect(() => {
    const initial = computeRemainingSeconds(targetMs);
    setRemainingSeconds(initial);

    if (initial <= 0) {
      if (expiredFiredForRef.current !== targetMs) {
        expiredFiredForRef.current = targetMs;
        onExpireRef.current?.();
      }
      return;
    }

    const intervalId = setInterval(() => {
      const next = computeRemainingSeconds(targetMs);
      setRemainingSeconds(next);

      if (next <= 0) {
        clearInterval(intervalId);
        if (expiredFiredForRef.current !== targetMs) {
          expiredFiredForRef.current = targetMs;
          onExpireRef.current?.();
        }
      }
    }, 1000);

    return () => {
      clearInterval(intervalId);
    };
  }, [targetMs]);

  const state: CountdownState =
    remainingSeconds <= 0
      ? 'expired'
      : remainingSeconds <= warningThresholdSeconds
        ? 'warning'
        : 'normal';

  return (
    <div
      role="timer"
      aria-live="off"
      data-state={state}
      className={`inline-flex items-center gap-2 rounded-lg border px-3 py-1.5 font-mono text-sm font-medium tabular-nums ${STATE_CLASSES[state]} ${className}`}
    >
      <Clock className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
      {label && <span className="font-sans text-xs opacity-80">{label}</span>}
      <span>{formatMMSS(remainingSeconds)}</span>
    </div>
  );
}
