import type { SeatStatus, SeatType, ShowtimeSeatResponse } from './types';

export type BookableSeatType = Exclude<SeatType, 'GAP'>;

export interface SeatCell {
  kind: 'SEAT';
  id: number;
  seatId: number;
  seatCode: string;
  row: string;
  number: number;
  type: BookableSeatType;
  price: number;
  status: SeatStatus;
  lockExpiresAt: string | null;
  colSpan: 1 | 2;
}

export interface GapCell {
  kind: 'GAP';
  row: string;
  column: number;
}

export type MatrixCell = SeatCell | GapCell;

export interface SeatRow {
  row: string;
  cells: MatrixCell[];
}

export interface SeatMatrix {
  rows: SeatRow[];
  maxColumns: number;
  hasVip: boolean;
  hasCouple: boolean;
}

const STANDARD_SEAT_CODE = /^([A-Za-z]+)\s*-?\s*(\d+)$/;

function parseSeatPosition(
  seat: ShowtimeSeatResponse,
  fallbackCounters: Map<string, number>
): { row: string; number: number } {
  if (
    typeof seat.row === 'string' &&
    seat.row.trim() !== '' &&
    typeof seat.number === 'number' &&
    Number.isInteger(seat.number) &&
    seat.number > 0
  ) {
    return { row: seat.row.trim().toUpperCase(), number: seat.number };
  }

  const match = STANDARD_SEAT_CODE.exec(seat.seatCode.trim());
  if (match) {
    const parsedNum = Number(match[2]);
    if (Number.isInteger(parsedNum) && parsedNum > 0) {
      return { row: match[1].toUpperCase(), number: parsedNum };
    }
  }

  const fallbackRow = seat.row?.trim().toUpperCase() || '?';
  const nextNumber = (fallbackCounters.get(fallbackRow) ?? 0) + 1;
  fallbackCounters.set(fallbackRow, nextNumber);
  return { row: fallbackRow, number: nextNumber };
}

function compareRowLabels(a: string, b: string): number {
  if (a === '?' && b !== '?') return 1;
  if (b === '?' && a !== '?') return -1;
  if (a.length !== b.length) return a.length - b.length;
  return a.localeCompare(b);
}

export function buildSeatMatrix(
  seats: ShowtimeSeatResponse[],
  basePrice: number
): SeatMatrix {
  if (seats.length === 0) {
    return { rows: [], maxColumns: 0, hasVip: false, hasCouple: false };
  }

  const rowMap = new Map<string, Map<number, SeatCell>>();
  const fallbackCounters = new Map<string, number>();
  let maxColumns = 0;
  let hasVip = false;
  let hasCouple = false;

  for (const seat of seats) {
    if (seat.type === 'GAP') {
      continue;
    }

    const { row, number } = parseSeatPosition(seat, fallbackCounters);
    const type: BookableSeatType = seat.type ?? 'STANDARD';
    const colSpan: 1 | 2 = type === 'COUPLE' ? 2 : 1;
    const price =
      typeof seat.price === 'number' && Number.isFinite(seat.price)
        ? seat.price
        : basePrice;

    if (type === 'VIP') hasVip = true;
    if (type === 'COUPLE') hasCouple = true;

    const endColumn = number + colSpan - 1;
    if (endColumn > maxColumns) {
      maxColumns = endColumn;
    }

    let cols = rowMap.get(row);
    if (!cols) {
      cols = new Map<number, SeatCell>();
      rowMap.set(row, cols);
    }

    cols.set(number, {
      kind: 'SEAT',
      id: seat.id,
      seatId: seat.seatId,
      seatCode: seat.seatCode,
      row,
      number,
      type,
      price,
      status: seat.status,
      lockExpiresAt: seat.lockExpiresAt,
      colSpan,
    });
  }

  const sortedRowLabels = Array.from(rowMap.keys()).sort(compareRowLabels);
  const rows: SeatRow[] = sortedRowLabels.map((rowLabel) => {
    const cols = rowMap.get(rowLabel)!;
    const cells: MatrixCell[] = [];
    let col = 1;

    while (col <= maxColumns) {
      const seat = cols.get(col);
      if (seat) {
        cells.push(seat);
        col += seat.colSpan;
      } else {
        cells.push({ kind: 'GAP', row: rowLabel, column: col });
        col += 1;
      }
    }

    return { row: rowLabel, cells };
  });

  return { rows, maxColumns, hasVip, hasCouple };
}
