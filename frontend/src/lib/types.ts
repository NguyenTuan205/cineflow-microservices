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

export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED';

export interface BookingItemResponse {
  showtimeSeatId: number;
  seatCode: string;
  price: number;
}

export interface BookingResponse {
  bookingId: string;
  showtimeId: number;
  userId: number;
  totalAmount: number;
  status: BookingStatus;
  expiresAt: string;
  createdAt: string;
  items: BookingItemResponse[];
}

export interface CreateBookingRequest {
  showtimeId: number;
  seatIds: number[];
}

export type PaymentStatus = 'SUCCESS' | 'FAILED' | 'REFUNDED';
export type MockPaymentOutcome = 'SUCCESS' | 'FAILED';

export interface CreatePaymentRequest {
  bookingId: string;
  amount: number;
  simulateOutcome: MockPaymentOutcome;
  failureReason: string | null;
}

export interface PaymentResponse {
  paymentId: string;
  bookingId: string;
  userId: number;
  idempotencyKey: string;
  amount: number;
  status: PaymentStatus;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface MovieRequest {
  title: string;
  durationMinutes: number;
  genre: string;
  releaseDate: string;
  posterUrl?: string | null;
  backdropUrl?: string | null;
}

export interface MovieResponse {
  id: number;
  title: string;
  durationMinutes: number;
  genre: string;
  releaseDate: string;
  posterUrl?: string | null;
  backdropUrl?: string | null;
  createdAt: string;
}

export interface TheaterRequest {
  name: string;
  address: string;
}

export interface TheaterResponse {
  id: number;
  name: string;
  address: string;
  createdAt: string;
}

export interface ScreenRoomRequest {
  name: string;
}

export interface ScreenRoomResponse {
  id: number;
  theaterId: number;
  name: string;
  totalSeats: number;
}

export interface ShowtimeRequest {
  movieId: number;
  roomId: number;
  startTime: string;
  basePrice: number;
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
