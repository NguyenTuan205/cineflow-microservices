function toValidDate(input: string | Date): Date | null {
  const date = input instanceof Date ? input : new Date(input);
  return Number.isNaN(date.getTime()) ? null : date;
}

export function formatVnd(amount: number): string {
  if (!Number.isFinite(amount)) {
    return '0 VND';
  }
  const rounded = Math.round(amount);
  const normalized = rounded === 0 ? 0 : rounded;
  return `${new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 }).format(normalized)} VND`;
}

export function formatDateLabel(input: string | Date, timeZone?: string): string {
  const date = toValidDate(input);
  if (!date) {
    return '—';
  }
  return new Intl.DateTimeFormat('en-US', {
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    ...(timeZone ? { timeZone } : {}),
  }).format(date);
}

export function formatTime(input: string | Date, timeZone?: string): string {
  const date = toValidDate(input);
  if (!date) {
    return '—';
  }
  return new Intl.DateTimeFormat('en-US', {
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
    ...(timeZone ? { timeZone } : {}),
  }).format(date);
}

export function formatDateTime(input: string | Date, timeZone?: string): string {
  const date = toValidDate(input);
  if (!date) {
    return '—';
  }
  return `${formatDateLabel(date, timeZone)} · ${formatTime(date, timeZone)}`;
}

export function formatCalendarDateKey(input: string | Date, timeZone?: string): string {
  const date = toValidDate(input);
  if (!date) {
    return '';
  }
  const parts = new Intl.DateTimeFormat('en-US', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    ...(timeZone ? { timeZone } : {}),
  }).formatToParts(date);

  const year = parts.find((p) => p.type === 'year')?.value ?? '';
  const month = parts.find((p) => p.type === 'month')?.value ?? '';
  const day = parts.find((p) => p.type === 'day')?.value ?? '';
  return year && month && day ? `${year}-${month}-${day}` : '';
}
