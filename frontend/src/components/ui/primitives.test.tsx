import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { Badge, StatusBadge } from './Badge';
import { Button } from './Button';
import { Card } from './Card';
import { Input } from './Input';
import { Modal } from './Modal';
import { Skeleton } from './Skeleton';

describe('Core UI primitives', () => {
  it('Button fires onClick when enabled and blocks clicks when disabled or loading', async () => {
    const user = userEvent.setup();
    const onClick = vi.fn();

    const { rerender } = render(<Button onClick={onClick}>Hold Seats</Button>);
    await user.click(screen.getByRole('button', { name: 'Hold Seats' }));
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(
      <Button disabled onClick={onClick}>
        Hold Seats
      </Button>
    );
    expect(screen.getByRole('button', { name: 'Hold Seats' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Hold Seats' }));
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(
      <Button loading onClick={onClick}>
        Hold Seats
      </Button>
    );
    expect(screen.getByRole('button', { name: /Hold Seats/i })).toBeDisabled();
  });

  it('Modal closes on Escape key and backdrop click, and stays open when clicking content', async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();

    render(
      <Modal open onClose={onClose} title="Digital Ticket" description="Show this QR code at entry.">
        <p>Seat A1</p>
      </Modal>
    );

    const dialog = screen.getByRole('dialog', { name: 'Digital Ticket' });
    expect(dialog).toBeInTheDocument();
    expect(document.body.style.overflow).toBe('hidden');

    // Clicking inside dialog content does not close
    await user.click(screen.getByText('Seat A1'));
    expect(onClose).not.toHaveBeenCalled();

    // Pressing Escape closes modal
    await user.keyboard('{Escape}');
    expect(onClose).toHaveBeenCalledTimes(1);

    // Clicking backdrop closes modal
    await user.click(screen.getByTestId('modal-backdrop'));
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it('Input associates label and error message accessibly', () => {
    render(<Input label="Email" error="Please enter a valid email." placeholder="you@cineflow.local" />);

    const input = screen.getByLabelText('Email');
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('alert')).toHaveTextContent('Please enter a valid email.');
  });

  it('Badge, StatusBadge, Card, and Skeleton render semantic domain labels', () => {
    render(
      <Card>
        <Badge variant="accent">Featured</Badge>
        <StatusBadge status="CONFIRMED" />
        <StatusBadge status="PENDING" />
        <StatusBadge status="FAILED" />
        <StatusBadge status="EXPIRED" />
        <StatusBadge status="ADMIN" />
        <Skeleton className="h-4 w-24" />
      </Card>
    );

    expect(screen.getByText('Featured')).toBeInTheDocument();
    expect(screen.getByText('CONFIRMED')).toBeInTheDocument();
    expect(screen.getByText('PENDING')).toBeInTheDocument();
    expect(screen.getByText('FAILED')).toBeInTheDocument();
    expect(screen.getByText('EXPIRED')).toBeInTheDocument();
    expect(screen.getByText('ADMIN')).toBeInTheDocument();
  });
});
