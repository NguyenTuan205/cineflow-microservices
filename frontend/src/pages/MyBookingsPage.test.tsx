import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge, AppRoutes } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import type { BookingResponse, ShowtimeResponse } from '../lib/types';

function renderBookingsApp() {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <ApiToastBridge />
        <MemoryRouter initialEntries={['/bookings']}>
          <AuthProvider>
            <AppRoutes />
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

const SHOWTIMES: ShowtimeResponse[] = [
  {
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
  },
];

const BOOKINGS: BookingResponse[] = [
  {
    bookingId: 'booking-pending-1',
    showtimeId: 10,
    userId: 7,
    totalAmount: 180000,
    status: 'PENDING',
    expiresAt: '2099-04-12T19:10:00+07:00',
    createdAt: '2026-04-12T18:55:00+07:00',
    items: [
      { showtimeSeatId: 101, seatCode: 'A1', price: 90000 },
      { showtimeSeatId: 102, seatCode: 'A2', price: 90000 },
    ],
  },
  {
    bookingId: 'booking-confirmed-2',
    showtimeId: 10,
    userId: 7,
    totalAmount: 90000,
    status: 'CONFIRMED',
    expiresAt: '2099-04-12T19:10:00+07:00',
    createdAt: '2026-04-12T18:50:00+07:00',
    items: [{ showtimeSeatId: 103, seatCode: 'B5', price: 90000 }],
  },
  {
    bookingId: 'booking-expired-3',
    showtimeId: 999, // Missing from showtimes -> fallback "Showtime #999"
    userId: 7,
    totalAmount: 90000,
    status: 'EXPIRED',
    expiresAt: '2026-04-10T19:10:00+07:00',
    createdAt: '2026-04-10T18:50:00+07:00',
    items: [{ showtimeSeatId: 201, seatCode: 'C1', price: 90000 }],
  },
];

describe('MyBookingsPage (/bookings)', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    resetApiHandlers();
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
    );
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('loads bookings enriched via a single GET /api/v1/showtimes call, supports fallback title, and filters by status tabs', async () => {
    const user = userEvent.setup();
    let showtimeFetchCount = 0;

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings')) {
        return jsonResponse(BOOKINGS);
      }
      if (url.endsWith('/api/v1/showtimes')) {
        showtimeFetchCount += 1;
        return jsonResponse(SHOWTIMES);
      }
      return jsonResponse({}, 404);
    });

    renderBookingsApp();

    expect((await screen.findAllByText('Dune: Part Two')).length).toBe(2);
    expect(screen.getByText('Showtime #999')).toBeInTheDocument();
    expect(showtimeFetchCount).toBe(1);

    // Continue Payment link on PENDING booking
    const payLink = screen.getByRole('link', { name: /continue payment/i });
    expect(payLink).toHaveAttribute('href', '/bookings/booking-pending-1/pay');

    // Filter by CONFIRMED
    await user.click(screen.getByRole('button', { name: /^CONFIRMED/i }));
    expect(screen.getByText('booking-confirmed-2')).toBeInTheDocument();
    expect(screen.queryByText('booking-pending-1')).not.toBeInTheDocument();
    expect(screen.queryByText('booking-expired-3')).not.toBeInTheDocument();

    // Filter by CANCELLED -> empty filtered state
    await user.click(screen.getByRole('button', { name: /^CANCELLED/i }));
    expect(screen.getByText(/no cancelled bookings/i)).toBeInTheDocument();
  });

  it('opens Digital Ticket QR modal for CONFIRMED Bookings with SVG QR code and booking details', async () => {
    const user = userEvent.setup();

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings')) return jsonResponse([BOOKINGS[1]]);
      if (url.endsWith('/api/v1/showtimes')) return jsonResponse(SHOWTIMES);
      return jsonResponse({}, 404);
    });

    renderBookingsApp();

    await user.click(await screen.findByRole('button', { name: /view digital ticket/i }));

    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText('Digital Ticket')).toBeInTheDocument();
    expect(within(dialog).getByText('booking-confirmed-2')).toBeInTheDocument();
    expect(within(dialog).getByText('Dune: Part Two')).toBeInTheDocument();
    expect(within(dialog).getByText('B5')).toBeInTheDocument();
    expect(within(dialog).getByText('90,000 VND')).toBeInTheDocument();
    expect(dialog.querySelector('svg[role="img"], [data-testid="ticket-qr"] svg')).toBeInTheDocument();
  });

  it('opens confirmation Modal before cancelling a PENDING Booking and updates status to CANCELLED', async () => {
    const user = userEvent.setup();

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings') && (!init?.method || init.method === 'GET')) {
        return jsonResponse([BOOKINGS[0]]);
      }
      if (url.endsWith('/api/v1/showtimes')) return jsonResponse(SHOWTIMES);
      if (url.endsWith('/api/v1/bookings/booking-pending-1/cancel') && init?.method === 'POST') {
        return jsonResponse({ ...BOOKINGS[0], status: 'CANCELLED' });
      }
      return jsonResponse({}, 404);
    });

    renderBookingsApp();

    await user.click(await screen.findByRole('button', { name: /cancel booking/i }));
    const dialog = screen.getByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: /yes, cancel booking/i }));

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    expect(screen.getByText('CANCELLED')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /continue payment/i })).not.toBeInTheDocument();
  });

  it('shows empty state with Browse Movies CTA when user has no bookings', async () => {
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/bookings')) return jsonResponse([]);
      if (url.endsWith('/api/v1/showtimes')) return jsonResponse([]);
      return jsonResponse({}, 404);
    });

    renderBookingsApp();

    expect(await screen.findByText(/no bookings yet/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /browse movies/i })).toHaveAttribute('href', '/movies');
  });
});
