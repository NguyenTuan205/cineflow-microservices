export interface ApiErrorPayload {
  status: number;
  error: string;
  message: string;
  path: string;
  timestamp: string;
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly error: string;
  readonly path: string;
  readonly timestamp: string;
  readonly rateLimitRemaining: number | null;

  constructor(payload: ApiErrorPayload, rateLimitRemaining: number | null = null) {
    super(payload.message);
    this.name = 'ApiClientError';
    this.status = payload.status;
    this.error = payload.error;
    this.path = payload.path;
    this.timestamp = payload.timestamp;
    this.rateLimitRemaining = rateLimitRemaining;
  }
}

export interface ApiHandlers {
  getAccessToken?: () => string | null;
  onUnauthorized?: (error: ApiClientError) => void;
  onRateLimited?: (error: ApiClientError) => void;
}

export interface ApiRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';
  body?: unknown;
  headers?: Record<string, string>;
  idempotencyKey?: string;
  skipAuthRedirect?: boolean;
  signal?: AbortSignal;
}

const DEFAULT_API_BASE_URL = 'http://localhost:8086';

let handlers: ApiHandlers = {};

export function configureApiHandlers(nextHandlers: Partial<ApiHandlers>): () => void {
  const prevEntries: Partial<ApiHandlers> = {};
  const keys = Object.keys(nextHandlers) as Array<keyof ApiHandlers>;

  for (const key of keys) {
    prevEntries[key] = handlers[key] as never;
    handlers[key] = nextHandlers[key] as never;
  }

  return () => {
    for (const key of keys) {
      if (handlers[key] === nextHandlers[key]) {
        if (prevEntries[key] === undefined) {
          delete handlers[key];
        } else {
          handlers[key] = prevEntries[key] as never;
        }
      }
    }
  };
}

export function resetApiHandlers(): void {
  handlers = {};
}

export function getApiBaseUrl(): string {
  const configured = import.meta.env.VITE_API_BASE_URL?.trim();
  return (configured || DEFAULT_API_BASE_URL).replace(/\/+$/, '');
}

export function createIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

function parseRateLimitRemaining(headers: Headers): number | null {
  const raw = headers.get('X-RateLimit-Remaining');
  if (raw === null || raw.trim() === '') {
    return null;
  }
  const parsed = Number(raw);
  return Number.isFinite(parsed) ? parsed : null;
}

function isApiErrorPayload(value: unknown): value is ApiErrorPayload {
  if (!value || typeof value !== 'object') {
    return false;
  }
  const record = value as Record<string, unknown>;
  return (
    typeof record.status === 'number' &&
    typeof record.error === 'string' &&
    typeof record.message === 'string' &&
    typeof record.path === 'string' &&
    typeof record.timestamp === 'string'
  );
}

async function parseErrorResponse(response: Response, path: string): Promise<ApiClientError> {
  const rateLimitRemaining = parseRateLimitRemaining(response.headers);
  const contentType = response.headers.get('Content-Type') ?? '';

  if (contentType.includes('application/json')) {
    try {
      const parsed: unknown = await response.json();
      if (isApiErrorPayload(parsed)) {
        return new ApiClientError(parsed, rateLimitRemaining);
      }
    } catch {
      // Fall through to generic status error below
    }
  }

  return new ApiClientError(
    {
      status: response.status,
      error: response.statusText || 'Request Failed',
      message: response.statusText || `Request failed with status ${response.status}`,
      path,
      timestamp: new Date().toISOString(),
    },
    rateLimitRemaining
  );
}

export interface ApiResponseWithMeta<T> {
  data: T;
  status: number;
  headers: Headers;
}

export async function apiRequestWithMeta<T>(
  path: string,
  options: ApiRequestOptions = {}
): Promise<ApiResponseWithMeta<T>> {
  const {
    method = 'GET',
    body,
    headers: customHeaders,
    idempotencyKey,
    skipAuthRedirect = false,
    signal,
  } = options;

  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  const url = `${getApiBaseUrl()}${normalizedPath}`;

  const headers = new Headers(customHeaders);
  const token = handlers.getAccessToken?.();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  if (idempotencyKey) {
    headers.set('Idempotency-Key', idempotencyKey);
  }

  let serializedBody: string | undefined;
  if (body !== undefined) {
    if (!headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json');
    }
    serializedBody = JSON.stringify(body);
  }

  let response: Response;
  try {
    response = await fetch(url, {
      method,
      headers,
      body: serializedBody,
      signal,
    });
  } catch (err) {
    const message =
      err instanceof Error && err.message
        ? `Network error: ${err.message}`
        : 'Unable to reach CineFlow API. Please check your connection.';
    throw new ApiClientError({
      status: 0,
      error: 'Network Error',
      message,
      path: normalizedPath,
      timestamp: new Date().toISOString(),
    });
  }

  if (!response.ok) {
    const apiError = await parseErrorResponse(response, normalizedPath);
    if (apiError.status === 401 && !skipAuthRedirect) {
      handlers.onUnauthorized?.(apiError);
    } else if (apiError.status === 429) {
      handlers.onRateLimited?.(apiError);
    }
    throw apiError;
  }

  if (response.status === 204) {
    return { data: undefined as T, status: response.status, headers: response.headers };
  }

  const text = await response.text();
  if (!text) {
    return { data: undefined as T, status: response.status, headers: response.headers };
  }
  return {
    data: JSON.parse(text) as T,
    status: response.status,
    headers: response.headers,
  };
}

export async function apiRequest<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
  const result = await apiRequestWithMeta<T>(path, options);
  return result.data;
}

export const api = {
  get: <T>(path: string, options?: Omit<ApiRequestOptions, 'method' | 'body'>) =>
    apiRequest<T>(path, { ...options, method: 'GET' }),
  post: <T>(path: string, body?: unknown, options?: Omit<ApiRequestOptions, 'method' | 'body'>) =>
    apiRequest<T>(path, { ...options, method: 'POST', body }),
  postWithMeta: <T>(
    path: string,
    body?: unknown,
    options?: Omit<ApiRequestOptions, 'method' | 'body'>
  ) => apiRequestWithMeta<T>(path, { ...options, method: 'POST', body }),
  put: <T>(path: string, body?: unknown, options?: Omit<ApiRequestOptions, 'method' | 'body'>) =>
    apiRequest<T>(path, { ...options, method: 'PUT', body }),
  delete: <T>(path: string, options?: Omit<ApiRequestOptions, 'method' | 'body'>) =>
    apiRequest<T>(path, { ...options, method: 'DELETE' }),
};
