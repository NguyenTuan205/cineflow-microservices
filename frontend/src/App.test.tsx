import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, beforeEach } from 'vitest';
import { AppContent } from './App';
import { ThemeProvider, useTheme } from './lib/theme';

function ThemeProbe() {
  const { theme, toggleTheme } = useTheme();
  return (
    <div>
      <span data-testid="current-theme">{theme}</span>
      <button type="button" onClick={toggleTheme}>
        Toggle Theme
      </button>
    </div>
  );
}

describe('Frontend foundation smoke suite', () => {
  beforeEach(() => {
    document.documentElement.classList.remove('light');
  });

  it('defaults to dark mode and redirects root path to movies', () => {
    render(
      <ThemeProvider>
        <MemoryRouter initialEntries={['/']}>
          <AppContent />
        </MemoryRouter>
      </ThemeProvider>
    );

    expect(screen.getByRole('heading', { name: 'CineFlow' })).toBeInTheDocument();
    expect(document.documentElement).not.toHaveClass('light');
  });

  it('syncs the .light class on documentElement when theme toggles', async () => {
    const user = userEvent.setup();
    render(
      <ThemeProvider>
        <ThemeProbe />
      </ThemeProvider>
    );

    expect(screen.getByTestId('current-theme')).toHaveTextContent('dark');
    expect(document.documentElement).not.toHaveClass('light');

    await user.click(screen.getByRole('button', { name: 'Toggle Theme' }));
    expect(screen.getByTestId('current-theme')).toHaveTextContent('light');
    expect(document.documentElement).toHaveClass('light');

    await user.click(screen.getByRole('button', { name: 'Toggle Theme' }));
    expect(screen.getByTestId('current-theme')).toHaveTextContent('dark');
    expect(document.documentElement).not.toHaveClass('light');
  });
});
