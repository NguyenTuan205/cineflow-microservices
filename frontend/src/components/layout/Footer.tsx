import { ExternalLink } from 'lucide-react';

const DEFAULT_ZIPKIN_URL = 'http://localhost:9411';

export function Footer() {
  const zipkinUrl = import.meta.env.VITE_ZIPKIN_URL?.trim() || DEFAULT_ZIPKIN_URL;

  return (
    <footer className="border-t border-[var(--border-subtle)] bg-[var(--bg-canvas)]">
      <div className="mx-auto flex max-w-7xl flex-col items-center justify-between gap-2 px-4 py-5 text-xs text-[var(--text-muted)] sm:flex-row sm:px-6">
        <p>CineFlow Microservices — Cinema Ticket Booking</p>
        <a
          href={zipkinUrl}
          target="_blank"
          rel="noreferrer"
          className="inline-flex items-center gap-1 text-[var(--text-secondary)] transition-colors hover:text-[var(--text-primary)]"
        >
          <span>Zipkin Tracing</span>
          <ExternalLink className="h-3.5 w-3.5" strokeWidth={1.75} aria-hidden="true" />
        </a>
      </div>
    </footer>
  );
}
