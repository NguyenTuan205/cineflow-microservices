import { describe, expect, it } from 'vitest';
import type { ShowtimeResponse } from './types';
import {
  findOverlappingShowtimes,
  formatTimezoneOffset,
  fromOffsetDateTimeToLocalInput,
  toOffsetDateTime,
} from './showtimeSchedule';

const BASE_SHOWTIME: ShowtimeResponse = {
  id: 50,
  movieId: 10,
  movieTitle: 'Dune: Part Two',
  roomId: 101,
  roomName: 'Room 1',
  theaterId: 1,
  theaterName: 'CineFlow District 1',
  startTime: '2026-12-25T19:00:00+07:00',
  endTime: '2026-12-25T21:46:00+07:00',
  basePrice: 90000,
  createdAt: '2026-12-01T10:00:00+07:00',
};

describe('showtimeSchedule helpers', () => {
  it('converts datetime-local values to ISO-8601 OffsetDateTime and round-trips back to local input', () => {
    const iso = toOffsetDateTime('2026-12-25T19:30');
    expect(iso).not.toBeNull();
    expect(iso).toMatch(/^2026-12-25T19:30:00[+-]\d{2}:\d{2}$/);
    expect(fromOffsetDateTimeToLocalInput(iso!)).toBe('2026-12-25T19:30');
  });

  it('formats zero, negative, and half-hour timezone offsets accurately', () => {
    expect(formatTimezoneOffset(0)).toBe('+00:00');
    expect(formatTimezoneOffset(420)).toBe('+07:00');
    expect(formatTimezoneOffset(-300)).toBe('-05:00');
    expect(formatTimezoneOffset(330)).toBe('+05:30');
  });

  it('rejects malformed or impossible calendar dates', () => {
    expect(toOffsetDateTime('')).toBeNull();
    expect(toOffsetDateTime('not-a-date')).toBeNull();
    expect(toOffsetDateTime('2026-02-31T10:00')).toBeNull();
    expect(fromOffsetDateTimeToLocalInput('invalid')).toBe('');
  });

  it('detects overlapping Showtimes in the same Screen Room and ignores non-overlapping or self', () => {
    const otherRoomShowtime: ShowtimeResponse = {
      ...BASE_SHOWTIME,
      id: 51,
      roomId: 102,
      roomName: 'Room 2',
    };
    const existing = [BASE_SHOWTIME, otherRoomShowtime];

    // Overlaps BASE_SHOWTIME (20:00–22:00 vs 19:00–21:46 in Room 1)
    const overlapping = findOverlappingShowtimes(
      {
        roomId: 101,
        startTimeIso: '2026-12-25T20:00:00+07:00',
        durationMinutes: 120,
      },
      existing
    );
    expect(overlapping.map((item) => item.id)).toEqual([50]);

    // Excluded when editing the same Showtime
    const selfExcluded = findOverlappingShowtimes(
      {
        roomId: 101,
        startTimeIso: '2026-12-25T20:00:00+07:00',
        durationMinutes: 120,
        excludeShowtimeId: 50,
      },
      existing
    );
    expect(selfExcluded).toEqual([]);

    // Back-to-back (starts right at 21:46) does not overlap
    const adjacent = findOverlappingShowtimes(
      {
        roomId: 101,
        startTimeIso: '2026-12-25T21:46:00+07:00',
        durationMinutes: 90,
      },
      existing
    );
    expect(adjacent).toEqual([]);
  });
});
