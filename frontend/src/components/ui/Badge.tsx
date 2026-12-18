import type { HTMLAttributes } from 'react';
import type { UserRole } from '../../lib/auth';

export type BadgeVariant = 'neutral' | 'accent' | 'success' | 'warning' | 'danger';

export type DomainStatus =
  | 'PENDING'
  | 'CONFIRMED'
  | 'CANCELLED'
  | 'EXPIRED'
  | 'SUCCESS'
  | 'FAILED'
  | 'REFUNDED';

const VARIANT_CLASSES: Record<BadgeVariant, string> = {
  neutral: 'bg-[var(--bg-elevated)] text-[var(--text-secondary)]',
  accent: 'bg-[var(--accent-soft)] text-[var(--accent-primary)]',
  success: 'bg-[var(--status-success-soft)] text-[var(--status-success)]',
  warning: 'bg-[var(--status-warning-soft)] text-[var(--status-warning)]',
  danger: 'bg-[var(--status-danger-soft)] text-[var(--status-danger)]',
};

const DOMAIN_STATUS_VARIANT: Record<DomainStatus, BadgeVariant> = {
  PENDING: 'warning',
  CONFIRMED: 'success',
  SUCCESS: 'success',
  CANCELLED: 'danger',
  FAILED: 'danger',
  EXPIRED: 'neutral',
  REFUNDED: 'neutral',
};

const ROLE_VARIANT: Record<UserRole, BadgeVariant> = {
  CUSTOMER: 'neutral',
  ADMIN: 'accent',
};

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  variant?: BadgeVariant;
}

export function Badge({ variant = 'neutral', className = '', children, ...rest }: BadgeProps) {
  return (
    <span
      className={`inline-flex items-center rounded-full px-2.5 py-0.5 text-xs font-medium tracking-wide ${VARIANT_CLASSES[variant]} ${className}`}
      {...rest}
    >
      {children}
    </span>
  );
}

export interface StatusBadgeProps extends Omit<HTMLAttributes<HTMLSpanElement>, 'children'> {
  status: DomainStatus;
}

export function StatusBadge({ status, ...rest }: StatusBadgeProps) {
  return (
    <Badge variant={DOMAIN_STATUS_VARIANT[status]} {...rest}>
      {status}
    </Badge>
  );
}

export interface RoleBadgeProps extends Omit<HTMLAttributes<HTMLSpanElement>, 'children'> {
  role: UserRole;
}

export function RoleBadge({ role, ...rest }: RoleBadgeProps) {
  return (
    <Badge variant={ROLE_VARIANT[role]} {...rest}>
      {role}
    </Badge>
  );
}
