import {
  CINEMA_HERO_ACCENT_SEATS,
  CINEMA_HERO_COLS,
  CINEMA_HERO_ROWS,
} from './cinemaSceneConfig';

export function CinemaHeroFallback() {
  return (
    <div
      data-testid="cinema-hero-fallback"
      className="flex h-full w-full items-center justify-center p-6"
    >
      <svg
        viewBox="0 0 420 260"
        className="h-auto w-full max-w-md"
        role="img"
        aria-label="Minimal cinema screen and tiered seating layout"
      >
        {/* Curved Screen */}
        <path
          d="M 48 44 Q 210 14 372 44"
          fill="none"
          stroke="var(--border-strong)"
          strokeWidth="3"
          strokeLinecap="round"
        />
        <text
          x="210"
          y="64"
          textAnchor="middle"
          fill="var(--text-muted)"
          fontSize="10"
          fontFamily="var(--font-mono)"
          letterSpacing="4"
        >
          SCREEN
        </text>

        {/* Tiered 5x10 Seat Blocks */}
        {Array.from({ length: CINEMA_HERO_ROWS }, (_, rowIdx) => {
          const y = 92 + rowIdx * 28;
          const rowWidth = 264 + rowIdx * 16;
          const startX = (420 - rowWidth) / 2;
          const gap = rowWidth / CINEMA_HERO_COLS;
          const seatW = Math.max(16, gap - 8);

          return Array.from({ length: CINEMA_HERO_COLS }, (_, colIdx) => {
            const key = `${rowIdx}-${colIdx}`;
            const isAccent = CINEMA_HERO_ACCENT_SEATS.has(key);
            const x = startX + colIdx * gap + (gap - seatW) / 2;
            return (
              <rect
                key={key}
                x={x}
                y={y}
                width={seatW}
                height={18}
                rx={4}
                fill={isAccent ? 'var(--accent-primary)' : 'var(--seat-available-bg)'}
                stroke={isAccent ? 'var(--accent-hover)' : 'var(--seat-available-border)'}
                strokeWidth="1.25"
              />
            );
          });
        })}
      </svg>
    </div>
  );
}
