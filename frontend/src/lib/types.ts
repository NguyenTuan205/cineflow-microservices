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
