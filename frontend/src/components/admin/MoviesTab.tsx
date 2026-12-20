import { useCallback, useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { AlertCircle, Film, Pencil, Plus, Search, Trash2 } from 'lucide-react';
import { ApiClientError, api } from '../../lib/api';
import type { MovieRequest, MovieResponse } from '../../lib/types';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { Input } from '../ui/Input';
import { Modal } from '../ui/Modal';
import { MoviePoster } from '../ui/MoviePoster';
import { Skeleton } from '../ui/Skeleton';
import { useToast } from '../ui/Toast';
import { ConfirmDeleteModal } from './ConfirmDeleteModal';

interface MovieFormState {
  title: string;
  genre: string;
  durationMinutes: string;
  releaseDate: string;
  posterUrl: string;
  backdropUrl: string;
}

interface MovieFormErrors {
  title?: string;
  genre?: string;
  durationMinutes?: string;
  releaseDate?: string;
  posterUrl?: string;
  backdropUrl?: string;
}

const EMPTY_FORM: MovieFormState = {
  title: '',
  genre: '',
  durationMinutes: '',
  releaseDate: '',
  posterUrl: '',
  backdropUrl: '',
};

const ISO_DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

function validateMovieForm(form: MovieFormState): MovieFormErrors {
  const errors: MovieFormErrors = {};
  const title = form.title.trim();
  const genre = form.genre.trim();
  const duration = Number(form.durationMinutes);

  if (!title) {
    errors.title = 'Movie title is required.';
  } else if (title.length > 255) {
    errors.title = 'Movie title must be at most 255 characters.';
  }

  if (!genre) {
    errors.genre = 'Genre is required.';
  } else if (genre.length > 100) {
    errors.genre = 'Genre must be at most 100 characters.';
  }

  if (!form.durationMinutes.trim() || !Number.isInteger(duration) || duration <= 0) {
    errors.durationMinutes = 'Duration must be a positive whole number of minutes.';
  }

  if (!form.releaseDate.trim() || !ISO_DATE_PATTERN.test(form.releaseDate.trim())) {
    errors.releaseDate = 'Release date is required (YYYY-MM-DD).';
  }

  if (form.posterUrl.trim().length > 1000) {
    errors.posterUrl = 'Poster URL must be at most 1000 characters.';
  }

  if (form.backdropUrl.trim().length > 1000) {
    errors.backdropUrl = 'Backdrop URL must be at most 1000 characters.';
  }

  return errors;
}

export function MoviesTab() {
  const { showToast } = useToast();
  const genreDatalistId = useId();
  const genreFilterId = useId();

  const [movies, setMovies] = useState<MovieResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [searchQuery, setSearchQuery] = useState('');
  const [selectedGenre, setSelectedGenre] = useState('ALL');

  const [formOpen, setFormOpen] = useState(false);
  const [editingMovie, setEditingMovie] = useState<MovieResponse | null>(null);
  const [form, setForm] = useState<MovieFormState>(EMPTY_FORM);
  const [fieldErrors, setFieldErrors] = useState<MovieFormErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const [deletingMovie, setDeletingMovie] = useState<MovieResponse | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadControllerRef = useRef<AbortController | null>(null);

  const loadMovies = useCallback(async () => {
    loadControllerRef.current?.abort();
    const controller = new AbortController();
    loadControllerRef.current = controller;

    setLoading(true);
    setLoadError(null);
    try {
      const data = await api.get<MovieResponse[]>('/api/v1/movies', { signal: controller.signal });
      setMovies(data);
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setLoadError(
        error instanceof ApiClientError
          ? error.message
          : 'Unable to load Movies. Please try again.'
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
      loadControllerRef.current?.abort();
    };
  }, [loadMovies]);

  const genres = useMemo(() => {
    const unique = new Set(movies.map((movie) => movie.genre).filter(Boolean));
    return Array.from(unique).sort((a, b) => a.localeCompare(b));
  }, [movies]);

  const effectiveGenre =
    selectedGenre !== 'ALL' && genres.includes(selectedGenre) ? selectedGenre : 'ALL';

  const filteredMovies = useMemo(() => {
    const needle = searchQuery.trim().toLowerCase();
    return movies.filter((movie) => {
      if (effectiveGenre !== 'ALL' && movie.genre !== effectiveGenre) {
        return false;
      }
      if (!needle) {
        return true;
      }
      return (
        movie.title.toLowerCase().includes(needle) ||
        movie.genre.toLowerCase().includes(needle)
      );
    });
  }, [movies, searchQuery, effectiveGenre]);

  function openCreateModal() {
    setEditingMovie(null);
    setForm(EMPTY_FORM);
    setFieldErrors({});
    setFormError(null);
    setFormOpen(true);
  }

  function openEditModal(movie: MovieResponse) {
    setEditingMovie(movie);
    setForm({
      title: movie.title,
      genre: movie.genre,
      durationMinutes: String(movie.durationMinutes),
      releaseDate: movie.releaseDate,
      posterUrl: movie.posterUrl ?? '',
      backdropUrl: movie.backdropUrl ?? '',
    });
    setFieldErrors({});
    setFormError(null);
    setFormOpen(true);
  }

  function closeFormModal() {
    if (submitting) {
      return;
    }
    setFormOpen(false);
    setEditingMovie(null);
    setFormError(null);
    setFieldErrors({});
  }

  async function handleFormSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = validateMovieForm(form);
    setFieldErrors(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }

    const payload: MovieRequest = {
      title: form.title.trim(),
      genre: form.genre.trim(),
      durationMinutes: Number(form.durationMinutes),
      releaseDate: form.releaseDate.trim(),
      posterUrl: form.posterUrl.trim() || null,
      backdropUrl: form.backdropUrl.trim() || null,
    };

    setSubmitting(true);
    setFormError(null);
    try {
      if (editingMovie) {
        const updated = await api.put<MovieResponse>(`/api/v1/movies/${editingMovie.id}`, payload);
        setMovies((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
        setFormOpen(false);
        setEditingMovie(null);
        showToast({
          variant: 'success',
          title: 'Movie updated',
          message: `"${updated.title}" has been saved.`,
        });
      } else {
        const created = await api.post<MovieResponse>('/api/v1/movies', payload);
        setMovies((prev) => [created, ...prev]);
        setFormOpen(false);
        showToast({
          variant: 'success',
          title: 'Movie created',
          message: `"${created.title}" is now in the catalog.`,
        });
      }
    } catch (error) {
      if (error instanceof ApiClientError) {
        if (error.status === 404) {
          setFormOpen(false);
          setEditingMovie(null);
          showToast({
            variant: 'error',
            title: 'Movie no longer exists',
            message: error.message,
          });
          void loadMovies();
          return;
        }
        setFormError(error.message);
      } else {
        setFormError('Unable to save Movie. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  async function handleConfirmDelete() {
    if (!deletingMovie) {
      return;
    }
    const target = deletingMovie;
    setDeleting(true);
    try {
      await api.delete<void>(`/api/v1/movies/${target.id}`);
      setMovies((prev) => prev.filter((item) => item.id !== target.id));
      setDeletingMovie(null);
      showToast({
        variant: 'success',
        title: 'Movie deleted',
        message: `"${target.title}" and its Showtimes were removed.`,
      });
    } catch (error) {
      setDeletingMovie(null);
      if (error instanceof ApiClientError && error.status === 404) {
        showToast({
          variant: 'error',
          title: 'Movie no longer exists',
          message: error.message,
        });
        void loadMovies();
      } else {
        showToast({
          variant: 'error',
          title: 'Delete failed',
          message:
            error instanceof ApiClientError
              ? error.message
              : 'Unable to delete Movie. Please try again.',
        });
      }
    } finally {
      setDeleting(false);
    }
  }

  return (
    <section aria-label="Movies management" className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex flex-1 flex-col gap-3 sm:flex-row sm:items-center">
          <div className="relative flex-1 sm:max-w-xs">
            <Search
              className="pointer-events-none absolute top-1/2 left-3.5 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]"
              strokeWidth={1.75}
              aria-hidden="true"
            />
            <Input
              type="search"
              aria-label="Search movies"
              placeholder="Search movies..."
              value={searchQuery}
              onChange={(event) => setSearchQuery(event.target.value)}
              className="pl-10"
            />
          </div>

          <div className="sm:w-44">
            <label htmlFor={genreFilterId} className="sr-only">
              Filter by genre
            </label>
            <select
              id={genreFilterId}
              value={effectiveGenre}
              onChange={(event) => setSelectedGenre(event.target.value)}
              className="min-h-11 w-full rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 text-sm text-[var(--text-primary)] transition-colors focus-visible:border-[var(--border-strong)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-10"
            >
              <option value="ALL">All genres</option>
              {genres.map((genre) => (
                <option key={genre} value={genre}>
                  {genre}
                </option>
              ))}
            </select>
          </div>
        </div>

        <Button
          variant="primary"
          onClick={openCreateModal}
          leftIcon={<Plus className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
        >
          New Movie
        </Button>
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
        <div className="space-y-3" aria-label="Loading movies">
          <Skeleton variant="card" className="h-12 w-full" />
          <Skeleton variant="card" className="h-12 w-full" />
          <Skeleton variant="card" className="h-12 w-full" />
        </div>
      ) : loadError && movies.length === 0 ? null : filteredMovies.length === 0 ? (
        <Card padding="lg" className="flex flex-col items-center py-12 text-center">
          <Film className="h-8 w-8 text-[var(--text-muted)]" strokeWidth={1.75} aria-hidden="true" />
          <p className="mt-3 text-base font-medium text-[var(--text-primary)]">
            {movies.length === 0 ? 'No Movies yet' : 'No matching Movies'}
          </p>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            {movies.length === 0
              ? 'Create your first Movie to start scheduling Showtimes.'
              : 'Try clearing your search query or selecting another genre.'}
          </p>
          {movies.length === 0 && (
            <Button
              variant="primary"
              className="mt-5"
              onClick={openCreateModal}
              leftIcon={<Plus className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
            >
              New Movie
            </Button>
          )}
        </Card>
      ) : (
        <>
          {/* Desktop table */}
          <div className="hidden overflow-x-auto rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] md:block">
            <table className="w-full border-collapse text-left text-sm">
              <thead>
                <tr className="border-b border-[var(--border-subtle)] text-xs font-medium tracking-wider text-[var(--text-muted)] uppercase">
                  <th className="px-4 py-3">Title</th>
                  <th className="px-4 py-3">Genre</th>
                  <th className="px-4 py-3">Duration</th>
                  <th className="px-4 py-3">Release Date</th>
                  <th className="px-4 py-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--border-subtle)]">
                {filteredMovies.map((movie) => (
                  <tr
                    key={movie.id}
                    className="transition-colors hover:bg-[var(--bg-elevated)]/60"
                  >
                    <td className="px-4 py-3 font-medium text-[var(--text-primary)]">
                      {movie.title}
                    </td>
                    <td className="px-4 py-3">
                      <Badge variant="neutral">{movie.genre}</Badge>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                      {movie.durationMinutes} min
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                      {movie.releaseDate}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex items-center justify-end gap-2">
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-label={`Edit ${movie.title}`}
                          onClick={() => openEditModal(movie)}
                          leftIcon={
                            <Pencil className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          }
                        >
                          Edit
                        </Button>
                        <Button
                          variant="destructive"
                          size="sm"
                          aria-label={`Delete ${movie.title}`}
                          onClick={() => setDeletingMovie(movie)}
                          leftIcon={
                            <Trash2 className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                          }
                        >
                          Delete
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Mobile stacked cards */}
          <div className="space-y-3 md:hidden">
            {filteredMovies.map((movie) => (
              <Card key={movie.id} padding="md" className="space-y-3">
                <div className="flex items-start justify-between gap-3">
                  <div>
                    <h3 className="text-sm font-semibold text-[var(--text-primary)]">
                      {movie.title}
                    </h3>
                    <p className="mt-1 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                      {movie.durationMinutes} min · {movie.releaseDate}
                    </p>
                  </div>
                  <Badge variant="neutral">{movie.genre}</Badge>
                </div>
                <div className="flex items-center justify-end gap-2 border-t border-[var(--border-subtle)] pt-3">
                  <Button
                    variant="secondary"
                    size="sm"
                    aria-label={`Edit ${movie.title}`}
                    onClick={() => openEditModal(movie)}
                    leftIcon={
                      <Pencil className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                    }
                  >
                    Edit
                  </Button>
                  <Button
                    variant="destructive"
                    size="sm"
                    aria-label={`Delete ${movie.title}`}
                    onClick={() => setDeletingMovie(movie)}
                    leftIcon={
                      <Trash2 className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                    }
                  >
                    Delete
                  </Button>
                </div>
              </Card>
            ))}
          </div>
        </>
      )}

      {/* Create / Edit Movie Modal */}
      <Modal
        open={formOpen}
        onClose={closeFormModal}
        title={editingMovie ? 'Edit Movie' : 'New Movie'}
        description={
          editingMovie
            ? 'Update catalog metadata for this Movie.'
            : 'Add a new Movie to the CineFlow catalog.'
        }
      >
        <form onSubmit={handleFormSubmit} noValidate className="space-y-4">
          {formError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3 py-2.5 text-xs text-[var(--status-danger)]"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
              <span>{formError}</span>
            </div>
          )}

          <Input
            label="Title"
            placeholder="e.g. Dune: Part Two"
            value={form.title}
            onChange={(event) => setForm((prev) => ({ ...prev, title: event.target.value }))}
            error={fieldErrors.title}
            maxLength={255}
            required
          />

          <div>
            <Input
              label="Genre"
              placeholder="e.g. Sci-Fi"
              list={genreDatalistId}
              value={form.genre}
              onChange={(event) => setForm((prev) => ({ ...prev, genre: event.target.value }))}
              error={fieldErrors.genre}
              maxLength={100}
              required
            />
            <datalist id={genreDatalistId}>
              {genres.map((genre) => (
                <option key={genre} value={genre} />
              ))}
            </datalist>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <Input
              label="Duration (minutes)"
              type="number"
              min={1}
              step={1}
              placeholder="120"
              value={form.durationMinutes}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, durationMinutes: event.target.value }))
              }
              error={fieldErrors.durationMinutes}
              required
            />

            <Input
              label="Release Date"
              type="date"
              value={form.releaseDate}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, releaseDate: event.target.value }))
              }
              error={fieldErrors.releaseDate}
              required
            />
          </div>

          <div className="space-y-4">
            <Input
              label="Poster URL (optional)"
              type="url"
              placeholder="https://image.tmdb.org/t/p/w500/..."
              value={form.posterUrl}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, posterUrl: event.target.value }))
              }
              error={fieldErrors.posterUrl}
              maxLength={1000}
            />

            <Input
              label="Backdrop URL (optional)"
              type="url"
              placeholder="https://image.tmdb.org/t/p/w1280/..."
              value={form.backdropUrl}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, backdropUrl: event.target.value }))
              }
              error={fieldErrors.backdropUrl}
              maxLength={1000}
            />

            {form.posterUrl.trim().length > 0 && (
              <div className="flex items-center gap-3 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-canvas)] p-3">
                <MoviePoster
                  title={form.title.trim() || 'Movie preview'}
                  posterUrl={form.posterUrl}
                  genre={form.genre.trim() || undefined}
                  size="sm"
                  className="w-16 shrink-0 rounded-lg border border-[var(--border-subtle)]"
                />
                <div className="min-w-0">
                  <p className="text-xs font-medium text-[var(--text-primary)]">
                    Poster preview (2:3)
                  </p>
                  <p className="mt-0.5 text-xs text-[var(--text-muted)]">
                    Falls back to an editorial poster motif if the image cannot load.
                  </p>
                </div>
              </div>
            )}
          </div>

          <div className="flex items-center justify-end gap-2.5 border-t border-[var(--border-subtle)] pt-4">
            <Button variant="ghost" onClick={closeFormModal} disabled={submitting}>
              Cancel
            </Button>
            <Button type="submit" variant="primary" loading={submitting}>
              {editingMovie ? 'Save Changes' : 'Create Movie'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Delete Movie Confirmation Modal */}
      <ConfirmDeleteModal
        open={deletingMovie !== null}
        onClose={() => setDeletingMovie(null)}
        onConfirm={() => void handleConfirmDelete()}
        title="Delete Movie"
        itemLabel={deletingMovie?.title ?? ''}
        cascadeWarning="Deleting this Movie will also delete all of its Showtimes and Showtime Seats."
        confirmLabel="Delete Movie"
        deleting={deleting}
      />
    </section>
  );
}
