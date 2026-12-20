import type { Theme } from '../../lib/theme';

export const CINEMA_HERO_ROWS = 5;
export const CINEMA_HERO_COLS = 10;
export const CINEMA_HERO_ACCENT_SEATS: ReadonlySet<string> = new Set([
  '2-4',
  '2-5',
  '3-4',
  '3-5',
  '3-6',
]);

export interface CinemaScenePalette {
  seat: string;
  seatBackrest: string;
  accent: string;
  screen: string;
  light: string;
  ambientIntensity: number;
  keyIntensity: number;
}

export const CINEMA_SCENE_PALETTES: Record<Theme, CinemaScenePalette> = {
  dark: {
    seat: '#1E293B',
    seatBackrest: '#283548',
    accent: '#3B82F6',
    screen: '#3B4C68',
    light: '#F8FAFC',
    ambientIntensity: 0.9,
    keyIntensity: 1.15,
  },
  light: {
    seat: '#CBD5E1',
    seatBackrest: '#B6C3D4',
    accent: '#2563EB',
    screen: '#94A3B8',
    light: '#FFFFFF',
    ambientIntensity: 1.1,
    keyIntensity: 1.0,
  },
};

export function getCinemaScenePalette(theme: Theme): CinemaScenePalette {
  return CINEMA_SCENE_PALETTES[theme];
}

export function clampDevicePixelRatio(dpr: number): number {
  if (!Number.isFinite(dpr) || dpr < 1) {
    return 1;
  }
  return Math.min(dpr, 2);
}

export function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

export function isWebGLAvailable(): boolean {
  if (
    typeof window === 'undefined' ||
    typeof document === 'undefined' ||
    !('WebGLRenderingContext' in window)
  ) {
    return false;
  }
  try {
    const canvas = document.createElement('canvas');
    const context = (canvas.getContext('webgl2') ??
      canvas.getContext('webgl') ??
      canvas.getContext('experimental-webgl')) as WebGLRenderingContext | null;
    if (!context) {
      return false;
    }
    context.getExtension?.('WEBGL_lose_context')?.loseContext();
    return true;
  } catch {
    return false;
  }
}
