import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { api, configureApiHandlers } from './api';

export const AUTH_STORAGE_KEY = 'cineflow.auth.session';

export type UserRole = 'CUSTOMER' | 'ADMIN';

export interface UserSummary {
  id: number;
  email: string;
  fullName: string;
  role: UserRole;
}

export interface AuthSession {
  accessToken: string;
  user: UserSummary;
}

interface UserMeResponse extends UserSummary {
  createdAt: string;
}

interface AuthContextValue {
  user: UserSummary | null;
  accessToken: string | null;
  isAuthenticated: boolean;
  login: (session: AuthSession) => void;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

export function buildLoginUrl(pathname: string, search: string): string {
  const target = `${pathname}${search}`;
  return `/login?returnUrl=${encodeURIComponent(target)}`;
}

function isValidRole(value: unknown): value is UserRole {
  return value === 'CUSTOMER' || value === 'ADMIN';
}

function isValidUserSummary(value: unknown): value is UserSummary {
  if (!value || typeof value !== 'object') {
    return false;
  }
  const record = value as Record<string, unknown>;
  return (
    typeof record.id === 'number' &&
    typeof record.email === 'string' &&
    typeof record.fullName === 'string' &&
    isValidRole(record.role)
  );
}

function readStoredSession(): AuthSession | null {
  try {
    const raw = sessionStorage.getItem(AUTH_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    const parsed: unknown = JSON.parse(raw);
    if (
      parsed &&
      typeof parsed === 'object' &&
      typeof (parsed as Record<string, unknown>).accessToken === 'string' &&
      (parsed as Record<string, unknown>).accessToken !== '' &&
      isValidUserSummary((parsed as Record<string, unknown>).user)
    ) {
      const record = parsed as { accessToken: string; user: UserSummary };
      return {
        accessToken: record.accessToken,
        user: {
          id: record.user.id,
          email: record.user.email,
          fullName: record.user.fullName,
          role: record.user.role,
        },
      };
    }
    sessionStorage.removeItem(AUTH_STORAGE_KEY);
    return null;
  } catch {
    try {
      sessionStorage.removeItem(AUTH_STORAGE_KEY);
    } catch {
      // Ignore storage errors
    }
    return null;
  }
}

function writeStoredSession(session: AuthSession): void {
  sessionStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(session));
}

function clearStoredSession(): void {
  sessionStorage.removeItem(AUTH_STORAGE_KEY);
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(() => readStoredSession());
  const sessionRef = useRef<AuthSession | null>(session);
  sessionRef.current = session;

  const navigate = useNavigate();
  const location = useLocation();
  const locationRef = useRef(location);
  locationRef.current = location;

  const login = useCallback((nextSession: AuthSession) => {
    const normalized: AuthSession = {
      accessToken: nextSession.accessToken,
      user: {
        id: nextSession.user.id,
        email: nextSession.user.email,
        fullName: nextSession.user.fullName,
        role: nextSession.user.role,
      },
    };
    sessionRef.current = normalized;
    writeStoredSession(normalized);
    setSession(normalized);
  }, []);

  const logout = useCallback(() => {
    sessionRef.current = null;
    clearStoredSession();
    setSession(null);
  }, []);

  useEffect(() => {
    return configureApiHandlers({
      getAccessToken: () => sessionRef.current?.accessToken ?? null,
      onUnauthorized: () => {
        sessionRef.current = null;
        clearStoredSession();
        setSession(null);

        const current = locationRef.current;
        if (current.pathname !== '/login') {
          navigate(buildLoginUrl(current.pathname, current.search), { replace: true });
        }
      },
    });
  }, [navigate]);

  useEffect(() => {
    const initialToken = sessionRef.current?.accessToken;
    if (!initialToken) {
      return;
    }

    const controller = new AbortController();

    api
      .get<UserMeResponse>('/api/v1/auth/me', { signal: controller.signal })
      .then((me) => {
        if (controller.signal.aborted || sessionRef.current?.accessToken !== initialToken) {
          return;
        }
        const refreshed: AuthSession = {
          accessToken: initialToken,
          user: {
            id: me.id,
            email: me.email,
            fullName: me.fullName,
            role: me.role,
          },
        };
        sessionRef.current = refreshed;
        writeStoredSession(refreshed);
        setSession(refreshed);
      })
      .catch(() => {
        // 401 is handled centrally by onUnauthorized; ignore transient network errors on background refresh
      });

    return () => {
      controller.abort();
    };
  }, []);

  return (
    <AuthContext.Provider
      value={{
        user: session?.user ?? null,
        accessToken: session?.accessToken ?? null,
        isAuthenticated: session !== null,
        login,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return ctx;
}
