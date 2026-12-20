import { useCallback, useEffect, useId, useMemo, useRef, useState, type FormEvent } from 'react';
import {
  AlertCircle,
  AlertTriangle,
  CalendarClock,
  ChevronLeft,
  ChevronRight,
  ExternalLink,
  Pencil,
  Plus,
  Trash2,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { ApiClientError, api } from '../../lib/api';
import { formatDateTime, formatTime, formatVnd } from '../../lib/format';
import {
  findOverlappingShowtimes,
  fromOffsetDateTimeToLocalInput,
  toOffsetDateTime,
} from '../../lib/showtimeSchedule';
import type {
  MovieResponse,
  ScreenRoomResponse,
  ShowtimeRequest,
  ShowtimeResponse,
  TheaterResponse,
} from '../../lib/types';
import { Badge } from '../ui/Badge';
import { Button, buttonClasses } from '../ui/Button';
import { Card } from '../ui/Card';
import { Input } from '../ui/Input';
import { Modal } from '../ui/Modal';
import { Skeleton } from '../ui/Skeleton';
import { useToast } from '../ui/Toast';
import { ConfirmDeleteModal } from './ConfirmDeleteModal';

type TimeFilter = 'UPCOMING' | 'ALL' | 'PAST';

interface ShowtimeFormState {
  movieId: string;
  theaterId: string;
  roomId: string;
  startTimeLocal: string;
  basePrice: string;
}

interface ShowtimeFormErrors {
  movieId?: string;
  theaterId?: string;
  roomId?: string;
  startTimeLocal?: string;
  basePrice?: string;
}

const PAGE_SIZE = 20;
const DEFAULT_BASE_PRICE = '90000';

const TIME_FILTER_OPTIONS: Array<{ value: TimeFilter; label: string }> = [
  { value: 'UPCOMING', label: 'Upcoming' },
  { value: 'ALL', label: 'All' },
  { value: 'PAST', label: 'Past' },
];

const SELECT_CLASSES =
  'min-h-11 w-full rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] px-3 text-sm text-[var(--text-primary)] transition-colors focus-visible:border-[var(--border-strong)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] disabled:cursor-not-allowed disabled:opacity-55 sm:min-h-10';

export function ShowtimesTab() {
  const { showToast } = useToast();
  const movieFilterId = useId();
  const theaterFilterId = useId();
  const modalMovieId = useId();
  const modalTheaterId = useId();
  const modalRoomId = useId();

  const [showtimes, setShowtimes] = useState<ShowtimeResponse[]>([]);
  const [movies, setMovies] = useState<MovieResponse[]>([]);
  const [theaters, setTheaters] = useState<TheaterResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [timeFilter, setTimeFilter] = useState<TimeFilter>('UPCOMING');
  const [movieFilter, setMovieFilter] = useState('ALL');
  const [theaterFilter, setTheaterFilter] = useState('ALL');
  const [page, setPage] = useState(1);

  // Modal state
  const [formOpen, setFormOpen] = useState(false);
  const [editingShowtime, setEditingShowtime] = useState<ShowtimeResponse | null>(null);
  const [form, setForm] = useState<ShowtimeFormState>({
    movieId: '',
    theaterId: '',
    roomId: '',
    startTimeLocal: '',
    basePrice: DEFAULT_BASE_PRICE,
  });
  const [fieldErrors, setFieldErrors] = useState<ShowtimeFormErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  // Rooms cache for Create form Theater -> Screen Room cascade
  const [roomsByTheater, setRoomsByTheater] = useState<Record<number, ScreenRoomResponse[]>>({});
  const [loadingRooms, setLoadingRooms] = useState(false);
  const [roomsError, setRoomsError] = useState<string | null>(null);

  // Delete confirmation state
  const [deletingShowtime, setDeletingShowtime] = useState<ShowtimeResponse | null>(null);
  const [deleting, setDeleting] = useState(false);

  const loadControllerRef = useRef<AbortController | null>(null);
  const roomsControllerRef = useRef<AbortController | null>(null);

  const loadData = useCallback(async () => {
    loadControllerRef.current?.abort();
    const controller = new AbortController();
    loadControllerRef.current = controller;

    setLoading(true);
    setLoadError(null);
    try {
      const [showtimesData, moviesData, theatersData] = await Promise.all([
        api.get<ShowtimeResponse[]>('/api/v1/showtimes', { signal: controller.signal }),
        api.get<MovieResponse[]>('/api/v1/movies', { signal: controller.signal }),
        api.get<TheaterResponse[]>('/api/v1/theaters', { signal: controller.signal }),
      ]);
      if (controller.signal.aborted) {
        return;
      }
      setShowtimes(showtimesData);
      setMovies(moviesData);
      setTheaters(theatersData);
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setLoadError(
        error instanceof ApiClientError
          ? error.message
          : 'Unable to load Showtimes. Please try again.'
      );
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, []);

  const loadRoomsForTheater = useCallback(async (theaterId: number) => {
    roomsControllerRef.current?.abort();
    const controller = new AbortController();
    roomsControllerRef.current = controller;

    setLoadingRooms(true);
    setRoomsError(null);
    try {
      const rooms = await api.get<ScreenRoomResponse[]>(`/api/v1/theaters/${theaterId}/rooms`, {
        signal: controller.signal,
      });
      if (controller.signal.aborted) {
        return;
      }
      setRoomsByTheater((prev) => ({ ...prev, [theaterId]: rooms }));
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setRoomsError(
        error instanceof ApiClientError
          ? error.message
          : 'Unable to load Screen Rooms for this Theater.'
      );
    } finally {
      if (!controller.signal.aborted) {
        setLoadingRooms(false);
      }
    }
  }, []);

  useEffect(() => {
    void loadData();
    return () => {
      loadControllerRef.current?.abort();
      roomsControllerRef.current?.abort();
    };
  }, [loadData]);

  const moviesById = useMemo(() => {
    const map = new Map<number, MovieResponse>();
    for (const movie of movies) {
      map.set(movie.id, movie);
    }
    return map;
  }, [movies]);

  const { filteredShowtimes, nowMs } = useMemo(() => {
    const snapshotMs = Date.now();
    const filtered = showtimes.filter((showtime) => {
      const startMs = new Date(showtime.startTime).getTime();
      if (timeFilter === 'UPCOMING' && startMs < snapshotMs) {
        return false;
      }
      if (timeFilter === 'PAST' && startMs >= snapshotMs) {
        return false;
      }
      if (movieFilter !== 'ALL' && String(showtime.movieId) !== movieFilter) {
        return false;
      }
      if (theaterFilter !== 'ALL' && String(showtime.theaterId) !== theaterFilter) {
        return false;
      }
      return true;
    });
    return { filteredShowtimes: filtered, nowMs: snapshotMs };
  }, [showtimes, timeFilter, movieFilter, theaterFilter]);

  const totalPages = Math.max(1, Math.ceil(filteredShowtimes.length / PAGE_SIZE));
  const currentPage = Math.min(page, totalPages);

  const pagedShowtimes = useMemo(() => {
    const startIndex = (currentPage - 1) * PAGE_SIZE;
    return filteredShowtimes.slice(startIndex, startIndex + PAGE_SIZE);
  }, [filteredShowtimes, currentPage]);

  const activeTheaterRooms = useMemo(() => {
    const theaterIdNum = Number(form.theaterId);
    if (!theaterIdNum) {
      return [];
    }
    return roomsByTheater[theaterIdNum] ?? [];
  }, [form.theaterId, roomsByTheater]);

  const overlappingShowtimes = useMemo(() => {
    if (!formOpen) {
      return [];
    }
    const roomIdNum = editingShowtime ? editingShowtime.roomId : Number(form.roomId);
    const movieIdNum = Number(form.movieId);
    const movie = moviesById.get(movieIdNum);
    const startTimeIso = toOffsetDateTime(form.startTimeLocal);
    if (!roomIdNum || !movie || !startTimeIso) {
      return [];
    }
    return findOverlappingShowtimes(
      {
        roomId: roomIdNum,
        startTimeIso,
        durationMinutes: movie.durationMinutes,
        excludeShowtimeId: editingShowtime?.id,
      },
      showtimes
    );
  }, [formOpen, editingShowtime, form.roomId, form.movieId, form.startTimeLocal, moviesById, showtimes]);

  function openCreateModal() {
    roomsControllerRef.current?.abort();
    setLoadingRooms(false);
    setEditingShowtime(null);
    setForm({
      movieId: '',
      theaterId: '',
      roomId: '',
      startTimeLocal: '',
      basePrice: DEFAULT_BASE_PRICE,
    });
    setFieldErrors({});
    setFormError(null);
    setRoomsError(null);
    setFormOpen(true);
  }

  function openEditModal(showtime: ShowtimeResponse) {
    roomsControllerRef.current?.abort();
    setLoadingRooms(false);
    setEditingShowtime(showtime);
    setForm({
      movieId: String(showtime.movieId),
      theaterId: String(showtime.theaterId),
      roomId: String(showtime.roomId),
      startTimeLocal: fromOffsetDateTimeToLocalInput(showtime.startTime),
      basePrice: String(showtime.basePrice),
    });
    setFieldErrors({});
    setFormError(null);
    setRoomsError(null);
    setFormOpen(true);
  }

  function closeFormModal() {
    if (submitting) {
      return;
    }
    roomsControllerRef.current?.abort();
    setLoadingRooms(false);
    setFormOpen(false);
    setEditingShowtime(null);
    setFieldErrors({});
    setFormError(null);
    setRoomsError(null);
  }

  function handleTheaterSelectChange(nextTheaterId: string) {
    roomsControllerRef.current?.abort();
    setLoadingRooms(false);
    setForm((prev) => ({ ...prev, theaterId: nextTheaterId, roomId: '' }));
    setRoomsError(null);
    const parsedId = Number(nextTheaterId);
    if (parsedId > 0 && !roomsByTheater[parsedId]) {
      void loadRoomsForTheater(parsedId);
    }
  }

  async function handleFormSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors: ShowtimeFormErrors = {};

    const movieId = Number(form.movieId);
    const roomId = editingShowtime ? editingShowtime.roomId : Number(form.roomId);
    const basePrice = Number(form.basePrice);
    const startTimeIso = toOffsetDateTime(form.startTimeLocal);

    if (!movieId) {
      errors.movieId = 'Please select a Movie.';
    }
    if (!editingShowtime && !Number(form.theaterId)) {
      errors.theaterId = 'Please select a Theater.';
    }
    if (!roomId) {
      errors.roomId = 'Please select a Screen Room.';
    }
    if (!startTimeIso) {
      errors.startTimeLocal = 'Start time is required.';
    } else if (!editingShowtime && new Date(startTimeIso).getTime() <= Date.now()) {
      errors.startTimeLocal = 'Start time must be in the future.';
    }
    if (!form.basePrice.trim() || !Number.isFinite(basePrice) || basePrice <= 0) {
      errors.basePrice = 'Base price must be greater than 0 VND.';
    }

    setFieldErrors(errors);
    if (Object.keys(errors).length > 0 || !startTimeIso) {
      return;
    }

    const payload: ShowtimeRequest = {
      movieId,
      roomId,
      startTime: startTimeIso,
      basePrice,
    };

    setSubmitting(true);
    setFormError(null);
    try {
      if (editingShowtime) {
        const updated = await api.put<ShowtimeResponse>(
          `/api/v1/showtimes/${editingShowtime.id}`,
          payload
        );
        setShowtimes((prev) =>
          prev
            .map((item) => (item.id === updated.id ? updated : item))
            .sort((a, b) => new Date(a.startTime).getTime() - new Date(b.startTime).getTime())
        );
        setFormOpen(false);
        setEditingShowtime(null);
        showToast({
          variant: 'success',
          title: 'Showtime updated',
          message: `${updated.movieTitle} at ${updated.theaterName} (${updated.roomName}) saved.`,
        });
      } else {
        const created = await api.post<ShowtimeResponse>('/api/v1/showtimes', payload);
        setShowtimes((prev) =>
          [...prev, created].sort(
            (a, b) => new Date(a.startTime).getTime() - new Date(b.startTime).getTime()
          )
        );
        setFormOpen(false);
        showToast({
          variant: 'success',
          title: 'Showtime created',
          message: `${created.movieTitle} scheduled in ${created.roomName}.`,
        });
      }
    } catch (error) {
      if (error instanceof ApiClientError) {
        if (error.status === 404) {
          setFormOpen(false);
          setEditingShowtime(null);
          showToast({
            variant: 'error',
            title: 'Showtime no longer exists',
            message: error.message,
          });
          void loadData();
          return;
        }
        setFormError(error.message);
      } else {
        setFormError('Unable to save Showtime. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  async function handleConfirmDelete() {
    if (!deletingShowtime) {
      return;
    }
    const target = deletingShowtime;
    setDeleting(true);
    try {
      await api.delete<void>(`/api/v1/showtimes/${target.id}`);
      setShowtimes((prev) => prev.filter((item) => item.id !== target.id));
      setDeletingShowtime(null);
      showToast({
        variant: 'success',
        title: 'Showtime deleted',
        message: `${target.movieTitle} (${target.roomName}) was removed.`,
      });
    } catch (error) {
      setDeletingShowtime(null);
      if (error instanceof ApiClientError && error.status === 404) {
        showToast({
          variant: 'error',
          title: 'Showtime no longer exists',
          message: error.message,
        });
        void loadData();
      } else {
        showToast({
          variant: 'error',
          title: 'Delete failed',
          message:
            error instanceof ApiClientError
              ? error.message
              : 'Unable to delete Showtime. Please try again.',
        });
      }
    } finally {
      setDeleting(false);
    }
  }

  return (
    <section aria-label="Showtimes management" className="space-y-5">
      {/* Toolbar */}
      <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
        <div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center">
          {/* Upcoming | All | Past segmented control */}
          <div
            role="group"
            aria-label="Filter showtimes by time"
            className="inline-flex rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] p-1"
          >
            {TIME_FILTER_OPTIONS.map(({ value, label }) => {
              const active = timeFilter === value;
              return (
                <button
                  key={value}
                  type="button"
                  aria-pressed={active}
                  onClick={() => {
                    setTimeFilter(value);
                    setPage(1);
                  }}
                  className={`min-h-11 rounded-md px-3 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:min-h-9 ${
                    active
                      ? 'bg-[var(--accent-soft)] text-[var(--accent-primary)]'
                      : 'text-[var(--text-secondary)] hover:text-[var(--text-primary)]'
                  }`}
                >
                  {label}
                </button>
              );
            })}
          </div>

          <div className="sm:w-48">
            <label htmlFor={movieFilterId} className="sr-only">
              Filter by movie
            </label>
            <select
              id={movieFilterId}
              value={movieFilter}
              onChange={(event) => {
                setMovieFilter(event.target.value);
                setPage(1);
              }}
              className={SELECT_CLASSES}
            >
              <option value="ALL">All movies</option>
              {movies.map((movie) => (
                <option key={movie.id} value={String(movie.id)}>
                  {movie.title}
                </option>
              ))}
            </select>
          </div>

          <div className="sm:w-48">
            <label htmlFor={theaterFilterId} className="sr-only">
              Filter by theater
            </label>
            <select
              id={theaterFilterId}
              value={theaterFilter}
              onChange={(event) => {
                setTheaterFilter(event.target.value);
                setPage(1);
              }}
              className={SELECT_CLASSES}
            >
              <option value="ALL">All theaters</option>
              {theaters.map((theater) => (
                <option key={theater.id} value={String(theater.id)}>
                  {theater.name}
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
          New Showtime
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
          <Button variant="secondary" size="sm" onClick={() => void loadData()}>
            Retry
          </Button>
        </div>
      )}

      {loading ? (
        <div className="space-y-3" aria-label="Loading showtimes">
          <Skeleton variant="card" className="h-14 w-full" />
          <Skeleton variant="card" className="h-14 w-full" />
          <Skeleton variant="card" className="h-14 w-full" />
        </div>
      ) : loadError && showtimes.length === 0 ? null : filteredShowtimes.length === 0 ? (
        <Card padding="lg" className="flex flex-col items-center py-12 text-center">
          <CalendarClock
            className="h-8 w-8 text-[var(--text-muted)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <p className="mt-3 text-base font-medium text-[var(--text-primary)]">
            {showtimes.length === 0 ? 'No Showtimes yet' : 'No matching Showtimes'}
          </p>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            {showtimes.length === 0
              ? 'Schedule your first Showtime so customers can start booking Seats.'
              : 'Try switching the time filter to All or clearing Movie/Theater filters.'}
          </p>
          {showtimes.length === 0 && (
            <Button
              variant="primary"
              className="mt-5"
              onClick={openCreateModal}
              leftIcon={<Plus className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
            >
              New Showtime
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
                  <th className="px-4 py-3">Movie</th>
                  <th className="px-4 py-3">Theater &amp; Screen Room</th>
                  <th className="px-4 py-3">Schedule</th>
                  <th className="px-4 py-3">Base Price</th>
                  <th className="px-4 py-3 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--border-subtle)]">
                {pagedShowtimes.map((showtime) => {
                  const isPast = new Date(showtime.startTime).getTime() < nowMs;
                  return (
                    <tr
                      key={showtime.id}
                      className="transition-colors hover:bg-[var(--bg-elevated)]/60"
                    >
                      <td className="px-4 py-3 font-medium text-[var(--text-primary)]">
                        <div className="flex items-center gap-2">
                          <span>{showtime.movieTitle}</span>
                          {isPast && <Badge variant="neutral">Past</Badge>}
                        </div>
                      </td>
                      <td className="px-4 py-3 text-xs text-[var(--text-secondary)]">
                        <div className="font-medium text-[var(--text-primary)]">
                          {showtime.theaterName}
                        </div>
                        <div className="text-[var(--text-secondary)]">{showtime.roomName}</div>
                      </td>
                      <td className="px-4 py-3 font-mono text-xs text-[var(--text-secondary)] tabular-nums">
                        {formatDateTime(showtime.startTime)} – {formatTime(showtime.endTime)}
                      </td>
                      <td className="px-4 py-3 font-mono text-xs font-medium text-[var(--text-primary)] tabular-nums">
                        {formatVnd(showtime.basePrice)}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex items-center justify-end gap-2">
                          <Link
                            to={`/showtimes/${showtime.id}`}
                            aria-label={`View seats for showtime #${showtime.id}`}
                            className={buttonClasses({ variant: 'ghost', size: 'sm' })}
                          >
                            <ExternalLink
                              className="h-3.5 w-3.5"
                              strokeWidth={1.75}
                              aria-hidden="true"
                            />
                            <span>View Seats</span>
                          </Link>
                          <Button
                            variant="ghost"
                            size="sm"
                            aria-label={`Edit showtime #${showtime.id}`}
                            onClick={() => openEditModal(showtime)}
                            leftIcon={
                              <Pencil
                                className="h-3.5 w-3.5"
                                strokeWidth={1.75}
                                aria-hidden="true"
                              />
                            }
                          >
                            Edit
                          </Button>
                          <Button
                            variant="destructive"
                            size="sm"
                            aria-label={`Delete showtime #${showtime.id}`}
                            onClick={() => setDeletingShowtime(showtime)}
                            leftIcon={
                              <Trash2
                                className="h-3.5 w-3.5"
                                strokeWidth={1.75}
                                aria-hidden="true"
                              />
                            }
                          >
                            Delete
                          </Button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>

          {/* Mobile stacked cards */}
          <div className="space-y-3 md:hidden">
            {pagedShowtimes.map((showtime) => {
              const isPast = new Date(showtime.startTime).getTime() < nowMs;
              return (
                <Card key={showtime.id} padding="md" className="space-y-3">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <h3 className="text-sm font-semibold text-[var(--text-primary)]">
                        {showtime.movieTitle}
                      </h3>
                      <p className="mt-0.5 text-xs text-[var(--text-secondary)]">
                        {showtime.theaterName} · {showtime.roomName}
                      </p>
                    </div>
                    {isPast && <Badge variant="neutral">Past</Badge>}
                  </div>
                  <div className="flex flex-wrap items-center justify-between gap-2 font-mono text-xs tabular-nums">
                    <span className="text-[var(--text-secondary)]">
                      {formatDateTime(showtime.startTime)} – {formatTime(showtime.endTime)}
                    </span>
                    <span className="font-medium text-[var(--text-primary)]">
                      {formatVnd(showtime.basePrice)}
                    </span>
                  </div>
                  <div className="flex flex-wrap items-center justify-end gap-2 border-t border-[var(--border-subtle)] pt-3">
                    <Link
                      to={`/showtimes/${showtime.id}`}
                      aria-label={`View seats for showtime #${showtime.id}`}
                      className={buttonClasses({ variant: 'secondary', size: 'sm' })}
                    >
                      <ExternalLink
                        className="h-3.5 w-3.5"
                        strokeWidth={1.75}
                        aria-hidden="true"
                      />
                      <span>View Seats</span>
                    </Link>
                    <Button
                      variant="secondary"
                      size="sm"
                      aria-label={`Edit showtime #${showtime.id}`}
                      onClick={() => openEditModal(showtime)}
                      leftIcon={
                        <Pencil className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                      }
                    >
                      Edit
                    </Button>
                    <Button
                      variant="destructive"
                      size="sm"
                      aria-label={`Delete showtime #${showtime.id}`}
                      onClick={() => setDeletingShowtime(showtime)}
                      leftIcon={
                        <Trash2 className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                      }
                    >
                      Delete
                    </Button>
                  </div>
                </Card>
              );
            })}
          </div>

          {/* Pagination bar */}
          <div className="flex flex-col items-center justify-between gap-3 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-4 py-3 text-xs text-[var(--text-secondary)] sm:flex-row">
            <span className="font-mono tabular-nums">
              Page {currentPage} of {totalPages} ({filteredShowtimes.length}{' '}
              {filteredShowtimes.length === 1 ? 'showtime' : 'showtimes'})
            </span>
            <div className="flex items-center gap-2">
              <Button
                variant="secondary"
                size="sm"
                disabled={currentPage <= 1}
                onClick={() => setPage((prev) => Math.max(1, prev - 1))}
                leftIcon={
                  <ChevronLeft className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                }
              >
                Previous
              </Button>
              <Button
                variant="secondary"
                size="sm"
                disabled={currentPage >= totalPages}
                onClick={() => setPage((prev) => Math.min(totalPages, prev + 1))}
                rightIcon={
                  <ChevronRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                }
              >
                Next
              </Button>
            </div>
          </div>
        </>
      )}

      {/* Create / Edit Showtime Modal */}
      <Modal
        open={formOpen}
        onClose={closeFormModal}
        title={editingShowtime ? 'Edit Showtime' : 'New Showtime'}
        description={
          editingShowtime
            ? 'Update Movie, start time, or base price for this Showtime.'
            : 'Schedule a Showtime for a Movie in a Screen Room.'
        }
      >
        <form onSubmit={handleFormSubmit} noValidate className="space-y-4">
          {formError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3 py-2.5 text-xs text-[var(--status-danger)]"
            >
              <AlertCircle
                className="mt-0.5 h-4 w-4 shrink-0"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <span>{formError}</span>
            </div>
          )}

          {/* Movie select */}
          <div className="flex flex-col gap-1.5">
            <label htmlFor={modalMovieId} className="text-sm font-medium text-[var(--text-primary)]">
              Movie
            </label>
            <select
              id={modalMovieId}
              value={form.movieId}
              onChange={(event) => setForm((prev) => ({ ...prev, movieId: event.target.value }))}
              aria-invalid={Boolean(fieldErrors.movieId)}
              aria-describedby={fieldErrors.movieId ? `${modalMovieId}-error` : undefined}
              className={SELECT_CLASSES}
            >
              <option value="">Select a movie...</option>
              {movies.map((movie) => (
                <option key={movie.id} value={String(movie.id)}>
                  {movie.title} ({movie.durationMinutes} min)
                </option>
              ))}
            </select>
            {fieldErrors.movieId && (
              <p id={`${modalMovieId}-error`} role="alert" className="text-xs text-[var(--status-danger)]">
                {fieldErrors.movieId}
              </p>
            )}
          </div>

          {/* Theater & Screen Room */}
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="flex flex-col gap-1.5">
              <label
                htmlFor={modalTheaterId}
                className="text-sm font-medium text-[var(--text-primary)]"
              >
                Theater
              </label>
              <select
                id={modalTheaterId}
                value={form.theaterId}
                disabled={editingShowtime !== null}
                onChange={(event) => handleTheaterSelectChange(event.target.value)}
                aria-invalid={Boolean(fieldErrors.theaterId)}
                aria-describedby={fieldErrors.theaterId ? `${modalTheaterId}-error` : undefined}
                className={SELECT_CLASSES}
              >
                <option value="">Select a theater...</option>
                {theaters.map((theater) => (
                  <option key={theater.id} value={String(theater.id)}>
                    {theater.name}
                  </option>
                ))}
              </select>
              {fieldErrors.theaterId && (
                <p
                  id={`${modalTheaterId}-error`}
                  role="alert"
                  className="text-xs text-[var(--status-danger)]"
                >
                  {fieldErrors.theaterId}
                </p>
              )}
            </div>

            <div className="flex flex-col gap-1.5">
              <label
                htmlFor={modalRoomId}
                className="text-sm font-medium text-[var(--text-primary)]"
              >
                Screen Room
              </label>
              <select
                id={modalRoomId}
                value={form.roomId}
                disabled={editingShowtime !== null || !form.theaterId || loadingRooms}
                onChange={(event) => setForm((prev) => ({ ...prev, roomId: event.target.value }))}
                aria-invalid={Boolean(fieldErrors.roomId)}
                aria-describedby={
                  fieldErrors.roomId || roomsError || editingShowtime
                    ? `${modalRoomId}-desc`
                    : undefined
                }
                className={SELECT_CLASSES}
              >
                {editingShowtime ? (
                  <option value={String(editingShowtime.roomId)}>
                    {editingShowtime.roomName}
                  </option>
                ) : (
                  <>
                    <option value="">
                      {loadingRooms
                        ? 'Loading Screen Rooms...'
                        : !form.theaterId
                          ? 'Select Theater first'
                          : activeTheaterRooms.length === 0
                            ? 'No Screen Rooms in Theater'
                            : 'Select a Screen Room...'}
                    </option>
                    {activeTheaterRooms.map((room) => (
                      <option key={room.id} value={String(room.id)}>
                        {room.name} ({room.totalSeats} seats)
                      </option>
                    ))}
                  </>
                )}
              </select>
              {editingShowtime && (
                <p id={`${modalRoomId}-desc`} className="text-xs text-[var(--text-muted)]">
                  Screen room cannot be changed after creation.
                </p>
              )}
              {roomsError && (
                <p
                  id={`${modalRoomId}-desc`}
                  role="alert"
                  className="text-xs text-[var(--status-danger)]"
                >
                  {roomsError}
                </p>
              )}
              {fieldErrors.roomId && (
                <p
                  id={`${modalRoomId}-desc`}
                  role="alert"
                  className="text-xs text-[var(--status-danger)]"
                >
                  {fieldErrors.roomId}
                </p>
              )}
            </div>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <Input
              label="Start Time"
              type="datetime-local"
              value={form.startTimeLocal}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, startTimeLocal: event.target.value }))
              }
              error={fieldErrors.startTimeLocal}
              required
            />

            <Input
              label="Base Price (VND)"
              type="number"
              min={1}
              step={1000}
              value={form.basePrice}
              onChange={(event) =>
                setForm((prev) => ({ ...prev, basePrice: event.target.value }))
              }
              error={fieldErrors.basePrice}
              required
            />
          </div>

          {overlappingShowtimes.length > 0 && (
            <div
              role="status"
              className="flex items-start gap-2 rounded-lg border border-[var(--status-warning)] bg-[var(--status-warning-soft)] px-3 py-2.5 text-xs text-[var(--status-warning)]"
            >
              <AlertTriangle
                className="mt-0.5 h-4 w-4 shrink-0"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <span>
                Overlaps with {overlappingShowtimes.length}{' '}
                {overlappingShowtimes.length === 1 ? 'Showtime' : 'Showtimes'} in this Screen Room (
                {overlappingShowtimes
                  .map(
                    (item) =>
                      `${item.movieTitle} ${formatTime(item.startTime)}–${formatTime(item.endTime)}`
                  )
                  .join(', ')}
                ). You can still save if intended.
              </span>
            </div>
          )}

          <div className="flex items-center justify-end gap-2.5 border-t border-[var(--border-subtle)] pt-4">
            <Button variant="ghost" onClick={closeFormModal} disabled={submitting}>
              Cancel
            </Button>
            <Button type="submit" variant="primary" loading={submitting}>
              {editingShowtime ? 'Save Changes' : 'Create Showtime'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Delete Showtime Confirmation Modal */}
      <ConfirmDeleteModal
        open={deletingShowtime !== null}
        onClose={() => setDeletingShowtime(null)}
        onConfirm={() => void handleConfirmDelete()}
        title="Delete Showtime"
        itemLabel={
          deletingShowtime
            ? `${deletingShowtime.movieTitle} (${formatDateTime(deletingShowtime.startTime)})`
            : ''
        }
        cascadeWarning="Deleting this Showtime will also remove all of its Showtime Seats."
        confirmLabel="Delete Showtime"
        deleting={deleting}
      />
    </section>
  );
}
