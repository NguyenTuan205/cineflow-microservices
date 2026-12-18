import { useEffect } from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ProtectedRoute } from '../components/layout/ProtectedRoute';
import { api, resetApiHandlers } from './api';
import { AUTH_STORAGE_KEY, AuthProvider, useAuth, type UserSummary } from './auth';

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function LocationDisplay() {
  const location = useLocation();
  return <div data-testid="location">{`${location.pathname}${location.search}`}</div>;
}

function AuthControls() {
  const { user, isAuthenticated, login, logout } = useAuth();
  return (
    <div>
      <div data-testid="auth-status">{isAuthenticated ? `signed-in:${user?.fullName}:${user?.role}` : 'signed-out'}</div>
      <button
        type="button"
        onClick={() =>
          login({
            accessToken: 'fresh-token',
            user: { id: 10, email: 'alice@cineflow.local', fullName: 'Alice Cinema', role: 'CUSTOMER' },
          })
        }
      >
        Sign In
      </button>
      <button type="button" onClick={logout}>
        Sign Out
      </button>
      <button
        type="button"
        onClick={() => {
          api.get('/api/v1/bookings').catch(() => undefined);
        }}
      >
        Load Bookings
      </button>
    </div>
  );
}

const CUSTOMER_USER: UserSummary = {
  id: 42,
  email: 'customer@cineflow.local',
  fullName: 'Customer One',
  role: 'CUSTOMER',
};

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'Admin User',
  role: 'ADMIN',
};

