import { useEffect } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ToastProvider, useToast } from './components/ui/Toast';
import { configureApiHandlers } from './lib/api';
import { AuthProvider } from './lib/auth';
import { ThemeProvider } from './lib/theme';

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

export function AppContent() {
  return (
    <Routes>
      <Route path="/" element={<Navigate to="/movies" replace />} />
      <Route
        path="/movies"
        element={
          <main className="mx-auto max-w-7xl px-4 py-12 sm:px-6">
            <h1 className="text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
              CineFlow
            </h1>
            <p className="mt-2 text-sm text-[var(--text-secondary)]">
              Frontend foundation initialized in Dark Mode.
            </p>
          </main>
        }
      />
    </Routes>
  );
}

export default function App() {
  return (
    <ThemeProvider>
      <ToastProvider>
        <ApiToastBridge />
        <BrowserRouter>
          <AuthProvider>
            <AppContent />
          </AuthProvider>
        </BrowserRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}
