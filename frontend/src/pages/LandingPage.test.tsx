import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import type { MovieResponse, ShowtimeResponse, TheaterResponse } from '../lib/types';
import { LandingPage } from './LandingPage';

const FOUR_MOVIES: MovieResponse[] = [
  {
    id: 1,
    title: 'Dune: Part Two',
    durationMinutes: 166,
    genre: 'Sci-Fi',
    releaseDate: '2024-03-01',
    posterUrl: 'https://image.tmdb.org/t/p/w500/dune2.jpg',
    backdropUrl: 'https://image.tmdb.org/t/p/w1280/dune2-bg.jpg',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 2,
    title: 'Past Lives',
    durationMinutes: 106,
    genre: 'Drama',
    releaseDate: '2023-06-02',
    posterUrl: 'https://image.tmdb.org/t/p/w500/past-lives.jpg',
    backdropUrl: 'https://image.tmdb.org/t/p/w1280/past-lives-bg.jpg',
    createdAt: '2026-12-01T10:05:00+07:00',
  },
  {
    id: 3,
    title: 'Interstellar',
    durationMinutes: 169,
    genre: 'Sci-Fi',
    releaseDate: '2014-11-07',
    posterUrl: 'https://image.tmdb.org/t/p/w500/interstellar.jpg',
    backdropUrl: 'https://image.tmdb.org/t/p/w1280/interstellar-bg.jpg',
    createdAt: '2026-12-01T10:10:00+07:00',
  },
  {
    id: 4,
    title: 'Parasite',
    durationMinutes: 132,
    genre: 'Thriller',
    releaseDate: '2019-05-30',
    posterUrl: null,
    backdropUrl: null,
    createdAt: '2026-12-01T10:15:00+07:00',
  },
];

const FUTURE_ISO_1 = new Date(Date.now() + 2 * 60 * 60 * 1000).toISOString();
const FUTURE_ISO_2 = new Date(Date.now() + 5 * 60 * 60 * 1000).toISOString();
const PAST_ISO = new Date(Date.now() - 2 * 60 * 60 * 1000).toISOString();

const SAMPLE_SHOWTIMES: ShowtimeResponse[] = [
  {
    id: 101,
    movieId: 2,
    movieTitle: 'Past Lives',
    roomId: 2,
    roomName: 'Room 2',
    theaterId: 1,
    theaterName: 'CineFlow District 1',
    startTime: FUTURE_ISO_2,
    endTime: FUTURE_ISO_2,
    basePrice: 95000,
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 100,
    movieId: 1,
    movieTitle: 'Dune: Part Two',
    roomId: 1,
    roomName: 'Room 1',
    theaterId: 1,
    theaterName: 'CineFlow District 1',
    startTime: FUTURE_ISO_1,
    endTime: FUTURE_ISO_1,
    basePrice: 110000,
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 99,
    movieId: 3,
    movieTitle: 'Interstellar',
    roomId: 3,
    roomName: 'Room 3',
    theaterId: 2,
    theaterName: 'CineFlow Landmark 81',
    startTime: PAST_ISO,
    endTime: PAST_ISO,
    basePrice: 85000,
    createdAt: '2026-12-01T10:00:00+07:00',
  },
];

const SAMPLE_THEATERS: TheaterResponse[] = [
  {
    id: 1,
    name: 'CineFlow District 1',
    address: '72 Le Thanh Ton, District 1, Ho Chi Minh City',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 2,
    name: 'CineFlow Landmark 81',
    address: '720A Dien Bien Phu, Binh Thanh, Ho Chi Minh City',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
];

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'CineFlow Admin',
  role: 'ADMIN',
};

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderLanding() {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <MemoryRouter initialEntries={['/']}>
          <AuthProvider>
            <Routes>
              <Route path="/" element={<LandingPage />} />
              <Route path="/movies" element={<div>Movies Catalog Destination</div>} />
              <Route path="/showtimes/:showtimeId" element={<div>Seat Map Destination</div>} />
            </Routes>
          </AuthProvider>
        </MemoryRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}

