import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ThemeProvider } from '../../lib/theme';
import CinemaHeroCanvas from './CinemaHeroCanvas';
import {
  CINEMA_SCENE_PALETTES,
  clampDevicePixelRatio,
  getCinemaScenePalette,
} from './cinemaSceneConfig';

describe('cinemaSceneConfig helpers', () => {
  it('returns Dark and Light Mode palettes matching the design system tokens', () => {
    expect(getCinemaScenePalette('dark')).toEqual(CINEMA_SCENE_PALETTES.dark);
    expect(getCinemaScenePalette('dark').seat).toBe('#1E293B');
    expect(getCinemaScenePalette('dark').accent).toBe('#3B82F6');
    expect(getCinemaScenePalette('dark').light).toBe('#F8FAFC');

    expect(getCinemaScenePalette('light')).toEqual(CINEMA_SCENE_PALETTES.light);
    expect(getCinemaScenePalette('light').seat).toBe('#CBD5E1');
    expect(getCinemaScenePalette('light').accent).toBe('#2563EB');
    expect(getCinemaScenePalette('light').light).toBe('#FFFFFF');
  });

  it('clamps devicePixelRatio to [1, 2]', () => {
    expect(clampDevicePixelRatio(1)).toBe(1);
    expect(clampDevicePixelRatio(1.5)).toBe(1.5);
    expect(clampDevicePixelRatio(3)).toBe(2);
    expect(clampDevicePixelRatio(0)).toBe(1);
    expect(clampDevicePixelRatio(Number.NaN)).toBe(1);
  });
});

describe('CinemaHeroCanvas', () => {
  it('falls back cleanly to the static CinemaHeroFallback SVG when WebGL is unavailable', () => {
    render(
      <ThemeProvider>
        <CinemaHeroCanvas />
      </ThemeProvider>
    );

    expect(screen.getByTestId('cinema-hero-fallback')).toBeInTheDocument();
  });
});
