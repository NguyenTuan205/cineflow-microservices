import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge, AppRoutes } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import { resetApiHandlers } from '../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider } from '../lib/auth';
import { ThemeProvider } from '../lib/theme';
import { sanitizeReturnUrl } from './LoginPage';

function LocationProbe() {
  const location = useLocation();
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>;
}

function renderApp(initialEntries: string[]) {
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

describe('LoginPage (/login & /register)', () => {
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

  it('signs in a User, stores session, and navigates to safe returnUrl', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        accessToken: 'jwt-customer-1',
        tokenType: 'Bearer',
        expiresIn: 86400,
        user: { id: 12, email: 'alice@example.com', fullName: 'Alice', role: 'CUSTOMER' },
      })
    );

    renderApp(['/login?returnUrl=%2Fshowtimes%2F42']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/password/i), 'Secret123!');
    await user.click(screen.getByRole('button', { name: /^sign in$/i }));

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/showtimes/42');
    });

    const loginCall = fetchMock.mock.calls.find(([url]) =>
      String(url).endsWith('/api/v1/auth/login')
    );
    expect(loginCall).toBeDefined();
    expect(loginCall?.[1]?.method).toBe('POST');
    expect(loginCall?.[1]?.body).toBe(
      JSON.stringify({ email: 'alice@example.com', password: 'Secret123!' })
    );

    const stored = JSON.parse(sessionStorage.getItem(AUTH_STORAGE_KEY) ?? '{}');
    expect(stored.accessToken).toBe('jwt-customer-1');
    expect(stored.user.email).toBe('alice@example.com');
  });

  it('falls back to /movies when returnUrl is unsafe (protocol-relative)', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        accessToken: 'jwt-customer-2',
        tokenType: 'Bearer',
        expiresIn: 86400,
        user: { id: 13, email: 'bob@example.com', fullName: 'Bob', role: 'CUSTOMER' },
      })
    );

    renderApp(['/login?returnUrl=%2F%2Fevil.example.com']);

    await user.type(screen.getByLabelText(/email/i), 'bob@example.com');
    await user.type(screen.getByLabelText(/password/i), 'Secret123!');
    await user.click(screen.getByRole('button', { name: /^sign in$/i }));

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/movies');
    });
  });

  it('shows inline 401 ApiError message on invalid credentials without redirect loop', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 401,
          error: 'Unauthorized',
          message: 'Invalid email or password',
          path: '/api/v1/auth/login',
          timestamp: '2026-12-18T10:00:00Z',
        },
        401
      )
    );

    renderApp(['/login?returnUrl=%2Fbookings']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/password/i), 'WrongPass123');
    await user.click(screen.getByRole('button', { name: /^sign in$/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password');
    expect(screen.getByTestId('location-probe')).toHaveTextContent('/login?returnUrl=%2Fbookings');
  });

  it('validates registration fields client-side and registers a new CUSTOMER User', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          accessToken: 'jwt-new-user',
          tokenType: 'Bearer',
          expiresIn: 86400,
          user: { id: 21, email: 'new@example.com', fullName: 'New User', role: 'CUSTOMER' },
        },
        201
      )
    );

    renderApp(['/register?returnUrl=%2Fbookings']);

    // Short password should fail client-side without calling fetch
    await user.type(screen.getByLabelText(/full name/i), 'New User');
    await user.type(screen.getByLabelText(/email/i), 'new@example.com');
    await user.type(screen.getByLabelText(/password/i), 'short');
    await user.click(screen.getByRole('button', { name: /create user|register/i }));

    expect(screen.getByText(/at least 8 characters/i)).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();

    // Fix password and submit
    await user.clear(screen.getByLabelText(/password/i));
    await user.type(screen.getByLabelText(/password/i), 'ValidPass123!');
    await user.click(screen.getByRole('button', { name: /create user|register/i }));

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/bookings');
    });

    const registerCall = fetchMock.mock.calls.find(([url]) =>
      String(url).endsWith('/api/v1/auth/register')
    );
    expect(registerCall).toBeDefined();
    expect(registerCall?.[1]?.body).toBe(
      JSON.stringify({
        fullName: 'New User',
        email: 'new@example.com',
        password: 'ValidPass123!',
      })
    );
  });

  it('shows inline 409 ApiError message when registering with a duplicate email', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 409,
          error: 'Conflict',
          message: 'Email is already registered.',
          path: '/api/v1/auth/register',
          timestamp: '2026-12-18T10:00:00Z',
        },
        409
      )
    );

    renderApp(['/register']);

    await user.type(screen.getByLabelText(/full name/i), 'Alice');
    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/password/i), 'ValidPass123!');
    await user.click(screen.getByRole('button', { name: /create user|register/i }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Email is already registered.');
  });

  it('switches between /login and /register while preserving returnUrl', async () => {
    const user = userEvent.setup();
    renderApp(['/login?returnUrl=%2Fshowtimes%2F9']);

    const main = screen.getByRole('main');
    const registerLink = within(main).getByRole('link', { name: /create one/i });
    await user.click(registerLink);

    expect(screen.getByTestId('location-probe')).toHaveTextContent(
      '/register?returnUrl=%2Fshowtimes%2F9'
    );

    const signInLink = within(screen.getByRole('main')).getByRole('link', { name: /sign in/i });
    await user.click(signInLink);

    expect(screen.getByTestId('location-probe')).toHaveTextContent(
      '/login?returnUrl=%2Fshowtimes%2F9'
    );
  });

  it('redirects already-authenticated Users away from /login to returnUrl or /movies', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({
        accessToken: 'jwt-existing',
        user: { id: 5, email: 'alice@example.com', fullName: 'Alice', role: 'CUSTOMER' },
      })
    );
    fetchMock.mockResolvedValueOnce(
      jsonResponse({
        id: 5,
        email: 'alice@example.com',
        fullName: 'Alice',
        role: 'CUSTOMER',
        createdAt: '2026-12-18T00:00:00Z',
      })
    );

    renderApp(['/login?returnUrl=%2Fbookings']);

    await waitFor(() => {
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/bookings');
    });
  });

  it('shows muted demo ADMIN hint in DEV mode without auto-filling inputs', () => {
    renderApp(['/login']);

    expect(screen.getByText(/admin@cineflow\.local/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/email/i)).toHaveValue('');
    expect(screen.getByLabelText(/password/i)).toHaveValue('');
  });

  it('rejects whitespace-only password client-side and hardens sanitizeReturnUrl', async () => {
    const user = userEvent.setup();
    renderApp(['/login']);

    await user.type(screen.getByLabelText(/email/i), 'alice@example.com');
    await user.type(screen.getByLabelText(/password/i), '        ');
    await user.click(screen.getByRole('button', { name: /^sign in$/i }));

    expect(screen.getByText(/password is required/i)).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();

    expect(sanitizeReturnUrl('/\\evil.example.com')).toBe('/movies');
    expect(sanitizeReturnUrl('/login?returnUrl=%2Flogin')).toBe('/movies');
    expect(sanitizeReturnUrl('/register')).toBe('/movies');
    expect(sanitizeReturnUrl('/showtimes/5?date=2026-04-12')).toBe('/showtimes/5?date=2026-04-12');
  });
});
