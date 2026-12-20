import { useState } from 'react';
import { Film } from 'lucide-react';

export interface MoviePosterProps {
  title: string;
  posterUrl?: string | null;
  genre?: string;
  releaseYear?: string | null;
  size?: 'sm' | 'md' | 'lg';
  decorative?: boolean;
  className?: string;
}

const SIZE_CONFIG = {
  sm: {
    padding: 'p-2.5',
    title: 'line-clamp-3 text-[10px] font-semibold leading-tight text-[var(--text-primary)]',
    icon: 'h-3.5 w-3.5',
    showMeta: false,
  },
  md: {
    padding: 'p-4',
    title: 'line-clamp-3 text-sm font-semibold tracking-tight text-[var(--text-primary)]',
    icon: 'h-4 w-4',
    showMeta: true,
  },
  lg: {
    padding: 'p-5',
    title: 'line-clamp-3 text-lg font-semibold tracking-tight text-[var(--text-primary)]',
    icon: 'h-5 w-5',
    showMeta: true,
  },
} as const;

export function MoviePoster({
  title,
  posterUrl,
  genre,
  releaseYear,
  size = 'md',
  decorative = false,
  className = '',
}: MoviePosterProps) {
  const trimmedUrl = posterUrl?.trim() || '';
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const showImage = trimmedUrl.length > 0 && failedUrl !== trimmedUrl;
  const styles = SIZE_CONFIG[size];

  return (
    <div
      aria-hidden={decorative ? true : undefined}
      className={`relative aspect-[2/3] w-full overflow-hidden bg-[var(--bg-elevated)] ${className}`.trim()}
    >
      {showImage ? (
        <img
          src={trimmedUrl}
          alt={decorative ? '' : `${title} poster`}
          loading="lazy"
          decoding="async"
          onError={() => setFailedUrl(trimmedUrl)}
          className="h-full w-full object-cover"
        />
      ) : (
        <div
          data-testid="movie-poster-fallback"
          aria-hidden="true"
          className={`flex h-full w-full flex-col justify-between ${styles.padding}`}
        >
          <div className="flex items-center justify-between gap-2">
            <span
              className={`h-1 w-6 rounded-full ${
                genre ? 'bg-[var(--accent-primary)]' : 'bg-[var(--border-strong)]'
              }`}
            />
            <Film
              className={`${styles.icon} shrink-0 text-[var(--text-muted)]`}
              strokeWidth={1.75}
            />
          </div>

          <div>
            {genre && styles.showMeta && (
              <p className="mb-1 text-[10px] font-medium uppercase tracking-wider text-[var(--text-muted)]">
                {genre}
              </p>
            )}
            <p className={styles.title}>{title}</p>
            {releaseYear && styles.showMeta && (
              <p className="mt-1 font-mono text-xs text-[var(--text-muted)]">{releaseYear}</p>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
