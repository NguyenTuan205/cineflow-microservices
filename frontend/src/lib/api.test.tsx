import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiToastBridge } from '../App';
import { ToastProvider } from '../components/ui/Toast';
import {
  ApiClientError,
  api,
  apiRequest,
  apiRequestWithMeta,
  configureApiHandlers,
  createIdempotencyKey,
  resetApiHandlers,
} from './api';

function jsonResponse(
  body: unknown,
  init: { status?: number; statusText?: string; headers?: Record<string, string> } = {}
): Response {
  const { status = 200, statusText = 'OK', headers = {} } = init;
  return new Response(JSON.stringify(body), {
    status,
    statusText,
    headers: { 'Content-Type': 'application/json', ...headers },
  });
}

describe('api client', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock);
    resetApiHandlers();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    resetApiHandlers();
  });

  it('attaches Bearer token, JSON headers, and Idempotency-Key when provided', async () => {
    configureApiHandlers({ getAccessToken: () => 'jwt-token-123' });
    fetchMock.mockResolvedValueOnce(jsonResponse({ id: 10 }));

    const key = createIdempotencyKey();
    expect(key).toMatch(/^[0-9a-f-]{36}$/i);

    const data = await apiRequest<{ id: number }>('/api/v1/payments', {
      method: 'POST',
      body: { bookingId: 42 },
      idempotencyKey: key,
    });

    expect(data).toEqual({ id: 10 });
    expect(fetchMock).toHaveBeenCalledTimes(1);

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('http://localhost:8086/api/v1/payments');
    const headers = new Headers(init?.headers);
    expect(headers.get('Authorization')).toBe('Bearer jwt-token-123');
    expect(headers.get('Content-Type')).toBe('application/json');
    expect(headers.get('Idempotency-Key')).toBe(key);
    expect(init?.body).toBe(JSON.stringify({ bookingId: 42 }));
  });

  it('handles 204 No Content without attempting to parse JSON', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));

    const result = await apiRequest<void>('/api/v1/bookings/1', { method: 'DELETE' });
    expect(result).toBeUndefined();
  });

  it('parses backend ApiError fields and X-RateLimit-Remaining on error responses', async () => {
    const apiError = {
      status: 409,
      error: 'Conflict',
      message: 'Seat A1 is already held by another customer.',
      path: '/api/v1/bookings',
      timestamp: '2026-12-18T09:00:00Z',
    };
    fetchMock.mockResolvedValueOnce(
      jsonResponse(apiError, {
        status: 409,
        statusText: 'Conflict',
        headers: { 'X-RateLimit-Remaining': '4' },
      })
    );

    const onUnauthorized = vi.fn();
    const onRateLimited = vi.fn();
    configureApiHandlers({ onUnauthorized, onRateLimited });

    await expect(apiRequest('/api/v1/bookings', { method: 'POST' })).rejects.toMatchObject({
      name: 'ApiClientError',
      status: 409,
      error: 'Conflict',
      message: 'Seat A1 is already held by another customer.',
      path: '/api/v1/bookings',
      timestamp: '2026-12-18T09:00:00Z',
      rateLimitRemaining: 4,
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(onRateLimited).not.toHaveBeenCalled();
  });

  it('falls back gracefully on non-JSON errors and network failures', async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('Bad Gateway', { status: 502, statusText: 'Bad Gateway' })
    );

    await expect(apiRequest('/api/v1/movies')).rejects.toMatchObject({
      name: 'ApiClientError',
      status: 502,
      error: 'Bad Gateway',
      path: '/api/v1/movies',
      rateLimitRemaining: null,
    });

    fetchMock.mockRejectedValueOnce(new TypeError('Failed to fetch'));

    await expect(apiRequest('/api/v1/movies')).rejects.toMatchObject({
      name: 'ApiClientError',
      status: 0,
      error: 'Network Error',
      path: '/api/v1/movies',
    });
  });

  it('triggers onUnauthorized on 401 unless skipAuthRedirect is true', async () => {
    const onUnauthorized = vi.fn();
    configureApiHandlers({ onUnauthorized });

    const unauthorizedBody = {
      status: 401,
      error: 'Unauthorized',
      message: 'Invalid or expired JWT token.',
      path: '/api/v1/bookings',
      timestamp: '2026-12-18T09:00:00Z',
    };

    fetchMock.mockResolvedValueOnce(jsonResponse(unauthorizedBody, { status: 401 }));
    await expect(apiRequest('/api/v1/bookings')).rejects.toBeInstanceOf(ApiClientError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);

    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        { ...unauthorizedBody, message: 'Invalid email or password', path: '/api/v1/auth/login' },
        { status: 401 }
      )
    );
    await expect(
      apiRequest('/api/v1/auth/login', {
        method: 'POST',
        body: { email: 'user@example.com', password: 'wrong' },
        skipAuthRedirect: true,
      })
    ).rejects.toMatchObject({ status: 401, message: 'Invalid email or password' });
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('rejects 403 Forbidden with ApiClientError without triggering redirect handlers', async () => {
    const onUnauthorized = vi.fn();
    configureApiHandlers({ onUnauthorized });

    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 403,
          error: 'Forbidden',
          message: 'Admin role is required.',
          path: '/api/v1/movies',
          timestamp: '2026-12-18T09:00:00Z',
        },
        { status: 403 }
      )
    );

    await expect(apiRequest('/api/v1/movies', { method: 'POST' })).rejects.toMatchObject({
      status: 403,
      message: 'Admin role is required.',
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
  });

  it('shows a global warning toast on 429 both with and without X-RateLimit-Remaining while still rejecting', async () => {
    render(
      <ToastProvider>
        <ApiToastBridge />
      </ToastProvider>
    );

    const rateLimitBody = {
      status: 429,
      error: 'Too Many Requests',
      message: 'Rate limit exceeded. Please try again later.',
      path: '/api/v1/bookings',
      timestamp: '2026-12-18T09:00:00Z',
    };

    fetchMock.mockResolvedValueOnce(
      jsonResponse(rateLimitBody, {
        status: 429,
        headers: { 'X-RateLimit-Remaining': '0' },
      })
    );

    await act(async () => {
      await expect(apiRequest('/api/v1/bookings', { method: 'POST' })).rejects.toMatchObject({
        status: 429,
        rateLimitRemaining: 0,
      });
    });

    expect(screen.getByText('Too many requests')).toBeInTheDocument();
    expect(
      screen.getByText('Rate limit exceeded. Please try again later. (Remaining quota: 0)')
    ).toBeInTheDocument();

    // Without X-RateLimit-Remaining header (e.g., fail-open or non-header 429)
    fetchMock.mockResolvedValueOnce(jsonResponse(rateLimitBody, { status: 429 }));

    await act(async () => {
      await expect(apiRequest('/api/v1/bookings', { method: 'POST' })).rejects.toMatchObject({
        status: 429,
        rateLimitRemaining: null,
      });
    });

    expect(
      screen.getByText('Rate limit exceeded. Please try again later.')
    ).toBeInTheDocument();

    // Empty/whitespace X-RateLimit-Remaining header must be treated as null, not 0
    fetchMock.mockResolvedValueOnce(
      jsonResponse(rateLimitBody, {
        status: 429,
        headers: { 'X-RateLimit-Remaining': '   ' },
      })
    );

    await act(async () => {
      await expect(apiRequest('/api/v1/bookings', { method: 'POST' })).rejects.toMatchObject({
        status: 429,
        rateLimitRemaining: null,
      });
    });
  });

  it('preserves other providers handlers when one configureApiHandlers cleanup runs', async () => {
    const onRateLimited = vi.fn();
    const onUnauthorized = vi.fn();

    const cleanupToast = configureApiHandlers({ onRateLimited });
    const cleanupAuth = configureApiHandlers({ onUnauthorized });

    // Cleaning up the earlier registration must not wipe out the later auth handler
    cleanupToast();

    fetchMock.mockResolvedValueOnce(
      jsonResponse(
        {
          status: 401,
          error: 'Unauthorized',
          message: 'Expired',
          path: '/api/v1/bookings',
          timestamp: '2026-12-18T09:00:00Z',
        },
        { status: 401 }
      )
    );

    await expect(apiRequest('/api/v1/bookings')).rejects.toBeInstanceOf(ApiClientError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);

    cleanupAuth();
  });

  it('apiRequestWithMeta returns parsed data alongside HTTP status and headers', async () => {
    configureApiHandlers({ getAccessToken: () => 'jwt-token-meta' });
    fetchMock.mockResolvedValueOnce(
      jsonResponse({ paymentId: 'p-1', status: 'SUCCESS' }, { status: 201, headers: { 'X-Custom': 'yes' } })
    );

    const created = await apiRequestWithMeta<{ paymentId: string; status: string }>(
      '/api/v1/payments',
      { method: 'POST', body: { bookingId: 'b-1' }, idempotencyKey: 'key-1' }
    );

    expect(created.status).toBe(201);
    expect(created.data).toEqual({ paymentId: 'p-1', status: 'SUCCESS' });
    expect(created.headers.get('X-Custom')).toBe('yes');

    fetchMock.mockResolvedValueOnce(
      jsonResponse({ paymentId: 'p-1', status: 'SUCCESS' }, { status: 200 })
    );

    const replayed = await api.postWithMeta<{ paymentId: string; status: string }>(
      '/api/v1/payments',
      { bookingId: 'b-1' },
      { idempotencyKey: 'key-1' }
    );

    expect(replayed.status).toBe(200);
    expect(replayed.data).toEqual({ paymentId: 'p-1', status: 'SUCCESS' });
  });
});
