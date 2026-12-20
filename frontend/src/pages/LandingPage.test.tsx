import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import type { MovieResponse } from '../lib/types';
import { LandingPage } from './LandingPage';

const FOUR_MOVIES: MovieResponse[] = [
  {
    id: 1,
    title: 'Dune: Part Two',
    durationMinutes: 166,
    genre: 'Sci-Fi',
    releaseDate: '2024-03-01',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 2,
    title: 'Past Lives',
    durationMinutes: 106,
    genre: 'Drama',
    releaseDate: '2023-06-02',
    createdAt: '2026-12-01T10:05:00+07:00',
  },
  {
    id: 3,
    title: 'Interstellar',
    durationMinutes: 169,
    genre: 'Sci-Fi',
    releaseDate: '2014-11-07',
    createdAt: '2026-12-01T10:10:00+07:00',
  },
  {
    id: 4,
    title: 'Parasite',
    durationMinutes: 132,
    genre: 'Thriller',
    releaseDate: '2019-05-30',
    createdAt: '2026-12-01T10:15:00+07:00',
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

  it('renders Hero, animated Trending Now marquee for >=4 movies with deep-links, and Engineering Highlights with Zipkin link', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(FOUR_MOVIES));

    renderLanding();

    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /browse movies/i })).toHaveAttribute('href', '/movies');
    expect(screen.getByRole('link', { name: /sign in/i })).toHaveAttribute('href', '/login');
    expect(screen.getByTestId('cinema-hero-fallback')).toBeInTheDocument();

    // Trending Now animated marquee (>=4 movies)
    const marquee = await screen.findByTestId('trending-marquee');
    expect(marquee).toHaveAttribute('data-marquee', 'animated');

    const duneLinks = screen.getAllByRole('link', { name: /dune: part two/i });
    expect(duneLinks[0]).toHaveAttribute('href', '/movies?movieId=1');

    // Engineering Highlights (3 cards + Zipkin link)
    expect(screen.getByRole('heading', { name: /concurrent seat hold/i })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /10-min business lease/i })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /outbox saga & zipkin tracing/i })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /open zipkin ui/i })).toHaveAttribute(
      'href',
      'http://localhost:9411'
    );
  });

  it('renders a static row without duplication when only 1-3 movies exist and shows Admin Console CTA for ADMIN', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      return jsonResponse(FOUR_MOVIES.slice(0, 2));
    });

    renderLanding();

    expect(screen.getByRole('link', { name: /admin console/i })).toHaveAttribute('href', '/admin');

    const container = await screen.findByTestId('trending-marquee');
    expect(container).toHaveAttribute('data-marquee', 'static');
    expect(screen.getAllByRole('link', { name: /dune: part two/i })).toHaveLength(1);
    expect(screen.getAllByRole('link', { name: /past lives/i })).toHaveLength(1);
  });

  it('shows error banner with Retry when fetching movies fails and recovers on Retry', async () => {
    const user = userEvent.setup();
    let attempts = 0;
    fetchMock.mockImplementation(async () => {
      attempts += 1;
      if (attempts === 1) {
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
    });

    renderLanding();

    expect(await screen.findByText('Catalog temporarily unavailable')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() =>
      expect(screen.getByRole('heading', { name: 'Dune: Part Two' })).toBeInTheDocument()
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
      return new Promise<Response>((resolve) => {
        resolveMovies = resolve;
      });
    });

    renderLanding();

    expect(screen.getByRole('link', { name: /my bookings/i })).toHaveAttribute('href', '/bookings');
    expect(screen.getByRole('status', { name: /loading trending movies/i })).toBeInTheDocument();

    resolveMovies(jsonResponse([]));
    expect(await screen.findByText(/no movies scheduled yet/i)).toBeInTheDocument();
  });
});
