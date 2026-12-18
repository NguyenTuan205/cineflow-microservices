import { useId, type InputHTMLAttributes } from 'react';

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  label?: string;
  helperText?: string;
  error?: string;
}

export function Input({
  id,
  label,
  helperText,
  error,
  className = '',
  ...rest
}: InputProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const descriptionId = error || helperText ? `${inputId}-description` : undefined;
  const hasError = Boolean(error);

  return (
    <div className="flex flex-col gap-1.5">
      {label && (
        <label htmlFor={inputId} className="text-sm font-medium text-[var(--text-primary)]">
          {label}
        </label>
      )}
      <input
        id={inputId}
        aria-invalid={hasError}
        aria-describedby={descriptionId}
        className={`min-h-11 w-full rounded-lg border bg-[var(--bg-elevated)] px-3.5 text-sm text-[var(--text-primary)] placeholder:text-[var(--text-muted)] transition-colors focus-visible:outline-none focus-visible:ring-2 disabled:cursor-not-allowed disabled:opacity-45 sm:min-h-10 ${
          hasError
            ? 'border-[var(--status-danger)] focus-visible:ring-[var(--status-danger)]'
            : 'border-[var(--border-subtle)] focus-visible:border-[var(--border-strong)] focus-visible:ring-[var(--accent-primary)]'
        } ${className}`}
        {...rest}
      />
      {error ? (
        <p id={descriptionId} role="alert" className="text-xs text-[var(--status-danger)]">
          {error}
        </p>
      ) : helperText ? (
        <p id={descriptionId} className="text-xs text-[var(--text-muted)]">
          {helperText}
        </p>
      ) : null}
    </div>
  );
}