describe('LandingPage (/)', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    localStorage.clear();
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    localStorage.clear();
    resetApiHandlers();
  });

  function mockLandingApis({
    movies = FOUR_MOVIES,
    showtimes = SAMPLE_SHOWTIMES,
    theaters = SAMPLE_THEATERS,
    user = null as UserSummary | null,
  } = {}) {
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me') && user) {
        return jsonResponse({ ...user, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(movies);
      }
      if (url.endsWith('/api/v1/showtimes')) {
        return jsonResponse(showtimes);
      }
      if (url.endsWith('/api/v1/theaters')) {
        return jsonResponse(theaters);
      }
      return jsonResponse([]);
    });
  }

  it('renders 4 cinema sections (Hero, Featured Spotlight, Now Showing poster marquee, Upcoming Showtimes & Our Theaters) with zero engineering jargon', async () => {
    const user = userEvent.setup();
    mockLandingApis();

    renderLanding();

    // 1. Hero
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /browse movies/i })).toHaveAttribute('href', '/movies');
    expect(screen.getByRole('link', { name: /sign in/i })).toHaveAttribute('href', '/login');
    expect(screen.getByTestId('cinema-hero-fallback')).toBeInTheDocument();

    // Zero engineering / Zipkin content
    expect(screen.queryByText(/engineering highlights/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/zipkin/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/redisson/i)).not.toBeInTheDocument();

    // 2. Featured Spotlight + inline < o o o > controls + horizontal slide track
    const spotlight = await screen.findByTestId('featured-spotlight');
    const spotlightTrack = screen.getByTestId('featured-spotlight-track');
    expect(spotlightTrack).toHaveStyle({ transform: 'translateX(-0%)' });
    expect(within(spotlight).getByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument();
    expect(within(spotlight).getByRole('link', { name: /see showtimes/i })).toHaveAttribute(
      'href',
      '/movies?movieId=1'
    );
    expect(within(spotlight).getByAltText('Dune: Part Two backdrop')).toHaveAttribute(
      'src',
      'https://image.tmdb.org/t/p/w1280/dune2-bg.jpg'
    );

    const spotlightNav = within(spotlight).getByRole('group', {
      name: 'Featured movies navigation',
    });
    await user.click(within(spotlightNav).getByRole('button', { name: 'Next featured movie' }));
    expect(spotlightTrack).toHaveStyle({ transform: 'translateX(-100%)' });
    expect(
      within(spotlightNav).getByRole('button', { name: /show featured movie 2: past lives/i })
    ).toHaveAttribute('aria-current', 'true');

    await user.click(within(spotlightNav).getByRole('button', { name: 'Previous featured movie' }));
    expect(spotlightTrack).toHaveStyle({ transform: 'translateX(-0%)' });
    expect(
      within(spotlightNav).getByRole('button', { name: /show featured movie 1: dune: part two/i })
    ).toHaveAttribute('aria-current', 'true');

    // 3. Now Showing animated marquee (>=4 movies) with real posters & deep-links
    const marquee = screen.getByTestId('now-showing-marquee');
    expect(marquee).toHaveAttribute('data-marquee', 'animated');
    const dunePoster = within(marquee).getByRole('img', { name: 'Dune: Part Two poster' });
    expect(dunePoster).toHaveAttribute('src', 'https://image.tmdb.org/t/p/w500/dune2.jpg');
    const duneLinks = within(marquee).getAllByRole('link', { name: /dune: part two/i });
    expect(duneLinks[0]).toHaveAttribute('href', '/movies?movieId=1');

    // 4. Upcoming Showtimes (sorted nearest first, excludes past showtime #99, links to /showtimes/:id)
    const showtimesSection = screen.getByRole('region', { name: /upcoming showtimes/i });
    const showtimeLinks = within(showtimesSection)
      .getAllByRole('link')
      .filter((link) => link.getAttribute('href')?.startsWith('/showtimes/'));
    expect(showtimeLinks).toHaveLength(2);
    expect(showtimeLinks[0]).toHaveAttribute('href', '/showtimes/100');
    expect(showtimeLinks[1]).toHaveAttribute('href', '/showtimes/101');

    // Our Theaters
    const theatersSection = screen.getByRole('region', { name: /our theaters/i });
    expect(within(theatersSection).getByText('CineFlow District 1')).toBeInTheDocument();
    expect(
      within(theatersSection).getByText('72 Le Thanh Ton, District 1, Ho Chi Minh City')
    ).toBeInTheDocument();
    expect(within(theatersSection).getByText('CineFlow Landmark 81')).toBeInTheDocument();
  });

  it('renders a static row without duplication when only 1-3 movies exist and shows Admin Console CTA for ADMIN', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    mockLandingApis({ movies: FOUR_MOVIES.slice(0, 2), user: ADMIN_USER });

    renderLanding();

    expect(screen.getByRole('link', { name: /admin console/i })).toHaveAttribute('href', '/admin');

    const container = await screen.findByTestId('now-showing-marquee');
    expect(container).toHaveAttribute('data-marquee', 'static');
    expect(within(container).getAllByRole('link', { name: /dune: part two/i })).toHaveLength(1);
    expect(within(container).getAllByRole('link', { name: /past lives/i })).toHaveLength(1);
  });

  it('shows error banner with Retry when fetching movies fails and recovers on Retry', async () => {
    const user = userEvent.setup();
    let moviesAttempts = 0;
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/movies')) {
        moviesAttempts += 1;
        if (moviesAttempts === 1) {
          return jsonResponse(
            {
              status: 503,
              error: 'Service Unavailable',
              message: 'Catalog temporarily unavailable',
              path: '/api/v1/movies',
              timestamp: '2026-12-20T10:00:00Z',
            },
            503
          );
        }
        return jsonResponse(FOUR_MOVIES.slice(0, 2));
      }
      return jsonResponse([]);
    });

    renderLanding();

    expect(await screen.findByText('Catalog temporarily unavailable')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() =>
      expect(screen.getByTestId('now-showing-marquee')).toHaveTextContent('Dune: Part Two')
    );
  });

  it('shows loading skeletons, empty state when catalog is empty, and My Bookings CTA for CUSTOMER', async () => {
    const customerUser: UserSummary = {
      id: 42,
      email: 'customer@cineflow.local',
      fullName: 'Alice Customer',
      role: 'CUSTOMER',
    };
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'customer-jwt', user: customerUser })
    );

    let resolveMovies!: (res: Response) => void;
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...customerUser, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies')) {
        return new Promise<Response>((resolve) => {
          resolveMovies = resolve;
        });
      }
      return jsonResponse([]);
    });

    renderLanding();

    expect(screen.getByRole('link', { name: /my bookings/i })).toHaveAttribute('href', '/bookings');
    expect(screen.getByRole('status', { name: /loading now showing movies/i })).toBeInTheDocument();

    resolveMovies(jsonResponse([]));
    expect(await screen.findByText(/no movies scheduled yet/i)).toBeInTheDocument();
  });

  it('auto-advances Featured Spotlight horizontally and pauses while hovered', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    try {
      mockLandingApis();

      renderLanding();

      const spotlight = await screen.findByTestId('featured-spotlight');
      const track = screen.getByTestId('featured-spotlight-track');
      expect(track).toHaveStyle({ transform: 'translateX(-0%)' });

      await act(async () => {
        await vi.advanceTimersByTimeAsync(5600);
      });
      expect(track).toHaveStyle({ transform: 'translateX(-100%)' });

      // Hover pauses auto-slide
      fireEvent.mouseEnter(spotlight);
      await act(async () => {
        await vi.advanceTimersByTimeAsync(6000);
      });
      expect(track).toHaveStyle({ transform: 'translateX(-100%)' });
    } finally {
      vi.useRealTimers();
    }
  });
});
