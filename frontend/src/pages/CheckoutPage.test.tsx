import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge, AppRoutes } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import type { BookingResponse, PaymentResponse, ShowtimeResponse } from '../lib/types';

function LocationProbe() {
  const location = useLocation();
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>;
}

function renderCheckoutApp(bookingId = 'booking-uuid-1') {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <ApiToastBridge />
        <MemoryRouter initialEntries={[`/bookings/${bookingId}/pay`]}>
          <AuthProvider>
            <AppRoutes />
            <LocationProbe />
          </AuthProvider>
        </MemoryRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const CUSTOMER_USER: UserSummary = {
  id: 7,
  email: 'alice@example.com',
  fullName: 'Alice Customer',
  role: 'CUSTOMER',
};

const SHOWTIME_10: ShowtimeResponse = {
  id: 10,
  movieId: 1,
  movieTitle: 'Dune: Part Two',
  roomId: 2,
  roomName: 'Room 1',
  theaterId: 1,
  theaterName: 'CineFlow District 1',
  startTime: '2099-04-12T19:00:00+07:00',
  endTime: '2099-04-12T21:46:00+07:00',
  basePrice: 90000,
  createdAt: '2026-04-01T10:00:00+07:00',
};

function makeBooking(overrides: Partial<BookingResponse> = {}): BookingResponse {
  return {
    bookingId: 'booking-uuid-1',
    showtimeId: 10,
    userId: 7,
    totalAmount: 180000,
    status: 'PENDING',
    expiresAt: new Date(Date.now() + 5 * 60 * 1000).toISOString(),
    createdAt: new Date().toISOString(),
    items: [
      { showtimeSeatId: 101, seatCode: 'A1', price: 90000 },
      { showtimeSeatId: 102, seatCode: 'A2', price: 90000 },
    ],
    ...overrides,
  };
}

function makePayment(overrides: Partial<PaymentResponse> = {}): PaymentResponse {
  return {
    paymentId: 'pay-uuid-1',
    bookingId: 'booking-uuid-1',
    userId: 7,
    idempotencyKey: 'key-1',
    amount: 180000,
    status: 'SUCCESS',
    failureReason: null,
    createdAt: new Date().toISOString(),
    updatedAt: new Date().toISOString(),
    ...overrides,
  };
}

function seedAuthenticatedUser() {
  sessionStorage.setItem(
    AUTH_STORAGE_KEY,
    JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
  );
}

describe('CheckoutPage (/bookings/:bookingId/pay)', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    resetApiHandlers();
    seedAuthenticatedUser();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('submits SUCCESS Payment and polls Saga until Booking transitions to CONFIRMED', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });

    let bookingPollCount = 0;
    const pendingBooking = makeBooking();
    const confirmedBooking = makeBooking({ status: 'CONFIRMED' });
    const successPayment = makePayment({ status: 'SUCCESS' });

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1')) {
        bookingPollCount += 1;
        return jsonResponse(bookingPollCount >= 2 ? confirmedBooking : pendingBooking);
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.includes('/api/v1/payments?bookingId=booking-uuid-1')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/v1/payments') && init?.method === 'POST') {
        const headers = new Headers(init.headers);
        const key = headers.get('Idempotency-Key') ?? 'missing';
        return jsonResponse({ ...successPayment, idempotencyKey: key }, 201);
      }
      if (url.endsWith('/api/v1/payments/pay-uuid-1')) {
        return jsonResponse(successPayment);
      }
      return jsonResponse({}, 404);
    });

    renderCheckoutApp();

    expect(await screen.findByText('Dune: Part Two')).toBeInTheDocument();
    expect(screen.getAllByText('180,000 VND').length).toBeGreaterThanOrEqual(1);

    await user.click(screen.getByRole('button', { name: /pay now/i }));

    expect(await screen.findByText(/confirming booking/i)).toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1100);
    });

    expect(await screen.findByText(/booking confirmed/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /view digital ticket/i })).toHaveAttribute(
      'href',
      '/bookings'
    );
  });

  it('handles FAILED Payment, Retry Same Key (200 replay with exact payload), and New Payment Attempt (201)', async () => {
    const user = userEvent.setup();
    const pendingBooking = makeBooking();
    const submittedKeys: string[] = [];
    const submittedBodies: string[] = [];

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1')) {
        return jsonResponse(pendingBooking);
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.includes('/api/v1/payments?bookingId=booking-uuid-1')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/v1/payments') && init?.method === 'POST') {
        const headers = new Headers(init.headers);
        const key = headers.get('Idempotency-Key') ?? '';
        const bodyText = String(init.body ?? '');
        const isReplay = submittedKeys.includes(key);
        submittedKeys.push(key);
        submittedBodies.push(bodyText);

        const parsed = JSON.parse(bodyText);
        return jsonResponse(
          makePayment({
            paymentId: isReplay ? 'pay-failed-1' : `pay-${submittedKeys.length}`,
            idempotencyKey: key,
            status: parsed.simulateOutcome,
            failureReason:
              parsed.simulateOutcome === 'FAILED'
                ? (parsed.failureReason || 'MOCK_PAYMENT_DECLINED')
                : null,
          }),
          isReplay ? 200 : 201
        );
      }
      if (url.includes('/api/v1/payments/pay-')) {
        return jsonResponse(makePayment({ status: 'SUCCESS' }));
      }
      return jsonResponse({}, 404);
    });

    renderCheckoutApp();

    expect(await screen.findByText('Dune: Part Two')).toBeInTheDocument();

    // Select FAILED outcome and custom failureReason
    await user.click(screen.getByRole('radio', { name: /simulate failure/i }));
    await user.type(screen.getByLabelText(/failure reason/i), 'INSUFFICIENT_FUNDS');
    await user.click(screen.getByRole('button', { name: /pay now/i }));

    expect((await screen.findAllByText(/INSUFFICIENT_FUNDS/)).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/201 Created/i)).toBeInTheDocument();

    // Retry Same Key -> must send identical key & payload and receive 200 Idempotent Replay
    await user.click(screen.getByRole('button', { name: /retry same key/i }));
    expect(await screen.findByText(/200 Idempotent Replay/i)).toBeInTheDocument();
    expect(submittedKeys[0]).toBe(submittedKeys[1]);
    expect(submittedBodies[0]).toBe(submittedBodies[1]);

    // New Payment Attempt -> generates a fresh Idempotency-Key
    await user.click(screen.getByRole('button', { name: /new payment attempt/i }));
    await user.click(screen.getByRole('radio', { name: /simulate success/i }));
    await user.click(screen.getByRole('button', { name: /pay now/i }));

    await waitFor(() => expect(submittedKeys.length).toBe(3));
    expect(submittedKeys[2]).not.toBe(submittedKeys[0]);
  });

  it('disables Pay Now when live CountdownTimer expires and detects Late Payment Refunded via DEV demo trigger', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });

    const shortLivedBooking = makeBooking({
      status: 'PENDING',
      expiresAt: new Date(Date.now() + 2000).toISOString(),
    });
    const refundedPayment = makePayment({ paymentId: 'pay-late-1', status: 'REFUNDED' });

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1')) {
        return jsonResponse(shortLivedBooking);
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.includes('/api/v1/payments?bookingId=booking-uuid-1')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/v1/payments') && init?.method === 'POST') {
        return jsonResponse(makePayment({ paymentId: 'pay-late-1', status: 'SUCCESS' }), 201);
      }
      if (url.endsWith('/api/v1/payments/pay-late-1')) {
        return jsonResponse(refundedPayment);
      }
      return jsonResponse({}, 404);
    });

    renderCheckoutApp();

    // Initially enabled while countdown is active
    const payButton = await screen.findByRole('button', { name: /pay now/i });
    expect(payButton).toBeEnabled();

    // Advance past 2s -> CountdownTimer hits 00:00 and locks Pay Now
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2500);
    });

    expect(await screen.findByText(/seat hold has expired/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /pay now/i })).toBeDisabled();
    expect(screen.getByRole('link', { name: /select seats again/i })).toHaveAttribute(
      'href',
      '/showtimes/10'
    );

    // DEV-only Simulate Late Payment (Demo) triggers Late Payment -> REFUNDED banner
    await user.click(screen.getByRole('button', { name: /simulate late payment/i }));

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1100);
    });

    expect(await screen.findByText(/late payment refunded/i)).toBeInTheDocument();
  });

  it('shows manual Check Status fallback after 15s Saga polling timeout and resolves on click', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });

    let confirmNow = false;
    const pendingBooking = makeBooking();
    const confirmedBooking = makeBooking({ status: 'CONFIRMED' });
    const successPayment = makePayment({ paymentId: 'pay-slow-1', status: 'SUCCESS' });

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1')) {
        return jsonResponse(confirmNow ? confirmedBooking : pendingBooking);
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.includes('/api/v1/payments?bookingId=booking-uuid-1')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/api/v1/payments') && init?.method === 'POST') {
        return jsonResponse(successPayment, 201);
      }
      if (url.endsWith('/api/v1/payments/pay-slow-1')) {
        return jsonResponse(successPayment);
      }
      return jsonResponse({}, 404);
    });

    renderCheckoutApp();
    await user.click(await screen.findByRole('button', { name: /pay now/i }));

    await act(async () => {
      await vi.advanceTimersByTimeAsync(16000);
    });

    const checkButton = await screen.findByRole('button', { name: /check status/i });
    confirmNow = true;
    await user.click(checkButton);

    expect(await screen.findByText(/booking confirmed/i)).toBeInTheDocument();
  });

  it('opens confirmation Modal before cancelling Booking and transitions UI to CANCELLED', async () => {
    const user = userEvent.setup();
    const pendingBooking = makeBooking();
    const cancelledBooking = makeBooking({ status: 'CANCELLED' });

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1') && (!init?.method || init.method === 'GET')) {
        return jsonResponse(pendingBooking);
      }
      if (url.endsWith('/api/v1/bookings/booking-uuid-1/cancel') && init?.method === 'POST') {
        return jsonResponse(cancelledBooking);
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.includes('/api/v1/payments?bookingId=booking-uuid-1')) {
        return jsonResponse([]);
      }
      return jsonResponse({}, 404);
    });

    renderCheckoutApp();

    await user.click(await screen.findByRole('button', { name: /cancel booking/i }));

    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/release your seat hold/i)).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: /yes, cancel booking/i }));

    expect(await screen.findByText(/booking has been cancelled/i)).toBeInTheDocument();
  });
});
