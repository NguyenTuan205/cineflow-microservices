import { Suspense, lazy, useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowRight,
  Clock,
  ExternalLink,
  Film,
  GitBranch,
  Lock,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { CinemaHeroFallback } from '../components/three/CinemaHeroFallback';
import { Badge } from '../components/ui/Badge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Skeleton } from '../components/ui/Skeleton';
import { ApiClientError, api } from '../lib/api';
import { useAuth } from '../lib/auth';
import type { MovieResponse } from '../lib/types';

const CinemaHeroCanvas = lazy(() => import('../components/three/CinemaHeroCanvas'));

const DEFAULT_ZIPKIN_URL = 'http://localhost:9411';
const MARQUEE_MIN_ITEMS = 4;

const ENGINEERING_HIGHLIGHTS = [
  {
    title: 'Concurrent Seat Hold',
    description:
      'Short-lived Redisson MultiLock paired with database Optimistic Locking (@Version) prevents double-booking under high concurrency.',
    Icon: Lock,
  },
  {
    title: '10-Min Business Lease',
    description:
      'Each unpaid Booking holds its Showtime Seats for 10 minutes via a database lease, releasing seats automatically when the Seat Hold expires.',
    Icon: Clock,
  },
  {
    title: 'Outbox Saga & Zipkin Tracing',
    description:
      'Transactional Outbox coordinates Booking and Payment events with idempotent Payment retries, Late Payment refunds, and end-to-end Zipkin traces.',
    Icon: GitBranch,
  },
];

function TrendingMovieCard({
  movie,
  decorative = false,
}: {
  movie: MovieResponse;
  decorative?: boolean;
}) {
  return (
    <Link
      to={`/movies?movieId=${movie.id}`}
      tabIndex={decorative ? -1 : undefined}
      className="group flex w-60 shrink-0 flex-col overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] transition-colors hover:border-[var(--accent-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)]"
    >
      <div
        aria-hidden="true"
        className="flex aspect-[16/10] w-full flex-col justify-between border-b border-[var(--border-subtle)] bg-[var(--bg-elevated)] p-4"
      >
        <div className="flex items-center justify-between">
          <span className="font-mono text-[11px] text-[var(--text-muted)]">
            {movie.releaseDate.slice(0, 4)}
          </span>
          <Film
            className="h-4 w-4 text-[var(--text-muted)] transition-colors group-hover:text-[var(--accent-primary)]"
            strokeWidth={1.75}
          />
        </div>
        <p className="line-clamp-2 text-sm font-semibold tracking-tight text-[var(--text-primary)]">
          {movie.title}
        </p>
      </div>

      <div className="flex flex-1 flex-col justify-between gap-2.5 p-4">
        <h3 className="line-clamp-1 text-sm font-semibold text-[var(--text-primary)]">
          {movie.title}
        </h3>
        <div className="flex items-center justify-between gap-2">
          <Badge variant="neutral">{movie.genre}</Badge>
          <span className="font-mono text-xs text-[var(--text-secondary)] tabular-nums">
            {movie.durationMinutes} min
          </span>
        </div>
      </div>
    </Link>
  );
}

export function LandingPage() {
  const { isAuthenticated, user } = useAuth();
  const zipkinUrl = import.meta.env.VITE_ZIPKIN_URL?.trim() || DEFAULT_ZIPKIN_URL;

  const [movies, setMovies] = useState<MovieResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const controllerRef = useRef<AbortController | null>(null);

  const loadMovies = useCallback(async () => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;

    setLoading(true);
    setLoadError(null);
    try {
      const data = await api.get<MovieResponse[]>('/api/v1/movies', {
        signal: controller.signal,
      });
      if (controller.signal.aborted) {
        return;
      }
      setMovies(data);
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setLoadError(
        error instanceof ApiClientError
          ? error.message
          : 'Unable to load featured Movies. Please try again.'
      );
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    void loadMovies();
    return () => {
      controllerRef.current?.abort();
    };
  }, [loadMovies]);

  const secondaryCta =
    isAuthenticated && user?.role === 'ADMIN'
      ? { to: '/admin', label: 'Admin Console' }
      : isAuthenticated
        ? { to: '/bookings', label: 'My Bookings' }
        : { to: '/login', label: 'Sign In' };

  const shouldAnimateMarquee = movies.length >= MARQUEE_MIN_ITEMS;

  return (
    <div className="space-y-16">
      {/* 2-Column Hero */}
      <section
        aria-label="CineFlow overview"
        className="grid items-center gap-8 lg:grid-cols-12 lg:gap-12"
      >
        <div className="space-y-6 lg:col-span-6">
          <Badge variant="accent">Distributed Cinema Ticketing</Badge>

          <div className="space-y-3">
            <h1 className="text-3xl font-semibold tracking-tight text-[var(--text-primary)] sm:text-4xl lg:text-5xl">
              Reserve your Showtime Seats with zero double-booking.
            </h1>
            <p className="max-w-xl text-base leading-relaxed text-[var(--text-secondary)]">
              Explore live Showtimes, hold up to 8 Showtime Seats for 10 minutes, complete
              idempotent Payments, and receive instant QR tickets backed by resilient Spring Boot
              microservices.
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-3">
            <Link to="/movies" className={buttonClasses({ variant: 'primary', size: 'lg' })}>
              <span>Browse Movies</span>
              <ArrowRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            </Link>
            <Link
              to={secondaryCta.to}
              className={buttonClasses({ variant: 'secondary', size: 'lg' })}
            >
              {secondaryCta.label}
            </Link>
          </div>
        </div>

        <div className="lg:col-span-6">
          <div className="aspect-[16/10] w-full overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)]">
            <Suspense fallback={<CinemaHeroFallback />}>
              <CinemaHeroCanvas />
            </Suspense>
          </div>
        </div>
      </section>

      {/* Trending Now Marquee */}
      <section aria-labelledby="trending-now-heading" className="space-y-5">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h2
              id="trending-now-heading"
              className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
            >
              Trending Now
            </h2>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              Pick a Movie to jump straight to its upcoming Showtimes.
            </p>
          </div>
          <Link to="/movies" className={buttonClasses({ variant: 'ghost', size: 'sm' })}>
            <span>View All Movies</span>
            <ArrowRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
          </Link>
        </div>

        {loadError && (
          <div
            role="alert"
            className="flex flex-col items-start justify-between gap-3 rounded-xl border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-4 py-3 text-sm text-[var(--status-danger)] sm:flex-row sm:items-center"
          >
            <div className="flex items-center gap-2">
              <AlertCircle className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
              <span>{loadError}</span>
            </div>
            <Button variant="secondary" size="sm" onClick={() => void loadMovies()}>
              Retry
            </Button>
          </div>
        )}

        {loading ? (
          <div
            role="status"
            aria-busy="true"
            aria-label="Loading trending movies"
            className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4"
          >
            <Skeleton variant="card" className="h-52 w-full" />
            <Skeleton variant="card" className="h-52 w-full" />
            <Skeleton variant="card" className="h-52 w-full" />
            <Skeleton variant="card" className="h-52 w-full" />
          </div>
        ) : loadError && movies.length === 0 ? null : movies.length === 0 ? (
          <Card padding="lg" className="flex flex-col items-center py-10 text-center">
            <Film
              className="h-8 w-8 text-[var(--text-muted)]"
              strokeWidth={1.75}
              aria-hidden="true"
            />
            <p className="mt-3 text-base font-medium text-[var(--text-primary)]">
              No Movies scheduled yet
            </p>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              Check back soon or browse the catalog once Showtimes are published.
            </p>
          </Card>
        ) : shouldAnimateMarquee ? (
          <div
            data-testid="trending-marquee"
            data-marquee="animated"
            className="marquee-viewport py-1"
          >
            <div className="marquee-track">
              <div className="flex shrink-0 gap-4 pr-4">
                {movies.map((movie) => (
                  <TrendingMovieCard key={movie.id} movie={movie} />
                ))}
              </div>
              <div aria-hidden="true" className="marquee-duplicate flex shrink-0 gap-4 pr-4">
                {movies.map((movie) => (
                  <TrendingMovieCard key={`dup-${movie.id}`} movie={movie} decorative />
                ))}
              </div>
            </div>
          </div>
        ) : (
          <div
            data-testid="trending-marquee"
            data-marquee="static"
            className="flex flex-wrap gap-4"
          >
            {movies.map((movie) => (
              <TrendingMovieCard key={movie.id} movie={movie} />
            ))}
          </div>
        )}
      </section>

      {/* Engineering Highlights */}
      <section aria-labelledby="engineering-highlights-heading" className="space-y-5">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h2
              id="engineering-highlights-heading"
              className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
            >
              Engineering Highlights
            </h2>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              Built to handle concurrent Showtime Seat contention and reliable asynchronous
              Payments.
            </p>
          </div>
          <a
            href={zipkinUrl}
            target="_blank"
            rel="noreferrer"
            className={buttonClasses({ variant: 'secondary', size: 'sm' })}
          >
            <span>Open Zipkin UI</span>
            <ExternalLink className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
          </a>
        </div>

        <div className="grid gap-4 md:grid-cols-3">
          {ENGINEERING_HIGHLIGHTS.map(({ title, description, Icon }) => (
            <Card key={title} padding="lg" className="flex flex-col gap-3">
              <div className="flex h-9 w-9 items-center justify-center rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--accent-primary)]">
                <Icon className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
              </div>
              <h3 className="text-base font-semibold text-[var(--text-primary)]">{title}</h3>
              <p className="text-sm leading-relaxed text-[var(--text-secondary)]">{description}</p>
            </Card>
          ))}
        </div>
      </section>
    </div>
  );
}
