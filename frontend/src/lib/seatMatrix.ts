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

function parseInitialSeatPosition(seat: ShowtimeSeatResponse): {
  row: string;
  number: number | null;
} {
  const match = STANDARD_SEAT_CODE.exec(seat.seatCode.trim());
  const parsedRow = match ? match[1].toUpperCase() : null;
  const parsedNumber = match ? Number(match[2]) : null;

  const row =
    typeof seat.row === 'string' && seat.row.trim() !== ''
      ? seat.row.trim().toUpperCase()
      : (parsedRow ?? '?');

  const explicitNumber =
    typeof seat.number === 'number' && Number.isInteger(seat.number) && seat.number > 0
      ? seat.number
      : null;

  const validParsedNumber =
    parsedNumber !== null && Number.isInteger(parsedNumber) && parsedNumber > 0
      ? parsedNumber
      : null;

  return { row, number: explicitNumber ?? validParsedNumber };
}

function compareRowLabels(a: string, b: string): number {
  if (a === '?' && b !== '?') return 1;
  if (b === '?' && a !== '?') return -1;
  if (a.length !== b.length) return a.length - b.length;
  return a.localeCompare(b);
}

function findNextFreeColumn(cols: Map<number, SeatCell>, colSpan: 1 | 2): number {
  const occupied = new Set<number>();
  for (const [startCol, cell] of cols.entries()) {
    occupied.add(startCol);
    if (cell.colSpan === 2) {
      occupied.add(startCol + 1);
    }
  }
  let candidate = 1;
  while (occupied.has(candidate) || (colSpan === 2 && occupied.has(candidate + 1))) {
    candidate += 1;
  }
  return candidate;
}

export function buildSeatMatrix(
  seats: ShowtimeSeatResponse[],
  basePrice: number
): SeatMatrix {
  if (seats.length === 0) {
    return { rows: [], maxColumns: 0, hasVip: false, hasCouple: false };
  }

  const rowMap = new Map<string, Map<number, SeatCell>>();
  const deferredFallbackSeats: Array<{
    seat: ShowtimeSeatResponse;
    row: string;
    type: BookableSeatType;
    colSpan: 1 | 2;
    price: number;
  }> = [];

  let maxColumns = 0;
  let hasVip = false;
  let hasCouple = false;

  const placeSeat = (
    seat: ShowtimeSeatResponse,
    row: string,
    number: number,
    type: BookableSeatType,
    colSpan: 1 | 2,
    price: number
  ) => {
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
  };

  for (const seat of seats) {
    if (seat.type === 'GAP') {
      continue;
    }

    const { row, number } = parseInitialSeatPosition(seat);
    const type: BookableSeatType = seat.type ?? 'STANDARD';
    const colSpan: 1 | 2 = type === 'COUPLE' ? 2 : 1;
    const price =
      typeof seat.price === 'number' && Number.isFinite(seat.price)
        ? seat.price
        : basePrice;

    if (type === 'VIP') hasVip = true;
    if (type === 'COUPLE') hasCouple = true;

    if (number !== null) {
      placeSeat(seat, row, number, type, colSpan, price);
    } else {
      deferredFallbackSeats.push({ seat, row, type, colSpan, price });
    }
  }

  for (const item of deferredFallbackSeats) {
    const existingCols = rowMap.get(item.row) ?? new Map<number, SeatCell>();
    const nextCol = findNextFreeColumn(existingCols, item.colSpan);
    placeSeat(item.seat, item.row, nextCol, item.type, item.colSpan, item.price);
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
