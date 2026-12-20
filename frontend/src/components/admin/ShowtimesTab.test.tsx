import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { resetApiHandlers } from '../../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../../lib/auth';
import type {
  MovieResponse,
  ScreenRoomResponse,
  ShowtimeResponse,
  TheaterResponse,
} from '../../lib/types';
import { AdminPage } from '../../pages/AdminPage';
import { ToastProvider } from '../ui/Toast';

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'CineFlow Admin',
  role: 'ADMIN',
};

const MOVIES: MovieResponse[] = [
  {
    id: 10,
    title: 'Dune: Part Two',
    durationMinutes: 166,
    genre: 'Sci-Fi',
    releaseDate: '2024-03-01',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 11,
    title: 'Past Lives',
    durationMinutes: 106,
    genre: 'Drama',
    releaseDate: '2023-06-02',
    createdAt: '2026-12-01T10:05:00+07:00',
  },
];

const THEATERS: TheaterResponse[] = [
  {
    id: 1,
    name: 'CineFlow District 1',
    address: '123 Le Loi, District 1, HCMC',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 2,
    name: 'CineFlow Thu Duc',
    address: '456 Vo Van Ngan, Thu Duc, HCMC',
    createdAt: '2026-12-01T10:05:00+07:00',
  },
];

const ROOMS_THEATER_1: ScreenRoomResponse[] = [
  { id: 101, theaterId: 1, name: 'Room 1', totalSeats: 50 },
  { id: 102, theaterId: 1, name: 'Room 2', totalSeats: 50 },
];

const FUTURE_SHOWTIME: ShowtimeResponse = {
  id: 501,
  movieId: 10,
  movieTitle: 'Dune: Part Two',
  roomId: 101,
  roomName: 'Room 1',
  theaterId: 1,
  theaterName: 'CineFlow District 1',
  startTime: '2099-05-10T19:00:00+07:00',
  endTime: '2099-05-10T21:46:00+07:00',
  basePrice: 95000,
  createdAt: '2026-12-01T10:00:00+07:00',
};

const PAST_SHOWTIME: ShowtimeResponse = {
  id: 502,
  movieId: 11,
  movieTitle: 'Past Lives',
  roomId: 102,
  roomName: 'Room 2',
  theaterId: 2,
  theaterName: 'CineFlow Thu Duc',
  startTime: '2020-01-10T14:00:00+07:00',
  endTime: '2020-01-10T15:46:00+07:00',
  basePrice: 80000,
  createdAt: '2020-01-01T10:00:00+07:00',
};

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderShowtimesTab() {
  return render(
    <ToastProvider>
      <MemoryRouter initialEntries={['/admin?tab=showtimes']}>
        <AuthProvider>
          <Routes>
            <Route path="/admin" element={<AdminPage />} />
            <Route path="/showtimes/:showtimeId" element={<div>Showtime Seat View</div>} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    </ToastProvider>
  );
}

