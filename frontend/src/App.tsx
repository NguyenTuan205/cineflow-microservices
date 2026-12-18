import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { ApiToastBridge, ToastProvider } from './components/ui/Toast';
import { ThemeProvider } from './lib/theme';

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
          <AppContent />
        </BrowserRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}
