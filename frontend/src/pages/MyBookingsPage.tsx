import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AlertCircle,
  Calendar,
  CreditCard,
  MapPin,
  QrCode,
  Ticket,
} from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { Link } from 'react-router-dom';
import { Badge, StatusBadge } from '../components/ui/Badge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Modal } from '../components/ui/Modal';
import { Skeleton } from '../components/ui/Skeleton';
import { useToast } from '../components/ui/Toast';
import { ApiClientError, api } from '../lib/api';
import { formatDateTime, formatVnd } from '../lib/format';
import type { BookingResponse, BookingStatus, ShowtimeResponse } from '../lib/types';

type FilterTab = 'ALL' | BookingStatus;

const STATUS_TABS: Array<{ key: FilterTab; label: string }> = [
  { key: 'ALL', label: 'All' },
  { key: 'PENDING', label: 'PENDING' },
  { key: 'CONFIRMED', label: 'CONFIRMED' },
  { key: 'CANCELLED', label: 'CANCELLED' },
  { key: 'EXPIRED', label: 'EXPIRED' },
];

export function MyBookingsPage() {
  const { showToast } = useToast();

  const [bookings, setBookings] = useState<BookingResponse[]>([]);
  const [showtimesById, setShowtimesById] = useState<Map<number, ShowtimeResponse>>(
    () => new Map()
  );
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  const [activeTab, setActiveTab] = useState<FilterTab>('ALL');
  const [ticketBooking, setTicketBooking] = useState<BookingResponse | null>(null);
  const [cancelTarget, setCancelTarget] = useState<BookingResponse | null>(null);
  const [cancelling, setCancelling] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError(null);

    Promise.all([
      api.get<BookingResponse[]>('/api/v1/bookings', { signal: controller.signal }),
      api
        .get<ShowtimeResponse[]>('/api/v1/showtimes', { signal: controller.signal })
        .catch(() => [] as ShowtimeResponse[]),
    ])
      .then(([bookingsData, showtimesData]) => {
        if (controller.signal.aborted) return;
        setBookings(bookingsData);
        const index = new Map<number, ShowtimeResponse>();
        for (const showtime of showtimesData) {
          index.set(showtime.id, showtime);
        }
        setShowtimesById(index);
      })
      .catch((err) => {
        if (controller.signal.aborted) return;
        setError(
          err instanceof ApiClientError
            ? err.message
            : 'Unable to load your Bookings. Please try again.'
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => controller.abort();
  }, [reloadToken]);

  const statusCounts = useMemo(() => {
    const counts: Record<FilterTab, number> = {
      ALL: bookings.length,
      PENDING: 0,
      CONFIRMED: 0,
      CANCELLED: 0,
      EXPIRED: 0,
    };
    for (const booking of bookings) {
      counts[booking.status] += 1;
    }
    return counts;
  }, [bookings]);

  const filteredBookings = useMemo(() => {
    if (activeTab === 'ALL') {
      return bookings;
    }
    return bookings.filter((booking) => booking.status === activeTab);
  }, [activeTab, bookings]);

  const handleConfirmCancel = useCallback(async () => {
    if (!cancelTarget) return;
    setCancelling(true);
    try {
      const updated = await api.post<BookingResponse>(
        `/api/v1/bookings/${cancelTarget.bookingId}/cancel`
      );
      setBookings((current) =>
        current.map((item) => (item.bookingId === updated.bookingId ? updated : item))
      );
      setCancelTarget(null);
      showToast({
        variant: 'info',
        title: 'Booking cancelled',
        message: 'Your Seat Hold has been released.',
      });
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.status !== 401 && err.status !== 429) {
          showToast({
            variant: 'error',
            title: 'Could not cancel Booking',
            message: err.message,
          });
        }
      } else {
        showToast({
          variant: 'error',
          title: 'Could not cancel Booking',
          message: 'Unexpected error while cancelling your Booking.',
        });
      }
    } finally {
      setCancelling(false);
    }
  }, [cancelTarget, showToast]);

  const ticketShowtime = ticketBooking
    ? showtimesById.get(ticketBooking.showtimeId) ?? null
    : null;

  const ticketQrValue = ticketBooking
    ? JSON.stringify({
        bookingId: ticketBooking.bookingId,
        showtimeId: ticketBooking.showtimeId,
        seats: ticketBooking.items.map((item) => item.seatCode),
        status: ticketBooking.status,
      })
    : '';

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6">
      <header className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
            My Bookings
          </h1>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            Track your Bookings, resume PENDING Payments, and access Digital Tickets.
          </p>
        </div>

        {bookings.length > 0 && (
          <Link to="/movies" className={buttonClasses({ variant: 'secondary', size: 'sm' })}>
            Browse Movies
          </Link>
        )}
      </header>

      {/* Status Filter Tabs */}
      {!loading && bookings.length > 0 && (
        <div
          role="group"
          aria-label="Filter Bookings by status"
          className="flex flex-wrap items-center gap-2"
        >
          {STATUS_TABS.map((tab) => {
            const active = activeTab === tab.key;
            return (
              <button
                key={tab.key}
                type="button"
                aria-pressed={active}
                onClick={() => setActiveTab(tab.key)}
                className={`min-h-11 rounded-full border px-3.5 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-9 ${
                  active
                    ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                    : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)]'
                }`}
              >
                {tab.label} ({statusCounts[tab.key]})
              </button>
            );
          })}
        </div>
      )}

      {error && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-4 py-3 text-sm text-[var(--status-danger)]"
        >
          <div className="flex items-center gap-2.5">
            <AlertCircle className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <span>{error}</span>
          </div>
          <Button variant="secondary" size="sm" onClick={() => setReloadToken((n) => n + 1)}>
            Retry
          </Button>
        </div>
      )}

      {loading ? (
        <div aria-label="Loading bookings" className="flex flex-col gap-4">
          {Array.from({ length: 3 }).map((_, index) => (
            <Skeleton key={index} variant="card" className="h-36 w-full" />
          ))}
        </div>
      ) : bookings.length === 0 && !error ? (
        <Card padding="lg" className="flex flex-col items-center justify-center py-12 text-center">
          <Ticket
            className="h-10 w-10 text-[var(--text-muted)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <p className="mt-3 text-base font-medium text-[var(--text-primary)]">No bookings yet</p>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            Browse movies and hold Showtime Seats to create your first Booking.
          </p>
          <Link
            to="/movies"
            className={buttonClasses({ variant: 'primary', size: 'md', className: 'mt-5' })}
          >
            Browse Movies
          </Link>
        </Card>
      ) : filteredBookings.length === 0 && !error ? (
        <Card padding="lg" className="flex flex-col items-center justify-center py-10 text-center">
          <p className="text-sm font-medium text-[var(--text-primary)]">
            No {activeTab.toLowerCase()} bookings
          </p>
          <Button
            variant="secondary"
            size="sm"
            className="mt-3"
            onClick={() => setActiveTab('ALL')}
          >
            Show All Bookings
          </Button>
        </Card>
      ) : (
        <div className="flex flex-col gap-4">
          {filteredBookings.map((booking) => {
            const showtime = showtimesById.get(booking.showtimeId);
            return (
              <Card key={booking.bookingId} padding="lg">
                <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
                  <div className="flex min-w-0 flex-1 flex-col gap-2">
                    <div className="flex flex-wrap items-center gap-2.5">
                      <StatusBadge status={booking.status} />
                      <span className="font-mono text-xs text-[var(--text-muted)]">
                        {booking.bookingId}
                      </span>
                    </div>

                    <h2 className="text-lg font-semibold text-[var(--text-primary)]">
                      {showtime ? showtime.movieTitle : `Showtime #${booking.showtimeId}`}
                    </h2>

                    {showtime && (
                      <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-[var(--text-secondary)]">
                        <span className="inline-flex items-center gap-1.5">
                          <MapPin className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          <span>
                            {showtime.theaterName} · {showtime.roomName}
                          </span>
                        </span>
                        <span className="inline-flex items-center gap-1.5 font-mono tabular-nums">
                          <Calendar className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          <span>{formatDateTime(showtime.startTime)}</span>
                        </span>
                      </div>
                    )}

                    <div className="mt-1 flex flex-wrap items-center gap-1.5">
                      {booking.items.map((item) => (
                        <Badge
                          key={item.showtimeSeatId}
                          variant="neutral"
                          className="font-mono"
                        >
                          {item.seatCode}
                        </Badge>
                      ))}
                    </div>
                  </div>

                  <div className="flex flex-col items-start gap-3 sm:items-end">
                    <div className="sm:text-right">
                      <p className="font-mono text-lg font-semibold text-[var(--text-primary)] tabular-nums">
                        {formatVnd(booking.totalAmount)}
                      </p>
                      <p className="mt-0.5 font-mono text-[11px] text-[var(--text-muted)] tabular-nums">
                        Created {formatDateTime(booking.createdAt)}
                      </p>
                    </div>

                    <div className="flex flex-wrap items-center gap-2">
                      {booking.status === 'PENDING' && (
                        <>
                          <Link
                            to={`/bookings/${booking.bookingId}/pay`}
                            className={buttonClasses({ variant: 'primary', size: 'sm' })}
                          >
                            <CreditCard className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                            Continue Payment
                          </Link>
                          <Button
                            variant="destructive"
                            size="sm"
                            onClick={() => setCancelTarget(booking)}
                          >
                            Cancel Booking
                          </Button>
                        </>
                      )}

                      {booking.status === 'CONFIRMED' && (
                        <Button
                          variant="secondary"
                          size="sm"
                          leftIcon={
                            <QrCode className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          }
                          onClick={() => setTicketBooking(booking)}
                        >
                          View Digital Ticket
                        </Button>
                      )}
                    </div>
                  </div>
                </div>
              </Card>
            );
          })}
        </div>
      )}

      {/* Digital Ticket QR Modal */}
      <Modal
        open={ticketBooking !== null}
        onClose={() => setTicketBooking(null)}
        title="Digital Ticket"
        description="Present this QR code at the cinema entrance."
        footer={
          <Button variant="secondary" size="sm" onClick={() => setTicketBooking(null)}>
            Close
          </Button>
        }
      >
        {ticketBooking && (
          <div className="flex flex-col items-center gap-5">
            <div
              data-testid="ticket-qr"
              className="rounded-xl border border-[var(--border-subtle)] bg-white p-4"
            >
              <QRCodeSVG
                value={ticketQrValue}
                size={180}
                level="M"
                title={`QR code for Booking ${ticketBooking.bookingId}`}
              />
            </div>

            <div className="w-full space-y-2.5 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] p-4 text-xs">
              <div className="flex items-center justify-between gap-2">
                <span className="text-[var(--text-muted)]">Movie</span>
                <span className="font-semibold text-[var(--text-primary)]">
                  {ticketShowtime
                    ? ticketShowtime.movieTitle
                    : `Showtime #${ticketBooking.showtimeId}`}
                </span>
              </div>
              {ticketShowtime && (
                <>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[var(--text-muted)]">Theater</span>
                    <span className="text-[var(--text-primary)]">
                      {ticketShowtime.theaterName} · {ticketShowtime.roomName}
                    </span>
                  </div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[var(--text-muted)]">Showtime</span>
                    <span className="font-mono text-[var(--text-primary)] tabular-nums">
                      {formatDateTime(ticketShowtime.startTime)}
                    </span>
                  </div>
                </>
              )}
              <div className="flex items-center justify-between gap-2">
                <span className="text-[var(--text-muted)]">Seats</span>
                <span className="font-mono font-semibold text-[var(--text-primary)]">
                  {ticketBooking.items.map((item) => item.seatCode).join(', ')}
                </span>
              </div>
              <div className="flex items-center justify-between gap-2">
                <span className="text-[var(--text-muted)]">Total</span>
                <span className="font-mono font-semibold text-[var(--text-primary)] tabular-nums">
                  {formatVnd(ticketBooking.totalAmount)}
                </span>
              </div>
              <div className="border-t border-[var(--border-subtle)] pt-2">
                <span className="block text-[10px] uppercase tracking-wider text-[var(--text-muted)]">
                  Booking ID
                </span>
                <span className="mt-0.5 block break-all font-mono text-[11px] text-[var(--text-secondary)]">
                  {ticketBooking.bookingId}
                </span>
              </div>
            </div>
          </div>
        )}
      </Modal>

      {/* Cancel Booking Confirmation Modal */}
      <Modal
        open={cancelTarget !== null}
        onClose={() => !cancelling && setCancelTarget(null)}
        title="Cancel Booking?"
        description="This action cannot be undone."
        footer={
          <>
            <Button
              variant="ghost"
              size="sm"
              disabled={cancelling}
              onClick={() => setCancelTarget(null)}
            >
              Keep Booking
            </Button>
            <Button
              variant="destructive"
              size="sm"
              loading={cancelling}
              onClick={() => void handleConfirmCancel()}
            >
              Yes, Cancel Booking
            </Button>
          </>
        }
      >
        <p className="text-sm text-[var(--text-secondary)]">
          Cancelling this Booking will immediately release your Seat Hold so other customers can
          select these Showtime Seats.
        </p>
      </Modal>
    </div>
  );
}
