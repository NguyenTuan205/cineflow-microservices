import { Clock, X } from 'lucide-react';

export interface SeatLegendProps {
  hasVip?: boolean;
  hasCouple?: boolean;
}

export function SeatLegend({ hasVip = false, hasCouple = false }: SeatLegendProps) {
  return (
    <div
      aria-label="Seat status legend"
      className="flex flex-wrap items-center justify-center gap-x-5 gap-y-2.5 text-xs text-[var(--text-secondary)]"
    >
      <div className="flex items-center gap-2">
        <span
          aria-hidden="true"
          className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
        />
        <span>Available</span>
      </div>

      <div className="flex items-center gap-2">
        <span
          aria-hidden="true"
          className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-[var(--seat-selected-border)] bg-[var(--seat-selected-bg)]"
        />
        <span>Selected</span>
      </div>

      <div className="flex items-center gap-2">
        <span
          aria-hidden="true"
          className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-[var(--seat-locked-border)] bg-[var(--seat-locked-bg)] text-[var(--seat-locked-text)]"
        >
          <Clock className="h-3 w-3" strokeWidth={1.75} />
        </span>
        <span>Held</span>
      </div>

      <div className="flex items-center gap-2">
        <span
          aria-hidden="true"
          className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-[var(--seat-booked-border)] bg-[var(--seat-booked-bg)] text-[var(--seat-booked-text)]"
        >
          <X className="h-3 w-3" strokeWidth={1.75} />
        </span>
        <span>Booked</span>
      </div>

      {hasVip && (
        <div className="flex items-center gap-2">
          <span
            aria-hidden="true"
            className="inline-flex h-5 w-5 items-center justify-center rounded-md border border-dashed border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
          />
          <span>VIP</span>
        </div>
      )}

      {hasCouple && (
        <div className="flex items-center gap-2">
          <span
            aria-hidden="true"
            className="inline-flex h-5 w-9 items-center justify-center rounded-md border border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
          />
          <span>Couple</span>
        </div>
      )}
    </div>
  );
}