describe('AdminPage (/admin?tab=showtimes) — Showtimes Management', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('defaults to Upcoming filter, supports All/Past, Movie/Theater filters, and client pagination at 20 rows/page', async () => {
    const user = userEvent.setup();
    const manyUpcoming: ShowtimeResponse[] = Array.from({ length: 22 }, (_, index) => ({
      ...FUTURE_SHOWTIME,
      id: 600 + index,
      movieId: index === 0 ? 10 : 11,
      movieTitle: index === 0 ? 'Dune: Part Two' : 'Past Lives',
      theaterId: index === 0 ? 1 : 2,
      theaterName: index === 0 ? 'CineFlow District 1' : 'CineFlow Thu Duc',
      basePrice: 90000 + index * 1000,
    }));

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes')) {
        return jsonResponse([PAST_SHOWTIME, ...manyUpcoming]);
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(MOVIES);
      }
      if (url.endsWith('/api/v1/theaters')) {
        return jsonResponse(THEATERS);
      }
      return jsonResponse([], 200);
    });

    renderShowtimesTab();

    // Default Upcoming hides PAST_SHOWTIME (80,000 VND) and shows Page 1 of 2 (22 upcoming)
    expect(await screen.findByText(/page 1 of 2/i)).toBeInTheDocument();
    expect(screen.queryByText('80,000 VND')).not.toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: /view seats/i })[0]).toHaveAttribute(
      'href',
      '/showtimes/600'
    );

    // Go to Page 2
    await user.click(screen.getByRole('button', { name: /next/i }));
    expect(screen.getByText(/page 2 of 2/i)).toBeInTheDocument();

    // Switch to Past filter
    await user.click(screen.getByRole('button', { name: /^past$/i }));
    expect(screen.getAllByText('80,000 VND').length).toBeGreaterThan(0);

    // Switch to All and filter by Movie + Theater
    await user.click(screen.getByRole('button', { name: /^all$/i }));
    await user.selectOptions(screen.getByLabelText(/filter by movie/i), '10');
    await user.selectOptions(screen.getByLabelText(/filter by theater/i), '1');
    expect(screen.getAllByText('Dune: Part Two').length).toBeGreaterThan(0);
    expect(screen.queryByText('80,000 VND')).not.toBeInTheDocument();
  });

  it('creates a Showtime with past-time guard, non-blocking overlap warning, and cascading Theater -> Screen Room selects', async () => {
    const user = userEvent.setup();
    const createdShowtime: ShowtimeResponse = {
      ...FUTURE_SHOWTIME,
      id: 599,
      startTime: '2099-05-10T20:00:00+07:00',
      endTime: '2099-05-10T22:46:00+07:00',
      basePrice: 90000,
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes') && method === 'GET') {
        return jsonResponse([FUTURE_SHOWTIME]);
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(MOVIES);
      }
      if (url.endsWith('/api/v1/theaters')) {
        return jsonResponse(THEATERS);
      }
      if (url.endsWith('/api/v1/theaters/1/rooms')) {
        return jsonResponse(ROOMS_THEATER_1);
      }
      if (url.endsWith('/api/v1/showtimes') && method === 'POST') {
        return jsonResponse(createdShowtime, 201);
      }
      return jsonResponse({}, 404);
    });

    renderShowtimesTab();
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    await user.click(screen.getByRole('button', { name: /new showtime/i }));
    const dialog = screen.getByRole('dialog');

    // Default basePrice is 90000
    expect(within(dialog).getByLabelText(/base price/i)).toHaveValue(90000);

    await user.selectOptions(within(dialog).getByLabelText(/^movie$/i), '10');
    await user.selectOptions(within(dialog).getByLabelText(/^theater$/i), '1');

    // Wait for Screen Rooms to load for Theater 1
    const roomSelect = within(dialog).getByLabelText(/screen room/i);
    await waitFor(() => {
      expect(within(roomSelect).getByRole('option', { name: /room 1/i })).toBeInTheDocument();
    });
    await user.selectOptions(roomSelect, '101');

    // Past start time is blocked on Create
    const startInput = within(dialog).getByLabelText(/start time/i);
    await user.clear(startInput);
    await user.type(startInput, '2020-01-01T10:00');
    await user.click(within(dialog).getByRole('button', { name: /create showtime/i }));
    expect(within(dialog).getByText(/start time must be in the future/i)).toBeInTheDocument();

    // Overlapping future start time shows non-blocking amber warning and still allows submit
    await user.clear(startInput);
    await user.type(startInput, '2099-05-10T20:00');
    expect(await within(dialog).findByText(/overlaps with/i)).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: /create showtime/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const postCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/showtimes') && init?.method === 'POST'
    );
    expect(postCall).toBeDefined();
    expect(new Headers(postCall![1]?.headers).get('Authorization')).toBe('Bearer admin-jwt');
    const sent = JSON.parse(String(postCall![1]?.body)) as {
      movieId: number;
      roomId: number;
      startTime: string;
      basePrice: number;
    };
    expect(sent.movieId).toBe(10);
    expect(sent.roomId).toBe(101);
    expect(sent.basePrice).toBe(90000);
    expect(sent.startTime).toMatch(/^2099-05-10T20:00:00[+-]\d{2}:\d{2}$/);
    expect(screen.getByText(/showtime created/i)).toBeInTheDocument();
  });

  it('edits a Showtime with read-only Theater/Screen Room while preserving roomId, and deletes a Showtime', async () => {
    const user = userEvent.setup();
    const updatedShowtime: ShowtimeResponse = {
      ...FUTURE_SHOWTIME,
      basePrice: 120000,
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes') && method === 'GET') {
        return jsonResponse([FUTURE_SHOWTIME]);
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(MOVIES);
      }
      if (url.endsWith('/api/v1/theaters')) {
        return jsonResponse(THEATERS);
      }
      if (url.endsWith('/api/v1/showtimes/501') && method === 'PUT') {
        return jsonResponse(updatedShowtime, 200);
      }
      if (url.endsWith('/api/v1/showtimes/501') && method === 'DELETE') {
        return new Response(null, { status: 204 });
      }
      return jsonResponse({}, 404);
    });

    renderShowtimesTab();
    expect(await screen.findAllByText('95,000 VND')).not.toHaveLength(0);

    // Edit Showtime
    const editButtons = screen.getAllByRole('button', { name: /edit showtime #501/i });
    await user.click(editButtons[0]);
    const editDialog = screen.getByRole('dialog');

    expect(within(editDialog).getByLabelText(/^theater$/i)).toBeDisabled();
    expect(within(editDialog).getByLabelText(/screen room/i)).toBeDisabled();
    expect(
      within(editDialog).getByText(/screen room cannot be changed after creation/i)
    ).toBeInTheDocument();

    const priceInput = within(editDialog).getByLabelText(/base price/i);
    await user.clear(priceInput);
    await user.type(priceInput, '120000');
    await user.click(within(editDialog).getByRole('button', { name: /save changes/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const putCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/showtimes/501') && init?.method === 'PUT'
    );
    expect(putCall).toBeDefined();
    expect(JSON.parse(String(putCall![1]?.body))).toMatchObject({
      movieId: 10,
      roomId: 101,
      basePrice: 120000,
    });
    expect(screen.getAllByText('120,000 VND').length).toBeGreaterThan(0);

    // Delete Showtime
    const deleteButtons = screen.getAllByRole('button', { name: /delete showtime #501/i });
    await user.click(deleteButtons[0]);
    const deleteDialog = screen.getByRole('dialog');
    await user.click(within(deleteDialog).getByRole('button', { name: /delete showtime/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.queryByText('120,000 VND')).not.toBeInTheDocument();
    expect(screen.getByText(/showtime deleted/i)).toBeInTheDocument();
  });

  it('keeps modal open with inline error on 400 and shows toast + refreshes on 404 delete', async () => {
    const user = userEvent.setup();
    let getShowtimesCount = 0;

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/showtimes') && method === 'GET') {
        getShowtimesCount += 1;
        return jsonResponse(getShowtimesCount === 1 ? [FUTURE_SHOWTIME] : []);
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(MOVIES);
      }
      if (url.endsWith('/api/v1/theaters')) {
        return jsonResponse(THEATERS);
      }
      if (url.endsWith('/api/v1/showtimes/501') && method === 'PUT') {
        return jsonResponse(
          {
            status: 400,
            error: 'Bad Request',
            message: 'Base price must be greater than 0',
            path: '/api/v1/showtimes/501',
            timestamp: '2026-12-20T10:00:00Z',
          },
          400
        );
      }
      if (url.endsWith('/api/v1/showtimes/501') && method === 'DELETE') {
        return jsonResponse(
          {
            status: 404,
            error: 'Not Found',
            message: 'Showtime not found',
            path: '/api/v1/showtimes/501',
            timestamp: '2026-12-20T10:00:00Z',
          },
          404
        );
      }
      return jsonResponse({}, 404);
    });

    renderShowtimesTab();
    expect(await screen.findAllByText('95,000 VND')).not.toHaveLength(0);

    // 400 stays inline in modal
    await user.click(screen.getAllByRole('button', { name: /edit showtime #501/i })[0]);
    const editDialog = screen.getByRole('dialog');
    await user.click(within(editDialog).getByRole('button', { name: /save changes/i }));
    expect(
      await within(editDialog).findByText('Base price must be greater than 0')
    ).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    await user.click(within(editDialog).getByRole('button', { name: /^cancel$/i }));

    // 404 on delete shows toast and reloads
    await user.click(screen.getAllByRole('button', { name: /delete showtime #501/i })[0]);
    const deleteDialog = screen.getByRole('dialog');
    await user.click(within(deleteDialog).getByRole('button', { name: /delete showtime/i }));
    expect(await screen.findByText('Showtime not found')).toBeInTheDocument();
    await waitFor(() => expect(getShowtimesCount).toBeGreaterThanOrEqual(2));
  });
});
