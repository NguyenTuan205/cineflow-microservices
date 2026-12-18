import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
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

function normalizeSession(accessToken: string, user: UserSummary): AuthSession {
  return {
    accessToken,
    user: {
      id: user.id,
      email: user.email,
      fullName: user.fullName,
      role: user.role,
    },
  };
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
      return normalizeSession(record.accessToken, record.user);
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

  const applySession = useCallback((nextSession: AuthSession | null) => {
    sessionRef.current = nextSession;
    if (nextSession) {
      writeStoredSession(nextSession);
    } else {
      clearStoredSession();
    }
    setSession(nextSession);
  }, []);

  const login = useCallback(
    (nextSession: AuthSession) => {
      applySession(normalizeSession(nextSession.accessToken, nextSession.user));
    },
    [applySession]
  );

  const logout = useCallback(() => {
    applySession(null);
  }, [applySession]);

  useLayoutEffect(() => {
    return configureApiHandlers({
      getAccessToken: () => sessionRef.current?.accessToken ?? null,
      onUnauthorized: () => {
        applySession(null);

        const current = locationRef.current;
        if (current.pathname !== '/login') {
          navigate(buildLoginUrl(current.pathname, current.search), { replace: true });
        }
      },
    });
  }, [applySession, navigate]);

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
        applySession(normalizeSession(initialToken, me));
      })
      .catch(() => {
        // 401 is handled centrally by onUnauthorized; ignore transient network errors on background refresh
      });

    return () => {
      controller.abort();
    };
  }, [applySession]);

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
