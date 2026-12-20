import { useCallback, useEffect, useMemo, useState } from 'react';
import { AlertCircle, Calendar, Clock, Film, MapPin, Search, X } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { Badge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { Input } from '../components/ui/Input';
import { Skeleton } from '../components/ui/Skeleton';
import { ApiClientError, api } from '../lib/api';
import {
  formatCalendarDateKey,
  formatDateLabel,
  formatTime,
  formatVnd,
} from '../lib/format';
import type { MovieResponse, ShowtimeResponse } from '../lib/types';

interface TheaterGroup {
  theaterName: string;
  showtimes: ShowtimeResponse[];
}

interface DateGroup {
  dateKey: string;
  dateLabel: string;
  theaters: TheaterGroup[];
}

function getReleaseYear(releaseDate: string): string | null {
  const match = /^(\d{4})/.exec(releaseDate.trim());
  return match ? match[1] : null;
}

function groupShowtimesByDateAndTheater(showtimes: ShowtimeResponse[]): DateGroup[] {
  const dateMap = new Map<
    string,
    { dateLabel: string; theaters: Map<string, ShowtimeResponse[]> }
  >();

  for (const showtime of showtimes) {
    const dateKey = formatCalendarDateKey(showtime.startTime) || 'unknown';
    const dateLabel = formatDateLabel(showtime.startTime);

    let dateEntry = dateMap.get(dateKey);
    if (!dateEntry) {
      dateEntry = { dateLabel, theaters: new Map() };
      dateMap.set(dateKey, dateEntry);
    }

    const theaterList = dateEntry.theaters.get(showtime.theaterName) ?? [];
    theaterList.push(showtime);
    dateEntry.theaters.set(showtime.theaterName, theaterList);
  }

  return Array.from(dateMap.entries())
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([dateKey, entry]) => ({
      dateKey,
      dateLabel: entry.dateLabel,
      theaters: Array.from(entry.theaters.entries()).map(([theaterName, items]) => ({
        theaterName,
        showtimes: items,
      })),
    }));
}

function ErrorBanner({ message, onRetry }: { message: string; onRetry: () => void }) {
  return (
    <div
      role="alert"
      className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-4 py-3 text-sm text-[var(--status-danger)]"
    >
      <div className="flex items-center gap-2.5">
        <AlertCircle className="h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
        <span>{message}</span>
      </div>
      <Button variant="secondary" size="sm" onClick={onRetry}>
        Retry
      </Button>
    </div>
  );
}

