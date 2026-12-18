import type { ReactNode } from 'react';
import { Clock, X } from 'lucide-react';

export interface SeatLegendProps {
  hasVip?: boolean;
  hasCouple?: boolean;
}

function LegendItem({
  label,
  swatchClassName,
  icon,
}: {
  label: string;
  swatchClassName: string;
  icon?: ReactNode;
}) {
  return (
    <div className="flex items-center gap-2">
      <span
        aria-hidden="true"
        className={`inline-flex h-5 items-center justify-center rounded-md border ${swatchClassName}`}
      >
        {icon}
      </span>
      <span>{label}</span>
    </div>
  );
}

export function SeatLegend({ hasVip = false, hasCouple = false }: SeatLegendProps) {
  return (
    <div
      aria-label="Seat status legend"
      className="flex flex-wrap items-center justify-center gap-x-5 gap-y-2.5 text-xs text-[var(--text-secondary)]"
    >
      <LegendItem
        label="Available"
        swatchClassName="w-5 border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
      />
      <LegendItem
        label="Selected"
        swatchClassName="w-5 border-[var(--seat-selected-border)] bg-[var(--seat-selected-bg)]"
      />
      <LegendItem
        label="Held"
        swatchClassName="w-5 border-[var(--seat-locked-border)] bg-[var(--seat-locked-bg)] text-[var(--seat-locked-text)]"
        icon={<Clock className="h-3 w-3" strokeWidth={1.75} />}
      />
      <LegendItem
        label="Booked"
        swatchClassName="w-5 border-[var(--seat-booked-border)] bg-[var(--seat-booked-bg)] text-[var(--seat-booked-text)]"
        icon={<X className="h-3 w-3" strokeWidth={1.75} />}
      />
      {hasVip && (
        <LegendItem
          label="VIP"
          swatchClassName="w-5 border-dashed border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
        />
      )}
      {hasCouple && (
        <LegendItem
          label="Couple"
          swatchClassName="w-9 border-[var(--seat-available-border)] bg-[var(--seat-available-bg)]"
        />
      )}
    </div>
  );
}
