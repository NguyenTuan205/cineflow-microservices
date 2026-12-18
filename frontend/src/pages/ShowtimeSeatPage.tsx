import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  Calendar,
  ChevronLeft,
  ChevronRight,
  RefreshCw,
} from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
  BookingSummaryPanel,
  SelectedSeatsList,
} from '../components/seat/BookingSummaryPanel';
import { MobileCheckoutBar } from '../components/seat/MobileCheckoutBar';
import { SeatGrid } from '../components/seat/SeatGrid';
import { SeatLegend } from '../components/seat/SeatLegend';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Skeleton } from '../components/ui/Skeleton';
import { useToast } from '../components/ui/Toast';
import { ApiClientError, api } from '../lib/api';
import { buildLoginUrl, useAuth } from '../lib/auth';
import { formatCalendarDateKey } from '../lib/format';
import { buildSeatMatrix, type SeatCell } from '../lib/seatMatrix';
import type {
  BookingResponse,
  CreateBookingRequest,
  MovieResponse,
  ShowtimeResponse,
  ShowtimeSeatResponse,
} from '../lib/types';

const MAX_SEATS = 8;
const POLL_INTERVAL_MS = 5000;

export function draftStorageKey(showtimeId: number): string {
  return `cineflow.seat-draft.${showtimeId}`;
}

function readSeatDraft(showtimeId: number): number[] | null {
  try {
    const raw = sessionStorage.getItem(draftStorageKey(showtimeId));
    if (!raw) return null;
    sessionStorage.removeItem(draftStorageKey(showtimeId));
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return null;
    return parsed.filter((id): id is number => typeof id === 'number' && Number.isInteger(id));
  } catch {
    return null;
  }
}

function writeSeatDraft(showtimeId: number, seatIds: number[]): void {
  try {
    sessionStorage.setItem(draftStorageKey(showtimeId), JSON.stringify(seatIds));
  } catch {
    // Ignore storage quota errors
  }
}

interface DayOption {
  dateKey: string;
  weekday: string;
  dayNumber: string;
}

function buildSevenDayStrip(anchorDateKey: string, weekOffset: number): DayOption[] {
  const parts = /^(\d{4})-(\d{2})-(\d{2})$/.exec(anchorDateKey);
  const baseDate = parts
    ? new Date(Number(parts[1]), Number(parts[2]) - 1, Number(parts[3]))
    : new Date();
  baseDate.setHours(0, 0, 0, 0);
  baseDate.setDate(baseDate.getDate() + weekOffset * 7);

  const days: DayOption[] = [];
  for (let i = 0; i < 7; i += 1) {
    const current = new Date(baseDate);
    current.setDate(baseDate.getDate() + i);
    days.push({
      dateKey: formatCalendarDateKey(current),
      weekday: new Intl.DateTimeFormat('en-US', { weekday: 'short' }).format(current),
      dayNumber: String(current.getDate()),
    });
  }
  return days;
}

