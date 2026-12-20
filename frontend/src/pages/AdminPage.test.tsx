import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../lib/auth';
import type { MovieResponse } from '../lib/types';
import { AdminPage } from './AdminPage';

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'CineFlow Admin',
  role: 'ADMIN',
};

const INITIAL_MOVIES: MovieResponse[] = [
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

function LocationSearchProbe() {
  const location = useLocation();
  return <span data-testid="location-search">{location.search}</span>;
}

function renderAdmin(initialEntry = '/admin') {
  return render(
    <ToastProvider>
      <MemoryRouter initialEntries={[initialEntry]}>
        <AuthProvider>
          <Routes>
            <Route
              path="/admin"
              element={
                <>
                  <AdminPage />
                  <LocationSearchProbe />
                </>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    </ToastProvider>
  );
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('AdminPage (/admin) — Shell & Movies CRUD', () => {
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

  function mockDefaultGet(movies: MovieResponse[] = INITIAL_MOVIES) {
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies')) {
        return jsonResponse(movies);
      }
      return jsonResponse([], 200);
    });
  }

  it('syncs active tab with ?tab query parameter and defaults unknown tabs to movies', async () => {
    const user = userEvent.setup();
    mockDefaultGet();

    renderAdmin('/admin?tab=invalid');

    expect(screen.getByRole('heading', { name: 'Admin Console' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Movies' })).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    await user.click(screen.getByRole('tab', { name: 'Theaters & Rooms' }));
    expect(screen.getByRole('tab', { name: 'Theaters & Rooms' })).toHaveAttribute(
      'aria-selected',
      'true'
    );
    expect(screen.getByTestId('location-search')).toHaveTextContent('?tab=theaters');

    await user.click(screen.getByRole('tab', { name: 'Showtimes' }));
    expect(screen.getByRole('tab', { name: 'Showtimes' })).toHaveAttribute(
      'aria-selected',
      'true'
    );
    expect(screen.getByTestId('location-search')).toHaveTextContent('?tab=showtimes');
  });

  it('loads Movies and supports search and genre filtering', async () => {
    const user = userEvent.setup();
    mockDefaultGet();

    renderAdmin('/admin');

    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);
    expect(screen.getAllByText('Past Lives').length).toBeGreaterThan(0);

    await user.type(screen.getByRole('searchbox', { name: /search movies/i }), 'past');
    expect(screen.queryByText('Dune: Part Two')).not.toBeInTheDocument();
    expect(screen.getAllByText('Past Lives').length).toBeGreaterThan(0);

    await user.clear(screen.getByRole('searchbox', { name: /search movies/i }));
    await user.selectOptions(screen.getByLabelText(/filter by genre/i), 'Sci-Fi');
    expect(screen.getAllByText('Dune: Part Two').length).toBeGreaterThan(0);
    expect(screen.queryByText('Past Lives')).not.toBeInTheDocument();
  });

  it('validates and creates a new Movie via POST /api/v1/movies with admin Bearer token', async () => {
    const user = userEvent.setup();
    const createdMovie: MovieResponse = {
      id: 12,
      title: 'Interstellar',
      durationMinutes: 169,
      genre: 'Sci-Fi',
      releaseDate: '2014-11-07',
      createdAt: '2026-12-20T10:00:00+07:00',
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies') && method === 'GET') {
        return jsonResponse(INITIAL_MOVIES);
      }
      if (url.endsWith('/api/v1/movies') && method === 'POST') {
        return jsonResponse(createdMovie, 201);
      }
      return jsonResponse({}, 404);
    });

    renderAdmin('/admin');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    await user.click(screen.getByRole('button', { name: /new movie/i }));
    const dialog = screen.getByRole('dialog');

    // Client-side validation blocks blank submission
    await user.click(within(dialog).getByRole('button', { name: /create movie/i }));
    expect(within(dialog).getByText(/movie title is required/i)).toBeInTheDocument();

    // Fill valid form
    await user.type(within(dialog).getByLabelText(/title/i), 'Interstellar');
    await user.type(within(dialog).getByLabelText(/genre/i), 'Sci-Fi');
    await user.type(within(dialog).getByLabelText(/duration/i), '169');
    await user.type(within(dialog).getByLabelText(/release date/i), '2014-11-07');

    await user.click(within(dialog).getByRole('button', { name: /create movie/i }));

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });

    const postCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/movies') && init?.method === 'POST'
    );
    expect(postCall).toBeDefined();
    const [, postInit] = postCall!;
    expect(new Headers(postInit?.headers).get('Authorization')).toBe('Bearer admin-jwt');
    expect(JSON.parse(String(postInit?.body))).toEqual({
      title: 'Interstellar',
      genre: 'Sci-Fi',
      durationMinutes: 169,
      releaseDate: '2014-11-07',
      posterUrl: null,
      backdropUrl: null,
    });

    expect(screen.getAllByText('Interstellar').length).toBeGreaterThan(0);
    expect(screen.getByText(/movie created/i)).toBeInTheDocument();
  });

  it('edits an existing Movie via PUT /api/v1/movies/{id}', async () => {
    const user = userEvent.setup();
    const updatedMovie: MovieResponse = {
      ...INITIAL_MOVIES[0],
      title: 'Dune: Part Two (IMAX)',
      durationMinutes: 170,
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies') && method === 'GET') {
        return jsonResponse(INITIAL_MOVIES);
      }
      if (url.endsWith('/api/v1/movies/10') && method === 'PUT') {
        return jsonResponse(updatedMovie, 200);
      }
      return jsonResponse({}, 404);
    });

    renderAdmin('/admin');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    const editButtons = screen.getAllByRole('button', { name: /edit dune: part two/i });
    await user.click(editButtons[0]);

    const dialog = screen.getByRole('dialog');
    const titleInput = within(dialog).getByLabelText(/title/i);
    await user.clear(titleInput);
    await user.type(titleInput, 'Dune: Part Two (IMAX)');

    const durationInput = within(dialog).getByLabelText(/duration/i);
    await user.clear(durationInput);
    await user.type(durationInput, '170');

    await user.click(within(dialog).getByRole('button', { name: /save changes/i }));

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    expect(screen.getAllByText('Dune: Part Two (IMAX)').length).toBeGreaterThan(0);
    expect(screen.getByText(/movie updated/i)).toBeInTheDocument();
  });

  it('requires cascade confirmation before deleting a Movie via DELETE /api/v1/movies/{id}', async () => {
    const user = userEvent.setup();

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies') && method === 'GET') {
        return jsonResponse(INITIAL_MOVIES);
      }
      if (url.endsWith('/api/v1/movies/10') && method === 'DELETE') {
        return new Response(null, { status: 204 });
      }
      return jsonResponse({}, 404);
    });

    renderAdmin('/admin');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    const deleteButtons = screen.getAllByRole('button', { name: /delete dune: part two/i });
    await user.click(deleteButtons[0]);

    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/showtimes and showtime seats/i)).toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: /delete movie/i }));

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    });
    expect(screen.queryByText('Dune: Part Two')).not.toBeInTheDocument();
    expect(screen.getByText(/movie deleted/i)).toBeInTheDocument();
  });

  it('keeps modal open with inline alert on 400 and shows toast + refreshes on 404', async () => {
    const user = userEvent.setup();
    let getMoviesCount = 0;

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies') && method === 'GET') {
        getMoviesCount += 1;
        return jsonResponse(getMoviesCount === 1 ? INITIAL_MOVIES : [INITIAL_MOVIES[1]]);
      }
      if (url.endsWith('/api/v1/movies') && method === 'POST') {
        return jsonResponse(
          {
            status: 400,
            error: 'Bad Request',
            message: 'Duration must be positive',
            path: '/api/v1/movies',
            timestamp: '2026-12-20T10:00:00Z',
          },
          400
        );
      }
      if (url.endsWith('/api/v1/movies/10') && method === 'DELETE') {
        return jsonResponse(
          {
            status: 404,
            error: 'Not Found',
            message: 'Movie not found',
            path: '/api/v1/movies/10',
            timestamp: '2026-12-20T10:00:00Z',
          },
          404
        );
      }
      return jsonResponse({}, 404);
    });

    renderAdmin('/admin');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    // 400 keeps modal open with inline message
    await user.click(screen.getByRole('button', { name: /new movie/i }));
    const createDialog = screen.getByRole('dialog');
    await user.type(within(createDialog).getByLabelText(/title/i), 'Bad Movie');
    await user.type(within(createDialog).getByLabelText(/genre/i), 'Action');
    await user.type(within(createDialog).getByLabelText(/duration/i), '120');
    await user.type(within(createDialog).getByLabelText(/release date/i), '2026-01-01');
    await user.click(within(createDialog).getByRole('button', { name: /create movie/i }));

    expect(await within(createDialog).findByText('Duration must be positive')).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBeInTheDocument();

    await user.click(within(createDialog).getByRole('button', { name: /^cancel$/i }));

    // 404 shows toast and reloads list
    const deleteButtons = screen.getAllByRole('button', { name: /delete dune: part two/i });
    await user.click(deleteButtons[0]);
    const deleteDialog = screen.getByRole('dialog');
    await user.click(within(deleteDialog).getByRole('button', { name: /delete movie/i }));

    expect(await screen.findByText(/movie not found/i)).toBeInTheDocument();
    await waitFor(() => expect(getMoviesCount).toBeGreaterThanOrEqual(2));
    expect(screen.queryByText('Dune: Part Two')).not.toBeInTheDocument();
  });

  it('shows error banner without empty state on initial load failure and recovers on Retry', async () => {
    const user = userEvent.setup();
    let moviesAttempt = 0;

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies')) {
        moviesAttempt += 1;
        if (moviesAttempt === 1) {
          return jsonResponse(
            {
              status: 500,
              error: 'Internal Server Error',
              message: 'Showtime service unavailable',
              path: '/api/v1/movies',
              timestamp: '2026-12-20T10:00:00Z',
            },
            500
          );
        }
        return jsonResponse(INITIAL_MOVIES);
      }
      return jsonResponse([], 200);
    });

    renderAdmin('/admin');

    expect(await screen.findByText('Showtime service unavailable')).toBeInTheDocument();
    expect(screen.queryByText('No Movies yet')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);
  });

  it('supports optional Poster URL & Backdrop URL inputs with live 2:3 poster preview', async () => {
    const user = userEvent.setup();
    let submittedPayload: Record<string, unknown> | null = null;

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/movies') && method === 'GET') {
        return jsonResponse(INITIAL_MOVIES);
      }
      if (url.endsWith('/api/v1/movies') && method === 'POST') {
        submittedPayload = JSON.parse(String(init?.body)) as Record<string, unknown>;
        return jsonResponse(
          {
            id: 99,
            ...submittedPayload,
            createdAt: '2026-12-20T10:00:00+07:00',
          },
          201
        );
      }
      return jsonResponse([]);
    });

    renderAdmin('/admin');
    expect(await screen.findAllByText('Dune: Part Two')).not.toHaveLength(0);

    await user.click(screen.getByRole('button', { name: /new movie/i }));
    const dialog = screen.getByRole('dialog');

    await user.type(within(dialog).getByLabelText(/title/i), 'Inception');
    await user.type(within(dialog).getByLabelText(/genre/i), 'Sci-Fi');
    await user.type(within(dialog).getByLabelText(/duration/i), '148');
    await user.type(within(dialog).getByLabelText(/release date/i), '2010-07-16');
    await user.type(
      within(dialog).getByLabelText(/poster url/i),
      'https://image.tmdb.org/t/p/w500/inception.jpg'
    );
    await user.type(
      within(dialog).getByLabelText(/backdrop url/i),
      'https://image.tmdb.org/t/p/w1280/inception-bg.jpg'
    );

    expect(within(dialog).getByText(/poster preview \(2:3\)/i)).toBeInTheDocument();
    expect(within(dialog).getByRole('img', { name: 'Inception poster' })).toHaveAttribute(
      'src',
      'https://image.tmdb.org/t/p/w500/inception.jpg'
    );

    await user.click(within(dialog).getByRole('button', { name: /create movie/i }));

    await waitFor(() =>
      expect(submittedPayload).toEqual({
        title: 'Inception',
        genre: 'Sci-Fi',
        durationMinutes: 148,
        releaseDate: '2010-07-16',
        posterUrl: 'https://image.tmdb.org/t/p/w500/inception.jpg',
        backdropUrl: 'https://image.tmdb.org/t/p/w1280/inception-bg.jpg',
      })
    );
  });
});
