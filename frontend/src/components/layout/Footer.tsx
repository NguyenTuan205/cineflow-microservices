import { Clapperboard } from 'lucide-react';

export function Footer() {
  return (
    <footer className="border-t border-[var(--border-subtle)] bg-[var(--bg-canvas)]">
      <div className="mx-auto flex max-w-7xl flex-col items-center justify-between gap-2 px-4 py-5 text-xs text-[var(--text-muted)] sm:flex-row sm:px-6">
        <div className="inline-flex items-center gap-2 text-[var(--text-secondary)]">
          <Clapperboard className="h-3.5 w-3.5 text-[var(--accent-primary)]" strokeWidth={1.75} aria-hidden="true" />
          <span className="font-medium text-[var(--text-primary)]">CineFlow</span>
          <span>— Cinema Ticketing</span>
        </div>
        <p>Curated films, real-time Seat selection, and digital tickets.</p>
      </div>
    </footer>
  );
}
