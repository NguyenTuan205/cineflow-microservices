import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge, AppRoutes } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AuthProvider } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';

function LocationProbe() {
  const location = useLocation();
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>;
}

function renderMoviesApp(initialEntries: string[] = ['/movies']) {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <ApiToastBridge />
        <MemoryRouter initialEntries={initialEntries}>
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

const SAMPLE_MOVIES = [
  {
    id: 1,
    title: 'Dune: Part Two',
    durationMinutes: 166,
    genre: 'Sci-Fi',
    releaseDate: '2024-03-01',
    posterUrl: 'https://image.tmdb.org/t/p/w500/dune2.jpg',
    backdropUrl: null,
    createdAt: '2026-04-01T10:00:00+07:00',
  },
  {
    id: 2,
    title: 'Past Lives',
    durationMinutes: 106,
    genre: 'Drama',
    releaseDate: '2023-06-02',
    posterUrl: null,
    backdropUrl: null,
    createdAt: '2026-04-01T10:05:00+07:00',
  },
];

const SAMPLE_SHOWTIMES = [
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
  {
    id: 11,
    movieId: 1,
    movieTitle: 'Dune: Part Two',
    roomId: 3,
    roomName: 'Room 2',
    theaterId: 2,
    theaterName: 'CineFlow Landmark',
    startTime: '2099-04-12T21:15:00+07:00',
    endTime: '2099-04-12T23:59:00+07:00',
    basePrice: 110000,
    createdAt: '2026-04-01T10:00:00+07:00',
  },
  {
    id: 12,
    movieId: 1,
    movieTitle: 'Dune: Part Two',
    roomId: 2,
    roomName: 'Room 1',
    theaterId: 1,
    theaterName: 'CineFlow District 1',
    startTime: '2020-01-01T10:00:00+07:00',
    endTime: '2020-01-01T12:46:00+07:00',
    basePrice: 80000,
    createdAt: '2020-01-01T08:00:00+07:00',
  },
];

describe('MoviesPage (/movies)', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('loads movies, renders fallback posters and metadata, and supports search + genre filtering', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(jsonResponse(SAMPLE_MOVIES));

    renderMoviesApp();

    expect(await screen.findByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Dune: Part Two poster' })).toHaveAttribute(
      'src',
      'https://image.tmdb.org/t/p/w500/dune2.jpg'
    );
    expect(screen.getByTestId('movie-poster-fallback')).toHaveTextContent('Past Lives');
    expect(screen.getByRole('heading', { name: 'Past Lives' })).toBeInTheDocument();
    expect(screen.getByText('166 min')).toBeInTheDocument();
    expect(screen.getAllByText('2024').length).toBeGreaterThanOrEqual(1);

    // Filter by genre chip
    await user.click(screen.getByRole('button', { name: 'Drama' }));
    expect(screen.queryByRole('heading', { name: 'Dune: Part Two' })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Past Lives' })).toBeInTheDocument();

    // Reset to All and search by title
    await user.click(screen.getByRole('button', { name: 'All' }));
    await user.type(screen.getByPlaceholderText(/search movies/i), 'dune');
    expect(screen.getByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Past Lives' })).not.toBeInTheDocument();

    // Non-matching search shows empty state with clear filters
    await user.clear(screen.getByPlaceholderText(/search movies/i));
    await user.type(screen.getByPlaceholderText(/search movies/i), 'nonexistent');
    expect(screen.getByText(/no movies match/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /clear filters/i }));
    expect(screen.getByRole('heading', { name: 'Past Lives' })).toBeInTheDocument();
  });

  it('opens inline Showtime panel grouped by Date and Theater, marks past showtimes, and navigates to /showtimes/:id', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(SAMPLE_MOVIES))
      .mockResolvedValueOnce(jsonResponse(SAMPLE_SHOWTIMES));

    renderMoviesApp();

    await user.click(await screen.findByRole('button', { name: /dune: part two/i }));

    const panel = await screen.findByRole('region', { name: /showtimes for dune: part two/i });
    expect((await within(panel).findAllByText('CineFlow District 1')).length).toBe(2);
    expect(within(panel).getByText('CineFlow Landmark')).toBeInTheDocument();
    expect(within(panel).getByText(/90,000 VND/)).toBeInTheDocument();
    expect(within(panel).getByText(/110,000 VND/)).toBeInTheDocument();
    expect(within(panel).getByText(/ended/i)).toBeInTheDocument();

    const firstShowtimeLink = within(panel).getByRole('link', { name: /room 1.*90,000 vnd/i });
    expect(firstShowtimeLink).toHaveAttribute('href', '/showtimes/10');
    await user.click(firstShowtimeLink);

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/showtimes/10');
    });
  });

  it('shows empty state when a selected movie has no showtimes', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(SAMPLE_MOVIES))
      .mockResolvedValueOnce(jsonResponse([]));

    renderMoviesApp();

    await user.click(await screen.findByRole('button', { name: /past lives/i }));

    expect(await screen.findByText(/no showtimes available/i)).toBeInTheDocument();
  });

  it('shows error banner with Retry when loading movies fails and recovers on Retry', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValueOnce(jsonResponse(SAMPLE_MOVIES));

    renderMoviesApp();

    expect(await screen.findByRole('alert')).toHaveTextContent(/network error/i);
    await user.click(screen.getByRole('button', { name: /retry/i }));

    expect(await screen.findByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();
  });

  it('shows error banner with Retry inside the Showtime panel when fetching showtimes fails', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(SAMPLE_MOVIES))
      .mockRejectedValueOnce(new TypeError('Showtime service down'))
      .mockResolvedValueOnce(jsonResponse(SAMPLE_SHOWTIMES));

    renderMoviesApp();

    await user.click(await screen.findByRole('button', { name: /dune: part two/i }));

    const panel = await screen.findByRole('region', { name: /showtimes for dune: part two/i });
    expect(await within(panel).findByRole('alert')).toHaveTextContent(/showtime service down/i);

    await user.click(within(panel).getByRole('button', { name: /retry/i }));
    expect(await within(panel).findByText('CineFlow Landmark')).toBeInTheDocument();
  });

  it('shows loading skeletons for movies and showtimes and renders empty catalog state', async () => {
    const user = userEvent.setup();
    let resolveMovies!: (res: Response) => void;
    let resolveShowtimes!: (res: Response) => void;

    fetchMock.mockImplementationOnce(
      () => new Promise<Response>((resolve) => { resolveMovies = resolve; })
    );

    const { unmount } = renderMoviesApp();
    expect(screen.getByLabelText('Loading movies')).toBeInTheDocument();

    resolveMovies(jsonResponse(SAMPLE_MOVIES));
    expect(await screen.findByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();

    fetchMock.mockImplementationOnce(
      () => new Promise<Response>((resolve) => { resolveShowtimes = resolve; })
    );
    await user.click(screen.getByRole('button', { name: /dune: part two/i }));
    expect(screen.getByLabelText('Loading showtimes')).toBeInTheDocument();

    resolveShowtimes(jsonResponse(SAMPLE_SHOWTIMES));
    expect(await screen.findByText('CineFlow Landmark')).toBeInTheDocument();
    unmount();

    // Empty catalog []
    fetchMock.mockResolvedValueOnce(jsonResponse([]));
    renderMoviesApp();
    expect(await screen.findByText(/no movies available/i)).toBeInTheDocument();
  });

  it('auto-opens the inline Showtime panel when navigated to /movies?movieId=<id>', async () => {
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/showtimes?movieId=1')) {
        return jsonResponse(SAMPLE_SHOWTIMES);
      }
      return jsonResponse(SAMPLE_MOVIES);
    });

    renderMoviesApp(['/movies?movieId=1']);

    const panel = await screen.findByRole('region', { name: /showtimes for dune: part two/i });
    expect(await within(panel).findByText('CineFlow Landmark')).toBeInTheDocument();
  });
});
