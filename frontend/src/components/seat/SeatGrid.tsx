import { useMemo, useRef, type KeyboardEvent } from 'react';
import { Clock, X } from 'lucide-react';
import { formatVnd } from '../../lib/format';
import type { SeatCell, SeatMatrix } from '../../lib/seatMatrix';
import { useToast } from '../ui/Toast';

export interface SeatGridProps {
  matrix: SeatMatrix;
  selectedSeatIds: number[];
  onToggleSeat: (seat: SeatCell) => void;
  disabled?: boolean;
}

type VisualSeatState = 'AVAILABLE' | 'SELECTED' | 'LOCKED' | 'BOOKED';

const VISUAL_STATUS_LABEL: Record<VisualSeatState, string> = {
  AVAILABLE: 'available',
  SELECTED: 'selected',
  LOCKED: 'held',
  BOOKED: 'booked',
};

const SINGLE_CELL_SIZE = 'h-11 w-11 lg:h-10 lg:w-10';
const COUPLE_CELL_SIZE = 'h-11 w-[88px] lg:h-10 lg:w-[80px]';

const SEAT_BOX_CLASSES: Record<VisualSeatState, string> = {
  AVAILABLE:
    'bg-[var(--seat-available-bg)] border-[var(--seat-available-border)] text-[var(--seat-available-text)]',
  SELECTED:
    'bg-[var(--seat-selected-bg)] border-[var(--seat-selected-border)] text-[var(--seat-selected-text)]',
  LOCKED:
    'bg-[var(--seat-locked-bg)] border-[var(--seat-locked-border)] text-[var(--seat-locked-text)]',
  BOOKED:
    'bg-[var(--seat-booked-bg)] border-[var(--seat-booked-border)] text-[var(--seat-booked-text)]',
};

function getVisualState(seat: SeatCell, isSelected: boolean): VisualSeatState {
  if (seat.status === 'BOOKED') return 'BOOKED';
  if (seat.status === 'LOCKED') return 'LOCKED';
  return isSelected ? 'SELECTED' : 'AVAILABLE';
}

