import { Film, LogOut, Moon, Sun } from 'lucide-react';
import { Link, NavLink } from 'react-router-dom';
import { useAuth } from '../../lib/auth';
import { useTheme } from '../../lib/theme';
import { RoleBadge } from '../ui/Badge';
import { Button, buttonClasses } from '../ui/Button';

function navLinkClass({ isActive }: { isActive: boolean }): string {
  const base =
    'inline-flex h-16 items-center border-b-2 px-1 text-sm font-medium transition-colors';
  return isActive
    ? `${base} border-[var(--accent-primary)] text-[var(--text-primary)]`
    : `${base} border-transparent text-[var(--text-secondary)] hover:text-[var(--text-primary)]`;
}

export function Navbar() {
  const { user, isAuthenticated, logout } = useAuth();
  const { theme, toggleTheme } = useTheme();
  const isDark = theme === 'dark';

  return (
    <header className="sticky top-0 z-40 h-16 border-b border-[var(--border-subtle)] bg-[var(--bg-navbar)] backdrop-blur-sm">
      <div className="mx-auto flex h-full max-w-7xl items-center justify-between gap-4 px-4 sm:px-6">
        <div className="flex items-center gap-6">
          <Link
            to="/"
            className="inline-flex min-h-11 items-center gap-2 text-base font-semibold tracking-tight text-[var(--text-primary)]"
          >
            <Film className="h-5 w-5 text-[var(--accent-primary)]" strokeWidth={1.75} aria-hidden="true" />
            <span>CineFlow</span>
          </Link>

          <nav aria-label="Main navigation" className="flex items-center gap-5">
            <NavLink to="/movies" className={navLinkClass}>
              Movies
            </NavLink>
            {isAuthenticated && (
              <NavLink to="/bookings" className={navLinkClass}>
                My Bookings
              </NavLink>
            )}
            {user?.role === 'ADMIN' && (
              <NavLink to="/admin" className={navLinkClass}>
                Admin
              </NavLink>
            )}
            {import.meta.env.DEV && (
              <NavLink to="/design-system" className={navLinkClass}>
                Design System
              </NavLink>
            )}
          </nav>
        </div>

        <div className="flex items-center gap-3">
          <button
            type="button"
            onClick={toggleTheme}
            aria-label={isDark ? 'Switch to light mode' : 'Switch to dark mode'}
            title={isDark ? 'Switch to light mode' : 'Switch to dark mode'}
            className="inline-flex h-11 w-11 items-center justify-center rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] transition-colors hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] focus-visible:ring-offset-2 focus-visible:ring-offset-[var(--bg-canvas)] sm:h-9 sm:w-9"
          >
            {isDark ? (
              <Sun className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            ) : (
              <Moon className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            )}
          </button>

          {isAuthenticated && user ? (
            <>
              <div className="hidden items-center gap-2 sm:flex">
                <span className="max-w-40 truncate text-sm text-[var(--text-secondary)]">
                  {user.fullName}
                </span>
                <RoleBadge role={user.role} />
              </div>
              <Button
                variant="ghost"
                size="sm"
                onClick={logout}
                leftIcon={<LogOut className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
              >
                Sign Out
              </Button>
            </>
          ) : (
            <>
              <Link to="/login" className={buttonClasses({ variant: 'ghost', size: 'md' })}>
                Sign In
              </Link>
              <Link to="/register" className={buttonClasses({ variant: 'primary', size: 'md' })}>
                Register
              </Link>
            </>
          )}
        </div>
      </div>
    </header>
  );
}