describe('AuthContext and ProtectedRoute', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock);
    sessionStorage.clear();
    localStorage.clear();
    resetApiHandlers();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    localStorage.clear();
    resetApiHandlers();
  });

  it('persists session in sessionStorage (never localStorage) on login and clears on logout', async () => {
    const user = userEvent.setup();
    render(
      <MemoryRouter initialEntries={['/movies']}>
        <AuthProvider>
          <AuthControls />
        </AuthProvider>
      </MemoryRouter>
    );

    expect(screen.getByTestId('auth-status')).toHaveTextContent('signed-out');

    await user.click(screen.getByRole('button', { name: 'Sign In' }));
    expect(screen.getByTestId('auth-status')).toHaveTextContent('signed-in:Alice Cinema:CUSTOMER');
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toContain('fresh-token');
    expect(localStorage.length).toBe(0);

    await user.click(screen.getByRole('button', { name: 'Sign Out' }));
    expect(screen.getByTestId('auth-status')).toHaveTextContent('signed-out');
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toBeNull();
  });

  it('hydrates immediately from sessionStorage and revalidates in background via GET /api/v1/auth/me', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'stored-jwt', user: CUSTOMER_USER })
    );

    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        ...CUSTOMER_USER,
        fullName: 'Updated Customer Name',
        createdAt: '2026-12-01T00:00:00Z',
      })
    );

    render(
      <MemoryRouter initialEntries={['/bookings']}>
        <AuthProvider>
          <AuthControls />
        </AuthProvider>
      </MemoryRouter>
    );

    // Instant hydration before /me resolves
    expect(screen.getByTestId('auth-status')).toHaveTextContent('signed-in:Customer One:CUSTOMER');

    // Background /me updates user details and sends Bearer token
    await waitFor(() => {
      expect(screen.getByTestId('auth-status')).toHaveTextContent(
        'signed-in:Updated Customer Name:CUSTOMER'
      );
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('http://localhost:8086/api/v1/auth/me');
    expect(new Headers(init?.headers).get('Authorization')).toBe('Bearer stored-jwt');
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toContain('Updated Customer Name');
  });

  it('clears session and redirects to /login with returnUrl when /api/v1/auth/me returns 401', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'expired-jwt', user: CUSTOMER_USER })
    );

    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 401,
          error: 'Unauthorized',
          message: 'JWT token has expired',
          path: '/api/v1/auth/me',
          timestamp: '2026-12-18T09:00:00Z',
        },
        401
      )
    );

    render(
      <MemoryRouter initialEntries={['/bookings?filter=pending']}>
        <AuthProvider>
          <Routes>
            <Route path="/bookings" element={<div>Bookings Page</div>} />
            <Route path="/login" element={<LocationDisplay />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByTestId('location')).toHaveTextContent(
        `/login?returnUrl=${encodeURIComponent('/bookings?filter=pending')}`
      );
    });
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toBeNull();
  });

  it('clears session and redirects to /login with returnUrl when a subsequent API call returns 401', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 401,
          error: 'Unauthorized',
          message: 'Expired token',
          path: '/api/v1/bookings',
          timestamp: '2026-12-18T09:00:00Z',
        },
        401
      )
    );

    render(
      <MemoryRouter initialEntries={['/bookings']}>
        <AuthProvider>
          <Routes>
            <Route path="/bookings" element={<AuthControls />} />
            <Route path="/login" element={<LocationDisplay />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    );

    await user.click(screen.getByRole('button', { name: 'Sign In' }));
    await user.click(screen.getByRole('button', { name: 'Load Bookings' }));

    await waitFor(() => {
      expect(screen.getByTestId('location')).toHaveTextContent(
        `/login?returnUrl=${encodeURIComponent('/bookings')}`
      );
    });
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toBeNull();
  });

  it('ProtectedRoute redirects unauthenticated visitors to /login with encoded returnUrl', () => {
    render(
      <MemoryRouter initialEntries={['/bookings/99/pay?step=1']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/bookings/:bookingId/pay"
              element={
                <ProtectedRoute>
                  <div>Checkout Page</div>
                </ProtectedRoute>
              }
            />
            <Route path="/login" element={<LocationDisplay />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    );

    expect(screen.queryByText('Checkout Page')).not.toBeInTheDocument();
    expect(screen.getByTestId('location')).toHaveTextContent(
      `/login?returnUrl=${encodeURIComponent('/bookings/99/pay?step=1')}`
    );
  });

  it('ProtectedRoute renders 403 Access Denied for CUSTOMER on ADMIN route and allows ADMIN', async () => {
    // 1. CUSTOMER visiting /admin
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
    );
    fetchMock.mockResolvedValueOnce(jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-12-01T00:00:00Z' }));

    const { unmount } = render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/admin"
              element={
                <ProtectedRoute requiredRole="ADMIN">
                  <div>Admin Console</div>
                </ProtectedRoute>
              }
            />
            <Route path="/movies" element={<div>Movies Catalog</div>} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    );

    expect(screen.queryByText('Admin Console')).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /access denied/i })).toBeInTheDocument();
    expect(screen.getByText(/ADMIN/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /back to movies/i })).toHaveAttribute('href', '/movies');

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    unmount();

    // 2. ADMIN visiting /admin
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    fetchMock.mockResolvedValueOnce(jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' }));

    render(
      <MemoryRouter initialEntries={['/admin']}>
        <AuthProvider>
          <Routes>
            <Route
              path="/admin"
              element={
                <ProtectedRoute requiredRole="ADMIN">
                  <div>Admin Console</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    );

    expect(screen.getByText('Admin Console')).toBeInTheDocument();
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
  });

  it('attaches Bearer token to child useEffect API requests on hydrated reload', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'hydrated-jwt', user: CUSTOMER_USER })
    );

    fetchMock.mockImplementation(async (input) => {
      const url = String(input);
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...CUSTOMER_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      return jsonResponse({ items: [] });
    });

    function ChildBookingsLoader() {
      useEffect(() => {
        api.get('/api/v1/bookings').catch(() => undefined);
      }, []);
      return <div>Loading Bookings</div>;
    }

    render(
      <MemoryRouter initialEntries={['/bookings']}>
        <AuthProvider>
          <ChildBookingsLoader />
        </AuthProvider>
      </MemoryRouter>
    );

    await waitFor(() => {
      const bookingsCall = fetchMock.mock.calls.find(([url]) =>
        String(url).endsWith('/api/v1/bookings')
      );
      expect(bookingsCall).toBeDefined();
      expect(new Headers(bookingsCall?.[1]?.headers).get('Authorization')).toBe(
        'Bearer hydrated-jwt'
      );
    });
  });
});
