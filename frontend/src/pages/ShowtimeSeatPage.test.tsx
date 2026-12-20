import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge, AppRoutes } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import type { ShowtimeResponse, ShowtimeSeatResponse } from '../lib/types';

function LocationProbe() {
  const location = useLocation();
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>;
}

function renderShowtimeApp(initialEntry = '/showtimes/10') {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <ApiToastBridge />
        <MemoryRouter initialEntries={[initialEntry]}>
          <AuthProvider>
            <AppRoutes />
            <LocationProbe />
          </AuthProvider>
        </MemoryRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}

function jsonResponse(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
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

const SHOWTIME_11: ShowtimeResponse = {
  ...SHOWTIME_10,
  id: 11,
  startTime: '2099-04-12T21:30:00+07:00',
  endTime: '2099-04-13T00:16:00+07:00',
};

const SHOWTIME_NEXT_DAY: ShowtimeResponse = {
  ...SHOWTIME_10,
  id: 12,
  startTime: '2099-04-13T18:00:00+07:00',
  endTime: '2099-04-13T20:46:00+07:00',
};

const PAST_SHOWTIME: ShowtimeResponse = {
  ...SHOWTIME_10,
  id: 99,
  startTime: '2020-01-01T10:00:00+07:00',
  endTime: '2020-01-01T12:46:00+07:00',
};

function makeSeats(): ShowtimeSeatResponse[] {
  return Array.from({ length: 10 }, (_, idx) => ({
    id: 1000 + idx + 1, // showtimeSeatId (must NOT be sent as seatIds)
    seatId: 50 + idx + 1, // room seatId (MUST be sent in POST /api/v1/bookings)
    seatCode: `A${idx + 1}`,
    status: 'AVAILABLE' as const,
    lockExpiresAt: null,
  }));
}

function seedAuthenticatedUser() {
  sessionStorage.setItem(
    AUTH_STORAGE_KEY,
    JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
  );
}

describe('ShowtimeSeatPage (/showtimes/:showtimeId)', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('loads showtime + seats, enforces 8-seat limit, submits seat.seatId to POST /api/v1/bookings, and navigates to checkout', async () => {
    const user = userEvent.setup();
    seedAuthenticatedUser();

    const seats = makeSeats();
    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes/10')) {
        return jsonResponse(SHOWTIME_10);
      }
      if (url.endsWith('/api/v1/showtimes/10/seats')) {
        return jsonResponse(seats);
      }
      if (url.includes('/api/v1/showtimes?movieId=1')) {
        return jsonResponse([SHOWTIME_10, SHOWTIME_11, SHOWTIME_NEXT_DAY]);
      }
      if (url.endsWith('/api/v1/movies/1')) {
        return jsonResponse({
          id: 1,
          title: 'Dune: Part Two',
          durationMinutes: 166,
          genre: 'Sci-Fi',
          releaseDate: '2024-03-01',
          posterUrl: 'https://image.tmdb.org/t/p/w500/dune2.jpg',
          backdropUrl: null,
          createdAt: '2026-04-01T10:00:00+07:00',
        });
      }
      if (url.endsWith('/api/v1/bookings') && init?.method === 'POST') {
        return jsonResponse(
          {
            bookingId: 'booking-uuid-123',
            showtimeId: 10,
            userId: 7,
            totalAmount: 180000,
            status: 'PENDING',
            expiresAt: '2099-04-12T19:10:00+07:00',
            createdAt: '2099-04-12T19:00:00+07:00',
            items: [
              { showtimeSeatId: 1001, seatCode: 'A1', price: 90000 },
              { showtimeSeatId: 1002, seatCode: 'A2', price: 90000 },
            ],
          },
          201
        );
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    expect(await screen.findByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();
    expect(await screen.findByRole('img', { name: 'Dune: Part Two poster' })).toHaveAttribute(
      'src',
      'https://image.tmdb.org/t/p/w500/dune2.jpg'
    );

    // Select 9 seats -> 9th should be rejected (max 8 seats)
    for (let i = 1; i <= 9; i++) {
      await user.click(screen.getByRole('button', { name: new RegExp(`row a seat ${i},`, 'i') }));
    }
    expect(screen.getByText(/maximum of 8 seats/i)).toBeInTheDocument();

    // Deselect seats 3..8 via remove chip so 2 seats remain (A1, A2)
    for (let i = 3; i <= 8; i++) {
      const removeButtons = screen.getAllByRole('button', {
        name: new RegExp(`remove seat a${i}`, 'i'),
      });
      await user.click(removeButtons[0]);
    }

    expect(screen.getAllByText('180,000 VND').length).toBeGreaterThanOrEqual(1);

    // Click Hold Seats (10:00) in summary panel
    const holdButtons = screen.getAllByRole('button', { name: /hold seats \(10:00\)/i });
    await user.click(holdButtons[0]);

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/bookings/booking-uuid-123/pay');
    });

    // Verify POST /api/v1/bookings sent room seatId (51, 52), NOT showtimeSeatId (1001, 1002)
    const bookingCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/bookings') && init?.method === 'POST'
    );
    expect(bookingCall).toBeDefined();
    expect(bookingCall?.[1]?.body).toBe(JSON.stringify({ showtimeId: 10, seatIds: [51, 52] }));
  });

  it('preserves guest seat selection in sessionStorage across /login?returnUrl and restores available seats on return', async () => {
    const user = userEvent.setup();
    const seats = makeSeats();

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.endsWith('/api/v1/showtimes/10/seats')) return jsonResponse(seats);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      return jsonResponse({}, 404);
    });

    const { unmount } = renderShowtimeApp('/showtimes/10');

    await user.click(await screen.findByRole('button', { name: /row a seat 1,/i }));
    await user.click(screen.getByRole('button', { name: /row a seat 2,/i }));

    const holdButtons = screen.getAllByRole('button', { name: /hold seats \(10:00\)/i });
    await user.click(holdButtons[0]);

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent(
        '/login?returnUrl=%2Fshowtimes%2F10'
      );
    });
    unmount();

    // Now simulate returning after login where A2 became LOCKED while away
    seedAuthenticatedUser();
    const updatedSeats = makeSeats();
    updatedSeats[1].status = 'LOCKED';

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.endsWith('/api/v1/showtimes/10/seats')) return jsonResponse(updatedSeats);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    const seatA1 = await screen.findByRole('button', { name: /row a seat 1,.*selected/i });
    expect(seatA1).toHaveAttribute('aria-pressed', 'true');
    const seatA2 = screen.getByRole('button', { name: /row a seat 2,.*held/i });
    expect(seatA2).toHaveAttribute('aria-disabled', 'true');
    // Draft is cleared after restoration
    expect(sessionStorage.getItem('cineflow.seat-draft.10')).toBeNull();
  });

  it('filters time chips by 7-day date strip without clearing selected seats, and clears seats only when navigating to another showtime', async () => {
    const user = userEvent.setup();
    const seats = makeSeats();

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.endsWith('/api/v1/showtimes/12')) return jsonResponse(SHOWTIME_NEXT_DAY);
      if (url.endsWith('/api/v1/showtimes/10/seats')) return jsonResponse(seats);
      if (url.endsWith('/api/v1/showtimes/12/seats')) return jsonResponse(seats);
      if (url.includes('/api/v1/showtimes?movieId=1')) {
        return jsonResponse([SHOWTIME_10, SHOWTIME_11, SHOWTIME_NEXT_DAY]);
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    await user.click(await screen.findByRole('button', { name: /row a seat 1,/i }));
    expect(screen.getByRole('button', { name: /row a seat 1,.*selected/i })).toBeInTheDocument();

    // Click next day on 7-day strip -> updates time chips but keeps A1 selected
    const dateStrip = screen.getByRole('group', { name: /select date/i });
    const nextDayButton = within(dateStrip).getByRole('button', { name: /13/i });
    await user.click(nextDayButton);

    expect(screen.getByRole('button', { name: /row a seat 1,.*selected/i })).toBeInTheDocument();

    // Click the showtime chip for showtime 12 -> navigates and clears selection
    const nextDayChip = screen.getByRole('link', { name: /18:00/i });
    await user.click(nextDayChip);

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/showtimes/12');
    });
    expect(await screen.findByRole('button', { name: /row a seat 1,.*available/i })).toBeInTheDocument();
  });

  it('polls every 5s, pauses when hidden, resumes on visible, and auto-deselects seats taken by others', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });

    let seatFetchCount = 0;
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      if (url.endsWith('/api/v1/showtimes/10/seats')) {
        seatFetchCount += 1;
        const currentSeats = makeSeats();
        if (seatFetchCount >= 2) {
          currentSeats[0].status = 'LOCKED'; // A1 taken by someone else
        }
        return jsonResponse(currentSeats);
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    await user.click(await screen.findByRole('button', { name: /row a seat 1,/i }));
    expect(seatFetchCount).toBe(1);

    // Hide tab -> advancing 5s should NOT poll
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'hidden',
    });
    fireEvent(document, new Event('visibilitychange'));
    await act(async () => {
      vi.advanceTimersByTime(6000);
    });
    expect(seatFetchCount).toBe(1);

    // Make tab visible -> resumes and refreshes immediately; A1 is now LOCKED and auto-deselected with toast
    Object.defineProperty(document, 'visibilityState', {
      configurable: true,
      value: 'visible',
    });
    fireEvent(document, new Event('visibilitychange'));

    await waitFor(() => expect(seatFetchCount).toBe(2));
    expect(await screen.findByText(/a1.*no longer available/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /row a seat 1,.*held/i })).toHaveAttribute(
      'aria-disabled',
      'true'
    );
  });

  it('handles 409 Conflict on Hold by showing toast, reloading seats, and removing lost seats', async () => {
    const user = userEvent.setup();
    seedAuthenticatedUser();

    let seatsReloaded = false;
    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      if (url.endsWith('/api/v1/showtimes/10/seats')) {
        const list = makeSeats();
        if (seatsReloaded) {
          list[0].status = 'LOCKED';
        }
        return jsonResponse(list);
      }
      if (url.endsWith('/api/v1/bookings') && init?.method === 'POST') {
        seatsReloaded = true;
        return jsonResponse(
          {
            status: 409,
            error: 'Conflict',
            message: 'Seat A1 is already held by another customer.',
            path: '/api/v1/bookings',
            timestamp: '2026-12-18T10:00:00Z',
          },
          409
        );
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    await user.click(await screen.findByRole('button', { name: /row a seat 1,/i }));
    await user.click(screen.getByRole('button', { name: /row a seat 2,/i }));
    await user.click(screen.getAllByRole('button', { name: /hold seats \(10:00\)/i })[0]);

    expect(
      await screen.findByText('Seat A1 is already held by another customer.')
    ).toBeInTheDocument();

    // A1 is now LOCKED and removed from selection; A2 remains selected
    expect(await screen.findByRole('button', { name: /row a seat 1,.*held/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /row a seat 2,.*selected/i })).toBeInTheDocument();
  });

  it('locks all seats and displays ended banner for past showtimes', async () => {
    const seats = makeSeats();
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes/99')) return jsonResponse(PAST_SHOWTIME);
      if (url.endsWith('/api/v1/showtimes/99/seats')) return jsonResponse(seats);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([PAST_SHOWTIME]);
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/99');

    expect(await screen.findByText(/ticket sales have ended/i)).toBeInTheDocument();
    const holdButtons = screen.getAllByRole('button', { name: /hold seats \(10:00\)/i });
    expect(holdButtons[0]).toBeDisabled();
    expect(screen.getByRole('button', { name: /row a seat 1,/i })).toHaveAttribute(
      'aria-disabled',
      'true'
    );
  });

  it('triggers 5s interval poll while visible, updates indicator, supports Refresh Seats, and preserves seats on refresh error', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });

    let seatCalls = 0;
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      if (url.endsWith('/api/v1/showtimes/10/seats')) {
        seatCalls += 1;
        if (seatCalls === 3) {
          throw new TypeError('Temporary network blip');
        }
        return jsonResponse(makeSeats());
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');
    expect(await screen.findByRole('button', { name: /row a seat 1,/i })).toBeInTheDocument();
    expect(seatCalls).toBe(1);

    // Advance 5s while visible -> interval poll fires
    await act(async () => {
      await vi.advanceTimersByTimeAsync(5100);
    });
    await waitFor(() => expect(seatCalls).toBeGreaterThanOrEqual(2));

    // Click Refresh Seats -> fails on next call but preserves existing seats and shows error banner
    seatCalls = 2;
    await user.click(screen.getByRole('button', { name: /refresh seats/i }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/temporary network blip/i);
    expect(screen.getByRole('button', { name: /row a seat 1,/i })).toBeInTheDocument();
  });

  it('surfaces 429 rate-limit warning toast on Hold and supports week navigation on 7-day strip', async () => {
    const user = userEvent.setup();
    seedAuthenticatedUser();

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-04-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes/10')) return jsonResponse(SHOWTIME_10);
      if (url.endsWith('/api/v1/showtimes/10/seats')) return jsonResponse(makeSeats());
      if (url.includes('/api/v1/showtimes?movieId=1')) return jsonResponse([SHOWTIME_10]);
      if (url.endsWith('/api/v1/bookings') && init?.method === 'POST') {
        return jsonResponse(
          {
            status: 429,
            error: 'Too Many Requests',
            message: 'Rate limit exceeded.',
            path: '/api/v1/bookings',
            timestamp: '2026-12-18T10:00:00Z',
          },
          429,
          { 'X-RateLimit-Remaining': '0' }
        );
      }
      return jsonResponse({}, 404);
    });

    renderShowtimeApp('/showtimes/10');

    // Week navigation shifts date strip
    await user.click(await screen.findByRole('button', { name: /next week/i }));
    const dateStrip = screen.getByRole('group', { name: /select date/i });
    expect(within(dateStrip).getByRole('button', { name: /19/i })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /row a seat 1,/i }));
    await user.click(screen.getAllByRole('button', { name: /hold seats \(10:00\)/i })[0]);

    expect(await screen.findByText(/too many requests/i)).toBeInTheDocument();
  });
});
