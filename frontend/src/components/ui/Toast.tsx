import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { AlertTriangle, CheckCircle2, Info, X, XCircle } from 'lucide-react';
import { configureApiHandlers } from '../../lib/api';

export type ToastVariant = 'success' | 'warning' | 'error' | 'info';

export interface ToastInput {
  variant: ToastVariant;
  title: string;
  message?: string;
  durationMs?: number;
}

interface ToastItem extends ToastInput {
  id: string;
}

interface ToastContextValue {
  showToast: (toast: ToastInput) => string;
  dismissToast: (id: string) => void;
}

const ToastContext = createContext<ToastContextValue | undefined>(undefined);

const VARIANT_STYLES: Record<
  ToastVariant,
  { border: string; iconColor: string; Icon: typeof Info }
> = {
  success: {
    border: 'border-[var(--status-success)]',
    iconColor: 'text-[var(--status-success)]',
    Icon: CheckCircle2,
  },
  warning: {
    border: 'border-[var(--status-warning)]',
    iconColor: 'text-[var(--status-warning)]',
    Icon: AlertTriangle,
  },
  error: {
    border: 'border-[var(--status-danger)]',
    iconColor: 'text-[var(--status-danger)]',
    Icon: XCircle,
  },
  info: {
    border: 'border-[var(--accent-primary)]',
    iconColor: 'text-[var(--accent-primary)]',
    Icon: Info,
  },
};

interface ToastProviderProps {
  children: ReactNode;
  defaultDurationMs?: number;
}

export function ToastProvider({ children, defaultDurationMs = 5000 }: ToastProviderProps) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const timersRef = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map());
  const nextIdRef = useRef(0);

  const dismissToast = useCallback((id: string) => {
    const timer = timersRef.current.get(id);
    if (timer) {
      clearTimeout(timer);
      timersRef.current.delete(id);
    }
    setToasts((prev) => prev.filter((item) => item.id !== id));
  }, []);

  const showToast = useCallback(
    (input: ToastInput) => {
      const id = `toast-${++nextIdRef.current}`;
      const duration = input.durationMs ?? defaultDurationMs;

      setToasts((prev) => [...prev, { ...input, id }]);

      if (duration > 0) {
        const timer = setTimeout(() => {
          timersRef.current.delete(id);
          setToasts((prev) => prev.filter((item) => item.id !== id));
        }, duration);
        timersRef.current.set(id, timer);
      }

      return id;
    },
    [defaultDurationMs]
  );

  useEffect(() => {
    const timers = timersRef.current;
    return () => {
      timers.forEach((timer) => clearTimeout(timer));
      timers.clear();
    };
  }, []);

  return (
    <ToastContext.Provider value={{ showToast, dismissToast }}>
      {children}
      <div
        aria-live="polite"
        className="pointer-events-none fixed right-4 bottom-4 z-50 flex w-full max-w-sm flex-col gap-2.5 sm:right-6 sm:bottom-6"
      >
        {toasts.map((toast) => {
          const { border, iconColor, Icon } = VARIANT_STYLES[toast.variant];
          const isAlert = toast.variant === 'error' || toast.variant === 'warning';
          return (
            <div
              key={toast.id}
              role={isAlert ? 'alert' : 'status'}
              className={`pointer-events-auto flex items-start gap-3 rounded-xl border bg-[var(--bg-surface)] px-4 py-3 text-sm text-[var(--text-primary)] shadow-lg ${border}`}
            >
              <Icon
                className={`mt-0.5 h-4 w-4 shrink-0 ${iconColor}`}
                strokeWidth={1.75}
                aria-hidden="true"
              />
              <div className="min-w-0 flex-1">
                <p className="font-medium text-[var(--text-primary)]">{toast.title}</p>
                {toast.message && (
                  <p className="mt-0.5 text-xs text-[var(--text-secondary)]">{toast.message}</p>
                )}
              </div>
              <button
                type="button"
                onClick={() => dismissToast(toast.id)}
                aria-label="Dismiss notification"
                className="shrink-0 rounded-md p-1 text-[var(--text-muted)] transition-colors hover:bg-[var(--bg-elevated)] hover:text-[var(--text-primary)]"
              >
                <X className="h-4 w-4" strokeWidth={1.75} aria-hidden="true" />
              </button>
            </div>
          );
        })}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast(): ToastContextValue {
  const ctx = useContext(ToastContext);
  if (!ctx) {
    throw new Error('useToast must be used within a ToastProvider');
  }
  return ctx;
}

export function ApiToastBridge() {
  const { showToast } = useToast();

  useEffect(() => {
    return configureApiHandlers({
      onRateLimited: (error) => {
        const quotaSuffix =
          error.rateLimitRemaining !== null
            ? ` (Remaining quota: ${error.rateLimitRemaining})`
            : '';
        showToast({
          variant: 'warning',
          title: 'Too many requests',
          message: `${error.message}${quotaSuffix}`,
        });
      },
    });
  }, [showToast]);

  return null;
}
