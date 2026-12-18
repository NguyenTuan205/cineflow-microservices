import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider, useToast } from './Toast';

function ToastTrigger() {
  const { showToast } = useToast();
  return (
    <div>
      <button
        type="button"
        onClick={() => showToast({ variant: 'success', title: 'Booking confirmed', message: 'Your digital ticket is ready.' })}
      >
        Show Success
      </button>
      <button
        type="button"
        onClick={() => showToast({ variant: 'warning', title: 'Rate limit reached', message: 'Please wait before retrying.' })}
      >
        Show Warning
      </button>
      <button
        type="button"
        onClick={() => showToast({ variant: 'error', title: 'Seat conflict', message: 'Seat A1 is already held.' })}
      >
        Show Error
      </button>
      <button
        type="button"
        onClick={() => showToast({ variant: 'info', title: 'Seats refreshed' })}
      >
        Show Info
      </button>
    </div>
  );
}

describe('Toast', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('stacks notifications and allows manual dismissal', async () => {
    const user = userEvent.setup();
    render(
      <ToastProvider>
        <ToastTrigger />
      </ToastProvider>
    );

    await user.click(screen.getByRole('button', { name: 'Show Success' }));
    await user.click(screen.getByRole('button', { name: 'Show Error' }));

    expect(screen.getByText('Booking confirmed')).toBeInTheDocument();
    expect(screen.getByText('Your digital ticket is ready.')).toBeInTheDocument();
    expect(screen.getByText('Seat conflict')).toBeInTheDocument();

    const dismissButtons = screen.getAllByRole('button', { name: 'Dismiss notification' });
    expect(dismissButtons).toHaveLength(2);

    await user.click(dismissButtons[0]);
    expect(screen.queryByText('Booking confirmed')).not.toBeInTheDocument();
    expect(screen.getByText('Seat conflict')).toBeInTheDocument();
  });

  it('auto-dismisses a toast after its duration elapses', () => {
    vi.useFakeTimers();

    render(
      <ToastProvider defaultDurationMs={3000}>
        <ToastTrigger />
      </ToastProvider>
    );

    act(() => {
      screen.getByRole('button', { name: 'Show Info' }).click();
    });
    expect(screen.getByText('Seats refreshed')).toBeInTheDocument();

    act(() => {
      vi.advanceTimersByTime(3000);
    });
    expect(screen.queryByText('Seats refreshed')).not.toBeInTheDocument();
  });
});
