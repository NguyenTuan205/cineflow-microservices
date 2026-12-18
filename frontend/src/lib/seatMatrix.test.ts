import { describe, expect, it } from 'vitest';
import type { ShowtimeSeatResponse } from './types';
import { buildSeatMatrix } from './seatMatrix';

function makeSeat(
  overrides: Partial<ShowtimeSeatResponse> & Pick<ShowtimeSeatResponse, 'id' | 'seatId' | 'seatCode'>
): ShowtimeSeatResponse {
  return {
    status: 'AVAILABLE',
    lockExpiresAt: null,
    ...overrides,
  };
}

describe('buildSeatMatrix', () => {
  it('parses flat seatCode values into sorted rows/columns with automatic GAP insertion and basePrice fallback', () => {
    const seats: ShowtimeSeatResponse[] = [
      makeSeat({ id: 4, seatId: 14, seatCode: 'B4', status: 'BOOKED' }),
      makeSeat({ id: 1, seatId: 11, seatCode: 'A1', status: 'AVAILABLE' }),
      makeSeat({ id: 2, seatId: 12, seatCode: 'A2', status: 'LOCKED', lockExpiresAt: '2026-04-12T19:10:00+07:00' }),
      makeSeat({ id: 3, seatId: 13, seatCode: 'A4', status: 'AVAILABLE' }),
      makeSeat({ id: 5, seatId: 15, seatCode: 'B1', status: 'AVAILABLE' }),
    ];

    const matrix = buildSeatMatrix(seats, 90000);

    expect(matrix.maxColumns).toBe(4);
    expect(matrix.hasVip).toBe(false);
    expect(matrix.hasCouple).toBe(false);
    expect(matrix.rows.map((r) => r.row)).toEqual(['A', 'B']);

    // Row A: A1, A2, GAP(3), A4
    expect(matrix.rows[0].cells.map((c) => (c.kind === 'SEAT' ? c.seatCode : 'GAP'))).toEqual([
      'A1',
      'A2',
      'GAP',
      'A4',
    ]);
    // Row B: B1, GAP(2), GAP(3), B4
    expect(matrix.rows[1].cells.map((c) => (c.kind === 'SEAT' ? c.seatCode : 'GAP'))).toEqual([
      'B1',
      'GAP',
      'GAP',
      'B4',
    ]);

    const seatA1 = matrix.rows[0].cells[0];
    expect(seatA1.kind).toBe('SEAT');
    if (seatA1.kind === 'SEAT') {
      expect(seatA1.seatId).toBe(11);
      expect(seatA1.type).toBe('STANDARD');
      expect(seatA1.price).toBe(90000);
      expect(seatA1.colSpan).toBe(1);
    }
  });

  it('passes through optional row, number, type (VIP/COUPLE), and seat-level price fields', () => {
    const seats: ShowtimeSeatResponse[] = [
      makeSeat({ id: 1, seatId: 1, seatCode: 'C1', row: 'C', number: 1, type: 'VIP', price: 130000 }),
      makeSeat({ id: 2, seatId: 2, seatCode: 'C2', row: 'C', number: 2, type: 'COUPLE', price: 220000 }),
      makeSeat({ id: 3, seatId: 3, seatCode: 'C4', row: 'C', number: 4, type: 'STANDARD' }),
    ];

    const matrix = buildSeatMatrix(seats, 90000);

    expect(matrix.maxColumns).toBe(4);
    expect(matrix.hasVip).toBe(true);
    expect(matrix.hasCouple).toBe(true);

    // Row C: C1 (span 1), C2 (COUPLE span 2 covering cols 2-3), C4 (span 1)
    expect(matrix.rows[0].cells).toHaveLength(3);
    const coupleCell = matrix.rows[0].cells[1];
    expect(coupleCell.kind).toBe('SEAT');
    if (coupleCell.kind === 'SEAT') {
      expect(coupleCell.type).toBe('COUPLE');
      expect(coupleCell.colSpan).toBe(2);
      expect(coupleCell.price).toBe(220000);
    }
  });

  it('handles unusual or non-standard seatCode strings and empty lists without throwing', () => {
    expect(buildSeatMatrix([], 90000)).toEqual({
      rows: [],
      maxColumns: 0,
      hasVip: false,
      hasCouple: false,
    });

    const weirdSeats: ShowtimeSeatResponse[] = [
      makeSeat({ id: 1, seatId: 101, seatCode: 'A1' }),
      makeSeat({ id: 2, seatId: 102, seatCode: 'VIP-BOX', row: 'A' }),
      makeSeat({ id: 3, seatId: 103, seatCode: 'B1', number: 3 }),
      makeSeat({ id: 4, seatId: 104, seatCode: '42' }),
    ];

    const matrix = buildSeatMatrix(weirdSeats, 95000);
    const allSeats = matrix.rows.flatMap((r) => r.cells).filter((c) => c.kind === 'SEAT');
    expect(allSeats).toHaveLength(4);
    // VIP-BOX on row A must not overwrite A1
    const rowA = matrix.rows.find((r) => r.row === 'A');
    expect(rowA?.cells.filter((c) => c.kind === 'SEAT').map((c) => c.seatCode)).toEqual([
      'A1',
      'VIP-BOX',
    ]);
    // Partial number override on B1 -> col 3
    const rowB = matrix.rows.find((r) => r.row === 'B');
    const bSeat = rowB?.cells.find((c) => c.kind === 'SEAT');
    expect(bSeat?.kind === 'SEAT' && bSeat.number).toBe(3);
  });
});
