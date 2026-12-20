import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import {
  AlertCircle,
  Building2,
  ChevronDown,
  ChevronRight,
  DoorOpen,
  Info,
  MapPin,
  Pencil,
  Plus,
  Search,
  Trash2,
} from 'lucide-react';
import { ApiClientError, api } from '../../lib/api';
import type {
  ScreenRoomRequest,
  ScreenRoomResponse,
  TheaterRequest,
  TheaterResponse,
} from '../../lib/types';
import { Badge } from '../ui/Badge';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { Input } from '../ui/Input';
import { Modal } from '../ui/Modal';
import { Skeleton } from '../ui/Skeleton';
import { useToast } from '../ui/Toast';
import { ConfirmDeleteModal } from './ConfirmDeleteModal';

interface TheaterFormState {
  name: string;
  address: string;
}

interface TheaterFormErrors {
  name?: string;
  address?: string;
}

interface RoomsEntry {
  status: 'idle' | 'loading' | 'loaded' | 'error';
  rooms: ScreenRoomResponse[];
  error: string | null;
}

const EMPTY_THEATER_FORM: TheaterFormState = {
  name: '',
  address: '',
};

function validateTheaterForm(form: TheaterFormState): TheaterFormErrors {
  const errors: TheaterFormErrors = {};
  const name = form.name.trim();
  const address = form.address.trim();

  if (!name) {
    errors.name = 'Theater name is required.';
  } else if (name.length > 255) {
    errors.name = 'Theater name must be at most 255 characters.';
  }

  if (!address) {
    errors.address = 'Address is required.';
  } else if (address.length > 500) {
    errors.address = 'Address must be at most 500 characters.';
  }

  return errors;
}

function validateRoomName(raw: string): string | undefined {
  const name = raw.trim();
  if (!name) {
    return 'Screen Room name is required.';
  }
  if (name.length > 100) {
    return 'Screen Room name must be at most 100 characters.';
  }
  return undefined;
}