export function MoviesPage() {
  const [movies, setMovies] = useState<MovieResponse[]>([]);
  const [moviesLoading, setMoviesLoading] = useState(true);
  const [moviesError, setMoviesError] = useState<string | null>(null);
  const [moviesReloadToken, setMoviesReloadToken] = useState(0);

  const [searchParams, setSearchParams] = useSearchParams();
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedGenre, setSelectedGenre] = useState<string | null>(null);

  const rawMovieId = searchParams.get('movieId');
  const selectedMovieId =
    rawMovieId && /^[1-9]\d*$/.test(rawMovieId) ? Number(rawMovieId) : null;

  const setSelectedMovieId = useCallback(
    (next: number | null | ((current: number | null) => number | null)) => {
      setSearchParams(
        (prev) => {
          const currentRaw = prev.get('movieId');
          const currentId =
            currentRaw && /^[1-9]\d*$/.test(currentRaw) ? Number(currentRaw) : null;
          const resolved = typeof next === 'function' ? next(currentId) : next;
          const updated = new URLSearchParams(prev);
          if (resolved === null) {
            updated.delete('movieId');
          } else {
            updated.set('movieId', String(resolved));
          }
          return updated;
        },
        { replace: true }
      );
    },
    [setSearchParams]
  );

  const [showtimes, setShowtimes] = useState<ShowtimeResponse[]>([]);
  const [showtimesLoading, setShowtimesLoading] = useState(false);
  const [showtimesError, setShowtimesError] = useState<string | null>(null);
  const [showtimesReloadToken, setShowtimesReloadToken] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setMoviesLoading(true);
    setMoviesError(null);

    api
      .get<MovieResponse[]>('/api/v1/movies', { signal: controller.signal })
      .then((data) => {
        if (!controller.signal.aborted) {
          setMovies(data);
        }
      })
      .catch((err) => {
        if (controller.signal.aborted) {
          return;
        }
        setMoviesError(
          err instanceof ApiClientError
            ? err.message
            : 'Unable to load movies. Please try again.'
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setMoviesLoading(false);
        }
      });

    return () => controller.abort();
  }, [moviesReloadToken]);

  const selectedMovie = useMemo(
    () => movies.find((movie) => movie.id === selectedMovieId) ?? null,
    [movies, selectedMovieId]
  );

  useEffect(() => {
    if (selectedMovieId === null) {
      setShowtimes([]);
      setShowtimesError(null);
      setShowtimesLoading(false);
      return;
    }

    const controller = new AbortController();
    setShowtimesLoading(true);
    setShowtimesError(null);

    api
      .get<ShowtimeResponse[]>(`/api/v1/showtimes?movieId=${selectedMovieId}`, {
        signal: controller.signal,
      })
      .then((data) => {
        if (!controller.signal.aborted) {
          setShowtimes(data);
        }
      })
      .catch((err) => {
        if (controller.signal.aborted) {
          return;
        }
        setShowtimesError(
          err instanceof ApiClientError
            ? err.message
            : 'Unable to load showtimes. Please try again.'
        );
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setShowtimesLoading(false);
        }
      });

    return () => controller.abort();
  }, [selectedMovieId, showtimesReloadToken]);

  const genres = useMemo(() => {
    const unique = new Set<string>();
    for (const movie of movies) {
      if (movie.genre.trim()) {
        unique.add(movie.genre.trim());
      }
    }
    return Array.from(unique).sort((a, b) => a.localeCompare(b));
  }, [movies]);

  const filteredMovies = useMemo(() => {
    const normalizedQuery = searchQuery.trim().toLowerCase();
    return movies.filter((movie) => {
      const matchesGenre = selectedGenre === null || movie.genre.trim() === selectedGenre;
      const matchesTitle =
        !normalizedQuery || movie.title.toLowerCase().includes(normalizedQuery);
      return matchesGenre && matchesTitle;
    });
  }, [movies, searchQuery, selectedGenre]);

  const groupedShowtimes = useMemo(
    () => groupShowtimesByDateAndTheater(showtimes),
    [showtimes]
  );

  const handleClearFilters = useCallback(() => {
    setSearchQuery('');
    setSelectedGenre(null);
  }, []);

  const selectedReleaseYear = selectedMovie ? getReleaseYear(selectedMovie.releaseDate) : null;
  const nowMs = Date.now();

  return (
    <div className="flex flex-col gap-6">
      <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
            Movies
          </h1>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            Select a movie to browse available Showtimes and hold Showtime Seats.
          </p>
        </div>

        <div className="relative w-full sm:max-w-xs">
          <Search
            className="pointer-events-none absolute top-1/2 left-3.5 z-10 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <Input
            type="search"
            aria-label="Search movies"
            placeholder="Search movies by title..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="pl-10"
          />
        </div>
      </header>

      {!moviesLoading && genres.length > 0 && (
        <div className="flex flex-wrap items-center gap-2" role="group" aria-label="Filter by genre">
          <button
            type="button"
            aria-pressed={selectedGenre === null}
            onClick={() => setSelectedGenre(null)}
            className={`min-h-11 rounded-full border px-3.5 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-9 ${
              selectedGenre === null
                ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)]'
            }`}
          >
            All
          </button>
          {genres.map((genre) => {
            const active = selectedGenre === genre;
            return (
              <button
                key={genre}
                type="button"
                aria-pressed={active}
                onClick={() => setSelectedGenre(genre)}
                className={`min-h-11 rounded-full border px-3.5 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-9 ${
                  active
                    ? 'border-[var(--accent-primary)] bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                    : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-secondary)] hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)]'
                }`}
              >
                {genre}
              </button>
            );
          })}
        </div>
      )}

      {moviesError && (
        <ErrorBanner
          message={moviesError}
          onRetry={() => setMoviesReloadToken((n) => n + 1)}
        />
      )}

      {selectedMovie && (
        <section role="region" aria-label={`Showtimes for ${selectedMovie.title}`}>
          <Card padding="lg" className="border-[var(--border-strong)]">
            <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[var(--border-subtle)] pb-4">
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-lg font-semibold text-[var(--text-primary)]">
                    {selectedMovie.title}
                  </h2>
                  <Badge variant="accent">{selectedMovie.genre}</Badge>
                </div>
                <p className="mt-1 text-xs text-[var(--text-secondary)]">
                  {selectedMovie.durationMinutes} min
                  {selectedReleaseYear ? ` · ${selectedReleaseYear}` : ''}
                </p>
              </div>
              <Button
                variant="ghost"
                size="sm"
                aria-label="Close showtimes panel"
                leftIcon={<X className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
                onClick={() => setSelectedMovieId(null)}
              >
                Close
              </Button>
            </div>

            <div className="mt-5">
              {showtimesLoading ? (
                <div aria-label="Loading showtimes" className="flex flex-col gap-3">
                  <Skeleton variant="text" className="h-5 w-40" />
                  <div className="flex flex-wrap gap-2">
                    <Skeleton variant="rect" className="h-14 w-36" />
                    <Skeleton variant="rect" className="h-14 w-36" />
                    <Skeleton variant="rect" className="h-14 w-36" />
                  </div>
                </div>
              ) : showtimesError ? (
                <ErrorBanner
                  message={showtimesError}
                  onRetry={() => setShowtimesReloadToken((n) => n + 1)}
                />
              ) : groupedShowtimes.length === 0 ? (
                <div className="flex flex-col items-center justify-center py-8 text-center">
                  <Calendar
                    className="h-8 w-8 text-[var(--text-muted)]"
                    strokeWidth={1.75}
                    aria-hidden="true"
                  />
                  <p className="mt-2 text-sm font-medium text-[var(--text-primary)]">
                    No showtimes available
                  </p>
                  <p className="mt-1 text-xs text-[var(--text-secondary)]">
                    Check back later or pick another movie.
                  </p>
                </div>
              ) : (
                <div className="flex flex-col gap-6">
                  {groupedShowtimes.map((dateGroup) => (
                    <div key={dateGroup.dateKey} className="flex flex-col gap-3">
                      <div className="flex items-center gap-2 text-sm font-medium text-[var(--text-primary)]">
                        <Calendar
                          className="h-4 w-4 text-[var(--accent-primary)]"
                          strokeWidth={1.75}
                          aria-hidden="true"
                        />
                        <span>{dateGroup.dateLabel}</span>
                      </div>

                      <div className="flex flex-col gap-3 pl-1">
                        {dateGroup.theaters.map((theaterGroup) => (
                          <div
                            key={`${dateGroup.dateKey}-${theaterGroup.theaterName}`}
                            className="rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-canvas)] p-3.5"
                          >
                            <div className="mb-2.5 flex items-center gap-1.5 text-xs font-medium text-[var(--text-secondary)]">
                              <MapPin className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                              <span>{theaterGroup.theaterName}</span>
                            </div>

                            <div className="flex flex-wrap gap-2.5">
                              {theaterGroup.showtimes.map((showtime) => {
                                const isPast = new Date(showtime.startTime).getTime() <= nowMs;
                                return (
                                  <Link
                                    key={showtime.id}
                                    to={`/showtimes/${showtime.id}`}
                                    className={`flex min-h-11 flex-col justify-center rounded-lg border px-3.5 py-2 text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] ${
                                      isPast
                                        ? 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-muted)] opacity-70 hover:border-[var(--border-strong)]'
                                        : 'border-[var(--border-subtle)] bg-[var(--bg-surface)] text-[var(--text-primary)] hover:border-[var(--accent-primary)] hover:bg-[var(--accent-soft)]'
                                    }`}
                                  >
                                    <span className="flex items-center gap-2 font-mono text-sm font-semibold tabular-nums">
                                      <span>{formatTime(showtime.startTime)}</span>
                                      {isPast && (
                                        <span className="rounded-full bg-[var(--bg-elevated)] px-2 py-0.5 font-sans text-[10px] font-medium uppercase tracking-wide text-[var(--text-muted)]">
                                          Ended
                                        </span>
                                      )}
                                    </span>
                                    <span className="mt-0.5 text-xs text-[var(--text-secondary)] tabular-nums">
                                      {showtime.roomName} · {formatVnd(showtime.basePrice)}
                                    </span>
                                  </Link>
                                );
                              })}
                            </div>
                          </div>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </Card>
        </section>
      )}

      {moviesLoading ? (
        <div
          aria-label="Loading movies"
          className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4"
        >
          {Array.from({ length: 4 }).map((_, index) => (
            <Card key={index} padding="none" className="overflow-hidden">
              <Skeleton variant="rect" className="aspect-[2/3] w-full rounded-none" />
              <div className="flex flex-col gap-2 p-4">
                <Skeleton variant="text" className="h-5 w-3/4" />
                <Skeleton variant="text" className="h-4 w-1/2" />
              </div>
            </Card>
          ))}
        </div>
      ) : filteredMovies.length === 0 && !moviesError ? (
        <Card padding="lg" className="flex flex-col items-center justify-center py-12 text-center">
          <Film className="h-10 w-10 text-[var(--text-muted)]" strokeWidth={1.75} aria-hidden="true" />
          <p className="mt-3 text-base font-medium text-[var(--text-primary)]">
            {movies.length === 0 ? 'No movies available' : 'No movies match your filters'}
          </p>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            {movies.length === 0
              ? 'New movies will appear here once scheduled.'
              : 'Try a different title search or genre filter.'}
          </p>
          {movies.length > 0 && (
            <Button variant="secondary" size="sm" className="mt-4" onClick={handleClearFilters}>
              Clear Filters
            </Button>
          )}
        </Card>
      ) : (
        <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
          {filteredMovies.map((movie) => {
            const isSelected = movie.id === selectedMovieId;
            const releaseYear = getReleaseYear(movie.releaseDate);
            return (
              <button
                key={movie.id}
                type="button"
                aria-pressed={isSelected}
                onClick={() =>
                  setSelectedMovieId((current) => (current === movie.id ? null : movie.id))
                }
                className={`group flex flex-col overflow-hidden rounded-xl border bg-[var(--bg-surface)] text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] ${
                  isSelected
                    ? 'border-[var(--accent-primary)] ring-1 ring-[var(--accent-primary)]'
                    : 'border-[var(--border-subtle)] hover:border-[var(--border-strong)]'
                }`}
              >
                <div
                  aria-hidden="true"
                  className="flex aspect-[2/3] w-full flex-col justify-between border-b border-[var(--border-subtle)] bg-[var(--bg-elevated)] p-5"
                >
                  <div className="flex items-center justify-end">
                    <Film
                      className="h-5 w-5 text-[var(--text-muted)] transition-colors group-hover:text-[var(--accent-primary)]"
                      strokeWidth={1.75}
                    />
                  </div>
                  <div>
                    <p className="line-clamp-3 text-lg font-semibold tracking-tight text-[var(--text-primary)]">
                      {movie.title}
                    </p>
                    {releaseYear && (
                      <p className="mt-1 font-mono text-xs text-[var(--text-muted)]">
                        {releaseYear}
                      </p>
                    )}
                  </div>
                </div>

                <div className="flex flex-1 flex-col justify-between gap-3 p-4">
                  <div>
                    <div className="flex items-start justify-between gap-2">
                      <h2 className="line-clamp-1 text-base font-semibold text-[var(--text-primary)]">
                        {movie.title}
                      </h2>
                      <Badge variant="neutral" className="shrink-0">
                        {movie.genre}
                      </Badge>
                    </div>
                    <div className="mt-1.5 flex items-center gap-3 text-xs text-[var(--text-secondary)]">
                      <span className="inline-flex items-center gap-1">
                        <Clock className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                        {movie.durationMinutes} min
                      </span>
                      {releaseYear && <span>{releaseYear}</span>}
                    </div>
                  </div>
                  <span className="text-xs font-medium text-[var(--accent-primary)]">
                    {isSelected ? 'Viewing Showtimes' : 'View Showtimes →'}
                  </span>
                </div>
              </button>
            );
          })}
        </div>
      )}
    </div>
  );
}
