import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { MoviePoster } from './MoviePoster';

describe('MoviePoster', () => {
  it('renders a lazy-loaded poster image when posterUrl is provided', () => {
    render(
      <MoviePoster
        title="Dune: Part Two"
        posterUrl="https://image.tmdb.org/t/p/w500/dune2.jpg"
        genre="Sci-Fi"
        releaseYear="2024"
      />
    );

    const img = screen.getByRole('img', { name: 'Dune: Part Two poster' });
    expect(img).toHaveAttribute('src', 'https://image.tmdb.org/t/p/w500/dune2.jpg');
    expect(img).toHaveAttribute('loading', 'lazy');
    expect(screen.queryByTestId('movie-poster-fallback')).not.toBeInTheDocument();
  });

  it('renders the editorial fallback motif when posterUrl is missing or blank', () => {
    render(<MoviePoster title="Past Lives" posterUrl="   " genre="Drama" releaseYear="2023" />);

    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    const fallback = screen.getByTestId('movie-poster-fallback');
    expect(fallback).toBeInTheDocument();
    expect(fallback).toHaveTextContent('Past Lives');
    expect(fallback).toHaveTextContent('Drama');
    expect(fallback).toHaveTextContent('2023');
  });

  it('falls back gracefully when the image fails to load and recovers when posterUrl changes', () => {
    const { rerender } = render(
      <MoviePoster
        title="Interstellar"
        posterUrl="https://example.com/broken.jpg"
        genre="Sci-Fi"
      />
    );

    const brokenImg = screen.getByRole('img', { name: 'Interstellar poster' });
    fireEvent.error(brokenImg);

    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.getByTestId('movie-poster-fallback')).toHaveTextContent('Interstellar');

    rerender(
      <MoviePoster
        title="Interstellar"
        posterUrl="https://image.tmdb.org/t/p/w500/interstellar.jpg"
        genre="Sci-Fi"
      />
    );

    const recoveredImg = screen.getByRole('img', { name: 'Interstellar poster' });
    expect(recoveredImg).toHaveAttribute('src', 'https://image.tmdb.org/t/p/w500/interstellar.jpg');
  });
});
