import { Clock, Film, MapPin, Ticket, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { formatDateLabel, formatTime, formatVnd } from '../../lib/format';
import type { SeatCell } from '../../lib/seatMatrix';
import type { MovieResponse, ShowtimeResponse } from '../../lib/types';

export interface SelectedSeatsListProps {
  selectedSeats: SeatCell[];
  maxSeats: number;
  onRemoveSeat: (seatId: number) => void;
}

export function SelectedSeatsList({
  selectedSeats,
  maxSeats,
  onRemoveSeat,
}: SelectedSeatsListProps) {
  return (
    <div>
      <div className="flex items-center justify-between">
        <h2 className="text-xs font-medium uppercase tracking-wider text-[var(--text-muted)]">
          Selected Seats
        </h2>
        <span className="font-mono text-xs text-[var(--text-secondary)] tabular-nums">
          {selectedSeats.length}/{maxSeats}
        </span>
      </div>

      {selectedSeats.length === 0 ? (
        <div className="mt-3 flex items-center gap-2 rounded-lg border border-dashed border-[var(--border-subtle)] px-3 py-4 text-xs text-[var(--text-muted)]">
          <Ticket className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
          <span>Select up to {maxSeats} available seats on the map.</span>
        </div>
      ) : (
        <ul className="mt-3 flex flex-col gap-2">
          {selectedSeats.map((seat) => (
            <li
              key={seat.seatId}
              className="flex items-center justify-between gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 py-2 text-xs"
            >
              <div className="flex items-center gap-2">
                <span className="font-mono font-semibold text-[var(--text-primary)]">
                  {seat.seatCode}
                </span>
                <span className="text-[var(--text-muted)]">{seat.type}</span>
              </div>
              <div className="flex items-center gap-2">
                <span className="font-mono text-[var(--text-secondary)] tabular-nums">
                  {formatVnd(seat.price)}
                </span>
                <button
                  type="button"
                  aria-label={`Remove seat ${seat.seatCode}`}
                  onClick={() => onRemoveSeat(seat.seatId)}
                  className="inline-flex h-7 w-7 items-center justify-center rounded-md text-[var(--text-muted)] transition-colors hover:bg-[var(--bg-surface)] hover:text-[var(--text-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)]"
                >
                  <X className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                </button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

export interface BookingSummaryPanelProps {
  showtime: ShowtimeResponse;
  movie: MovieResponse | null;
  dateShowtimes: ShowtimeResponse[];
  selectedSeats: SeatCell[];
  totalAmount: number;
  maxSeats: number;
  canHold: boolean;
  holding: boolean;
  onRemoveSeat: (seatId: number) => void;
  onHoldSeats: () => void;
}

function getReleaseYear(releaseDate?: string): string | null {
  if (!releaseDate) return null;
  const match = /^(\d{4})/.exec(releaseDate.trim());
  return match ? match[1] : null;
}

export function BookingSummaryPanel({
  showtime,
  movie,
  dateShowtimes,
  selectedSeats,
  totalAmount,
  maxSeats,
  canHold,
  holding,
  onRemoveSeat,
  onHoldSeats,
}: BookingSummaryPanelProps) {
  const releaseYear = getReleaseYear(movie?.releaseDate);

  return (
    <Card padding="lg" className="lg:sticky lg:top-20">
      {/* Movie & Showtime Header */}
      <div className="flex gap-4 border-b border-[var(--border-subtle)] pb-5">
        <div
          aria-hidden="true"
          className="flex aspect-[2/3] w-20 shrink-0 flex-col items-center justify-between rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-elevated)] p-2.5 text-center"
        >
          <Film className="h-4 w-4 text-[var(--text-muted)]" strokeWidth={1.75} />
          <span className="line-clamp-3 text-[10px] font-semibold leading-tight text-[var(--text-secondary)]">
            {showtime.movieTitle}
          </span>
        </div>

        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
          <div>
            <h1 className="text-xl font-semibold tracking-tight text-[var(--text-primary)]">
              {showtime.movieTitle}
            </h1>
            {movie && (
              <div className="mt-1.5 flex flex-wrap items-center gap-2 text-xs text-[var(--text-secondary)]">
                {movie.genre && <Badge variant="neutral">{movie.genre}</Badge>}
                <span>{movie.durationMinutes} min</span>
                {releaseYear && <span>· {releaseYear}</span>}
              </div>
            )}
          </div>
          <div className="flex flex-col gap-1 text-xs text-[var(--text-secondary)]">
            <span className="inline-flex items-center gap-1.5">
              <MapPin className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
              <span className="truncate">
                {showtime.theaterName} · {showtime.roomName}
              </span>
            </span>
            <span className="inline-flex items-center gap-1.5 font-mono tabular-nums">
              <Clock className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
              <span>
                {formatDateLabel(showtime.startTime)} · {formatTime(showtime.startTime)}
              </span>
            </span>
          </div>
        </div>
      </div>

      {/* Same-movie / same-theater Showtime chips for the selected date */}
      <div className="pt-4 lg:border-b lg:border-[var(--border-subtle)] lg:pb-4">
        <h2 className="text-xs font-medium uppercase tracking-wider text-[var(--text-muted)]">
          Showtimes
        </h2>
        {dateShowtimes.length === 0 ? (
          <p className="mt-2.5 text-xs text-[var(--text-secondary)]">
            No showtimes on this date.
          </p>
        ) : (
          <div className="mt-2.5 flex flex-wrap gap-2">
            {dateShowtimes.map((item) => {
              const isCurrent = item.id === showtime.id;
              return (
                <Link
                  key={item.id}
                  to={`/showtimes/${item.id}`}
                  aria-current={isCurrent ? 'page' : undefined}
                  className={`inline-flex min-h-11 items-center rounded-lg border px-3 font-mono text-xs font-medium tabular-nums transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] lg:min-h-9 ${
                    isCurrent
                      ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--text-secondary)] hover:border-[var(--border-strong)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {formatTime(item.startTime)}
                </Link>
              );
            })}
          </div>
        )}
      </div>

      {/* Desktop-only Selected Seats + Total & Hold CTA (on mobile, Selected Seats renders below SeatGrid and MobileCheckoutBar holds CTA) */}
      <div className="hidden lg:block">
        <div className="border-b border-[var(--border-subtle)] py-4">
          <SelectedSeatsList
            selectedSeats={selectedSeats}
            maxSeats={maxSeats}
            onRemoveSeat={onRemoveSeat}
          />
        </div>

        <div className="pt-4">
          <div className="flex items-baseline justify-between">
            <span className="text-sm text-[var(--text-secondary)]">Total</span>
            <span className="font-mono text-xl font-semibold text-[var(--text-primary)] tabular-nums">
              {formatVnd(totalAmount)}
            </span>
          </div>

          <Button
            variant="primary"
            size="lg"
            loading={holding}
            disabled={!canHold}
            onClick={onHoldSeats}
            className="mt-4 w-full"
          >
            Hold Seats (10:00)
          </Button>
        </div>
      </div>
    </Card>
  );
}
