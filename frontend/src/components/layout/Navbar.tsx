import { Film, LogOut } from 'lucide-react';
import { Link, NavLink } from 'react-router-dom';
import { useAuth } from '../../lib/auth';
import { RoleBadge } from '../ui/Badge';
import { Button } from '../ui/Button';

function navLinkClass({ isActive }: { isActive: boolean }): string {
  const base =
    'inline-flex h-16 items-center border-b-2 px-1 text-sm font-medium transition-colors';
  return isActive
    ? `${base} border-[var(--accent-primary)] text-[var(--text-primary)]`
    : `${base} border-transparent text-[var(--text-secondary)] hover:text-[var(--text-primary)]`;
}

export function Navbar() {
  const { user, isAuthenticated, logout } = useAuth();

  return (
    <header className="sticky top-0 z-40 h-16 border-b border-[var(--border-subtle)] bg-[var(--bg-navbar)] backdrop-blur-sm">
      <div className="mx-auto flex h-full max-w-7xl items-center justify-between gap-4 px-4 sm:px-6">
        <div className="flex items-center gap-6">
          <Link
            to="/movies"
            className="inline-flex items-center gap-2 text-base font-semibold tracking-tight text-[var(--text-primary)]"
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
              <Link
                to="/login"
                className="inline-flex min-h-11 items-center rounded-lg px-3 text-sm font-medium text-[var(--text-secondary)] transition-colors hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)] sm:min-h-10"
              >
                Sign In
              </Link>
              <Link
                to="/register"
                className="inline-flex min-h-11 items-center rounded-lg bg-[var(--accent-primary)] px-4 text-sm font-medium text-white transition-colors hover:bg-[var(--accent-hover)] sm:min-h-10"
              >
                Register
              </Link>
            </>
          )}
        </div>
      </div>
    </header>
  );
}
