import { useEffect, useRef, useState } from 'react';
import {
  AmbientLight,
  BoxGeometry,
  DirectionalLight,
  Group,
  Mesh,
  MeshStandardMaterial,
  PerspectiveCamera,
  PlaneGeometry,
  Scene,
  WebGLRenderer,
} from 'three';
import { useTheme } from '../../lib/theme';
import { CinemaHeroFallback } from './CinemaHeroFallback';
import {
  CINEMA_HERO_ACCENT_SEATS,
  CINEMA_HERO_COLS,
  CINEMA_HERO_ROWS,
  clampDevicePixelRatio,
  getCinemaScenePalette,
  isWebGLAvailable,
  prefersReducedMotion,
} from './cinemaSceneConfig';

interface SceneThemeHandles {
  seatMaterial: MeshStandardMaterial;
  backrestMaterial: MeshStandardMaterial;
  accentMaterial: MeshStandardMaterial;
  screenMaterial: MeshStandardMaterial;
  ambientLight: AmbientLight;
  keyLight: DirectionalLight;
  renderOnce: () => void;
}

function createCurvedScreenGeometry(width: number, height: number): PlaneGeometry {
  const geometry = new PlaneGeometry(width, height, 24, 1);
  const position = geometry.attributes.position;
  const halfWidth = width / 2;

  for (let i = 0; i < position.count; i += 1) {
    const x = position.getX(i);
    const normalizedX = x / halfWidth;
    // Concave arc cupping gently toward the tiered seats
    const curveZ = 0.38 * normalizedX * normalizedX;
    position.setZ(i, curveZ);
  }

  position.needsUpdate = true;
  geometry.computeVertexNormals();
  return geometry;
}