export function ShowtimeSeatPage() {
  const { showtimeId: rawShowtimeId } = useParams<{ showtimeId: string }>();
  const parsedShowtimeId = Number(rawShowtimeId);
  const isValidShowtimeId = Number.isInteger(parsedShowtimeId) && parsedShowtimeId > 0;

  const { isAuthenticated } = useAuth();
  const { showToast } = useToast();
  const navigate = useNavigate();

  const [showtime, setShowtime] = useState<ShowtimeResponse | null>(null);
  const [movie, setMovie] = useState<MovieResponse | null>(null);
  const [siblingShowtimes, setSiblingShowtimes] = useState<ShowtimeResponse[]>([]);
  const [seats, setSeats] = useState<ShowtimeSeatResponse[]>([]);
  const [selectedSeatIds, setSelectedSeatIds] = useState<number[]>([]);

  const [initialLoading, setInitialLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [holding, setHolding] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [refreshError, setRefreshError] = useState<string | null>(null);

  const [selectedDateKey, setSelectedDateKey] = useState<string>('');
  const [anchorDateKey, setAnchorDateKey] = useState<string>('');
  const [weekOffset, setWeekOffset] = useState(0);

  const [lastUpdatedAt, setLastUpdatedAt] = useState<number | null>(null);
  const [secondsAgo, setSecondsAgo] = useState(0);
  const [reloadToken, setReloadToken] = useState(0);

  const selectedSeatIdsRef = useRef<number[]>(selectedSeatIds);
  selectedSeatIdsRef.current = selectedSeatIds;

  const activeShowtimeIdRef = useRef<number>(parsedShowtimeId);
  activeShowtimeIdRef.current = parsedShowtimeId;

  const refreshAbortRef = useRef<AbortController | null>(null);

  const applySeatUpdate = useCallback(
    (nextSeats: ShowtimeSeatResponse[], notifyRemoved: boolean) => {
      setSeats(nextSeats);
      setLastUpdatedAt(Date.now());
      setSecondsAgo(0);
      setRefreshError(null);

      const availableMap = new Map<number, ShowtimeSeatResponse>();
      const allMap = new Map<number, ShowtimeSeatResponse>();
      for (const seat of nextSeats) {
        allMap.set(seat.seatId, seat);
        if (seat.status === 'AVAILABLE') {
          availableMap.set(seat.seatId, seat);
        }
      }

      const currentSelected = selectedSeatIdsRef.current;
      if (currentSelected.length === 0) {
        return;
      }

      const kept: number[] = [];
      const removedCodes: string[] = [];
      for (const seatId of currentSelected) {
        if (availableMap.has(seatId)) {
          kept.push(seatId);
        } else {
          removedCodes.push(allMap.get(seatId)?.seatCode ?? `#${seatId}`);
        }
      }

      if (removedCodes.length > 0) {
        setSelectedSeatIds(kept);
        if (notifyRemoved) {
          showToast({
            variant: 'warning',
            title: 'Seats removed',
            message: `${removedCodes.join(', ')} ${removedCodes.length === 1 ? 'is' : 'are'} no longer available and was removed from your selection.`,
          });
        }
      }
    },
    [showToast]
  );

  // Initial load for a showtimeId (clears selected seats & aborts stale refreshes on switch)
  useEffect(() => {
    refreshAbortRef.current?.abort();
    refreshAbortRef.current = null;

    if (!isValidShowtimeId) {
      setInitialLoading(false);
      setLoadError('Invalid Showtime ID.');
      return;
    }

    const controller = new AbortController();
    setInitialLoading(true);
    setLoadError(null);
    setRefreshError(null);
    setMovie(null);
    setSelectedSeatIds([]);
    setWeekOffset(0);

    Promise.all([
      api.get<ShowtimeResponse>(`/api/v1/showtimes/${parsedShowtimeId}`, {
        signal: controller.signal,
      }),
      api.get<ShowtimeSeatResponse[]>(`/api/v1/showtimes/${parsedShowtimeId}/seats`, {
        signal: controller.signal,
      }),
    ])
      .then(([showtimeData, seatsData]) => {
        if (controller.signal.aborted) return;

        setShowtime(showtimeData);
        const dateKey = formatCalendarDateKey(showtimeData.startTime);
        setAnchorDateKey(dateKey);
        setSelectedDateKey(dateKey);

        setSeats(seatsData);
        setLastUpdatedAt(Date.now());
        setSecondsAgo(0);

        const isPast = new Date(showtimeData.startTime).getTime() <= Date.now();
        // Consume guest draft; only restore if showtime has not passed
        const draftIds = readSeatDraft(parsedShowtimeId);
        if (!isPast && draftIds && draftIds.length > 0) {
          const availableIds = new Set(
            seatsData.filter((s) => s.status === 'AVAILABLE').map((s) => s.seatId)
          );
          const restored = draftIds.filter((id) => availableIds.has(id)).slice(0, MAX_SEATS);
          if (restored.length > 0) {
            setSelectedSeatIds(restored);
          }
        }

        // Fetch sibling showtimes and movie metadata (non-blocking for seat map)
        api
          .get<ShowtimeResponse[]>(`/api/v1/showtimes?movieId=${showtimeData.movieId}`, {
            signal: controller.signal,
          })
          .then((siblings) => {
            if (!controller.signal.aborted) {
              setSiblingShowtimes(siblings);
            }
          })
          .catch(() => {
            if (!controller.signal.aborted) {
              setSiblingShowtimes([showtimeData]);
            }
          });

        api
          .get<MovieResponse>(`/api/v1/movies/${showtimeData.movieId}`, {
            signal: controller.signal,
          })
          .then((movieData) => {
            if (!controller.signal.aborted) {
              setMovie(movieData);
            }
          })
          .catch(() => {
            // Optional metadata enrichment; keep showtime.movieTitle fallback
          });
      })
      .catch((err) => {
        if (controller.signal.aborted) return;
        setLoadError(
          err instanceof ApiClientError
            ? err.message
            : 'Unable to load Showtime details. Please try again.'
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setInitialLoading(false);
        }
      });

    return () => {
      controller.abort();
      refreshAbortRef.current?.abort();
    };
  }, [isValidShowtimeId, parsedShowtimeId, reloadToken]);

  const refreshSeats = useCallback(
    async (notifyRemoved = true) => {
      if (!isValidShowtimeId) return;

      refreshAbortRef.current?.abort();
      const controller = new AbortController();
      refreshAbortRef.current = controller;
      const targetShowtimeId = parsedShowtimeId;

      setRefreshing(true);
      try {
        const latestSeats = await api.get<ShowtimeSeatResponse[]>(
          `/api/v1/showtimes/${targetShowtimeId}/seats`,
          { signal: controller.signal }
        );
        if (controller.signal.aborted || activeShowtimeIdRef.current !== targetShowtimeId) {
          return;
        }
        applySeatUpdate(latestSeats, notifyRemoved);
      } catch (err) {
        if (controller.signal.aborted || activeShowtimeIdRef.current !== targetShowtimeId) {
          return;
        }
        setRefreshError(
          err instanceof ApiClientError
            ? err.message
            : 'Failed to refresh seat availability.'
        );
      } finally {
        if (!controller.signal.aborted && activeShowtimeIdRef.current === targetShowtimeId) {
          setRefreshing(false);
        }
      }
    },
    [applySeatUpdate, isValidShowtimeId, parsedShowtimeId]
  );

  const isPastShowtime = showtime ? new Date(showtime.startTime).getTime() <= Date.now() : false;

  // 5-second background polling, pausing while tab is hidden and disabled for past showtimes
  useEffect(() => {
    if (!showtime || initialLoading || isPastShowtime) {
      return;
    }

    let timerId: number | null = null;

    const startPolling = () => {
      if (timerId !== null) return;
      timerId = window.setInterval(() => {
        if (document.visibilityState !== 'hidden') {
          void refreshSeats(true);
        }
      }, POLL_INTERVAL_MS);
    };

    const stopPolling = () => {
      if (timerId !== null) {
        window.clearInterval(timerId);
        timerId = null;
      }
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'hidden') {
        stopPolling();
      } else {
        void refreshSeats(true);
        startPolling();
      }
    };

    if (document.visibilityState !== 'hidden') {
      startPolling();
    }
    document.addEventListener('visibilitychange', handleVisibilityChange);

    return () => {
      stopPolling();
      document.removeEventListener('visibilitychange', handleVisibilityChange);
    };
  }, [initialLoading, isPastShowtime, refreshSeats, showtime]);

  // "Updated Ns ago" ticker
  useEffect(() => {
    if (lastUpdatedAt === null) return;
    const id = window.setInterval(() => {
      setSecondsAgo(Math.max(0, Math.floor((Date.now() - lastUpdatedAt) / 1000)));
    }, 1000);
    return () => window.clearInterval(id);
  }, [lastUpdatedAt]);

  const matrix = useMemo(
    () => buildSeatMatrix(seats, showtime?.basePrice ?? 0),
    [seats, showtime?.basePrice]
  );

  const seatCellMap = useMemo(() => {
    const map = new Map<number, SeatCell>();
    for (const row of matrix.rows) {
      for (const cell of row.cells) {
        if (cell.kind === 'SEAT') {
          map.set(cell.seatId, cell);
        }
      }
    }
    return map;
  }, [matrix]);

  const selectedSeats = useMemo(
    () =>
      selectedSeatIds
        .map((id) => seatCellMap.get(id))
        .filter((cell): cell is SeatCell => cell !== undefined),
    [seatCellMap, selectedSeatIds]
  );

  const totalAmount = useMemo(
    () => selectedSeats.reduce((sum, seat) => sum + seat.price, 0),
    [selectedSeats]
  );

  const sevenDayStrip = useMemo(
    () => (anchorDateKey ? buildSevenDayStrip(anchorDateKey, weekOffset) : []),
    [anchorDateKey, weekOffset]
  );

  const dateShowtimes = useMemo(() => {
    if (!showtime) return [];
    const pool = siblingShowtimes.length > 0 ? siblingShowtimes : [showtime];
    return pool.filter(
      (item) =>
        item.theaterId === showtime.theaterId &&
        formatCalendarDateKey(item.startTime) === selectedDateKey
    );
  }, [selectedDateKey, showtime, siblingShowtimes]);

  const canHold =
    !isPastShowtime && selectedSeats.length > 0 && selectedSeats.length <= MAX_SEATS;

  const handleToggleSeat = useCallback(
    (seat: SeatCell) => {
      const current = selectedSeatIdsRef.current;
      if (current.includes(seat.seatId)) {
        setSelectedSeatIds(current.filter((id) => id !== seat.seatId));
        return;
      }
      if (current.length >= MAX_SEATS) {
        showToast({
          variant: 'warning',
          title: 'Seat limit reached',
          message: `You can hold a maximum of ${MAX_SEATS} seats per Booking.`,
        });
        return;
      }
      setSelectedSeatIds([...current, seat.seatId]);
    },
    [showToast]
  );

  const handleRemoveSeat = useCallback((seatId: number) => {
    setSelectedSeatIds((current) => current.filter((id) => id !== seatId));
  }, []);

  const handleJumpToDate = useCallback((dateKey: string) => {
    if (!dateKey) return;
    setAnchorDateKey(dateKey);
    setSelectedDateKey(dateKey);
    setWeekOffset(0);
  }, []);

  const handleHoldSeats = useCallback(async () => {
    if (!showtime || selectedSeatIds.length === 0 || isPastShowtime) {
      return;
    }

    if (!isAuthenticated) {
      writeSeatDraft(showtime.id, selectedSeatIds);
      navigate(buildLoginUrl(`/showtimes/${showtime.id}`, ''));
      return;
    }

    setHolding(true);
    try {
      const payload: CreateBookingRequest = {
        showtimeId: showtime.id,
        seatIds: selectedSeatIds,
      };
      const booking = await api.post<BookingResponse>('/api/v1/bookings', payload);
      navigate(`/bookings/${booking.bookingId}/pay`);
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.status === 409) {
          showToast({
            variant: 'error',
            title: 'Seat unavailable',
            message: err.message,
          });
          await refreshSeats(false);
        } else if (err.status !== 401 && err.status !== 429) {
          showToast({
            variant: 'error',
            title: 'Could not hold seats',
            message: err.message,
          });
        }
      } else {
        showToast({
          variant: 'error',
          title: 'Could not hold seats',
          message: 'Unexpected error while creating your Seat Hold.',
        });
      }
    } finally {
      setHolding(false);
    }
  }, [isAuthenticated, isPastShowtime, navigate, refreshSeats, selectedSeatIds, showToast, showtime]);

  if (initialLoading) {
    return (
      <div aria-label="Loading showtime seats" className="flex flex-col gap-6">
        <div className="flex gap-2 overflow-hidden">
          {Array.from({ length: 7 }).map((_, idx) => (
            <Skeleton key={idx} variant="rect" className="h-14 w-20 shrink-0" />
          ))}
        </div>
        <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
          <div className="lg:col-span-5">
            <Skeleton variant="card" className="h-96 w-full" />
          </div>
          <div className="lg:col-span-7">
            <Skeleton variant="card" className="h-96 w-full" />
          </div>
        </div>
      </div>
    );
  }

  if (loadError || !showtime) {
    return (
      <Card padding="lg" className="mx-auto max-w-xl">
        <div role="alert" className="flex items-start gap-3 text-[var(--status-danger)]">
          <AlertCircle className="mt-0.5 h-5 w-5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
          <div className="flex-1">
            <h1 className="text-base font-semibold text-[var(--text-primary)]">
              Unable to load Showtime
            </h1>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              {loadError ?? 'The requested Showtime could not be found.'}
            </p>
            <div className="mt-4 flex flex-wrap gap-3">
              {isValidShowtimeId && (
                <Button
                  variant="secondary"
                  size="sm"
                  onClick={() => setReloadToken((n) => n + 1)}
                >
                  Retry
                </Button>
              )}
              <Link
                to="/movies"
                className="inline-flex min-h-11 items-center gap-1.5 rounded-lg border border-[var(--border-subtle)] px-3 text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-elevated)] sm:min-h-8"
              >
                <ArrowLeft className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                Back to Movies
              </Link>
            </div>
          </div>
        </div>
      </Card>
    );
  }

  return (
    <div className="flex flex-col gap-6 pb-24 lg:pb-0">
      {/* Top navigation back + 7-day horizontal date strip with quick date jump */}
      <div className="flex flex-col gap-3">
        <Link
          to="/movies"
          className="inline-flex w-fit items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)] transition-colors hover:text-[var(--text-primary)]"
        >
          <ArrowLeft className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
          Back to Movies
        </Link>

        <div className="flex items-center gap-2">
          <Button
            variant="secondary"
            size="sm"
            aria-label="Previous week"
            onClick={() => setWeekOffset((w) => w - 1)}
          >
            <ChevronLeft className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
          </Button>

          <div
            role="group"
            aria-label="Select date"
            className="flex flex-1 gap-2 overflow-x-auto py-1"
          >
            {sevenDayStrip.map((day) => {
              const isActive = day.dateKey === selectedDateKey;
              return (
                <button
                  key={day.dateKey}
                  type="button"
                  aria-pressed={isActive}
                  onClick={() => setSelectedDateKey(day.dateKey)}
                  className={`flex min-h-11 min-w-[72px] shrink-0 flex-col items-center justify-center rounded-lg border px-3 py-1.5 text-xs transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] ${
                    isActive
                      ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  <span className="text-[11px] uppercase tracking-wide">{day.weekday}</span>
                  <span className="font-mono text-sm font-semibold tabular-nums">
                    {day.dayNumber}
                  </span>
                </button>
              );
            })}
          </div>

          <Button
            variant="secondary"
            size="sm"
            aria-label="Next week"
            onClick={() => setWeekOffset((w) => w + 1)}
          >
            <ChevronRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
          </Button>

          <label
            className="relative inline-flex min-h-11 cursor-pointer items-center gap-1.5 rounded-lg border border-[var(--border-strong)] bg-[var(--bg-surface)] px-2.5 text-xs font-medium text-[var(--text-primary)] transition-colors hover:bg-[var(--bg-elevated)] sm:min-h-8"
            title="Jump to date"
          >
            <Calendar className="h-4 w-4 text-[var(--text-secondary)]" strokeWidth={1.75} aria-hidden="true" />
            <input
              type="date"
              aria-label="Jump to date"
              value={selectedDateKey}
              onChange={(e) => handleJumpToDate(e.target.value)}
              className="w-28 cursor-pointer bg-transparent font-mono text-xs text-[var(--text-primary)] focus-visible:outline-none"
            />
          </label>
        </div>
      </div>

      {/* Past showtime banner */}
      {isPastShowtime && (
        <div
          role="status"
          className="flex items-center gap-2.5 rounded-xl border border-[var(--status-warning)] bg-[var(--status-warning-soft)] px-4 py-3 text-sm text-[var(--status-warning)]"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
          <span>Ticket sales have ended for this Showtime.</span>
        </div>
      )}

      {/* Non-destructive refresh error banner (keeps existing seats visible) */}
      {refreshError && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-4 py-3 text-sm text-[var(--status-danger)]"
        >
          <div className="flex items-center gap-2.5">
            <AlertCircle className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <span>{refreshError}</span>
          </div>
          <Button variant="secondary" size="sm" onClick={() => void refreshSeats(true)}>
            Retry
          </Button>
        </div>
      )}

      {/* Desktop 5:7 two-column layout; Mobile 1-column (movie+chips -> seat map -> selected seats) */}
      <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
        <div className="lg:col-span-5">
          <BookingSummaryPanel
            showtime={showtime}
            movie={movie}
            dateShowtimes={dateShowtimes}
            selectedSeats={selectedSeats}
            totalAmount={totalAmount}
            maxSeats={MAX_SEATS}
            canHold={canHold}
            holding={holding}
            onRemoveSeat={handleRemoveSeat}
            onHoldSeats={() => void handleHoldSeats()}
          />
        </div>

        <div className="flex flex-col gap-5 lg:col-span-7">
          <Card padding="lg" className="flex flex-col gap-6">
            <SeatGrid
              matrix={matrix}
              selectedSeatIds={selectedSeatIds}
              onToggleSeat={handleToggleSeat}
              disabled={isPastShowtime}
            />

            <div className="border-t border-[var(--border-subtle)] pt-4">
              <SeatLegend hasVip={matrix.hasVip} hasCouple={matrix.hasCouple} />
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-subtle)] pt-4">
              <span className="font-mono text-xs text-[var(--text-muted)] tabular-nums">
                {lastUpdatedAt === null
                  ? 'Not updated yet'
                  : secondsAgo === 0
                    ? 'Updated just now'
                    : `Updated ${secondsAgo}s ago`}
              </span>
              <Button
                variant="secondary"
                size="sm"
                loading={refreshing}
                leftIcon={
                  <RefreshCw className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                }
                onClick={() => void refreshSeats(true)}
              >
                Refresh Seats
              </Button>
            </div>
          </Card>

          {/* Mobile-only Selected Seats list positioned below the Seat Grid per §7.3 */}
          <Card padding="lg" className="lg:hidden">
            <SelectedSeatsList
              selectedSeats={selectedSeats}
              maxSeats={MAX_SEATS}
              onRemoveSeat={handleRemoveSeat}
            />
          </Card>
        </div>
      </div>

      {/* Fixed Mobile Checkout Bar (< 1024px) */}
      <MobileCheckoutBar
        seatCount={selectedSeats.length}
        totalAmount={totalAmount}
        disabled={!canHold}
        loading={holding}
        onHoldSeats={() => void handleHoldSeats()}
      />
    </div>
  );
}