export function TheatersTab() {
  const { showToast } = useToast();

  const [theaters, setTheaters] = useState<TheaterResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [searchQuery, setSearchQuery] = useState('');

  const [expandedIds, setExpandedIds] = useState<Set<number>>(() => new Set());
  const [roomsByTheater, setRoomsByTheater] = useState<Record<number, RoomsEntry>>({});

  // Theater Create/Edit modal state
  const [theaterModalOpen, setTheaterModalOpen] = useState(false);
  const [editingTheater, setEditingTheater] = useState<TheaterResponse | null>(null);
  const [theaterForm, setTheaterForm] = useState<TheaterFormState>(EMPTY_THEATER_FORM);
  const [theaterFieldErrors, setTheaterFieldErrors] = useState<TheaterFormErrors>({});
  const [theaterFormError, setTheaterFormError] = useState<string | null>(null);
  const [theaterSubmitting, setTheaterSubmitting] = useState(false);

  // Theater Delete confirmation state
  const [deletingTheater, setDeletingTheater] = useState<TheaterResponse | null>(null);
  const [deleting, setDeleting] = useState(false);

  // Add Screen Room modal state
  const [roomTargetTheater, setRoomTargetTheater] = useState<TheaterResponse | null>(null);
  const [roomName, setRoomName] = useState('');
  const [roomFieldError, setRoomFieldError] = useState<string | undefined>(undefined);
  const [roomFormError, setRoomFormError] = useState<string | null>(null);
  const [roomSubmitting, setRoomSubmitting] = useState(false);

  const theatersControllerRef = useRef<AbortController | null>(null);
  const roomControllersRef = useRef<Map<number, AbortController>>(new Map());

  const loadTheaters = useCallback(async () => {
    theatersControllerRef.current?.abort();
    const controller = new AbortController();
    theatersControllerRef.current = controller;

    setLoading(true);
    setLoadError(null);
    try {
      const data = await api.get<TheaterResponse[]>('/api/v1/theaters', {
        signal: controller.signal,
      });
      if (controller.signal.aborted) {
        return;
      }
      setTheaters(data);
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setLoadError(
        error instanceof ApiClientError
          ? error.message
          : 'Unable to load Theaters. Please try again.'
      );
    } finally {
      if (!controller.signal.aborted) {
        setLoading(false);
      }
    }
  }, []);

  const loadRoomsForTheater = useCallback(async (theaterId: number) => {
    roomControllersRef.current.get(theaterId)?.abort();
    const controller = new AbortController();
    roomControllersRef.current.set(theaterId, controller);

    setRoomsByTheater((prev) => ({
      ...prev,
      [theaterId]: {
        status: 'loading',
        rooms: prev[theaterId]?.rooms ?? [],
        error: null,
      },
    }));

    try {
      const rooms = await api.get<ScreenRoomResponse[]>(`/api/v1/theaters/${theaterId}/rooms`, {
        signal: controller.signal,
      });
      if (controller.signal.aborted) {
        return;
      }
      setRoomsByTheater((prev) => ({
        ...prev,
        [theaterId]: {
          status: 'loaded',
          rooms,
          error: null,
        },
      }));
    } catch (error) {
      if (controller.signal.aborted) {
        return;
      }
      setRoomsByTheater((prev) => ({
        ...prev,
        [theaterId]: {
          status: 'error',
          rooms: prev[theaterId]?.rooms ?? [],
          error:
            error instanceof ApiClientError
              ? error.message
              : 'Unable to load Screen Rooms. Please try again.',
        },
      }));
    } finally {
      if (roomControllersRef.current.get(theaterId) === controller) {
        roomControllersRef.current.delete(theaterId);
      }
    }
  }, []);

  useEffect(() => {
    const roomControllers = roomControllersRef.current;
    void loadTheaters();
    return () => {
      theatersControllerRef.current?.abort();
      roomControllers.forEach((controller) => controller.abort());
      roomControllers.clear();
    };
  }, [loadTheaters]);

  const filteredTheaters = useMemo(() => {
    const needle = searchQuery.trim().toLowerCase();
    if (!needle) {
      return theaters;
    }
    return theaters.filter(
      (theater) =>
        theater.name.toLowerCase().includes(needle) ||
        theater.address.toLowerCase().includes(needle)
    );
  }, [theaters, searchQuery]);

  function toggleExpandTheater(theaterId: number) {
    const willExpand = !expandedIds.has(theaterId);
    setExpandedIds((prev) => {
      const next = new Set(prev);
      if (willExpand) {
        next.add(theaterId);
      } else {
        next.delete(theaterId);
      }
      return next;
    });

    if (willExpand) {
      const entry = roomsByTheater[theaterId];
      if (!entry || entry.status === 'idle' || entry.status === 'error') {
        void loadRoomsForTheater(theaterId);
      }
    }
  }

  function openCreateTheaterModal() {
    setEditingTheater(null);
    setTheaterForm(EMPTY_THEATER_FORM);
    setTheaterFieldErrors({});
    setTheaterFormError(null);
    setTheaterModalOpen(true);
  }

  function openEditTheaterModal(theater: TheaterResponse) {
    setEditingTheater(theater);
    setTheaterForm({ name: theater.name, address: theater.address });
    setTheaterFieldErrors({});
    setTheaterFormError(null);
    setTheaterModalOpen(true);
  }

  function closeTheaterModal() {
    if (theaterSubmitting) {
      return;
    }
    setTheaterModalOpen(false);
    setEditingTheater(null);
    setTheaterFieldErrors({});
    setTheaterFormError(null);
  }

  async function handleTheaterSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = validateTheaterForm(theaterForm);
    setTheaterFieldErrors(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }

    const payload: TheaterRequest = {
      name: theaterForm.name.trim(),
      address: theaterForm.address.trim(),
    };

    setTheaterSubmitting(true);
    setTheaterFormError(null);
    try {
      if (editingTheater) {
        const updated = await api.put<TheaterResponse>(
          `/api/v1/theaters/${editingTheater.id}`,
          payload
        );
        setTheaters((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
        setTheaterModalOpen(false);
        setEditingTheater(null);
        showToast({
          variant: 'success',
          title: 'Theater updated',
          message: `"${updated.name}" has been saved.`,
        });
      } else {
        const created = await api.post<TheaterResponse>('/api/v1/theaters', payload);
        setTheaters((prev) => [created, ...prev]);
        setTheaterModalOpen(false);
        showToast({
          variant: 'success',
          title: 'Theater created',
          message: `"${created.name}" is ready for Screen Rooms.`,
        });
      }
    } catch (error) {
      if (error instanceof ApiClientError) {
        if (error.status === 404) {
          setTheaterModalOpen(false);
          setEditingTheater(null);
          showToast({
            variant: 'error',
            title: 'Theater no longer exists',
            message: error.message,
          });
          void loadTheaters();
          return;
        }
        setTheaterFormError(error.message);
      } else {
        setTheaterFormError('Unable to save Theater. Please try again.');
      }
    } finally {
      setTheaterSubmitting(false);
    }
  }

  async function handleConfirmDeleteTheater() {
    if (!deletingTheater) {
      return;
    }
    const target = deletingTheater;
    setDeleting(true);
    try {
      await api.delete<void>(`/api/v1/theaters/${target.id}`);
      roomControllersRef.current.get(target.id)?.abort();
      roomControllersRef.current.delete(target.id);
      setTheaters((prev) => prev.filter((item) => item.id !== target.id));
      setExpandedIds((prev) => {
        const next = new Set(prev);
        next.delete(target.id);
        return next;
      });
      setRoomsByTheater((prev) => {
        const next = { ...prev };
        delete next[target.id];
        return next;
      });
      setDeletingTheater(null);
      showToast({
        variant: 'success',
        title: 'Theater deleted',
        message: `"${target.name}" and its Screen Rooms were removed.`,
      });
    } catch (error) {
      setDeletingTheater(null);
      if (error instanceof ApiClientError && error.status === 404) {
        showToast({
          variant: 'error',
          title: 'Theater no longer exists',
          message: error.message,
        });
        void loadTheaters();
      } else {
        showToast({
          variant: 'error',
          title: 'Delete failed',
          message:
            error instanceof ApiClientError
              ? error.message
              : 'Unable to delete Theater. Please try again.',
        });
      }
    } finally {
      setDeleting(false);
    }
  }

  function openAddRoomModal(theater: TheaterResponse) {
    setRoomTargetTheater(theater);
    setRoomName('');
    setRoomFieldError(undefined);
    setRoomFormError(null);
  }

  function closeAddRoomModal() {
    if (roomSubmitting) {
      return;
    }
    setRoomTargetTheater(null);
    setRoomName('');
    setRoomFieldError(undefined);
    setRoomFormError(null);
  }

  async function handleAddRoomSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!roomTargetTheater) {
      return;
    }
    const validationError = validateRoomName(roomName);
    setRoomFieldError(validationError);
    if (validationError) {
      return;
    }

    const theaterId = roomTargetTheater.id;
    const theaterName = roomTargetTheater.name;
    const payload: ScreenRoomRequest = { name: roomName.trim() };

    setRoomSubmitting(true);
    setRoomFormError(null);
    try {
      const created = await api.post<ScreenRoomResponse>(
        `/api/v1/theaters/${theaterId}/rooms`,
        payload
      );
      setRoomTargetTheater(null);
      setRoomName('');
      setExpandedIds((prev) => new Set(prev).add(theaterId));

      const existing = roomsByTheater[theaterId];
      if (existing?.status === 'loaded') {
        setRoomsByTheater((prev) => ({
          ...prev,
          [theaterId]: {
            status: 'loaded',
            rooms: [...(prev[theaterId]?.rooms ?? []), created],
            error: null,
          },
        }));
      } else {
        void loadRoomsForTheater(theaterId);
      }

      showToast({
        variant: 'success',
        title: 'Screen Room created',
        message: `"${created.name}" (${created.totalSeats} seats) added to ${theaterName}.`,
      });
    } catch (error) {
      if (error instanceof ApiClientError) {
        if (error.status === 404) {
          setRoomTargetTheater(null);
          showToast({
            variant: 'error',
            title: 'Theater no longer exists',
            message: error.message,
          });
          void loadTheaters();
          return;
        }
        setRoomFormError(error.message);
      } else {
        setRoomFormError('Unable to create Screen Room. Please try again.');
      }
    } finally {
      setRoomSubmitting(false);
    }
  }

  return (
    <section aria-label="Theaters and Screen Rooms management" className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="relative flex-1 sm:max-w-xs">
          <Search
            className="pointer-events-none absolute top-1/2 left-3.5 h-4 w-4 -translate-y-1/2 text-[var(--text-muted)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <Input
            type="search"
            aria-label="Search theaters"
            placeholder="Search theaters..."
            value={searchQuery}
            onChange={(event) => setSearchQuery(event.target.value)}
            className="pl-10"
          />
        </div>

        <Button
          variant="primary"
          onClick={openCreateTheaterModal}
          leftIcon={<Plus className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
        >
          New Theater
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
          <Button variant="secondary" size="sm" onClick={() => void loadTheaters()}>
            Retry
          </Button>
        </div>
      )}

      {loading ? (
        <div className="space-y-3" aria-label="Loading theaters">
          <Skeleton variant="card" className="h-20 w-full" />
          <Skeleton variant="card" className="h-20 w-full" />
          <Skeleton variant="card" className="h-20 w-full" />
        </div>
      ) : loadError && theaters.length === 0 ? null : filteredTheaters.length === 0 ? (
        <Card padding="lg" className="flex flex-col items-center py-12 text-center">
          <Building2
            className="h-8 w-8 text-[var(--text-muted)]"
            strokeWidth={1.75}
            aria-hidden="true"
          />
          <p className="mt-3 text-base font-medium text-[var(--text-primary)]">
            {theaters.length === 0 ? 'No Theaters yet' : 'No matching Theaters'}
          </p>
          <p className="mt-1 text-sm text-[var(--text-secondary)]">
            {theaters.length === 0
              ? 'Create your first Theater to add Screen Rooms and schedule Showtimes.'
              : 'Try clearing your search query.'}
          </p>
          {theaters.length === 0 && (
            <Button
              variant="primary"
              className="mt-5"
              onClick={openCreateTheaterModal}
              leftIcon={<Plus className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />}
            >
              New Theater
            </Button>
          )}
        </Card>
      ) : (
        <div className="space-y-3">
          {filteredTheaters.map((theater) => {
            const isExpanded = expandedIds.has(theater.id);
            const roomEntry = roomsByTheater[theater.id];
            const roomsPanelId = `theater-rooms-${theater.id}`;

            return (
              <Card key={theater.id} padding="none" className="overflow-hidden">
                <div className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between">
                  <div className="flex items-start gap-3">
                    <button
                      type="button"
                      aria-expanded={isExpanded}
                      aria-controls={isExpanded ? roomsPanelId : undefined}
                      aria-label={
                        isExpanded
                          ? `Hide screen rooms for ${theater.name}`
                          : `Show screen rooms for ${theater.name}`
                      }
                      onClick={() => toggleExpandTheater(theater.id)}
                      className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-elevated)] text-[var(--text-secondary)] transition-colors hover:text-[var(--text-primary)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--accent-primary)] sm:h-9 sm:w-9"
                    >
                      {isExpanded ? (
                        <ChevronDown className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                      ) : (
                        <ChevronRight className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
                      )}
                    </button>

                    <div className="min-w-0">
                      <h3 className="text-sm font-semibold text-[var(--text-primary)]">
                        {theater.name}
                      </h3>
                      <p className="mt-0.5 flex items-center gap-1.5 text-xs text-[var(--text-secondary)]">
                        <MapPin
                          className="h-3.5 w-3.5 shrink-0 text-[var(--text-muted)]"
                          strokeWidth={1.75}
                          aria-hidden="true"
                        />
                        <span>{theater.address}</span>
                      </p>
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-2 sm:justify-end">
                    <Button
                      variant="secondary"
                      size="sm"
                      aria-label={`Add screen room to ${theater.name}`}
                      onClick={() => openAddRoomModal(theater)}
                      leftIcon={<Plus className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />}
                    >
                      Add Screen Room
                    </Button>
                    <Button
                      variant="ghost"
                      size="sm"
                      aria-label={`Edit ${theater.name}`}
                      onClick={() => openEditTheaterModal(theater)}
                      leftIcon={
                        <Pencil className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                      }
                    >
                      Edit
                    </Button>
                    <Button
                      variant="destructive"
                      size="sm"
                      aria-label={`Delete ${theater.name}`}
                      onClick={() => setDeletingTheater(theater)}
                      leftIcon={
                        <Trash2 className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
                      }
                    >
                      Delete
                    </Button>
                  </div>
                </div>

                {isExpanded && (
                  <div
                    id={roomsPanelId}
                    className="border-t border-[var(--border-subtle)] bg-[var(--bg-canvas)]/60 px-4 py-3.5"
                  >
                    <div className="mb-2.5 flex items-center justify-between gap-2">
                      <span className="text-xs font-medium tracking-wider text-[var(--text-muted)] uppercase">
                        Screen Rooms
                      </span>
                      {roomEntry?.status === 'loaded' && (
                        <span className="font-mono text-xs text-[var(--text-muted)] tabular-nums">
                          {roomEntry.rooms.length}{' '}
                          {roomEntry.rooms.length === 1 ? 'room' : 'rooms'}
                        </span>
                      )}
                    </div>

                    {roomEntry?.status === 'loading' ? (
                      <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
                        <Skeleton variant="card" className="h-12 w-full" />
                        <Skeleton variant="card" className="h-12 w-full" />
                      </div>
                    ) : roomEntry?.status === 'error' ? (
                      <div
                        role="alert"
                        className="flex flex-col items-start justify-between gap-2 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3 py-2.5 text-xs text-[var(--status-danger)] sm:flex-row sm:items-center"
                      >
                        <span>{roomEntry.error}</span>
                        <Button
                          variant="secondary"
                          size="sm"
                          onClick={() => void loadRoomsForTheater(theater.id)}
                        >
                          Retry
                        </Button>
                      </div>
                    ) : roomEntry?.rooms.length ? (
                      <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
                        {roomEntry.rooms.map((room) => (
                          <div
                            key={room.id}
                            className="flex items-center justify-between gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2.5"
                          >
                            <div className="flex min-w-0 items-center gap-2">
                              <DoorOpen
                                className="h-4 w-4 shrink-0 text-[var(--text-muted)]"
                                strokeWidth={1.75}
                                aria-hidden="true"
                              />
                              <span className="truncate text-sm font-medium text-[var(--text-primary)]">
                                {room.name}
                              </span>
                            </div>
                            <Badge variant="neutral" className="shrink-0 font-mono tabular-nums">
                              {room.totalSeats} seats · A1–E10
                            </Badge>
                          </div>
                        ))}
                      </div>
                    ) : (
                      <p className="text-xs text-[var(--text-secondary)]">
                        No Screen Rooms yet. Click &ldquo;Add Screen Room&rdquo; to create one.
                      </p>
                    )}
                  </div>
                )}
              </Card>
            );
          })}
        </div>
      )}

      {/* Create / Edit Theater Modal */}
      <Modal
        open={theaterModalOpen}
        onClose={closeTheaterModal}
        title={editingTheater ? 'Edit Theater' : 'New Theater'}
        description={
          editingTheater
            ? 'Update the Theater name and street address.'
            : 'Add a new cinema Theater.'
        }
      >
        <form onSubmit={handleTheaterSubmit} noValidate className="space-y-4">
          {theaterFormError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3 py-2.5 text-xs text-[var(--status-danger)]"
            >
              <AlertCircle
                className="mt-0.5 h-4 w-4 shrink-0"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <span>{theaterFormError}</span>
            </div>
          )}

          <Input
            label="Theater Name"
            placeholder="e.g. CineFlow District 1"
            value={theaterForm.name}
            onChange={(event) =>
              setTheaterForm((prev) => ({ ...prev, name: event.target.value }))
            }
            error={theaterFieldErrors.name}
            maxLength={255}
            required
          />

          <Input
            label="Address"
            placeholder="e.g. 123 Le Loi, District 1, HCMC"
            value={theaterForm.address}
            onChange={(event) =>
              setTheaterForm((prev) => ({ ...prev, address: event.target.value }))
            }
            error={theaterFieldErrors.address}
            maxLength={500}
            required
          />

          <div className="flex items-center justify-end gap-2.5 border-t border-[var(--border-subtle)] pt-4">
            <Button variant="ghost" onClick={closeTheaterModal} disabled={theaterSubmitting}>
              Cancel
            </Button>
            <Button type="submit" variant="primary" loading={theaterSubmitting}>
              {editingTheater ? 'Save Changes' : 'Create Theater'}
            </Button>
          </div>
        </form>
      </Modal>

      {/* Add Screen Room Modal */}
      <Modal
        open={roomTargetTheater !== null}
        onClose={closeAddRoomModal}
        title="Add Screen Room"
        description={
          roomTargetTheater ? `Create a new Screen Room inside ${roomTargetTheater.name}.` : ''
        }
      >
        <form onSubmit={handleAddRoomSubmit} noValidate className="space-y-4">
          {roomFormError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3 py-2.5 text-xs text-[var(--status-danger)]"
            >
              <AlertCircle
                className="mt-0.5 h-4 w-4 shrink-0"
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <span>{roomFormError}</span>
            </div>
          )}

          <Input
            label="Screen Room Name"
            placeholder="e.g. Room 1 or Screen 2"
            value={roomName}
            onChange={(event) => setRoomName(event.target.value)}
            error={roomFieldError}
            maxLength={100}
            required
          />

          <div
            role="note"
            className="flex items-start gap-2 rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-surface)] px-3 py-2.5 text-xs text-[var(--text-secondary)]"
          >
            <Info
              className="mt-0.5 h-4 w-4 shrink-0 text-[var(--accent-primary)]"
              strokeWidth={1.75}
              aria-hidden="true"
            />
            <span>
              50 seats (A1–E10) are generated automatically when a Screen Room is created.
            </span>
          </div>

          <div className="flex items-center justify-end gap-2.5 border-t border-[var(--border-subtle)] pt-4">
            <Button variant="ghost" onClick={closeAddRoomModal} disabled={roomSubmitting}>
              Cancel
            </Button>
            <Button type="submit" variant="primary" loading={roomSubmitting}>
              Create Screen Room
            </Button>
          </div>
        </form>
      </Modal>

      {/* Delete Theater Confirmation Modal */}
      <ConfirmDeleteModal
        open={deletingTheater !== null}
        onClose={() => setDeletingTheater(null)}
        onConfirm={() => void handleConfirmDeleteTheater()}
        title="Delete Theater"
        itemLabel={deletingTheater?.name ?? ''}
        cascadeWarning="Deleting this Theater will also delete all of its Screen Rooms, Seats, Showtimes, and Showtime Seats."
        confirmLabel="Delete Theater"
        deleting={deleting}
      />
    </section>
  );
}
