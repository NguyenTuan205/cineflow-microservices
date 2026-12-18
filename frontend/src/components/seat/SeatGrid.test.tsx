import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { buildSeatMatrix } from '../../lib/seatMatrix';
import type { ShowtimeSeatResponse } from '../../lib/types';
import { ToastProvider } from '../ui/Toast';
import { SeatGrid } from './SeatGrid';
import { SeatLegend } from './SeatLegend';

const SAMPLE_SEATS: ShowtimeSeatResponse[] = [
  { id: 1, seatId: 11, seatCode: 'A1', status: 'AVAILABLE', lockExpiresAt: null },
  { id: 2, seatId: 12, seatCode: 'A2', status: 'LOCKED', lockExpiresAt: '2099-04-12T19:10:00+07:00' },
  // A3 is missing -> GAP
  { id: 3, seatId: 14, seatCode: 'A4', status: 'BOOKED', lockExpiresAt: null },
  { id: 4, seatId: 21, seatCode: 'B1', status: 'AVAILABLE', lockExpiresAt: null },
  { id: 5, seatId: 22, seatCode: 'B2', status: 'AVAILABLE', lockExpiresAt: null, type: 'COUPLE', price: 200000 },
];

describe('SeatGrid and SeatLegend', () => {
  it('renders SCREEN header, left/right row labels, GAP placeholders without buttons, and accessible seat labels', () => {
    const matrix = buildSeatMatrix(SAMPLE_SEATS, 90000);
    render(
      <ToastProvider>
        <SeatGrid matrix={matrix} selectedSeatIds={[11]} onToggleSeat={vi.fn()} />
      </ToastProvider>
    );

    expect(screen.getByText('SCREEN')).toBeInTheDocument();
    // Row A and Row B labels appear on both left and right sides
    expect(screen.getAllByText('A')).toHaveLength(2);
    expect(screen.getAllByText('B')).toHaveLength(2);

    // 5 seats rendered as buttons; GAP cells do not render buttons
    expect(screen.getAllByRole('button')).toHaveLength(5);

    const seatA1 = screen.getByRole('button', {
      name: /row a seat 1, standard, 90,000 vnd, selected/i,
    });
    expect(seatA1).toHaveAttribute('aria-pressed', 'true');
    expect(seatA1).toHaveTextContent('1');

    const seatA2 = screen.getByRole('button', {
      name: /row a seat 2, standard, 90,000 vnd, held/i,
    });
    expect(seatA2).toHaveAttribute('aria-disabled', 'true');
    expect(seatA2).toHaveTextContent('');
    expect(seatA2.querySelector('svg')).toBeInTheDocument();

    const seatA4 = screen.getByRole('button', {
      name: /row a seat 4, standard, 90,000 vnd, booked/i,
    });
    expect(seatA4).toHaveAttribute('aria-disabled', 'true');
    expect(seatA4).toHaveTextContent('');
    expect(seatA4.querySelector('svg')).toBeInTheDocument();

    const seatB2 = screen.getByRole('button', {
      name: /row b seat 2, couple, 200,000 vnd, available/i,
    });
    expect(seatB2).toHaveAttribute('aria-pressed', 'false');
    expect(seatB2).toHaveTextContent('2');
  });

  it('toggles AVAILABLE seats and shows toast when clicking LOCKED or BOOKED seats', async () => {
    const user = userEvent.setup();
    const onToggleSeat = vi.fn();
    const matrix = buildSeatMatrix(SAMPLE_SEATS, 90000);

    render(
      <ToastProvider>
        <SeatGrid matrix={matrix} selectedSeatIds={[]} onToggleSeat={onToggleSeat} />
      </ToastProvider>
    );

    await user.click(screen.getByRole('button', { name: /row a seat 1/i }));
    expect(onToggleSeat).toHaveBeenCalledTimes(1);
    expect(onToggleSeat.mock.calls[0][0].seatId).toBe(11);

    await user.click(screen.getByRole('button', { name: /row a seat 2/i }));
    expect(onToggleSeat).toHaveBeenCalledTimes(1);
    expect(screen.getByText(/seat a2 is currently held/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /row a seat 4/i }));
    expect(onToggleSeat).toHaveBeenCalledTimes(1);
    expect(screen.getByText(/seat a4 is already booked/i)).toBeInTheDocument();
  });

  it('supports arrow-key navigation across seat buttons and blocks interaction when disabled', async () => {
    const user = userEvent.setup();
    const onToggleSeat = vi.fn();
    const matrix = buildSeatMatrix(SAMPLE_SEATS, 90000);

    const { rerender } = render(
      <ToastProvider>
        <SeatGrid matrix={matrix} selectedSeatIds={[]} onToggleSeat={onToggleSeat} />
      </ToastProvider>
    );

    const seatA1 = screen.getByRole('button', { name: /row a seat 1/i });
    const seatA2 = screen.getByRole('button', { name: /row a seat 2/i });
    const seatB1 = screen.getByRole('button', { name: /row b seat 1/i });

    seatA1.focus();
    await user.keyboard('{ArrowRight}');
    expect(seatA2).toHaveFocus();

    await user.keyboard('{ArrowLeft}');
    expect(seatA1).toHaveFocus();

    await user.keyboard('{ArrowDown}');
    expect(seatB1).toHaveFocus();

    await user.keyboard('{ArrowUp}');
    expect(seatA1).toHaveFocus();

    // When disabled (past showtime), clicking AVAILABLE seat does nothing
    rerender(
      <ToastProvider>
        <SeatGrid matrix={matrix} selectedSeatIds={[]} onToggleSeat={onToggleSeat} disabled />
      </ToastProvider>
    );
    await user.click(screen.getByRole('button', { name: /row a seat 1/i }));
    expect(onToggleSeat).not.toHaveBeenCalled();
  });

  it('SeatLegend renders core states and conditionally shows VIP and Couple indicators', () => {
    const { rerender } = render(<SeatLegend hasVip={false} hasCouple={false} />);

    expect(screen.getByText('Available')).toBeInTheDocument();
    expect(screen.getByText('Selected')).toBeInTheDocument();
    expect(screen.getByText('Held')).toBeInTheDocument();
    expect(screen.getByText('Booked')).toBeInTheDocument();
    expect(screen.queryByText('VIP')).not.toBeInTheDocument();
    expect(screen.queryByText('Couple')).not.toBeInTheDocument();

    rerender(<SeatLegend hasVip hasCouple />);
    expect(screen.getByText('VIP')).toBeInTheDocument();
    expect(screen.getByText('Couple')).toBeInTheDocument();
  });
});
