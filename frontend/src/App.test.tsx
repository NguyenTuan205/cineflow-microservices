import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from './App';
import { ToastProvider } from './components/ui/Toast';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from './lib/auth';
import { resetApiHandlers } from './lib/api';
import { THEME_STORAGE_KEY, ThemeProvider, useTheme } from './lib/theme';

function ThemeProbe() {
  const { theme, toggleTheme } = useTheme();
  return (
    <div>
      <span data-testid="current-theme">{theme}</span>
      <button type="button" onClick={toggleTheme}>
        Toggle Theme
      </button>
    </div>
  );
}

function renderApp(initialEntries: string[]) {
  return render(
    <ThemeProvider>
      <ToastProvider>
        <MemoryRouter initialEntries={initialEntries}>
          <AuthProvider>
            <AppRoutes />
          </AuthProvider>
        </MemoryRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}

const CUSTOMER_USER: UserSummary = {
  id: 42,
  email: 'customer@cineflow.local',
  fullName: 'Alice Customer',
  role: 'CUSTOMER',
};

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'Bob Admin',
  role: 'ADMIN',
};

describe('AppShell, Navbar, and Routing', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    document.documentElement.classList.remove('light');
    localStorage.clear();
    sessionStorage.clear();
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    localStorage.clear();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('defaults to dark mode, renders LandingPage at /, shows guest Navbar controls, and omits Zipkin from Footer', async () => {
    fetchMock.mockImplementation(async () =>
      new Response(JSON.stringify([]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );

    renderApp(['/']);

    expect(document.documentElement).not.toHaveClass('light');
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    const header = screen.getByRole('banner');
    expect(within(header).getByRole('link', { name: 'CineFlow' })).toHaveAttribute('href', '/');
    expect(within(header).getByRole('link', { name: 'Movies' })).toHaveAttribute('href', '/movies');
    expect(within(header).getByRole('link', { name: 'Sign In' })).toBeInTheDocument();
    expect(within(header).getByRole('link', { name: 'Register' })).toBeInTheDocument();
    expect(within(header).queryByRole('link', { name: 'My Bookings' })).not.toBeInTheDocument();
    expect(within(header).queryByRole('link', { name: 'Admin' })).not.toBeInTheDocument();

    const footer = screen.getByRole('contentinfo');
    expect(within(footer).getByText('CineFlow')).toBeInTheDocument();
    expect(within(footer).queryByRole('link', { name: /zipkin/i })).not.toBeInTheDocument();

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));
  });

  it('shows customer links and supports Sign Out for CUSTOMER User', async () => {
    const user = userEvent.setup();
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
    );
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return new Response(
          JSON.stringify({ ...CUSTOMER_USER, createdAt: '2026-12-01T00:00:00Z' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response(JSON.stringify([]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });

    renderApp(['/movies']);

    expect(screen.getByRole('link', { name: 'My Bookings' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Admin' })).not.toBeInTheDocument();
    expect(screen.getByText('Alice Customer')).toBeInTheDocument();
    expect(screen.getByText('CUSTOMER')).toBeInTheDocument();

    await waitFor(() => expect(fetchMock).toHaveBeenCalled());

    await user.click(screen.getByRole('button', { name: 'Sign Out' }));
    expect(screen.getByRole('link', { name: 'Sign In' })).toBeInTheDocument();
    expect(sessionStorage.getItem(AUTH_STORAGE_KEY)).toBeNull();
  });

  it('shows Admin navigation link for ADMIN User and renders 403 for CUSTOMER on /admin', async () => {
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return new Response(JSON.stringify({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response(JSON.stringify([]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });

    const { unmount } = renderApp(['/admin']);
    expect(screen.getByRole('link', { name: 'Admin' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Admin Console' })).toBeInTheDocument();
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    unmount();

    fetchMock.mockReset();
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'customer-jwt', user: CUSTOMER_USER })
    );
    fetchMock.mockResolvedValueOnce(
      new Response(JSON.stringify({ ...CUSTOMER_USER, createdAt: '2026-12-01T00:00:00Z' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );

    renderApp(['/admin']);
    expect(screen.getByRole('heading', { name: /access denied/i })).toBeInTheDocument();
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  });

  it('renders the DEV /design-system showcase page with all primitives', async () => {
    renderApp(['/design-system']);

    expect(await screen.findByRole('heading', { name: 'Design System' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Buttons' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Countdown Timer' })).toBeInTheDocument();
  });

  it('toggles between Dark and Light mode from the Navbar button and persists choice', async () => {
    const user = userEvent.setup();
    fetchMock.mockResolvedValueOnce(
      new Response(JSON.stringify([]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    );

    renderApp(['/movies']);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));

    const toLightButton = screen.getByRole('button', { name: 'Switch to light mode' });
    expect(document.documentElement).not.toHaveClass('light');

    await user.click(toLightButton);
    expect(document.documentElement).toHaveClass('light');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light');

    const toDarkButton = screen.getByRole('button', { name: 'Switch to dark mode' });
    await user.click(toDarkButton);
    expect(document.documentElement).not.toHaveClass('light');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
  });

  it('syncs the .light class on documentElement when theme toggles', async () => {
    const user = userEvent.setup();
    render(
      <ThemeProvider>
        <ThemeProbe />
      </ThemeProvider>
    );

    expect(screen.getByTestId('current-theme')).toHaveTextContent('dark');
    expect(document.documentElement).not.toHaveClass('light');

    await user.click(screen.getByRole('button', { name: 'Toggle Theme' }));
    expect(screen.getByTestId('current-theme')).toHaveTextContent('light');
    expect(document.documentElement).toHaveClass('light');
  });
});
