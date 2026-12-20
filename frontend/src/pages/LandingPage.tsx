import { Suspense, lazy, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowRight,
  Calendar,
  ChevronLeft,
  ChevronRight,
  Clock,
  Film,
  MapPin,
  Sparkles,
  Ticket,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { CinemaHeroFallback } from '../components/three/CinemaHeroFallback';
import { Badge } from '../components/ui/Badge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { MoviePoster } from '../components/ui/MoviePoster';
import { Skeleton } from '../components/ui/Skeleton';
import { ApiClientError, api } from '../lib/api';
import { useAuth } from '../lib/auth';
import { formatDateLabel, formatTime, formatVnd } from '../lib/format';
import type { MovieResponse, ShowtimeResponse, TheaterResponse } from '../lib/types';

const CinemaHeroCanvas = lazy(() => import('../components/three/CinemaHeroCanvas'));

const MARQUEE_MIN_ITEMS = 4;
const MAX_SPOTLIGHT_MOVIES = 4;
const MAX_UPCOMING_SHOWTIMES = 6;
const SPOTLIGHT_AUTO_SLIDE_MS = 5500;

function getReleaseYear(releaseDate: string): string | null {
  const match = /^(\d{4})/.exec(releaseDate.trim());
  return match ? match[1] : null;
}

function selectSpotlightMovies(movies: MovieResponse[]): MovieResponse[] {
  const withBackdrop = movies.filter((m) => Boolean(m.backdropUrl?.trim()));
  const withoutBackdrop = movies.filter((m) => !m.backdropUrl?.trim());
  return [...withBackdrop, ...withoutBackdrop].slice(0, MAX_SPOTLIGHT_MOVIES);
}

function NowShowingCard({
  movie,
  decorative = false,
}: {
  movie: MovieResponse;
  decorative?: boolean;
}) {
  const releaseYear = getReleaseYear(movie.releaseDate);

  return (
    <Link
      to={`/movies?movieId=${movie.id}`}
      tabIndex={decorative ? -1 : undefined}
      className="group flex w-44 shrink-0 flex-col overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] transition-colors hover:border-[var(--accent-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:w-48"
    >
      <MoviePoster
        title={movie.title}
        posterUrl={movie.posterUrl}
        genre={movie.genre}
        releaseYear={releaseYear}
        size="md"
        decorative={decorative}
        className="border-b border-[var(--border-subtle)]"
      />

      <div className="flex flex-1 flex-col justify-between gap-2 p-3.5">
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

function FeaturedSpotlight({ movies }: { movies: MovieResponse[] }) {
  const [activeIndex, setActiveIndex] = useState(0);
  const [isPaused, setIsPaused] = useState(false);
  const [failedBackdropUrls, setFailedBackdropUrls] = useState<Record<string, true>>({});

  const safeIndex = movies.length > 0 ? activeIndex % movies.length : 0;
  const hasMultiple = movies.length > 1;

  useEffect(() => {
    if (!hasMultiple || isPaused) {
      return;
    }
    const reducedMotion =
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (reducedMotion) {
      return;
    }

    const timerId = window.setInterval(() => {
      setActiveIndex((prev) => (prev + 1) % movies.length);
    }, SPOTLIGHT_AUTO_SLIDE_MS);

    return () => window.clearInterval(timerId);
  }, [hasMultiple, isPaused, movies.length]);

  if (movies.length === 0) {
    return null;
  }

  const handlePrevious = () => {
    setActiveIndex((prev) => (prev - 1 + movies.length) % movies.length);
  };

  const handleNext = () => {
    setActiveIndex((prev) => (prev + 1) % movies.length);
  };

  return (
    <section aria-labelledby="featured-spotlight-heading" className="space-y-4">
      <div>
        <h2
          id="featured-spotlight-heading"
          className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
        >
          Featured Spotlight
        </h2>
        <p className="mt-1 text-sm text-[var(--text-secondary)]">
          Highlighted films playing on the big screen right now.
        </p>
      </div>

      <div
        data-testid="featured-spotlight"
        onMouseEnter={() => setIsPaused(true)}
        onMouseLeave={() => setIsPaused(false)}
        onFocusCapture={() => setIsPaused(true)}
        onBlurCapture={() => setIsPaused(false)}
        className="relative overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-[#0B0F17]"
      >
        <div
          data-testid="featured-spotlight-track"
          className="flex transition-transform duration-700 ease-in-out motion-reduce:transition-none"
          style={{ transform: `translateX(-${safeIndex * 100}%)` }}
        >
          {movies.map((movie, index) => {
            const backdropUrl = movie.backdropUrl?.trim() || '';
            const showBackdrop = backdropUrl.length > 0 && !failedBackdropUrls[backdropUrl];
            const releaseYear = getReleaseYear(movie.releaseDate);
            const isCurrent = index === safeIndex;

            return (
              <div
                key={movie.id}
                aria-hidden={!isCurrent}
                className="relative min-h-[340px] w-full shrink-0 sm:aspect-[16/9] sm:min-h-0 lg:aspect-[21/9]"
              >
                {showBackdrop && (
                  <img
                    src={backdropUrl}
                    alt={`${movie.title} backdrop`}
                    loading="lazy"
                    decoding="async"
                    onError={() =>
                      setFailedBackdropUrls((prev) => ({ ...prev, [backdropUrl]: true }))
                    }
                    className="absolute inset-0 h-full w-full object-cover"
                  />
                )}

                {/* Dark editorial scrim for guaranteed text legibility in Dark and Light modes */}
                <div
                  aria-hidden="true"
                  className="absolute inset-0"
                  style={{
                    background:
                      'linear-gradient(90deg, rgba(11, 15, 23, 0.94) 0%, rgba(11, 15, 23, 0.78) 52%, rgba(11, 15, 23, 0.30) 100%)',
                  }}
                />

                <div className="relative z-10 flex h-full flex-col justify-center p-6 pb-20 sm:p-8 sm:pb-20 lg:p-10 lg:pb-20">
                  <div className="flex flex-col gap-5 sm:flex-row sm:items-end">
                    <div className="hidden w-28 shrink-0 sm:block lg:w-32">
                      <MoviePoster
                        title={movie.title}
                        posterUrl={movie.posterUrl}
                        genre={movie.genre}
                        releaseYear={releaseYear}
                        size="sm"
                        decorative={!isCurrent}
                        className="rounded-lg border border-white/15"
                      />
                    </div>

                    <div className="max-w-xl space-y-3">
                      <div className="inline-flex items-center gap-1.5 rounded-full border border-white/15 bg-white/10 px-2.5 py-1 text-xs font-medium text-white">
                        <Sparkles
                          className="h-3.5 w-3.5 text-[var(--accent-hover)]"
                          strokeWidth={1.75}
                          aria-hidden="true"
                        />
                        <span>Featured Film</span>
                      </div>

                      <h3 className="text-2xl font-semibold tracking-tight text-white sm:text-3xl">
                        {movie.title}
                      </h3>

                      <div className="flex flex-wrap items-center gap-3 text-xs text-slate-300">
                        <span className="rounded-full border border-white/15 bg-white/10 px-2.5 py-0.5 font-medium text-white">
                          {movie.genre}
                        </span>
                        <span className="inline-flex items-center gap-1 font-mono tabular-nums">
                          <Clock className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          {movie.durationMinutes} min
                        </span>
                        {releaseYear && (
                          <span className="font-mono tabular-nums">{releaseYear}</span>
                        )}
                      </div>

                      <div className="pt-2">
                        <Link
                          to={`/movies?movieId=${movie.id}`}
                          tabIndex={isCurrent ? undefined : -1}
                          className={buttonClasses({ variant: 'primary', size: 'md' })}
                        >
                          <span>See Showtimes</span>
                          <ArrowRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                        </Link>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            );
          })}
        </div>

        {hasMultiple && (
          <div
            className="absolute bottom-5 left-6 z-20 flex items-center gap-2 sm:left-8 lg:left-10"
            role="group"
            aria-label="Featured movies navigation"
          >
            <button
              type="button"
              aria-label="Previous featured movie"
              onClick={handlePrevious}
              className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-full border border-white/20 bg-black/40 text-white transition-colors hover:bg-black/65 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-8 sm:min-w-8"
            >
              <ChevronLeft className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            </button>

            <div className="flex items-center gap-1">
              {movies.map((movie, index) => {
                const isCurrent = index === safeIndex;
                return (
                  <button
                    key={movie.id}
                    type="button"
                    aria-label={`Show featured movie ${index + 1}: ${movie.title}`}
                    aria-current={isCurrent ? 'true' : undefined}
                    onClick={() => setActiveIndex(index)}
                    className="inline-flex min-h-11 items-center justify-center px-1 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-8"
                  >
                    <span
                      className={`block h-2 rounded-full transition-all ${
                        isCurrent
                          ? 'w-7 bg-[var(--accent-primary)]'
                          : 'w-2 bg-white/40 hover:bg-white/70'
                      }`}
                    />
                  </button>
                );
              })}
            </div>

            <button
              type="button"
              aria-label="Next featured movie"
              onClick={handleNext}
              className="inline-flex min-h-11 min-w-11 items-center justify-center rounded-full border border-white/20 bg-black/40 text-white transition-colors hover:bg-black/65 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-8 sm:min-w-8"
            >
              <ChevronRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            </button>
          </div>
        )}
      </div>
    </section>
  );
}

export function LandingPage() {
  const { isAuthenticated, user } = useAuth();

  const [movies, setMovies] = useState<MovieResponse[]>([]);
  const [showtimes, setShowtimes] = useState<ShowtimeResponse[]>([]);
  const [theaters, setTheaters] = useState<TheaterResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const controllerRef = useRef<AbortController | null>(null);

  const loadLandingData = useCallback(async () => {
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;

    setLoading(true);
    setLoadError(null);

    const [moviesResult, showtimesResult, theatersResult] = await Promise.allSettled([
      api.get<MovieResponse[]>('/api/v1/movies', { signal: controller.signal }),
      api.get<ShowtimeResponse[]>('/api/v1/showtimes', { signal: controller.signal }),
      api.get<TheaterResponse[]>('/api/v1/theaters', { signal: controller.signal }),
    ]);

    if (controller.signal.aborted) {
      return;
    }

    if (moviesResult.status === 'fulfilled') {
      setMovies(moviesResult.value);
    } else {
      const err = moviesResult.reason;
      setLoadError(
        err instanceof ApiClientError
          ? err.message
          : 'Unable to load Now Showing Movies. Please try again.'
      );
    }

    if (showtimesResult.status === 'fulfilled') {
      setShowtimes(showtimesResult.value);
    } else {
      setShowtimes([]);
    }

    if (theatersResult.status === 'fulfilled') {
      setTheaters(theatersResult.value);
    } else {
      setTheaters([]);
    }

    setLoading(false);
  }, []);

  useEffect(() => {
    void loadLandingData();
    return () => {
      controllerRef.current?.abort();
    };
  }, [loadLandingData]);

  const secondaryCta =
    isAuthenticated && user?.role === 'ADMIN'
      ? { to: '/admin', label: 'Admin Console' }
      : isAuthenticated
        ? { to: '/bookings', label: 'My Bookings' }
        : { to: '/login', label: 'Sign In' };

  const spotlightMovies = useMemo(() => selectSpotlightMovies(movies), [movies]);

  const upcomingShowtimes = useMemo(() => {
    const nowMs = Date.now();
    return showtimes
      .filter((st) => new Date(st.startTime).getTime() > nowMs)
      .sort((a, b) => new Date(a.startTime).getTime() - new Date(b.startTime).getTime())
      .slice(0, MAX_UPCOMING_SHOWTIMES);
  }, [showtimes]);

  const shouldAnimateMarquee = movies.length >= MARQUEE_MIN_ITEMS;

  return (
    <div className="space-y-16">
      {/* 1. Brand & 3D Cinema Hero */}
      <section
        aria-label="CineFlow overview"
        className="grid items-center gap-8 lg:grid-cols-12 lg:gap-12"
      >
        <div className="space-y-6 lg:col-span-6">
          <Badge variant="accent">Now Playing</Badge>

          <div className="space-y-3">
            <h1 className="text-3xl font-semibold tracking-tight text-[var(--text-primary)] sm:text-4xl lg:text-5xl">
              Your seat at the cinema, effortlessly reserved.
            </h1>
            <p className="max-w-xl text-base leading-relaxed text-[var(--text-secondary)]">
              Explore Movies playing across our Theaters, pick your favorite Seats from live Screen
              Room maps, and receive instant digital tickets for your next Showtime.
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

      {/* 2. Featured Spotlight (16:9) */}
      {loading ? (
        <section aria-label="Loading featured spotlight" className="space-y-4">
          <Skeleton variant="text" className="h-6 w-44" />
          <Skeleton variant="card" className="h-72 w-full" />
        </section>
      ) : (
        spotlightMovies.length > 0 && <FeaturedSpotlight movies={spotlightMovies} />
      )}

      {/* 3. Now Showing Poster Marquee (2:3) */}
      <section aria-labelledby="now-showing-heading" className="space-y-5">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h2
              id="now-showing-heading"
              className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
            >
              Now Showing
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
            <Button variant="secondary" size="sm" onClick={() => void loadLandingData()}>
              Retry
            </Button>
          </div>
        )}

        {loading ? (
          <div
            role="status"
            aria-busy="true"
            aria-label="Loading now showing movies"
            className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-5"
          >
            <Skeleton variant="card" className="h-72 w-full" />
            <Skeleton variant="card" className="h-72 w-full" />
            <Skeleton variant="card" className="h-72 w-full" />
            <Skeleton variant="card" className="h-72 w-full" />
            <Skeleton variant="card" className="hidden h-72 w-full lg:block" />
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
            data-testid="now-showing-marquee"
            data-marquee="animated"
            className="marquee-viewport py-1"
          >
            <div className="marquee-track">
              <div className="flex shrink-0 gap-4 pr-4">
                {movies.map((movie) => (
                  <NowShowingCard key={movie.id} movie={movie} />
                ))}
              </div>
              <div aria-hidden="true" className="marquee-duplicate flex shrink-0 gap-4 pr-4">
                {movies.map((movie) => (
                  <NowShowingCard key={`dup-${movie.id}`} movie={movie} decorative />
                ))}
              </div>
            </div>
          </div>
        ) : (
          <div
            data-testid="now-showing-marquee"
            data-marquee="static"
            className="flex flex-wrap gap-4"
          >
            {movies.map((movie) => (
              <NowShowingCard key={movie.id} movie={movie} />
            ))}
          </div>
        )}
      </section>

      {/* 4. Upcoming Showtimes & Our Theaters */}
      <div className="space-y-12">
        <section aria-labelledby="upcoming-showtimes-heading" className="space-y-5">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <div>
              <h2
                id="upcoming-showtimes-heading"
                className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
              >
                Upcoming Showtimes
              </h2>
              <p className="mt-1 text-sm text-[var(--text-secondary)]">
                Jump straight into live Seat selection for the next available Showtimes.
              </p>
            </div>
            <Link to="/movies" className={buttonClasses({ variant: 'ghost', size: 'sm' })}>
              <span>All Showtimes</span>
              <ArrowRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
            </Link>
          </div>

          {loading ? (
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
              <Skeleton variant="card" className="h-32 w-full" />
              <Skeleton variant="card" className="h-32 w-full" />
              <Skeleton variant="card" className="h-32 w-full" />
            </div>
          ) : upcomingShowtimes.length === 0 ? (
            <Card padding="lg" className="flex flex-col items-center py-8 text-center">
              <Calendar
                className="h-7 w-7 text-[var(--text-muted)]"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <p className="mt-2.5 text-sm font-medium text-[var(--text-primary)]">
                No upcoming Showtimes right now
              </p>
              <p className="mt-1 text-xs text-[var(--text-secondary)]">
                Explore the Movies catalog to check future schedules.
              </p>
            </Card>
          ) : (
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
              {upcomingShowtimes.map((showtime) => (
                <Link
                  key={showtime.id}
                  to={`/showtimes/${showtime.id}`}
                  className="group flex flex-col justify-between gap-3 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] p-4 transition-colors hover:border-[var(--accent-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)]"
                >
                  <div className="space-y-1.5">
                    <div className="flex items-start justify-between gap-2">
                      <h3 className="line-clamp-1 text-base font-semibold text-[var(--text-primary)] group-hover:text-[var(--accent-primary)]">
                        {showtime.movieTitle}
                      </h3>
                      <span className="shrink-0 rounded-md border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-2 py-0.5 font-mono text-xs font-semibold text-[var(--text-primary)] tabular-nums">
                        {formatTime(showtime.startTime)}
                      </span>
                    </div>
                    <p className="inline-flex items-center gap-1.5 text-xs text-[var(--text-secondary)]">
                      <MapPin className="h-3.5 w-3.5 shrink-0" strokeWidth={1.75} aria-hidden="true" />
                      <span className="truncate">
                        {showtime.theaterName} · {showtime.roomName}
                      </span>
                    </p>
                  </div>

                  <div className="flex items-center justify-between border-t border-[var(--border-subtle)] pt-3 text-xs">
                    <span className="inline-flex items-center gap-1.5 text-[var(--text-secondary)]">
                      <Calendar className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                      <span>{formatDateLabel(showtime.startTime)}</span>
                    </span>
                    <span className="inline-flex items-center gap-1 font-mono font-medium text-[var(--text-primary)] tabular-nums">
                      <Ticket className="h-3.5 w-3.5 text-[var(--accent-primary)]" strokeWidth={1.75} aria-hidden="true" />
                      {formatVnd(showtime.basePrice)}
                    </span>
                  </div>
                </Link>
              ))}
            </div>
          )}
        </section>

        <section aria-labelledby="our-theaters-heading" className="space-y-5">
          <div>
            <h2
              id="our-theaters-heading"
              className="text-xl font-semibold tracking-tight text-[var(--text-primary)]"
            >
              Our Theaters
            </h2>
            <p className="mt-1 text-sm text-[var(--text-secondary)]">
              Comfortable Screen Rooms designed for crisp picture and clear sightlines.
            </p>
          </div>

          {loading ? (
            <div className="grid gap-4 md:grid-cols-3">
              <Skeleton variant="card" className="h-28 w-full" />
              <Skeleton variant="card" className="h-28 w-full" />
              <Skeleton variant="card" className="h-28 w-full" />
            </div>
          ) : theaters.length === 0 ? (
            <Card padding="lg" className="flex flex-col items-center py-8 text-center">
              <MapPin
                className="h-7 w-7 text-[var(--text-muted)]"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <p className="mt-2.5 text-sm font-medium text-[var(--text-primary)]">
                Theaters coming soon
              </p>
            </Card>
          ) : (
            <div className="grid gap-4 md:grid-cols-3">
              {theaters.map((theater) => (
                <Card key={theater.id} padding="lg" className="flex flex-col justify-between gap-3">
                  <div className="space-y-1.5">
                    <div className="flex items-center gap-2">
                      <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--accent-primary)]">
                        <MapPin className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                      </div>
                      <h3 className="text-base font-semibold text-[var(--text-primary)]">
                        {theater.name}
                      </h3>
                    </div>
                    <p className="text-sm leading-relaxed text-[var(--text-secondary)]">
                      {theater.address}
                    </p>
                  </div>
                  <p className="font-mono text-xs text-[var(--text-muted)]">
                    50-Seat Screen Rooms
                  </p>
                </Card>
              ))}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
