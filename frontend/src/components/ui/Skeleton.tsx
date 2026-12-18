import type { HTMLAttributes } from 'react';

export type SkeletonVariant = 'text' | 'rect' | 'circle' | 'card';

const VARIANT_CLASSES: Record<SkeletonVariant, string> = {
  text: 'h-4 rounded-md',
  rect: 'rounded-lg',
  circle: 'rounded-full',
  card: 'rounded-xl border border-[var(--border-subtle)]',
};

export interface SkeletonProps extends HTMLAttributes<HTMLDivElement> {
  variant?: SkeletonVariant;
}

export function Skeleton({ variant = 'rect', className = '', ...rest }: SkeletonProps) {
  return (
    <div
      aria-hidden="true"
      className={`animate-pulse bg-[var(--bg-elevated)] ${VARIANT_CLASSES[variant]} ${className}`}
      {...rest}
    />
  );
}
