import { Suspense, lazy, useEffect } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from './components/layout/AppShell';
import { ProtectedRoute } from './components/layout/ProtectedRoute';
import { Skeleton } from './components/ui/Skeleton';
import { ToastProvider, useToast } from './components/ui/Toast';
import { configureApiHandlers } from './lib/api';
import { AuthProvider } from './lib/auth';
import { ThemeProvider } from './lib/theme';
import { PlaceholderPage } from './pages/PlaceholderPage';

const DesignSystemPage = import.meta.env.DEV
  ? lazy(() => import('./pages/DesignSystemPage'))
  : null;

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

export function AppRoutes() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route path="/" element={<Navigate to="/movies" replace />} />
        <Route
          path="/movies"
          element={
            <PlaceholderPage
              title="Movies"
              phase="Phase B"
              description="Browse movies and pick a Showtime to hold seats."
            />
          }
        />
        <Route
          path="/showtimes/:showtimeId"
          element={
            <PlaceholderPage
              title="Showtime Seat Selection"
              phase="Phase B"
              description="Dynamic Showtime Seat map and 10-minute Seat Hold flow."
            />
          }
        />
        <Route
          path="/login"
          element={
            <PlaceholderPage
              title="Sign In"
              phase="Phase B"
              description="Authenticate as a CUSTOMER or ADMIN User."
            />
          }
        />
        <Route
          path="/register"
          element={
            <PlaceholderPage
              title="Register"
              phase="Phase B"
              description="Create a new CineFlow User."
            />
          }
        />
        <Route
          path="/bookings"
          element={
            <ProtectedRoute>
              <PlaceholderPage
                title="My Bookings"
                phase="Phase B"
                description="View your Booking history, resume PENDING payments, and inspect digital tickets."
              />
            </ProtectedRoute>
          }
        />
        <Route
          path="/bookings/:bookingId/pay"
          element={
            <ProtectedRoute>
              <PlaceholderPage
                title="Booking Checkout"
                phase="Phase B"
                description="Complete Payment before your 10-minute Seat Hold expires."
              />
            </ProtectedRoute>
          }
        />
        <Route
          path="/admin"
          element={
            <ProtectedRoute requiredRole="ADMIN">
              <PlaceholderPage
                title="Admin Console"
                phase="Phase C"
                description="Manage movies, theaters, screen rooms, and showtimes."
              />
            </ProtectedRoute>
          }
        />
        {DesignSystemPage && (
          <Route
            path="/design-system"
            element={
              <Suspense fallback={<Skeleton variant="card" className="h-64 w-full" />}>
                <DesignSystemPage />
              </Suspense>
            }
          />
        )}
      </Route>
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
            <AppRoutes />
          </AuthProvider>
        </BrowserRouter>
      </ToastProvider>
    </ThemeProvider>
  );
}
