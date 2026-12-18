import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  CheckCircle2,
  CreditCard,
  Loader2,
  RefreshCw,
  RotateCcw,
  ShieldCheck,
  Ticket,
  XCircle,
} from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { Badge, StatusBadge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { CountdownTimer } from '../components/ui/CountdownTimer';
import { Input } from '../components/ui/Input';
import { Modal } from '../components/ui/Modal';
import { Skeleton } from '../components/ui/Skeleton';
import { useToast } from '../components/ui/Toast';
import { ApiClientError, api, createIdempotencyKey } from '../lib/api';
import { formatDateTime, formatVnd } from '../lib/format';
import type {
  BookingResponse,
  CreatePaymentRequest,
  MockPaymentOutcome,
  PaymentResponse,
  ShowtimeResponse,
} from '../lib/types';

type SagaState = 'idle' | 'confirming' | 'confirmed' | 'late_refunded' | 'timeout';

interface SubmittedAttempt {
  key: string;
  payload: CreatePaymentRequest;
  httpStatus: number;
  payment: PaymentResponse;
}

const SAGA_POLL_INTERVAL_MS = 1000;
const SAGA_MAX_ATTEMPTS = 15;
const DEFAULT_FAILURE_REASON = 'MOCK_PAYMENT_DECLINED';

function mergePaymentAttempt(list: PaymentResponse[], next: PaymentResponse): PaymentResponse[] {
  const withoutDuplicate = list.filter((item) => item.paymentId !== next.paymentId);
  return [next, ...withoutDuplicate];
}

export function CheckoutPage() {
  const { bookingId } = useParams<{ bookingId: string }>();
  const { showToast } = useToast();

  const [booking, setBooking] = useState<BookingResponse | null>(null);
  const [showtime, setShowtime] = useState<ShowtimeResponse | null>(null);
  const [payments, setPayments] = useState<PaymentResponse[]>([]);

  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  const [countdownExpired, setCountdownExpired] = useState(false);
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => createIdempotencyKey());
  const [simulateOutcome, setSimulateOutcome] = useState<MockPaymentOutcome>('SUCCESS');
  const [failureReason, setFailureReason] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [paymentError, setPaymentError] = useState<string | null>(null);
  const [lastAttempt, setLastAttempt] = useState<SubmittedAttempt | null>(null);

  const [sagaState, setSagaState] = useState<SagaState>('idle');
  const [pollingPaymentId, setPollingPaymentId] = useState<string | null>(null);
  const [checkingStatus, setCheckingStatus] = useState(false);

  const [cancelModalOpen, setCancelModalOpen] = useState(false);
  const [cancelling, setCancelling] = useState(false);

  const sagaTimerRef = useRef<number | null>(null);
  const sagaAbortRef = useRef<AbortController | null>(null);

  const stopSagaPolling = useCallback(() => {
    if (sagaTimerRef.current !== null) {
      window.clearTimeout(sagaTimerRef.current);
      sagaTimerRef.current = null;
    }
    sagaAbortRef.current?.abort();
    sagaAbortRef.current = null;
  }, []);

  useEffect(() => {
    return () => stopSagaPolling();
  }, [stopSagaPolling]);

  // Initial load for bookingId
  useEffect(() => {
    if (!bookingId) {
      setLoading(false);
      setLoadError('Missing Booking ID.');
      return;
    }

    stopSagaPolling();
    const controller = new AbortController();
    setLoading(true);
    setLoadError(null);
    setShowtime(null);
    setCountdownExpired(false);
    setLastAttempt(null);
    setPaymentError(null);
    setSagaState('idle');
    setPollingPaymentId(null);
    setIdempotencyKey(createIdempotencyKey());

    Promise.all([
      api.get<BookingResponse>(`/api/v1/bookings/${bookingId}`, { signal: controller.signal }),
      api
        .get<PaymentResponse[]>(`/api/v1/payments?bookingId=${encodeURIComponent(bookingId)}`, {
          signal: controller.signal,
        })
        .catch(() => [] as PaymentResponse[]),
    ])
      .then(([bookingData, paymentsData]) => {
        if (controller.signal.aborted) return;
        setBooking(bookingData);
        setPayments(paymentsData);
        setCountdownExpired(
          bookingData.status === 'EXPIRED' || Date.parse(bookingData.expiresAt) <= Date.now()
        );

        if (bookingData.status === 'CONFIRMED') {
          setSagaState('confirmed');
        } else if (paymentsData.some((p) => p.status === 'REFUNDED')) {
          setSagaState('late_refunded');
        }

        // Enrich with showtime details (non-blocking; clean fallback if unavailable)
        api
          .get<ShowtimeResponse>(`/api/v1/showtimes/${bookingData.showtimeId}`, {
            signal: controller.signal,
          })
          .then((showtimeData) => {
            if (!controller.signal.aborted) {
              setShowtime(showtimeData);
            }
          })
          .catch(() => {
            // Fallback to Showtime #<id>
          });
      })
      .catch((err) => {
        if (controller.signal.aborted) return;
        setLoadError(
          err instanceof ApiClientError
            ? err.message
            : 'Unable to load Booking details. Please try again.'
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });

    return () => controller.abort();
  }, [bookingId, reloadToken, stopSagaPolling]);

  const checkSagaStatusOnce = useCallback(
    async (targetBookingId: string, targetPaymentId: string, signal?: AbortSignal) => {
      const [latestBooking, latestPayment] = await Promise.all([
        api.get<BookingResponse>(`/api/v1/bookings/${targetBookingId}`, { signal }),
        api.get<PaymentResponse>(`/api/v1/payments/${targetPaymentId}`, { signal }),
      ]);

      if (signal?.aborted) return 'pending' as const;

      setBooking(latestBooking);
      setPayments((prev) => mergePaymentAttempt(prev, latestPayment));

      if (latestBooking.status === 'CONFIRMED') {
        setSagaState('confirmed');
        return 'settled' as const;
      }
      if (latestBooking.status === 'EXPIRED' || latestPayment.status === 'REFUNDED') {
        setSagaState('late_refunded');
        return 'settled' as const;
      }
      if (latestBooking.status === 'CANCELLED') {
        setSagaState('idle');
        return 'settled' as const;
      }
      return 'pending' as const;
    },
    []
  );

  const startSagaPolling = useCallback(
    (targetBookingId: string, targetPaymentId: string) => {
      stopSagaPolling();
      const controller = new AbortController();
      sagaAbortRef.current = controller;
      setSagaState('confirming');
      setPollingPaymentId(targetPaymentId);

      let attempts = 0;

      const scheduleNext = () => {
        sagaTimerRef.current = window.setTimeout(async () => {
          if (controller.signal.aborted) return;
          attempts += 1;
          try {
            const outcome = await checkSagaStatusOnce(
              targetBookingId,
              targetPaymentId,
              controller.signal
            );
            if (controller.signal.aborted || outcome === 'settled') {
              return;
            }
          } catch {
            if (controller.signal.aborted) return;
          }

          if (attempts >= SAGA_MAX_ATTEMPTS) {
            setSagaState('timeout');
            return;
          }
          scheduleNext();
        }, SAGA_POLL_INTERVAL_MS);
      };

      scheduleNext();
    },
    [checkSagaStatusOnce, stopSagaPolling]
  );

  const submitPayment = useCallback(
    async (key: string, payload: CreatePaymentRequest) => {
      setSubmitting(true);
      setPaymentError(null);
      try {
        const result = await api.postWithMeta<PaymentResponse>('/api/v1/payments', payload, {
          idempotencyKey: key,
        });
        const payment = result.data;
        setLastAttempt({
          key,
          payload,
          httpStatus: result.status,
          payment,
        });
        setPayments((prev) => mergePaymentAttempt(prev, payment));

        if (payment.status === 'SUCCESS') {
          startSagaPolling(payload.bookingId, payment.paymentId);
        } else if (payment.status === 'REFUNDED') {
          setSagaState('late_refunded');
        }
      } catch (err) {
        if (err instanceof ApiClientError) {
          if (err.status !== 401 && err.status !== 429) {
            setPaymentError(err.message);
          }
        } else {
          setPaymentError('Unable to submit Payment. Please try again.');
        }
      } finally {
        setSubmitting(false);
      }
    },
    [startSagaPolling]
  );

  const handlePayNow = useCallback(() => {
    if (!booking) return;
    const normalizedReason =
      simulateOutcome === 'FAILED' ? failureReason.trim() || DEFAULT_FAILURE_REASON : null;
    const payload: CreatePaymentRequest = {
      bookingId: booking.bookingId,
      amount: booking.totalAmount,
      simulateOutcome,
      failureReason: normalizedReason,
    };
    void submitPayment(idempotencyKey, payload);
  }, [booking, failureReason, idempotencyKey, simulateOutcome, submitPayment]);

  const handleRetrySameKey = useCallback(() => {
    if (!lastAttempt) return;
    void submitPayment(lastAttempt.key, lastAttempt.payload);
  }, [lastAttempt, submitPayment]);

  const handleNewPaymentAttempt = useCallback(() => {
    setIdempotencyKey(createIdempotencyKey());
    setLastAttempt(null);
    setPaymentError(null);
  }, []);

  const handleSimulateLatePayment = useCallback(() => {
    if (!booking) return;
    const freshKey = createIdempotencyKey();
    setIdempotencyKey(freshKey);
    const payload: CreatePaymentRequest = {
      bookingId: booking.bookingId,
      amount: booking.totalAmount,
      simulateOutcome: 'SUCCESS',
      failureReason: null,
    };
    void submitPayment(freshKey, payload);
  }, [booking, submitPayment]);

  const handleManualCheckStatus = useCallback(async () => {
    if (!booking || !pollingPaymentId) return;
    setCheckingStatus(true);
    try {
      await checkSagaStatusOnce(booking.bookingId, pollingPaymentId);
    } catch (err) {
      showToast({
        variant: 'error',
        title: 'Status check failed',
        message:
          err instanceof ApiClientError
            ? err.message
            : 'Unable to check Booking status right now.',
      });
    } finally {
      setCheckingStatus(false);
    }
  }, [booking, checkSagaStatusOnce, pollingPaymentId, showToast]);

  const handleConfirmCancel = useCallback(async () => {
    if (!booking) return;
    setCancelling(true);
    try {
      const updated = await api.post<BookingResponse>(
        `/api/v1/bookings/${booking.bookingId}/cancel`
      );
      stopSagaPolling();
      setBooking(updated);
      setSagaState('idle');
      setCancelModalOpen(false);
      showToast({
        variant: 'info',
        title: 'Booking cancelled',
        message: 'Your Seat Hold has been released.',
      });
    } catch (err) {
      if (err instanceof ApiClientError && err.status !== 401 && err.status !== 429) {
        showToast({
          variant: 'error',
          title: 'Could not cancel Booking',
          message: err.message,
        });
      }
    } finally {
      setCancelling(false);
    }
  }, [booking, showToast, stopSagaPolling]);

  if (loading) {
    return (
      <div aria-label="Loading checkout" className="mx-auto flex max-w-4xl flex-col gap-6">
        <Skeleton variant="text" className="h-8 w-56" />
        <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
          <div className="lg:col-span-5">
            <Skeleton variant="card" className="h-72 w-full" />
          </div>
          <div className="lg:col-span-7">
            <Skeleton variant="card" className="h-80 w-full" />
          </div>
        </div>
      </div>
    );
  }

  if (loadError || !booking) {
    return (
      <Card padding="lg" className="mx-auto max-w-xl">
        <div role="alert" className="flex items-start gap-3 text-[var(--status-danger)]">
          <AlertCircle className="mt-0.5 h-5 w-5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
          <div className="flex-1">
            <h1 className="text-base font-semibold text-[var(--text-primary)]">
              Unable to load Checkout
            </h1>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              {loadError ?? 'The requested Booking could not be found.'}
            </p>
            <div className="mt-4 flex flex-wrap gap-3">
              <Button variant="secondary" size="sm" onClick={() => setReloadToken((n) => n + 1)}>
                Retry
              </Button>
              <Link
                to="/bookings"
                className="inline-flex min-h-11 items-center gap-1.5 rounded-lg border border-[var(--border-subtle)] px-3 text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-elevated)] sm:min-h-8"
              >
                <ArrowLeft className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                My Bookings
              </Link>
            </div>
          </div>
        </div>
      </Card>
    );
  }

  const isExpired = booking.status === 'EXPIRED' || countdownExpired;
  const isPending = booking.status === 'PENDING';
  const isConfirmed = booking.status === 'CONFIRMED' || sagaState === 'confirmed';
  const isCancelled = booking.status === 'CANCELLED';
  const isLateRefunded = sagaState === 'late_refunded';
  const hasFailedAttempt = lastAttempt?.payment.status === 'FAILED';
  const canPay =
    isPending && !isExpired && !isLateRefunded && sagaState === 'idle' && !hasFailedAttempt;

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <Link
            to="/bookings"
            className="inline-flex items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)] hover:text-[var(--text-primary)]"
          >
            <ArrowLeft className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
            My Bookings
          </Link>
          <div className="mt-2 flex flex-wrap items-center gap-3">
            <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
              Booking Checkout
            </h1>
            <StatusBadge status={booking.status} />
          </div>
          <p className="mt-1 font-mono text-xs text-[var(--text-muted)]">{booking.bookingId}</p>
        </div>

        {isPending && !isConfirmed && !isLateRefunded && (
          <CountdownTimer
            expiresAt={booking.expiresAt}
            label="Seat Hold"
            onExpire={() => setCountdownExpired(true)}
          />
        )}
      </div>

      {/* Status Banners */}
      {sagaState === 'confirming' && (
        <div
          role="status"
          className="flex items-center gap-3 rounded-xl border border-[var(--accent-primary)] bg-[var(--accent-soft)] px-4 py-3.5 text-sm text-[var(--text-primary)]"
        >
          <Loader2
            className="h-4 w-4 shrink-0 animate-spin text-[var(--accent-primary)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <span>Payment accepted — confirming Booking asynchronously...</span>
        </div>
      )}

      {isConfirmed && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-success)] bg-[var(--status-success-soft)] px-4 py-3.5 text-sm text-[var(--status-success)]"
        >
          <div className="flex items-center gap-2.5">
            <CheckCircle2 className="h-5 w-5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <span className="font-medium">Booking confirmed! Your Digital Ticket is ready.</span>
          </div>
          <Link
            to="/bookings"
            className="inline-flex min-h-11 items-center gap-1.5 rounded-lg bg-[var(--accent-primary)] px-4 text-xs font-medium text-white transition-colors hover:bg-[var(--accent-hover)] sm:min-h-9"
          >
            <Ticket className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            View Digital Ticket
          </Link>
        </div>
      )}

      {isLateRefunded && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-warning)] bg-[var(--status-warning-soft)] px-4 py-3.5 text-sm text-[var(--status-warning)]"
        >
          <div className="flex items-start gap-2.5">
            <RotateCcw className="mt-0.5 h-5 w-5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <div>
              <p className="font-semibold">Late Payment Refunded</p>
              <p className="mt-0.5 text-xs opacity-90">
                Your Seat Hold expired before confirmation arrived, so this Payment was
                automatically refunded.
              </p>
            </div>
          </div>
          <Link
            to={`/showtimes/${booking.showtimeId}`}
            className="inline-flex min-h-11 items-center rounded-lg border border-[var(--border-strong)] bg-[var(--bg-surface)] px-4 text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-elevated)] sm:min-h-9"
          >
            Select Seats Again
          </Link>
        </div>
      )}

      {sagaState === 'timeout' && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-warning)] bg-[var(--status-warning-soft)] px-4 py-3.5 text-sm text-[var(--status-warning)]"
        >
          <span>Confirmation is taking longer than usual. You can check status again or view My Bookings.</span>
          <div className="flex items-center gap-2">
            <Button
              variant="secondary"
              size="sm"
              loading={checkingStatus}
              onClick={() => void handleManualCheckStatus()}
            >
              Check Status
            </Button>
            <Link
              to="/bookings"
              className="inline-flex min-h-11 items-center rounded-lg border border-[var(--border-strong)] bg-[var(--bg-surface)] px-3 text-xs font-medium text-[var(--text-primary)] hover:bg-[var(--bg-elevated)] sm:min-h-8"
            >
              My Bookings
            </Link>
          </div>
        </div>
      )}

      {isCancelled && (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--border-strong)] bg-[var(--bg-surface)] px-4 py-3.5 text-sm text-[var(--text-secondary)]"
        >
          <div className="flex items-center gap-2.5">
            <XCircle className="h-5 w-5 shrink-0 text-[var(--status-danger)]" strokeWidth={1.75} aria-hidden="true" />
            <span>This Booking has been cancelled and its Showtime Seats were released.</span>
          </div>
          <div className="flex items-center gap-2">
            <Link
              to="/movies"
              className="inline-flex min-h-11 items-center rounded-lg bg-[var(--accent-primary)] px-4 text-xs font-medium text-white hover:bg-[var(--accent-hover)] sm:min-h-9"
            >
              Browse Movies
            </Link>
          </div>
        </div>
      )}

      {isExpired && !isConfirmed && !isCancelled && !isLateRefunded && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-4 py-3.5 text-sm text-[var(--status-danger)]"
        >
          <div className="flex items-start gap-2.5">
            <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <div>
              <p className="font-semibold">Your Seat Hold has expired</p>
              <p className="mt-0.5 text-xs opacity-90">
                Payment is disabled for expired Seat Holds. Please select seats again.
              </p>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Link
              to={`/showtimes/${booking.showtimeId}`}
              className="inline-flex min-h-11 items-center rounded-lg bg-[var(--accent-primary)] px-4 text-xs font-medium text-white hover:bg-[var(--accent-hover)] sm:min-h-9"
            >
              Select Seats Again
            </Link>
            {import.meta.env.DEV && sagaState === 'idle' && (
              <Button
                variant="secondary"
                size="sm"
                loading={submitting}
                onClick={handleSimulateLatePayment}
              >
                Simulate Late Payment (Demo)
              </Button>
            )}
          </div>
        </div>
      )}

      {/* Main 2-column Checkout Grid */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
        {/* Left: Booking Summary */}
        <div className="lg:col-span-5">
          <Card padding="lg" className="flex flex-col gap-5">
            <div>
              <h2 className="text-xs font-medium uppercase tracking-wider text-[var(--text-muted)]">
                Booking Summary
              </h2>
              <p className="mt-2 text-lg font-semibold text-[var(--text-primary)]">
                {showtime ? showtime.movieTitle : `Showtime #${booking.showtimeId}`}
              </p>
              {showtime && (
                <div className="mt-1 flex flex-col gap-0.5 text-xs text-[var(--text-secondary)]">
                  <span>
                    {showtime.theaterName} · {showtime.roomName}
                  </span>
                  <span className="font-mono tabular-nums">
                    {formatDateTime(showtime.startTime)}
                  </span>
                </div>
              )}
            </div>

            <div className="border-t border-[var(--border-subtle)] pt-4">
              <h3 className="text-xs font-medium uppercase tracking-wider text-[var(--text-muted)]">
                Booking Items ({booking.items.length})
              </h3>
              <ul className="mt-2.5 flex flex-col gap-2">
                {booking.items.map((item) => (
                  <li
                    key={item.showtimeSeatId}
                    className="flex items-center justify-between rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 py-2 text-xs"
                  >
                    <span className="font-mono font-semibold text-[var(--text-primary)]">
                      {item.seatCode}
                    </span>
                    <span className="font-mono text-[var(--text-secondary)] tabular-nums">
                      {formatVnd(item.price)}
                    </span>
                  </li>
                ))}
              </ul>
            </div>

            <div className="flex items-baseline justify-between border-t border-[var(--border-subtle)] pt-4">
              <span className="text-sm text-[var(--text-secondary)]">Total Amount</span>
              <span className="font-mono text-xl font-semibold text-[var(--text-primary)] tabular-nums">
                {formatVnd(booking.totalAmount)}
              </span>
            </div>

            {isPending && !isExpired && !isConfirmed && !isLateRefunded && (
              <div className="border-t border-[var(--border-subtle)] pt-4">
                <Button
                  variant="destructive"
                  size="sm"
                  disabled={sagaState === 'confirming' || submitting}
                  onClick={() => setCancelModalOpen(true)}
                  className="w-full"
                >
                  Cancel Booking
                </Button>
              </div>
            )}
          </Card>
        </div>

        {/* Right: Payment Simulation + Idempotency & Attempts */}
        <div className="flex flex-col gap-6 lg:col-span-7">
          <Card padding="lg" className="flex flex-col gap-5">
            <div className="flex items-center gap-2">
              <CreditCard
                className="h-4 w-4 text-[var(--accent-primary)]"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <h2 className="text-base font-semibold text-[var(--text-primary)]">
                Payment Simulation
              </h2>
            </div>

            {paymentError && (
              <div
                role="alert"
                className="flex items-start gap-2.5 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3.5 py-3 text-sm text-[var(--status-danger)]"
              >
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                <span>{paymentError}</span>
              </div>
            )}

            {hasFailedAttempt && lastAttempt && (
              <div
                role="alert"
                className="flex flex-col gap-3 rounded-xl border border-[var(--status-danger)] bg-[var(--status-danger-soft)] p-4 text-sm text-[var(--status-danger)]"
              >
                <div className="flex items-start gap-2.5">
                  <XCircle className="mt-0.5 h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                  <div>
                    <p className="font-semibold">Payment failed — Booking remains PENDING</p>
                    <p className="mt-0.5 font-mono text-xs">
                      Reason: {lastAttempt.payment.failureReason ?? DEFAULT_FAILURE_REASON}
                    </p>
                  </div>
                </div>
                <div className="flex flex-wrap gap-2.5">
                  <Button
                    variant="secondary"
                    size="sm"
                    loading={submitting}
                    disabled={isExpired}
                    leftIcon={<RefreshCw className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />}
                    onClick={handleRetrySameKey}
                  >
                    Retry Same Key
                  </Button>
                  <Button
                    variant="primary"
                    size="sm"
                    disabled={submitting || isExpired}
                    onClick={handleNewPaymentAttempt}
                  >
                    New Payment Attempt
                  </Button>
                </div>
              </div>
            )}

            <fieldset
              disabled={!canPay || submitting}
              className="flex flex-col gap-4 disabled:opacity-60"
            >
              <legend className="text-xs font-medium uppercase tracking-wider text-[var(--text-muted)]">
                Mock Outcome
              </legend>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <label
                  className={`flex min-h-11 cursor-pointer items-center gap-3 rounded-lg border px-3.5 py-2.5 text-sm transition-colors ${
                    simulateOutcome === 'SUCCESS'
                      ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--text-primary)]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--text-secondary)]'
                  }`}
                >
                  <input
                    type="radio"
                    name="simulateOutcome"
                    value="SUCCESS"
                    checked={simulateOutcome === 'SUCCESS'}
                    onChange={() => setSimulateOutcome('SUCCESS')}
                    className="accent-[var(--accent-primary)]"
                  />
                  <span>Simulate Success</span>
                </label>

                <label
                  className={`flex min-h-11 cursor-pointer items-center gap-3 rounded-lg border px-3.5 py-2.5 text-sm transition-colors ${
                    simulateOutcome === 'FAILED'
                      ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--text-primary)]'
                      : 'border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--text-secondary)]'
                  }`}
                >
                  <input
                    type="radio"
                    name="simulateOutcome"
                    value="FAILED"
                    checked={simulateOutcome === 'FAILED'}
                    onChange={() => setSimulateOutcome('FAILED')}
                    className="accent-[var(--accent-primary)]"
                  />
                  <span>Simulate Failure</span>
                </label>
              </div>

              {simulateOutcome === 'FAILED' && (
                <Input
                  label="Failure Reason (optional)"
                  name="failureReason"
                  placeholder={DEFAULT_FAILURE_REASON}
                  value={failureReason}
                  onChange={(e) => setFailureReason(e.target.value)}
                  helperText="Defaults to MOCK_PAYMENT_DECLINED when left blank."
                />
              )}
            </fieldset>

            <Button
              variant="primary"
              size="lg"
              loading={submitting}
              disabled={!canPay}
              onClick={handlePayNow}
              className="w-full"
            >
              Pay Now · {formatVnd(booking.totalAmount)}
            </Button>
          </Card>

          {/* Payment Attempts & Idempotency Diagnostics */}
          <Card padding="lg" className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <ShieldCheck
                  className="h-4 w-4 text-[var(--text-secondary)]"
                  strokeWidth={1.75}
                  aria-hidden="true"
                />
                <h2 className="text-sm font-semibold text-[var(--text-primary)]">
                  Payment Attempts & Idempotency
                </h2>
              </div>

              {lastAttempt && (
                <Badge variant={lastAttempt.httpStatus === 200 ? 'warning' : 'accent'}>
                  {lastAttempt.httpStatus === 200
                    ? '200 Idempotent Replay'
                    : `${lastAttempt.httpStatus} Created`}
                </Badge>
              )}
            </div>

            <div className="rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-canvas)] px-3.5 py-2.5">
              <span className="block text-[11px] uppercase tracking-wider text-[var(--text-muted)]">
                Active Idempotency-Key
              </span>
              <span className="mt-0.5 block break-all font-mono text-xs text-[var(--text-primary)]">
                {idempotencyKey}
              </span>
            </div>

            {payments.length === 0 ? (
              <p className="text-xs text-[var(--text-muted)]">
                No Payment attempts recorded for this Booking yet.
              </p>
            ) : (
              <ul className="flex flex-col gap-2">
                {payments.map((attempt) => (
                  <li
                    key={attempt.paymentId}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 py-2.5 text-xs"
                  >
                    <div className="flex flex-col gap-0.5">
                      <div className="flex items-center gap-2">
                        <StatusBadge status={attempt.status} />
                        <span className="font-mono text-[var(--text-primary)] tabular-nums">
                          {formatVnd(attempt.amount)}
                        </span>
                      </div>
                      <span className="font-mono text-[11px] text-[var(--text-muted)]">
                        Key: {attempt.idempotencyKey}
                      </span>
                      {attempt.failureReason && (
                        <span className="font-mono text-[11px] text-[var(--status-danger)]">
                          {attempt.failureReason}
                        </span>
                      )}
                    </div>
                    <span className="font-mono text-[11px] text-[var(--text-secondary)] tabular-nums">
                      {formatDateTime(attempt.createdAt)}
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      </div>

      {/* Cancel Booking Confirmation Modal */}
      <Modal
        open={cancelModalOpen}
        onClose={() => !cancelling && setCancelModalOpen(false)}
        title="Cancel Booking?"
        description="This action cannot be undone."
        footer={
          <>
            <Button
              variant="ghost"
              size="sm"
              disabled={cancelling}
              onClick={() => setCancelModalOpen(false)}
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
