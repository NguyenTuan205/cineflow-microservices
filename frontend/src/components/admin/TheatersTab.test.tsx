import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { resetApiHandlers } from '../../lib/api';
import { AUTH_STORAGE_KEY, AuthProvider, type UserSummary } from '../../lib/auth';
import type { ScreenRoomResponse, TheaterResponse } from '../../lib/types';
import { AdminPage } from '../../pages/AdminPage';
import { ToastProvider } from '../ui/Toast';

const ADMIN_USER: UserSummary = {
  id: 1,
  email: 'admin@cineflow.local',
  fullName: 'CineFlow Admin',
  role: 'ADMIN',
};

const INITIAL_THEATERS: TheaterResponse[] = [
  {
    id: 1,
    name: 'CineFlow District 1',
    address: '123 Le Loi, District 1, HCMC',
    createdAt: '2026-12-01T10:00:00+07:00',
  },
  {
    id: 2,
    name: 'CineFlow Thu Duc',
    address: '456 Vo Van Ngan, Thu Duc, HCMC',
    createdAt: '2026-12-01T10:05:00+07:00',
  },
];

const DISTRICT_1_ROOMS: ScreenRoomResponse[] = [
  { id: 101, theaterId: 1, name: 'Room 1', totalSeats: 50 },
  { id: 102, theaterId: 1, name: 'Room 2', totalSeats: 50 },
];

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function renderTheatersTab() {
  return render(
    <ToastProvider>
      <MemoryRouter initialEntries={['/admin?tab=theaters']}>
        <AuthProvider>
          <Routes>
            <Route path="/admin" element={<AdminPage />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    </ToastProvider>
  );
}

describe('AdminPage (/admin?tab=theaters) — Theaters & Screen Rooms', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    sessionStorage.clear();
    sessionStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'admin-jwt', user: ADMIN_USER })
    );
    resetApiHandlers();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    sessionStorage.clear();
    resetApiHandlers();
  });

  it('loads Theaters, creates, edits, and deletes a Theater with cascade warning', async () => {
    const user = userEvent.setup();
    const createdTheater: TheaterResponse = {
      id: 3,
      name: 'CineFlow District 7',
      address: '789 Nguyen Van Linh, District 7, HCMC',
      createdAt: '2026-12-20T10:00:00+07:00',
    };
    const updatedTheater: TheaterResponse = {
      ...INITIAL_THEATERS[0],
      name: 'CineFlow District 1 Flagship',
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/theaters') && method === 'GET') {
        return jsonResponse(INITIAL_THEATERS);
      }
      if (url.endsWith('/api/v1/theaters') && method === 'POST') {
        return jsonResponse(createdTheater, 201);
      }
      if (url.endsWith('/api/v1/theaters/1') && method === 'PUT') {
        return jsonResponse(updatedTheater, 200);
      }
      if (url.endsWith('/api/v1/theaters/2') && method === 'DELETE') {
        return new Response(null, { status: 204 });
      }
      return jsonResponse({}, 404);
    });

    renderTheatersTab();

    expect(await screen.findByText('CineFlow District 1')).toBeInTheDocument();
    expect(screen.getByText('CineFlow Thu Duc')).toBeInTheDocument();

    // Create Theater (blocks blank submit, then sends valid payload with Bearer token)
    await user.click(screen.getByRole('button', { name: /new theater/i }));
    const createDialog = screen.getByRole('dialog');
    await user.click(within(createDialog).getByRole('button', { name: /create theater/i }));
    expect(within(createDialog).getByText(/theater name is required/i)).toBeInTheDocument();

    await user.type(within(createDialog).getByLabelText(/theater name/i), 'CineFlow District 7');
    await user.type(
      within(createDialog).getByLabelText(/address/i),
      '789 Nguyen Van Linh, District 7, HCMC'
    );
    await user.click(within(createDialog).getByRole('button', { name: /create theater/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText('CineFlow District 7')).toBeInTheDocument();

    const postCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/theaters') && init?.method === 'POST'
    );
    expect(postCall).toBeDefined();
    expect(new Headers(postCall![1]?.headers).get('Authorization')).toBe('Bearer admin-jwt');
    expect(JSON.parse(String(postCall![1]?.body))).toEqual({
      name: 'CineFlow District 7',
      address: '789 Nguyen Van Linh, District 7, HCMC',
    });

    // Edit Theater
    await user.click(screen.getByRole('button', { name: /edit cineflow district 1/i }));
    const editDialog = screen.getByRole('dialog');
    const nameInput = within(editDialog).getByLabelText(/theater name/i);
    await user.clear(nameInput);
    await user.type(nameInput, 'CineFlow District 1 Flagship');
    await user.click(within(editDialog).getByRole('button', { name: /save changes/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText('CineFlow District 1 Flagship')).toBeInTheDocument();

    const putCall = fetchMock.mock.calls.find(
      ([url, init]) => String(url).endsWith('/api/v1/theaters/1') && init?.method === 'PUT'
    );
    expect(putCall).toBeDefined();
    expect(JSON.parse(String(putCall![1]?.body))).toEqual({
      name: 'CineFlow District 1 Flagship',
      address: '123 Le Loi, District 1, HCMC',
    });

    // Delete Theater with cascade warning
    await user.click(screen.getByRole('button', { name: /delete cineflow thu duc/i }));
    const deleteDialog = screen.getByRole('dialog');
    expect(
      within(deleteDialog).getByText(/screen rooms, seats, showtimes, and showtime seats/i)
    ).toBeInTheDocument();
    await user.click(within(deleteDialog).getByRole('button', { name: /delete theater/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.queryByText('CineFlow Thu Duc')).not.toBeInTheDocument();
  });

  it('expands a Theater to load Screen Rooms, adds a Screen Room, and shows inline 409 duplicate error', async () => {
    const user = userEvent.setup();
    const newRoom: ScreenRoomResponse = {
      id: 103,
      theaterId: 1,
      name: 'Screen 3',
      totalSeats: 50,
    };

    fetchMock.mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = init?.method ?? 'GET';
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/theaters') && method === 'GET') {
        return jsonResponse(INITIAL_THEATERS);
      }
      if (url.endsWith('/api/v1/theaters/1/rooms') && method === 'GET') {
        return jsonResponse(DISTRICT_1_ROOMS);
      }
      if (url.endsWith('/api/v1/theaters/1/rooms') && method === 'POST') {
        const body = JSON.parse(String(init?.body)) as { name: string };
        if (body.name === 'Room 1') {
          return jsonResponse(
            {
              status: 409,
              error: 'Conflict',
              message: 'Screen room "Room 1" already exists in this theater.',
              path: '/api/v1/theaters/1/rooms',
              timestamp: '2026-12-20T10:00:00Z',
            },
            409
          );
        }
        return jsonResponse(newRoom, 201);
      }
      return jsonResponse({}, 404);
    });

    renderTheatersTab();
    expect(await screen.findByText('CineFlow District 1')).toBeInTheDocument();

    // Expand Theater to fetch Screen Rooms
    await user.click(screen.getByRole('button', { name: /show screen rooms for cineflow district 1/i }));
    expect(await screen.findByText('Room 1')).toBeInTheDocument();
    expect(screen.getByText('Room 2')).toBeInTheDocument();
    expect(screen.getAllByText(/50 seats · A1–E10/i)).toHaveLength(2);

    // Open Add Screen Room modal
    await user.click(screen.getByRole('button', { name: /add screen room to cineflow district 1/i }));
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/50 seats \(A1–E10\) are generated automatically/i)).toBeInTheDocument();

    // Submit duplicate room name -> 409 inline error, modal stays open
    const roomInput = within(dialog).getByLabelText(/screen room name/i);
    await user.type(roomInput, 'Room 1');
    await user.click(within(dialog).getByRole('button', { name: /create screen room/i }));

    expect(
      await within(dialog).findByText('Screen room "Room 1" already exists in this theater.')
    ).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBeInTheDocument();

    // Change name and succeed -> 201 Created
    await user.clear(roomInput);
    await user.type(roomInput, 'Screen 3');
    await user.click(within(dialog).getByRole('button', { name: /create screen room/i }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText('Screen 3')).toBeInTheDocument();
    expect(screen.getByText(/screen room created/i)).toBeInTheDocument();
  });

  it('shows error banner without empty state on initial Theater load failure and recovers on Retry', async () => {
    const user = userEvent.setup();
    let attempts = 0;

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.endsWith('/api/v1/auth/me')) {
        return jsonResponse({ ...ADMIN_USER, createdAt: '2026-12-01T00:00:00Z' });
      }
      if (url.endsWith('/api/v1/theaters')) {
        attempts += 1;
        if (attempts === 1) {
          return jsonResponse(
            {
              status: 500,
              error: 'Internal Server Error',
              message: 'Failed to load theaters',
              path: '/api/v1/theaters',
              timestamp: '2026-12-20T10:00:00Z',
            },
            500
          );
        }
        return jsonResponse(INITIAL_THEATERS);
      }
      return jsonResponse([], 200);
    });

    renderTheatersTab();

    expect(await screen.findByText('Failed to load theaters')).toBeInTheDocument();
    expect(screen.queryByText('No Theaters yet')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('CineFlow District 1')).toBeInTheDocument();
  });
});
