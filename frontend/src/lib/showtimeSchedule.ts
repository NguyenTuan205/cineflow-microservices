import type { ShowtimeResponse } from './types';

const LOCAL_DATETIME_PATTERN = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?$/;

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

export function formatTimezoneOffset(offsetMinutesEast: number): string {
  const sign = offsetMinutesEast >= 0 ? '+' : '-';
  const absMinutes = Math.abs(offsetMinutesEast);
  const hours = Math.floor(absMinutes / 60);
  const minutes = absMinutes % 60;
  return `${sign}${pad2(hours)}:${pad2(minutes)}`;
}

/**
 * Converts a `<input type="datetime-local">` value (`YYYY-MM-DDTHH:mm`) into an
 * ISO-8601 OffsetDateTime string using the browser's local timezone offset.
 */
export function toOffsetDateTime(localDateTimeValue: string): string | null {
  const trimmed = localDateTimeValue.trim();
  const match = LOCAL_DATETIME_PATTERN.exec(trimmed);
  if (!match) {
    return null;
  }

  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  const second = match[6] ? Number(match[6]) : 0;

  const date = new Date(year, month - 1, day, hour, minute, second, 0);
  if (
    Number.isNaN(date.getTime()) ||
    date.getFullYear() !== year ||
    date.getMonth() !== month - 1 ||
    date.getDate() !== day ||
    date.getHours() !== hour ||
    date.getMinutes() !== minute ||
    date.getSeconds() !== second
  ) {
    return null;
  }

  const offset = formatTimezoneOffset(-date.getTimezoneOffset());
  return `${year}-${pad2(month)}-${pad2(day)}T${pad2(hour)}:${pad2(minute)}:${pad2(second)}${offset}`;
}

/**
 * Converts an ISO-8601 OffsetDateTime string into a local `YYYY-MM-DDTHH:mm`
 * string suitable for `<input type="datetime-local">`.
 */
export function fromOffsetDateTimeToLocalInput(isoString: string): string {
  const date = new Date(isoString);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}T${pad2(date.getHours())}:${pad2(date.getMinutes())}`;
}

export interface OverlapCandidate {
  roomId: number;
  startTimeIso: string;
  durationMinutes: number;
  excludeShowtimeId?: number;
}

/**
 * Returns existing Showtimes in the same Screen Room whose `[startTime, endTime)`
 * interval strictly overlaps the candidate's `[startTimeIso, startTimeIso + durationMinutes)`.
 */
export function findOverlappingShowtimes(
  candidate: OverlapCandidate,
  existingShowtimes: ShowtimeResponse[]
): ShowtimeResponse[] {
  const candidateStartMs = new Date(candidate.startTimeIso).getTime();
  if (Number.isNaN(candidateStartMs) || candidate.durationMinutes <= 0) {
    return [];
  }
  const candidateEndMs = candidateStartMs + candidate.durationMinutes * 60_000;

  return existingShowtimes.filter((existing) => {
    if (existing.roomId !== candidate.roomId) {
      return false;
    }
    if (
      candidate.excludeShowtimeId !== undefined &&
      existing.id === candidate.excludeShowtimeId
    ) {
      return false;
    }
    const existingStartMs = new Date(existing.startTime).getTime();
    const existingEndMs = new Date(existing.endTime).getTime();
    if (Number.isNaN(existingStartMs) || Number.isNaN(existingEndMs)) {
      return false;
    }
    return candidateStartMs < existingEndMs && existingStartMs < candidateEndMs;
  });
}
