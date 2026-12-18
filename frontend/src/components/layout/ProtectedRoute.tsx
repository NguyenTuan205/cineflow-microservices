import type { ReactNode } from 'react';
import { ShieldAlert } from 'lucide-react';
import { Link, Navigate, Outlet, useLocation } from 'react-router-dom';
import { buildLoginUrl, useAuth, type UserRole } from '../../lib/auth';

interface ProtectedRouteProps {
  requiredRole?: UserRole;
  children?: ReactNode;
}

export function ProtectedRoute({ requiredRole, children }: ProtectedRouteProps) {
  const { isAuthenticated, user } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    return <Navigate to={buildLoginUrl(location.pathname, location.search)} replace />;
  }

  if (requiredRole && user?.role !== requiredRole) {
    return (
      <section className="mx-auto flex max-w-lg flex-col items-center rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-6 py-12 text-center">
        <div className="mb-4 flex h-12 w-12 items-center justify-center rounded-full bg-[var(--status-danger-soft)] text-[var(--status-danger)]">
          <ShieldAlert className="h-6 w-6" strokeWidth={1.75} aria-hidden="true" />
        </div>
        <p className="font-mono text-xs font-medium tracking-wider text-[var(--status-danger)] uppercase">
          403 Forbidden
        </p>
        <h1 className="mt-2 text-xl font-semibold text-[var(--text-primary)]">Access Denied</h1>
        <p className="mt-2 text-sm text-[var(--text-secondary)]">
          This area requires the <span className="font-mono font-medium text-[var(--text-primary)]">{requiredRole}</span>{' '}
          Role. Your current User does not hold the required Role to view this page.
        </p>
        <Link
          to="/movies"
          className="mt-6 inline-flex h-11 items-center justify-center rounded-lg bg-[var(--accent-primary)] px-5 text-sm font-medium text-white transition-colors hover:bg-[var(--accent-hover)] sm:h-10"
        >
          Back to Movies
        </Link>
      </section>
    );
  }

  return <>{children ?? <Outlet />}</>;
}