export function SeatGrid({
  matrix,
  selectedSeatIds,
  onToggleSeat,
  disabled = false,
}: SeatGridProps) {
  const { showToast } = useToast();
  const buttonRefs = useRef<Map<number, HTMLButtonElement>>(new Map());
  const selectedSet = useMemo(() => new Set(selectedSeatIds), [selectedSeatIds]);

  const rowSeatsList = useMemo(
    () =>
      matrix.rows.map((row) =>
        row.cells.filter((cell): cell is SeatCell => cell.kind === 'SEAT')
      ),
    [matrix.rows]
  );

  function focusSeat(seatId: number | undefined) {
    if (seatId !== undefined) {
      buttonRefs.current.get(seatId)?.focus();
    }
  }

  function handleKeyDown(
    event: KeyboardEvent<HTMLButtonElement>,
    rowIndex: number,
    seat: SeatCell
  ) {
    const currentRowSeats = rowSeatsList[rowIndex] ?? [];
    const currentIdx = currentRowSeats.findIndex((item) => item.seatId === seat.seatId);

    if (event.key === 'ArrowRight') {
      event.preventDefault();
      focusSeat(currentRowSeats[currentIdx + 1]?.seatId);
    } else if (event.key === 'ArrowLeft') {
      event.preventDefault();
      focusSeat(currentRowSeats[currentIdx - 1]?.seatId);
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const step = event.key === 'ArrowDown' ? 1 : -1;
      for (let nextRow = rowIndex + step; nextRow >= 0 && nextRow < rowSeatsList.length; nextRow += step) {
        const candidates = rowSeatsList[nextRow];
        if (candidates && candidates.length > 0) {
          let closest = candidates[0];
          let minDiff = Math.abs(closest.number - seat.number);
          for (const candidate of candidates) {
            const diff = Math.abs(candidate.number - seat.number);
            if (diff < minDiff) {
              closest = candidate;
              minDiff = diff;
            }
          }
          focusSeat(closest.seatId);
          break;
        }
      }
    }
  }

  function handleSeatClick(seat: SeatCell) {
    if (disabled) {
      return;
    }
    if (seat.status === 'LOCKED') {
      showToast({
        variant: 'warning',
        title: 'Seat held',
        message: `Seat ${seat.seatCode} is currently held by another customer.`,
      });
      return;
    }
    if (seat.status === 'BOOKED') {
      showToast({
        variant: 'info',
        title: 'Seat booked',
        message: `Seat ${seat.seatCode} is already booked.`,
      });
      return;
    }
    onToggleSeat(seat);
  }

  return (
    <div className="flex flex-col items-center gap-6">
      {/* Minimal curved SVG SCREEN header (no glow) */}
      <div className="flex w-full max-w-xl flex-col items-center gap-1.5 px-4">
        <svg
          viewBox="0 0 400 24"
          className="h-6 w-full"
          aria-hidden="true"
          preserveAspectRatio="none"
        >
          <path
            d="M 8 20 Q 200 2 392 20"
            fill="none"
            stroke="var(--border-strong)"
            strokeWidth="2"
            strokeLinecap="round"
          />
        </svg>
        <span className="text-[11px] font-medium tracking-[0.28em] text-[var(--text-muted)]">
          SCREEN
        </span>
      </div>

      {/* Horizontally scrollable seat matrix with >=44px mobile touch targets */}
      <div className="w-full overflow-x-auto pb-2">
        <div
          role="group"
          aria-label="Showtime seat map"
          className="mx-auto flex w-max flex-col gap-1 px-2"
        >
          {matrix.rows.map((row, rowIndex) => (
            <div key={row.row} className="flex items-center gap-2">
              <span
                aria-hidden="true"
                className="w-6 shrink-0 text-center font-mono text-xs font-medium text-[var(--text-muted)]"
              >
                {row.row}
              </span>

              <div className="flex items-center">
                {row.cells.map((cell) => {
                  if (cell.kind === 'GAP') {
                    return (
                      <div
                        key={`gap-${cell.row}-${cell.column}`}
                        aria-hidden="true"
                        className={`${SINGLE_CELL_SIZE} shrink-0`}
                      />
                    );
                  }

                  const isSelected = cell.status === 'AVAILABLE' && selectedSet.has(cell.seatId);
                  const visualState = getVisualState(cell, isSelected);
                  const isUnavailable = cell.status === 'LOCKED' || cell.status === 'BOOKED';
                  const ariaLabel = `Row ${cell.row} seat ${cell.number}, ${cell.type.toLowerCase()}, ${formatVnd(cell.price)}, ${VISUAL_STATUS_LABEL[visualState]}`;

                  return (
                    <button
                      key={cell.seatId}
                      ref={(el) => {
                        if (el) {
                          buttonRefs.current.set(cell.seatId, el);
                        } else {
                          buttonRefs.current.delete(cell.seatId);
                        }
                      }}
                      type="button"
                      aria-label={ariaLabel}
                      aria-pressed={!isUnavailable ? isSelected : undefined}
                      aria-disabled={disabled || isUnavailable ? 'true' : undefined}
                      onClick={() => handleSeatClick(cell)}
                      onKeyDown={(e) => handleKeyDown(e, rowIndex, cell)}
                      className={`group flex shrink-0 items-center justify-center p-1 focus-visible:outline-none ${
                        cell.colSpan === 2 ? COUPLE_CELL_SIZE : SINGLE_CELL_SIZE
                      } ${disabled ? 'cursor-not-allowed opacity-55' : isUnavailable ? 'cursor-not-allowed' : 'cursor-pointer'}`}
                    >
                      <span
                        className={`flex h-full w-full items-center justify-center rounded-lg border font-mono text-xs font-medium transition-colors group-focus-visible:ring-2 group-focus-visible:ring-[var(--accent-primary)] group-focus-visible:ring-offset-1 group-focus-visible:ring-offset-[var(--bg-canvas)] ${
                          SEAT_BOX_CLASSES[visualState]
                        } ${visualState === 'AVAILABLE' && !disabled ? 'hover:border-[var(--accent-primary)]' : ''} ${
                          cell.type === 'VIP' && visualState === 'AVAILABLE' ? 'border-dashed' : ''
                        }`}
                      >
                        {visualState === 'LOCKED' ? (
                          <Clock className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                        ) : visualState === 'BOOKED' ? (
                          <X className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                        ) : (
                          cell.number
                        )}
                      </span>
                    </button>
                  );
                })}
              </div>

              <span
                aria-hidden="true"
                className="w-6 shrink-0 text-center font-mono text-xs font-medium text-[var(--text-muted)]"
              >
                {row.row}
              </span>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