export default function CinemaHeroCanvas() {
  const { theme } = useTheme();
  const containerRef = useRef<HTMLDivElement | null>(null);
  const themeHandlesRef = useRef<SceneThemeHandles | null>(null);
  const initialThemeRef = useRef(theme);
  const [webglReady, setWebglReady] = useState<boolean>(() => isWebGLAvailable());

  // Build Three.js scene once and dispose cleanly on unmount
  useEffect(() => {
    if (!webglReady) {
      return;
    }
    const container = containerRef.current;
    if (!container) {
      return;
    }

    let renderer: WebGLRenderer;
    try {
      renderer = new WebGLRenderer({
        alpha: true,
        antialias: true,
        powerPreference: 'high-performance',
      });
    } catch {
      setWebglReady(false);
      return;
    }

    const palette = getCinemaScenePalette(initialThemeRef.current);
    const width = Math.max(container.clientWidth, 1);
    const height = Math.max(container.clientHeight, 1);

    renderer.setPixelRatio(clampDevicePixelRatio(window.devicePixelRatio));
    renderer.setSize(width, height, false);
    renderer.domElement.style.width = '100%';
    renderer.domElement.style.height = '100%';
    renderer.domElement.style.display = 'block';
    container.appendChild(renderer.domElement);

    const scene = new Scene();
    const camera = new PerspectiveCamera(35, width / height, 0.1, 100);
    camera.position.set(0, 4.9, 8.8);
    camera.lookAt(0, 0.35, -0.4);

    const ambientLight = new AmbientLight(palette.light, palette.ambientIntensity);
    scene.add(ambientLight);

    const keyLight = new DirectionalLight(palette.light, palette.keyIntensity);
    keyLight.position.set(5, 9, 6);
    scene.add(keyLight);

    const screenRoomGroup = new Group();
    scene.add(screenRoomGroup);

    // Materials (updated live when Dark/Light theme toggles)
    const seatMaterial = new MeshStandardMaterial({
      color: palette.seat,
      roughness: 0.72,
      metalness: 0.08,
    });
    const backrestMaterial = new MeshStandardMaterial({
      color: palette.seatBackrest,
      roughness: 0.7,
      metalness: 0.08,
    });
    const accentMaterial = new MeshStandardMaterial({
      color: palette.accent,
      roughness: 0.45,
      metalness: 0.12,
    });
    const screenMaterial = new MeshStandardMaterial({
      color: palette.screen,
      roughness: 0.55,
      metalness: 0.05,
    });

    // Minimal curved screen
    const screenGeometry = createCurvedScreenGeometry(6.8, 2.0);
    const screenMesh = new Mesh(screenGeometry, screenMaterial);
    screenMesh.position.set(0, 1.45, -3.1);
    screenRoomGroup.add(screenMesh);

    // Procedural 5x10 tiered cinema seat blocks
    const baseGeometry = new BoxGeometry(0.46, 0.24, 0.42);
    const backrestGeometry = new BoxGeometry(0.46, 0.38, 0.1);
    const colSpacing = 0.64;
    const rowSpacing = 0.74;
    const rowStepHeight = 0.22;

    for (let row = 0; row < CINEMA_HERO_ROWS; row += 1) {
      const yBase = -0.35 + row * rowStepHeight;
      const zPos = -0.95 + row * rowSpacing;

      for (let col = 0; col < CINEMA_HERO_COLS; col += 1) {
        const xPos = (col - (CINEMA_HERO_COLS - 1) / 2) * colSpacing;
        const isAccent = CINEMA_HERO_ACCENT_SEATS.has(`${row}-${col}`);

        const baseMesh = new Mesh(baseGeometry, isAccent ? accentMaterial : seatMaterial);
        baseMesh.position.set(xPos, yBase, zPos);
        screenRoomGroup.add(baseMesh);

        const backMesh = new Mesh(
          backrestGeometry,
          isAccent ? accentMaterial : backrestMaterial
        );
        backMesh.position.set(xPos, yBase + 0.19, zPos + 0.16);
        screenRoomGroup.add(backMesh);
      }
    }

    const renderOnce = () => {
      renderer.render(scene, camera);
    };

    themeHandlesRef.current = {
      seatMaterial,
      backrestMaterial,
      accentMaterial,
      screenMaterial,
      ambientLight,
      keyLight,
      renderOnce,
    };

    let targetRotX = 0.04;
    let targetRotY = -0.06;
    let currentRotX = targetRotX;
    let currentRotY = targetRotY;
    let reducedMotion = prefersReducedMotion();
    let rafId = 0;

    screenRoomGroup.rotation.set(currentRotX, currentRotY, 0);
    renderOnce();

    const animate = () => {
      if (reducedMotion) {
        rafId = 0;
        return;
      }
      currentRotX += (targetRotX - currentRotX) * 0.08;
      currentRotY += (targetRotY - currentRotY) * 0.08;
      screenRoomGroup.rotation.x = currentRotX;
      screenRoomGroup.rotation.y = currentRotY;
      renderer.render(scene, camera);
      rafId = window.requestAnimationFrame(animate);
    };

    if (!reducedMotion) {
      rafId = window.requestAnimationFrame(animate);
    }

    const handlePointerMove = (event: PointerEvent) => {
      if (reducedMotion) {
        return;
      }
      const rect = container.getBoundingClientRect();
      if (rect.width <= 0 || rect.height <= 0) {
        return;
      }
      const nx = ((event.clientX - rect.left) / rect.width) * 2 - 1;
      const ny = ((event.clientY - rect.top) / rect.height) * 2 - 1;
      targetRotY = nx * 0.22;
      targetRotX = 0.04 + ny * 0.12;
    };

    const handlePointerLeave = () => {
      targetRotX = 0.04;
      targetRotY = -0.06;
    };

    container.addEventListener('pointermove', handlePointerMove);
    container.addEventListener('pointerleave', handlePointerLeave);

    const mediaQuery =
      typeof window.matchMedia === 'function'
        ? window.matchMedia('(prefers-reduced-motion: reduce)')
        : null;

    const handleMotionChange = (event: MediaQueryListEvent) => {
      reducedMotion = event.matches;
      if (reducedMotion) {
        if (rafId) {
          window.cancelAnimationFrame(rafId);
          rafId = 0;
        }
        screenRoomGroup.rotation.set(0.04, -0.06, 0);
        renderOnce();
      } else if (!rafId) {
        rafId = window.requestAnimationFrame(animate);
      }
    };
    mediaQuery?.addEventListener?.('change', handleMotionChange);

    let resizeObserver: ResizeObserver | null = null;
    if (typeof ResizeObserver !== 'undefined') {
      resizeObserver = new ResizeObserver((entries) => {
        const entry = entries[0];
        if (!entry) {
          return;
        }
        const nextWidth = Math.max(Math.round(entry.contentRect.width), 1);
        const nextHeight = Math.max(Math.round(entry.contentRect.height), 1);
        camera.aspect = nextWidth / nextHeight;
        camera.updateProjectionMatrix();
        renderer.setPixelRatio(clampDevicePixelRatio(window.devicePixelRatio));
        renderer.setSize(nextWidth, nextHeight, false);
        renderOnce();
      });
      resizeObserver.observe(container);
    }

    return () => {
      themeHandlesRef.current = null;
      if (rafId) {
        window.cancelAnimationFrame(rafId);
      }
      resizeObserver?.disconnect();
      container.removeEventListener('pointermove', handlePointerMove);
      container.removeEventListener('pointerleave', handlePointerLeave);
      mediaQuery?.removeEventListener?.('change', handleMotionChange);

      screenGeometry.dispose();
      baseGeometry.dispose();
      backrestGeometry.dispose();
      seatMaterial.dispose();
      backrestMaterial.dispose();
      accentMaterial.dispose();
      screenMaterial.dispose();
      renderer.dispose();
      if (renderer.domElement.parentNode === container) {
        container.removeChild(renderer.domElement);
      }
    };
  }, [webglReady]);

  // Live theme sync without remounting WebGLRenderer
  useEffect(() => {
    initialThemeRef.current = theme;
    const handles = themeHandlesRef.current;
    if (!handles) {
      return;
    }
    const palette = getCinemaScenePalette(theme);
    handles.seatMaterial.color.set(palette.seat);
    handles.backrestMaterial.color.set(palette.seatBackrest);
    handles.accentMaterial.color.set(palette.accent);
    handles.screenMaterial.color.set(palette.screen);
    handles.ambientLight.color.set(palette.light);
    handles.ambientLight.intensity = palette.ambientIntensity;
    handles.keyLight.color.set(palette.light);
    handles.keyLight.intensity = palette.keyIntensity;
    handles.renderOnce();
  }, [theme]);

  if (!webglReady) {
    return <CinemaHeroFallback />;
  }

  return (
    <div
      ref={containerRef}
      data-testid="cinema-hero-canvas"
      role="img"
      aria-label="Interactive 3D cinema screen and tiered seating layout"
      className="h-full w-full"
    />
  );
}
