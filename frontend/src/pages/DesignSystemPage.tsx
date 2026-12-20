import { useMemo, useState } from 'react';
import { Ticket } from 'lucide-react';
import { Badge, RoleBadge, StatusBadge } from '../components/ui/Badge';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { CountdownTimer } from '../components/ui/CountdownTimer';
import { Input } from '../components/ui/Input';
import { Modal } from '../components/ui/Modal';
import { Skeleton } from '../components/ui/Skeleton';
import { useToast } from '../components/ui/Toast';

export default function DesignSystemPage() {
  const { showToast } = useToast();
  const [modalOpen, setModalOpen] = useState(false);

  const timers = useMemo(() => {
    const now = Date.now();
    return {
      normal: new Date(now + 10 * 60 * 1000).toISOString(),
      warning: new Date(now + 90 * 1000).toISOString(),
      expired: new Date(now - 5 * 1000).toISOString(),
    };
  }, []);

  return (
    <div className="space-y-8">
      <div>
        <Badge variant="accent">DEV ONLY</Badge>
        <h1 className="mt-2 text-2xl font-semibold tracking-tight text-[var(--text-primary)]">
          Design System
        </h1>
        <p className="mt-1 text-sm text-[var(--text-secondary)]">
          Interactive showcase of CineFlow UI primitives in Dark &amp; Light Mode.
        </p>
      </div>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Buttons</h2>
        <div className="flex flex-wrap items-center gap-3">
          <Button variant="primary" leftIcon={<Ticket className="h-4 w-4" strokeWidth={1.75} />}>
            Hold Seats (10:00)
          </Button>
          <Button variant="secondary">Refresh Seats</Button>
          <Button variant="ghost">Cancel</Button>
          <Button variant="destructive">Cancel Booking</Button>
          <Button variant="primary" disabled>
            Disabled
          </Button>
          <Button variant="primary" loading>
            Processing
          </Button>
        </div>
      </Card>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Badges</h2>
        <div className="flex flex-wrap items-center gap-2.5">
          <StatusBadge status="PENDING" />
          <StatusBadge status="CONFIRMED" />
          <StatusBadge status="CANCELLED" />
          <StatusBadge status="EXPIRED" />
          <StatusBadge status="SUCCESS" />
          <StatusBadge status="FAILED" />
          <StatusBadge status="REFUNDED" />
          <RoleBadge role="CUSTOMER" />
          <RoleBadge role="ADMIN" />
        </div>
      </Card>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Inputs</h2>
        <div className="grid gap-4 sm:grid-cols-2">
          <Input
            label="Email"
            type="email"
            placeholder="customer@cineflow.local"
            helperText="Use your registered User email."
          />
          <Input
            label="Password"
            type="password"
            defaultValue="short"
            error="Password must be at least 8 characters."
          />
        </div>
      </Card>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Toasts & Modal</h2>
        <div className="flex flex-wrap items-center gap-3">
          <Button
            variant="secondary"
            onClick={() =>
              showToast({
                variant: 'success',
                title: 'Booking confirmed',
                message: 'Your digital ticket is ready in My Bookings.',
              })
            }
          >
            Success Toast
          </Button>
          <Button
            variant="secondary"
            onClick={() =>
              showToast({
                variant: 'warning',
                title: 'Too many requests',
                message: 'Rate limit exceeded. (Remaining quota: 0)',
              })
            }
          >
            Warning Toast
          </Button>
          <Button
            variant="secondary"
            onClick={() =>
              showToast({
                variant: 'error',
                title: 'Seat conflict',
                message: 'Seat B8 is already held by another customer.',
              })
            }
          >
            Error Toast
          </Button>
          <Button
            variant="secondary"
            onClick={() =>
              showToast({
                variant: 'info',
                title: 'Seats refreshed',
                message: 'Showtime seat map updated just now.',
              })
            }
          >
            Info Toast
          </Button>
          <Button variant="primary" onClick={() => setModalOpen(true)}>
            Open Modal
          </Button>
        </div>

        <Modal
          open={modalOpen}
          onClose={() => setModalOpen(false)}
          title="Cancel Booking"
          description="Releasing your Seat Hold makes the selected seats available to other customers."
          footer={
            <>
              <Button variant="ghost" onClick={() => setModalOpen(false)}>
                Keep Hold
              </Button>
              <Button variant="destructive" onClick={() => setModalOpen(false)}>
                Cancel Booking
              </Button>
            </>
          }
        >
          <p className="text-[var(--text-secondary)]">
            Seats <span className="font-mono text-[var(--text-primary)]">A1, A2</span> will be
            released immediately.
          </p>
        </Modal>
      </Card>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Countdown Timer</h2>
        <div className="flex flex-wrap items-center gap-3">
          <CountdownTimer expiresAt={timers.normal} label="Hold" />
          <CountdownTimer expiresAt={timers.warning} label="Expiring" />
          <CountdownTimer expiresAt={timers.expired} label="Expired" />
        </div>
      </Card>

      <Card padding="lg" className="space-y-4">
        <h2 className="text-lg font-semibold text-[var(--text-primary)]">Skeletons</h2>
        <div className="grid gap-4 sm:grid-cols-3">
          <Skeleton variant="card" className="h-36 w-full" />
          <div className="space-y-3 sm:col-span-2">
            <Skeleton variant="text" className="w-1/2" />
            <Skeleton variant="text" className="w-full" />
            <Skeleton variant="text" className="w-3/4" />
            <div className="flex items-center gap-3 pt-2">
              <Skeleton variant="circle" className="h-10 w-10" />
              <Skeleton variant="rect" className="h-10 w-32" />
            </div>
          </div>
        </div>
      </Card>
    </div>
  );
}
