export type SeatStatus = 'AVAILABLE' | 'LOCKED' | 'BOOKED';
export type SeatType = 'STANDARD' | 'VIP' | 'COUPLE' | 'GAP';

export interface ShowtimeSeatResponse {
  id: number;
  seatId: number;
  seatCode: string;
  status: SeatStatus;
  lockExpiresAt: string | null;
  row?: string;
  number?: number;
  type?: SeatType;
  price?: number;
}

export interface MovieResponse {
  id: number;
  title: string;
  durationMinutes: number;
  genre: string;
  releaseDate: string;
  createdAt: string;
}

export interface ShowtimeResponse {
  id: number;
  movieId: number;
  movieTitle: string;
  roomId: number;
  roomName: string;
  theaterId: number;
  theaterName: string;
  startTime: string;
  endTime: string;
  basePrice: number;
  createdAt: string;
}
