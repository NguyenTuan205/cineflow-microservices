import { Button } from '../ui/Button';
import { formatVnd } from '../../lib/format';

export interface MobileCheckoutBarProps {
  seatCount: number;
  totalAmount: number;
  disabled: boolean;
  loading: boolean;
  onHoldSeats: () => void;
}

export function MobileCheckoutBar({
  seatCount,
  totalAmount,
  disabled,
  loading,
  onHoldSeats,
}: MobileCheckoutBarProps) {
  return (
    <div className="fixed inset-x-0 bottom-0 z-30 border-t border-[var(--border-subtle)] bg-[var(--bg-surface)] px-4 pt-3 pb-[calc(0.75rem+env(safe-area-inset-bottom))] lg:hidden">
      <div className="mx-auto flex min-h-11 max-w-7xl items-center justify-between gap-4">
        <div className="flex flex-col">
          <span className="text-xs text-[var(--text-secondary)]">
            {seatCount === 0
              ? 'No seats selected'
              : `${seatCount} ${seatCount === 1 ? 'seat' : 'seats'} selected`}
          </span>
          <span className="font-mono text-base font-semibold text-[var(--text-primary)] tabular-nums">
            {formatVnd(totalAmount)}
          </span>
        </div>

        <Button
          variant="primary"
          size="md"
          disabled={disabled}
          loading={loading}
          onClick={onHoldSeats}
        >
          Hold Seats (10:00)
        </Button>
      </div>
    </div>
  );
}
