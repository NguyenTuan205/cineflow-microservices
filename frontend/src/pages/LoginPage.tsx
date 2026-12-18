import { useEffect, useState, type FormEvent } from 'react';
import { AlertCircle, Film } from 'lucide-react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Input } from '../components/ui/Input';
import { ApiClientError, api } from '../lib/api';
import { useAuth, type UserSummary } from '../lib/auth';

export interface LoginPageProps {
  mode: 'login' | 'register';
}

interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  user: UserSummary;
}

interface FieldErrors {
  fullName?: string;
  email?: string;
  password?: string;
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function sanitizeReturnUrl(raw: string | null): string {
  if (!raw) {
    return '/movies';
  }
  const trimmed = raw.trim();
  if (!trimmed.startsWith('/') || trimmed.startsWith('//')) {
    return '/movies';
  }
  return trimmed;
}

function validateFields(
  mode: 'login' | 'register',
  fullName: string,
  email: string,
  password: string
): FieldErrors {
  const errors: FieldErrors = {};
  const trimmedEmail = email.trim();

  if (mode === 'register') {
    const trimmedName = fullName.trim();
    if (!trimmedName) {
      errors.fullName = 'Full name is required.';
    } else if (trimmedName.length > 255) {
      errors.fullName = 'Full name must be 255 characters or fewer.';
    }
  }

  if (!trimmedEmail) {
    errors.email = 'Email is required.';
  } else if (!EMAIL_PATTERN.test(trimmedEmail) || trimmedEmail.length > 255) {
    errors.email = 'Enter a valid email address.';
  }

  if (!password) {
    errors.password = 'Password is required.';
  } else if (mode === 'register') {
    if (password.length < 8) {
      errors.password = 'Password must be at least 8 characters.';
    } else if (password.length > 100) {
      errors.password = 'Password must be 100 characters or fewer.';
    }
  }

  return errors;
}

export function LoginPage({ mode }: LoginPageProps) {
  const { isAuthenticated, login } = useAuth();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();

  const rawReturnUrl = searchParams.get('returnUrl');
  const destination = sanitizeReturnUrl(rawReturnUrl);
  const switchQuery = rawReturnUrl ? `?returnUrl=${encodeURIComponent(rawReturnUrl)}` : '';

  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    setFieldErrors({});
    setServerError(null);
  }, [mode]);

  if (isAuthenticated) {
    return <Navigate to={destination} replace />;
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setServerError(null);

    const errors = validateFields(mode, fullName, email, password);
    setFieldErrors(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }

    setSubmitting(true);
    try {
      const response =
        mode === 'login'
          ? await api.post<AuthResponse>(
              '/api/v1/auth/login',
              { email: email.trim(), password },
              { skipAuthRedirect: true }
            )
          : await api.post<AuthResponse>(
              '/api/v1/auth/register',
              { fullName: fullName.trim(), email: email.trim(), password },
              { skipAuthRedirect: true }
            );

      login({ accessToken: response.accessToken, user: response.user });
      navigate(destination, { replace: true });
    } catch (err) {
      if (err instanceof ApiClientError) {
        setServerError(err.message);
      } else {
        setServerError('Something went wrong. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  const isRegister = mode === 'register';

  return (
    <section className="mx-auto flex w-full max-w-md flex-col justify-center py-6 sm:py-10">
      <Card padding="lg">
        <div className="mb-6 flex flex-col gap-1.5">
          <div className="inline-flex items-center gap-2 text-xs font-medium uppercase tracking-wider text-[var(--accent-primary)]">
            <Film className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            <span>CineFlow</span>
          </div>
          <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
            {isRegister ? 'Register a User' : 'Sign In'}
          </h1>
          <p className="text-sm text-[var(--text-secondary)]">
            {isRegister
              ? 'Create a CUSTOMER User to hold Showtime Seats and book tickets.'
              : 'Sign in to hold Showtime Seats, complete Payments, and view your Bookings.'}
          </p>
        </div>

        {serverError && (
          <div
            role="alert"
            className="mb-5 flex items-start gap-2.5 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3.5 py-3 text-sm text-[var(--status-danger)]"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <span>{serverError}</span>
          </div>
        )}

        <form onSubmit={handleSubmit} noValidate className="flex flex-col gap-4">
          {isRegister && (
            <Input
              label="Full Name"
              name="fullName"
              type="text"
              autoComplete="name"
              placeholder="Alice Nguyen"
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
              error={fieldErrors.fullName}
              disabled={submitting}
            />
          )}

          <Input
            label="Email"
            name="email"
            type="email"
            autoComplete="email"
            placeholder="you@example.com"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            error={fieldErrors.email}
            disabled={submitting}
          />

          <Input
            label="Password"
            name="password"
            type="password"
            autoComplete={isRegister ? 'new-password' : 'current-password'}
            placeholder={isRegister ? 'At least 8 characters' : 'Enter your password'}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            error={fieldErrors.password}
            helperText={isRegister && !fieldErrors.password ? 'Must be 8 to 100 characters.' : undefined}
            disabled={submitting}
          />

          <Button type="submit" variant="primary" size="md" loading={submitting} className="mt-2 w-full">
            {isRegister ? 'Register' : 'Sign In'}
          </Button>
        </form>

        <div className="mt-6 border-t border-[var(--border-subtle)] pt-4 text-center text-sm text-[var(--text-secondary)]">
          {isRegister ? (
            <>
              Already registered?{' '}
              <Link
                to={`/login${switchQuery}`}
                className="font-medium text-[var(--accent-primary)] hover:underline"
              >
                Sign In
              </Link>
            </>
          ) : (
            <>
              New to CineFlow?{' '}
              <Link
                to={`/register${switchQuery}`}
                className="font-medium text-[var(--accent-primary)] hover:underline"
              >
                Create one
              </Link>
            </>
          )}
        </div>

        {import.meta.env.DEV && !isRegister && (
          <p className="mt-4 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 py-2 text-center font-mono text-xs text-[var(--text-muted)]">
            Dev ADMIN hint: admin@cineflow.local / Admin123!
          </p>
        )}
      </Card>
    </section>
  );
}
