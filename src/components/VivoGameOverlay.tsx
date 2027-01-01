import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Battery,
  BatteryCharging,
  Bell,
  BellOff,
  Check,
  ChevronDown,
  ChevronUp,
  Clock,
  Copy,
  Cpu,
  Flame,
  Gauge,
  Layers,
  Sparkles,
  Square,
  Trash2,
  X,
} from 'lucide-react';
import { BackgroundAppEntry, BoostModeId, GameEntry, RefreshTarget, TunerSettings } from '../types';
import { MODE_ORDER, MODE_PROFILES } from '../data/profiles';
import { buildApplyCommands, formatShellScript, getResolutionString } from '../utils/scriptBuilder';
import { isNativeAndroid, setDoNotDisturbViaShizuku } from '../utils/shizukuBridge';
import { useDeviceTelemetry } from '../utils/useDeviceTelemetry';

interface VivoGameOverlayProps {
  game: GameEntry;
  mode: BoostModeId;
  settings: TunerSettings;
  bgApps: BackgroundAppEntry[];
  onToggleRestrictDuringGame: (id: string) => void;
  onStopBgApp: (id: string) => void;
  onStopMultipleBgApps: (ids: string[]) => void;
  onOpenAppsManager: () => void;
  onSelectMode: (mode: BoostModeId) => void;
  onUpdateSettings: (patch: Partial<TunerSettings>) => void;
  onClose: () => void;
}

const SIDEBAR_WIDTH = 332;
const REFRESH_CHOICES: RefreshTarget[] = [30, 45, 60];
const SCALE_CHOICES = [0.6, 0.7, 0.85, 1.0];

export function VivoGameOverlay({
  game,
  mode,
  settings,
  bgApps,
  onToggleRestrictDuringGame,
  onStopBgApp,
  onStopMultipleBgApps,
  onOpenAppsManager,
  onSelectMode,
  onUpdateSettings,
  onClose,
}: VivoGameOverlayProps) {
  const profile = MODE_PROFILES[mode];
  const telemetry = useDeviceTelemetry();

  const [sidebarOpen, setSidebarOpen] = useState(false);
  const [bgDrawerOpen, setBgDrawerOpen] = useState(false);
  const [dragOffset, setDragOffset] = useState<number | null>(null);
  const [hintVisible, setHintVisible] = useState(false);
  const [bonusRamMb, setBonusRamMb] = useState(0);
  const [boostBanner, setBoostBanner] = useState<{
    title: string;
    detail: string;
  } | null>(null);
  const [copiedScript, setCopiedScript] = useState(false);
  const [liveFps, setLiveFps] = useState<number>(settings.refreshTarget);
  const [tapCount, setTapCount] = useState(0);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const bannerTimerRef = useRef<number | null>(null);
  const hintTimerRef = useRef<number | null>(null);

  const dragStateRef = useRef<{
    active: boolean;
    mode: 'opening' | 'closing';
    startX: number;
    currentX: number;
    moved: boolean;
  }>({
    active: false,
    mode: 'opening',
    startX: 0,
    currentX: 0,
    moved: false,
  });

  const showPrompt = useCallback((title: string, detail: string) => {
    if (bannerTimerRef.current) window.clearTimeout(bannerTimerRef.current);
    setBoostBanner({ title, detail });
    bannerTimerRef.current = window.setTimeout(() => {
      setBoostBanner(null);
    }, 3400);
  }, []);

  // Auto-boost immediately when a library game opens
  useEffect(() => {
    const initialProfile = MODE_PROFILES[mode];
    const restrictedCount = bgApps.filter((a) => a.restrictDuringGame).length;
    const restrictNote =
      restrictedCount > 0
        ? `${restrictedCount} selected app(s) restricted`
        : 'All apps normal';
    const dndSuffix = settings.blockNotificationsDnd ? ' · DND ON' : '';
    if (settings.autoBoostOnLaunch) {
      showPrompt(
        `${game.name} boosted · Active`,
        `Cleared ${initialProfile.cacheClearedMb} MB cache · ${restrictNote}${dndSuffix}`,
      );
    } else {
      showPrompt(
        `${game.name} · Booster active`,
        `${initialProfile.label} Mode · ${restrictNote}${dndSuffix}`,
      );
    }

    return () => {
      if (bannerTimerRef.current) window.clearTimeout(bannerTimerRef.current);
      if (hintTimerRef.current) window.clearTimeout(hintTimerRef.current);
    };
    // Only run once on game launch
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [game.id]);

  // Escape key closes sidebar first, then game session
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (sidebarOpen) setSidebarOpen(false);
        else onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [sidebarOpen, onClose]);

  // Interactive game-stage canvas throttled to chosen refresh target (30/45/60 Hz)
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    let lastDraw = performance.now();
    let sampleStart = lastDraw;
    let frames = 0;
    let angle = 0;
    const targetInterval = 1000 / settings.refreshTarget;

    // Gentle floating target orbs to test smoothness & touch response
    const orbs = [
      { x: 0.28, y: 0.42, vx: 0.14, vy: 0.11, r: 22 },
      { x: 0.65, y: 0.56, vx: -0.17, vy: 0.13, r: 16 },
      { x: 0.48, y: 0.34, vx: 0.11, vy: -0.15, r: 19 },
    ];

    const render = (now: number) => {
      const elapsedDraw = now - lastDraw;
      if (elapsedDraw >= targetInterval - 1.5) {
        const dt = Math.min(elapsedDraw / 1000, 0.08);
        const dpr = Math.min(window.devicePixelRatio || 1, 2);
        const w = canvas.clientWidth;
        const h = canvas.clientHeight;
        if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
          canvas.width = Math.round(w * dpr);
          canvas.height = Math.round(h * dpr);
        }

        ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
        ctx.clearRect(0, 0, w, h);

        // Subtle tactical grid simulating an active 3D/2D game viewport
        const gridStep = 56;
        ctx.strokeStyle = 'rgba(255,255,255,0.035)';
        ctx.lineWidth = 1;
        for (let gx = 0; gx < w; gx += gridStep) {
          ctx.beginPath();
          ctx.moveTo(gx, 0);
          ctx.lineTo(gx, h);
          ctx.stroke();
        }
        for (let gy = 0; gy < h; gy += gridStep) {
          ctx.beginPath();
          ctx.moveTo(0, gy);
          ctx.lineTo(w, gy);
          ctx.stroke();
        }

        // Center radar sweep / reticle reacting to selected mode accent
        const cx = w / 2;
        const cy = h / 2;
        const ringRadius = Math.min(w, h) * 0.22;
        angle += dt * (mode === 'monster' ? 1.5 : mode === 'balanced' ? 1.0 : 0.6);

        ctx.strokeStyle = 'rgba(255,255,255,0.08)';
        ctx.lineWidth = 1.5;
        ctx.beginPath();
        ctx.arc(cx, cy, ringRadius, 0, Math.PI * 2);
        ctx.stroke();

        ctx.strokeStyle = profile.accentHex;
        ctx.globalAlpha = 0.7;
        ctx.lineWidth = 2.5;
        ctx.beginPath();
        ctx.arc(cx, cy, ringRadius, angle, angle + Math.PI * 0.45);
        ctx.stroke();
        ctx.globalAlpha = 1;

        // Moving orbs for inspecting 30 / 45 / 60 Hz frame pacing
        orbs.forEach((orb) => {
          orb.x += orb.vx * dt;
          orb.y += orb.vy * dt;
          if (orb.x < 0.1 || orb.x > 0.9) orb.vx *= -1;
          if (orb.y < 0.16 || orb.y > 0.84) orb.vy *= -1;

          const px = orb.x * w;
          const py = orb.y * h;
          ctx.fillStyle = profile.accentHex;
          ctx.globalAlpha = 0.16;
          ctx.beginPath();
          ctx.arc(px, py, orb.r * 1.45, 0, Math.PI * 2);
          ctx.fill();

          ctx.globalAlpha = 0.85;
          ctx.beginPath();
          ctx.arc(px, py, orb.r * 0.55, 0, Math.PI * 2);
          ctx.fill();
          ctx.globalAlpha = 1;
        });

        lastDraw = now;
        frames += 1;
      }

      if (now - sampleStart >= 500) {
        const secs = (now - sampleStart) / 1000;
        setLiveFps(Math.round(frames / secs));
        frames = 0;
        sampleStart = now;
      }

      rafId = requestAnimationFrame(render);
    };

    rafId = requestAnimationFrame(render);
    return () => cancelAnimationFrame(rafId);
  }, [settings.refreshTarget, mode, profile.accentHex]);

  // Left-edge drag gesture handlers (only opens when dragged left -> right)
  const handleEdgePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (sidebarOpen) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    dragStateRef.current = {
      active: true,
      mode: 'opening',
      startX: e.clientX,
      currentX: e.clientX,
      moved: false,
    };
  };

  const handleEdgePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = dragStateRef.current;
    if (!d.active || d.mode !== 'opening') return;
    const delta = e.clientX - d.startX;
    if (delta > 6) d.moved = true;
    d.currentX = e.clientX;
    const clamped = Math.max(0, Math.min(SIDEBAR_WIDTH, delta));
    setDragOffset(clamped);
  };

  const handleEdgePointerUp = () => {
    const d = dragStateRef.current;
    if (!d.active || d.mode !== 'opening') return;
    const delta = d.currentX - d.startX;
    d.active = false;
    setDragOffset(null);

    if (delta >= 42) {
      setSidebarOpen(true);
      setHintVisible(false);
    } else if (!d.moved) {
      // User tapped rather than dragged — show brief left-to-right drag guidance
      if (hintTimerRef.current) window.clearTimeout(hintTimerRef.current);
      setHintVisible(true);
      hintTimerRef.current = window.setTimeout(() => setHintVisible(false), 1800);
    }
  };

  // Dragging open sidebar leftward to close
  const handleSidebarPointerDown = (e: React.PointerEvent<HTMLElement>) => {
    if (!sidebarOpen) return;
    const target = e.target as HTMLElement;
    if (target.closest('button, input, select, a')) return;
    dragStateRef.current = {
      active: true,
      mode: 'closing',
      startX: e.clientX,
      currentX: e.clientX,
      moved: false,
    };
  };

  const handleSidebarPointerMove = (e: React.PointerEvent<HTMLElement>) => {
    const d = dragStateRef.current;
    if (!d.active || d.mode !== 'closing') return;
    const delta = e.clientX - d.startX;
    if (delta < -6) d.moved = true;
    d.currentX = e.clientX;
    const clamped = Math.max(-SIDEBAR_WIDTH, Math.min(0, delta));
    setDragOffset(SIDEBAR_WIDTH + clamped);
  };

  const handleSidebarPointerUp = () => {
    const d = dragStateRef.current;
    if (!d.active || d.mode !== 'closing') return;
    const delta = d.currentX - d.startX;
    d.active = false;
    setDragOffset(null);
    if (delta <= -48) {
      setSidebarOpen(false);
    }
  };

  const handleStageTap = () => {
    if (sidebarOpen) {
      // Tapping anywhere on the screen hides the sideway Vivo window
      setSidebarOpen(false);
      return;
    }
    setTapCount((c) => c + 1);
  };

  const handleClearCache = () => {
    const extra = mode === 'monster' ? 64 : mode === 'balanced' ? 48 : 32;
    setBonusRamMb(extra);
    showPrompt(
      'Cache cleared',
      `Reclaimed ${profile.cacheClearedMb + extra} MB · System apps untouched`,
    );
  };

  const handleModeSwitchInSidebar = (nextMode: BoostModeId) => {
    const nextProfile = MODE_PROFILES[nextMode];
    onSelectMode(nextMode);
    setBonusRamMb(0);
    showPrompt(
      `${nextProfile.label} Mode active`,
      `${nextProfile.cpuPercent}% CPU & ${nextProfile.gpuPercent}% GPU target · ${settings.refreshTarget} Hz`,
    );
  };

  const handleRefreshSwitchInSidebar = (hz: RefreshTarget) => {
    onUpdateSettings({ refreshTarget: hz });
    showPrompt(`Refresh target ${hz} Hz`, `Frame pacing set to ${hz} FPS cap`);
  };

  const handleToggleDndInSidebar = () => {
    const nextDnd = !settings.blockNotificationsDnd;
    onUpdateSettings({ blockNotificationsDnd: nextDnd });
    if (isNativeAndroid()) {
      void setDoNotDisturbViaShizuku(nextDnd);
    }
    showPrompt(
      nextDnd ? 'Do Not Disturb ON · Notifications blocked' : 'Do Not Disturb OFF · Notifications unblocked',
      nextDnd
        ? 'Pop-up notifications silenced until game closes or DND is turned off'
        : 'Normal notifications restored',
    );
  };

  const handleCopySidebarScript = async () => {
    const restrictedPkgs = bgApps
      .filter((a) => a.restrictDuringGame)
      .map((a) => a.packageName);
    const commands = buildApplyCommands(mode, game, settings, true, restrictedPkgs);
    const script = formatShellScript(`${profile.label} Mode (${game.name})`, commands, true);
    try {
      await navigator.clipboard.writeText(script);
    } catch {
      const ta = document.createElement('textarea');
      ta.value = script;
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    setCopiedScript(true);
    window.setTimeout(() => setCopiedScript(false), 1800);
  };

  const runningBgApps = bgApps.filter((a) => a.running);
  const stoppedBgRamMb = bgApps.filter((a) => !a.running).reduce((sum, a) => sum + a.ramMb, 0);
  const effectiveRamFree = Math.min(1480, profile.ramGameMb + bonusRamMb + Math.round(stoppedBgRamMb * 0.45));
  const ramFreePercent = Math.round((effectiveRamFree / 2048) * 100);

  // Compute drawer X transform: hidden (-100%), open (0), or actively dragged
  const drawerTranslate =
    dragOffset !== null
      ? `translateX(${dragOffset - SIDEBAR_WIDTH}px)`
      : sidebarOpen
        ? 'translateX(0px)'
        : 'translateX(-105%)';

  return (
    <div
      className="fixed inset-0 z-50 bg-[#07090C] text-white select-none overflow-hidden"
      role="dialog"
      aria-modal="true"
      aria-label={`${game.name} active booster view`}
    >
      {/* Interactive Game Screen Backdrop (tap anywhere to hide open sidebar) */}
      <div
        onClick={handleStageTap}
        className="relative h-full w-full cursor-pointer"
      >
        <canvas
          ref={canvasRef}
          className="block h-full w-full"
          aria-label="Active game viewport"
        />

        {/* Minimal corner HUD inside game */}
        <div className="pointer-events-none absolute top-4 left-6 right-4 flex items-center justify-between gap-4">
          <div className="min-w-0">
            <p className="text-sm font-semibold text-white/90 truncate">{game.name}</p>
            <p className="font-mono text-[11px] text-slate-400 tabular-nums">
              {profile.label} · {liveFps} FPS · {getResolutionString(settings.downscaleFactor)}
            </p>
          </div>

          <button
            type="button"
            onClick={(e) => {
              e.stopPropagation();
              onClose();
            }}
            className="pointer-events-auto min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.08] backdrop-blur-md border border-white/[0.1] px-3.5 py-1.5 text-xs font-medium text-slate-200 hover:bg-white/[0.16] transition-colors cursor-pointer"
          >
            <X className="w-3.5 h-3.5" />
            Exit Game
          </button>
        </div>

        {/* Bottom centered gesture instruction */}
        <div className="pointer-events-none absolute bottom-5 inset-x-0 flex justify-center px-4">
          <p className="rounded-full bg-[#10131A]/80 backdrop-blur-md border border-white/[0.08] px-4 py-1.5 text-xs text-slate-300">
            {sidebarOpen
              ? 'Tap anywhere on the screen to hide sidebar'
              : `Drag right from the left edge to open Vivo Game Sidebar${tapCount > 0 ? ` · ${tapCount} touch test` : ''}`}
          </p>
        </div>
      </div>

      {/* Vivo Auto-Boost Launch / Status Prompt */}
      {boostBanner && (
        <div
          role="status"
          aria-live="polite"
          className="pointer-events-none fixed top-16 left-1/2 z-50 -translate-x-1/2 w-[calc(100%-2rem)] max-w-md"
        >
          <div
            className="flex items-center gap-3 rounded-2xl bg-[#111620]/95 backdrop-blur-xl border px-4 py-3 shadow-2xl"
            style={{ borderColor: `${profile.accentHex}66` }}
          >
            <div
              className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl"
              style={{ backgroundColor: `${profile.accentHex}22`, color: profile.accentHex }}
            >
              <Sparkles className="w-4 h-4" />
            </div>
            <div className="min-w-0">
              <p className="text-sm font-semibold text-white truncate">{boostBanner.title}</p>
              <p className="text-xs text-slate-300 truncate">{boostBanner.detail}</p>
            </div>
          </div>
        </div>
      )}

      {/* Left-Edge Drag Trigger Strip (opens ONLY on left-to-right drag) */}
      {!sidebarOpen && (
        <div
          onPointerDown={handleEdgePointerDown}
          onPointerMove={handleEdgePointerMove}
          onPointerUp={handleEdgePointerUp}
          onPointerCancel={handleEdgePointerUp}
          aria-label="Drag right from left edge to open Vivo game sidebar"
          className="fixed left-0 top-0 bottom-0 z-40 w-9 flex items-center justify-start touch-none cursor-ew-resize"
        >
          <div
            className="ml-0.5 h-24 w-1.5 rounded-full transition-all duration-150"
            style={{
              backgroundColor: profile.accentHex,
              opacity: dragOffset !== null ? 0.95 : 0.7,
            }}
          />
          {hintVisible && (
            <div className="ml-3 rounded-xl bg-[#111620]/95 border border-white/15 px-3 py-1.5 text-xs font-medium text-white whitespace-nowrap shadow-lg">
              Drag right →
            </div>
          )}
        </div>
      )}

      {/* Vivo-Style Sideway Accessible Window */}
      <aside
        aria-label="Vivo style game booster sidebar"
        onClick={(e) => e.stopPropagation()}
        onPointerDown={handleSidebarPointerDown}
        onPointerMove={handleSidebarPointerMove}
        onPointerUp={handleSidebarPointerUp}
        onPointerCancel={handleSidebarPointerUp}
        style={{
          width: `${SIDEBAR_WIDTH}px`,
          transform: drawerTranslate,
          transition:
            dragOffset !== null
              ? 'none'
              : 'transform 220ms cubic-bezier(0.16, 1, 0.3, 1)',
        }}
        className="fixed left-0 sm:left-3 top-2 bottom-2 z-50 max-w-[86vw] overflow-y-auto rounded-r-2xl sm:rounded-2xl bg-[#10141C]/95 backdrop-blur-2xl border border-white/[0.12] p-4 shadow-2xl flex flex-col justify-between gap-4 touch-pan-y"
      >
        <div className="space-y-4">
          {/* Sidebar Header */}
          <div className="flex items-start justify-between gap-3 border-b border-white/[0.08] pb-3">
            <div className="min-w-0">
              <p className="text-[11px] font-medium uppercase tracking-wider text-slate-400">
                Ultra Game Sidebar
              </p>
              <h2 className="mt-0.5 text-base font-bold text-white truncate">
                {game.name}
              </h2>
            </div>
            <button
              type="button"
              onClick={() => setSidebarOpen(false)}
              aria-label="Hide sidebar"
              className="min-h-[34px] min-w-[34px] inline-flex items-center justify-center rounded-lg bg-white/[0.06] text-slate-300 hover:bg-white/[0.12] hover:text-white transition-colors cursor-pointer shrink-0"
            >
              <X className="w-4 h-4" />
            </button>
          </div>

          {/* Vivo Multi-Turbo FPS / CPU / GPU / RAM Telemetry Bars */}
          <div className="rounded-xl bg-[#090B10]/90 border border-white/[0.07] p-3 space-y-2.5">
            <div className="grid grid-cols-4 gap-1.5 text-center">
              <div>
                <span className="text-[10px] text-slate-400 block">FPS</span>
                <span className="font-mono text-base font-bold tabular-nums text-white">
                  {liveFps}
                </span>
              </div>
              <div>
                <span className="text-[10px] text-slate-400 block">CPU</span>
                <span className={`font-mono text-base font-bold tabular-nums ${profile.accentTextClass}`}>
                  {profile.cpuPercent}%
                </span>
              </div>
              <div>
                <span className="text-[10px] text-slate-400 block">GPU</span>
                <span className={`font-mono text-base font-bold tabular-nums ${profile.accentTextClass}`}>
                  {profile.gpuPercent}%
                </span>
              </div>
              <div>
                <span className="text-[10px] text-slate-400 block">RAM</span>
                <span className="font-mono text-base font-bold tabular-nums text-emerald-400">
                  {effectiveRamFree}M
                </span>
              </div>
            </div>

            <div className="grid grid-cols-2 gap-2 border-t border-white/[0.06] pt-2 text-[11px]">
              <div className="flex items-center justify-between gap-1.5 rounded-lg bg-white/[0.03] px-2.5 py-1.5">
                <span className="inline-flex items-center gap-1 text-slate-400">
                  <Clock className="w-3 h-3 text-sky-400" />
                  Time
                </span>
                <span className="font-mono font-semibold text-white tabular-nums">
                  {telemetry.timeLabel}
                </span>
              </div>
              <div className="flex items-center justify-between gap-1.5 rounded-lg bg-white/[0.03] px-2.5 py-1.5">
                <span className="inline-flex items-center gap-1 text-slate-400">
                  {telemetry.batteryCharging ? (
                    <BatteryCharging className="w-3 h-3 text-emerald-400" />
                  ) : (
                    <Battery className="w-3 h-3 text-emerald-400" />
                  )}
                  Battery
                </span>
                <span className="font-mono font-semibold text-emerald-400 tabular-nums">
                  {telemetry.batteryPercent !== null
                    ? `${telemetry.batteryPercent}%${telemetry.batteryCharging ? '+' : ''}`
                    : '--%'}
                </span>
              </div>
            </div>

            <div className="space-y-1.5 pt-1">
              <div className="flex items-center justify-between text-[10px] text-slate-400">
                <span>Helio G36 & PowerVR load</span>
                <span className="font-mono tabular-nums">{profile.cpuClockEst}</span>
              </div>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-white/[0.08]">
                <div
                  className="h-full rounded-full transition-all duration-300"
                  style={{ width: `${profile.cpuPercent}%`, backgroundColor: profile.accentHex }}
                />
              </div>
              <div className="flex items-center justify-between text-[10px] text-slate-400">
                <span>2 GB LPDDR4X available</span>
                <span className="font-mono tabular-nums">{ramFreePercent}%</span>
              </div>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-white/[0.08]">
                <div
                  className="h-full rounded-full bg-emerald-400 transition-all duration-300"
                  style={{ width: `${ramFreePercent}%` }}
                />
              </div>
            </div>
          </div>

          {/* Separate Manual Background Apps Option (Non-system apps only) */}
          <div className="rounded-xl bg-[#090B10]/90 border border-white/[0.07]">
            <button
              type="button"
              onClick={() => setBgDrawerOpen((prev) => !prev)}
              className="flex w-full items-center justify-between gap-2 px-3 py-2.5 text-left cursor-pointer"
            >
              <div className="flex items-center gap-2 min-w-0">
                <Layers className="w-3.5 h-3.5 text-slate-300 shrink-0" />
                <div className="min-w-0">
                  <p className="text-xs font-semibold text-white truncate">
                    Background apps ({runningBgApps.length} running)
                  </p>
                  <p className="text-[10px] text-slate-400 truncate">
                    Non-system only · System apps protected
                  </p>
                </div>
              </div>
              {bgDrawerOpen ? (
                <ChevronUp className="w-4 h-4 text-slate-400 shrink-0" />
              ) : (
                <ChevronDown className="w-4 h-4 text-slate-400 shrink-0" />
              )}
            </button>

            {bgDrawerOpen && (
              <div className="border-t border-white/[0.07] p-2.5 space-y-2">
                {runningBgApps.length === 0 ? (
                  <p className="py-2 text-center text-[11px] text-slate-400">
                    All listed non-system apps stopped.
                  </p>
                ) : (
                  <div className="max-h-40 overflow-y-auto divide-y divide-white/[0.05] pr-1">
                    {bgApps.map((app) => (
                      <div
                        key={app.id}
                        className="flex items-center justify-between gap-2 py-1.5"
                      >
                        <div className="min-w-0">
                          <p className="text-xs font-medium text-slate-200 truncate">
                            {app.name}
                          </p>
                          <p className="font-mono text-[10px] text-slate-400 tabular-nums">
                            {app.running ? 'Normal' : 'Restricted'} · {app.ramMb} MB
                          </p>
                        </div>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => {
                              onToggleRestrictDuringGame(app.id);
                              showPrompt(
                                !app.restrictDuringGame
                                  ? `${app.name} restricted in game`
                                  : `${app.name} returned to normal`,
                                !app.restrictDuringGame
                                  ? 'Blocked while gaming · Returns to normal on exit'
                                  : 'Allowed in background',
                              );
                            }}
                            className={`min-h-[26px] rounded-md px-2 text-[10px] font-semibold transition-colors cursor-pointer border ${
                              app.restrictDuringGame
                                ? 'bg-sky-500/20 border-sky-500/50 text-sky-300'
                                : 'bg-white/[0.05] border-white/[0.1] text-slate-400 hover:text-white'
                            }`}
                          >
                            {app.restrictDuringGame ? 'Restricted' : 'Restrict'}
                          </button>
                          {app.running && (
                            <button
                              type="button"
                              onClick={() => {
                                onStopBgApp(app.id);
                                showPrompt(
                                  `${app.name} stopped`,
                                  `Freed ~${app.ramMb} MB · System apps untouched`,
                                );
                              }}
                              aria-label={`Stop ${app.name}`}
                              className="min-h-[26px] inline-flex items-center justify-center rounded-md bg-white/[0.06] px-2 text-[10px] text-slate-300 hover:bg-emerald-500 hover:text-[#0B0D10] transition-colors cursor-pointer"
                            >
                              <Square className="w-2.5 h-2.5 fill-current" />
                            </button>
                          )}
                        </div>
                      </div>
                    ))}
                  </div>
                )}

                <div className="flex items-center justify-between gap-2 pt-1 border-t border-white/[0.06]">
                  <span className="text-[10px] text-slate-400">
                    Restores on Exit Game
                  </span>
                  {runningBgApps.length > 0 && (
                    <button
                      type="button"
                      onClick={() => {
                        const ids = runningBgApps.map((a) => a.id);
                        onStopMultipleBgApps(ids);
                        showPrompt(
                          `Stopped ${ids.length} non-system apps`,
                          'System apps left untouched',
                        );
                      }}
                      className="text-[10px] font-medium text-emerald-400 hover:text-emerald-300 cursor-pointer"
                    >
                      Stop all
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={onOpenAppsManager}
                    className="ml-auto text-[11px] font-medium text-slate-300 hover:text-white cursor-pointer"
                  >
                    Full list →
                  </button>
                </div>
              </div>
            )}
          </div>

          {/* Vivo-Style 3-Mode Selector (Normal / Balanced / Monster) */}
          <div>
            <p className="text-[11px] font-medium text-slate-400 mb-2">
              Performance mode
            </p>
            <div className="grid grid-cols-3 gap-1.5">
              {MODE_ORDER.map((id) => {
                const m = MODE_PROFILES[id];
                const active = id === mode;
                const Icon = id === 'monster' ? Flame : id === 'balanced' ? Gauge : Cpu;
                return (
                  <button
                    key={id}
                    type="button"
                    onClick={() => handleModeSwitchInSidebar(id)}
                    className={`flex flex-col items-center justify-center gap-1 rounded-xl border py-2.5 px-1.5 text-center transition-all cursor-pointer ${
                      active
                        ? `bg-[#1B222D] ${m.accentBorderClass} text-white`
                        : 'bg-white/[0.03] border-white/[0.07] text-slate-400 hover:bg-white/[0.07] hover:text-slate-200'
                    }`}
                  >
                    <Icon
                      className="w-4 h-4"
                      style={active ? { color: m.accentHex } : undefined}
                    />
                    <span className="text-xs font-semibold">{m.label}</span>
                    <span className="font-mono text-[10px] tabular-nums opacity-80">
                      {m.cpuPercent}%
                    </span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Refresh Rate Switch */}
          <div>
            <div className="flex items-center justify-between text-[11px] text-slate-400 mb-1.5">
              <span>Refresh rate</span>
              <span className="font-mono tabular-nums text-slate-300">{settings.refreshTarget} Hz</span>
            </div>
            <div className="grid grid-cols-3 gap-1 rounded-xl bg-[#090B10] p-1">
              {REFRESH_CHOICES.map((hz) => {
                const active = settings.refreshTarget === hz;
                return (
                  <button
                    key={hz}
                    type="button"
                    onClick={() => handleRefreshSwitchInSidebar(hz)}
                    className={`min-h-[36px] rounded-lg font-mono text-xs font-semibold tabular-nums transition-colors cursor-pointer ${
                      active
                        ? 'bg-[#202734] text-white'
                        : 'text-slate-400 hover:text-slate-200'
                    }`}
                  >
                    {hz} Hz
                  </button>
                );
              })}
            </div>
          </div>

          {/* Render Scale Switch */}
          <div>
            <div className="flex items-center justify-between text-[11px] text-slate-400 mb-1.5">
              <span>Resolution scale</span>
              <span className="font-mono tabular-nums text-slate-300">
                {getResolutionString(settings.downscaleFactor)}
              </span>
            </div>
            <div className="grid grid-cols-4 gap-1 rounded-xl bg-[#090B10] p-1">
              {SCALE_CHOICES.map((scale) => {
                const active = Math.abs(settings.downscaleFactor - scale) < 0.01;
                return (
                  <button
                    key={scale}
                    type="button"
                    onClick={() => onUpdateSettings({ downscaleFactor: scale })}
                    className={`min-h-[34px] rounded-lg font-mono text-[11px] font-medium tabular-nums transition-colors cursor-pointer ${
                      active
                        ? 'bg-[#202734] text-white'
                        : 'text-slate-400 hover:text-slate-200'
                    }`}
                  >
                    {scale.toFixed(2)}×
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        {/* Bottom Actions (DND Block/Unblock + Clear Cache + Copy ADB + Exit) */}
        <div className="space-y-2 border-t border-white/[0.08] pt-3">
          <button
            type="button"
            onClick={handleToggleDndInSidebar}
            aria-pressed={settings.blockNotificationsDnd}
            className={`min-h-[40px] w-full inline-flex items-center justify-between gap-2 rounded-xl border px-3.5 py-2 text-xs font-medium transition-colors cursor-pointer ${
              settings.blockNotificationsDnd
                ? 'bg-sky-500/15 border-sky-500/45 text-sky-200'
                : 'bg-white/[0.05] border-white/[0.08] text-slate-300 hover:bg-white/[0.09] hover:text-white'
            }`}
          >
            <span className="inline-flex items-center gap-2">
              {settings.blockNotificationsDnd ? (
                <BellOff className="w-3.5 h-3.5 text-sky-400" />
              ) : (
                <Bell className="w-3.5 h-3.5 text-slate-400" />
              )}
              <span>
                {settings.blockNotificationsDnd
                  ? 'Notifications blocked (DND ON)'
                  : 'Notifications normal (DND OFF)'}
              </span>
            </span>
            <span className="font-mono text-[11px] font-semibold">
              {settings.blockNotificationsDnd ? 'Unblock' : 'Block'}
            </span>
          </button>

          <button
            type="button"
            onClick={handleClearCache}
            className="min-h-[42px] w-full inline-flex items-center justify-center gap-2 rounded-xl px-4 py-2 text-xs font-semibold text-[#0B0D10] transition-transform active:scale-[0.98] cursor-pointer"
            style={{ backgroundColor: profile.accentHex }}
          >
            <Trash2 className="w-3.5 h-3.5" />
            Clear cache & sweep RAM
          </button>

          <div className="grid grid-cols-2 gap-2">
            <button
              type="button"
              onClick={handleCopySidebarScript}
              className="min-h-[38px] inline-flex items-center justify-center gap-1.5 rounded-xl bg-white/[0.07] px-3 text-xs font-medium text-slate-200 hover:bg-white/[0.12] transition-colors cursor-pointer"
            >
              {copiedScript ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-400" />
                  Copied
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" />
                  ADB Script
                </>
              )}
            </button>
            <button
              type="button"
              onClick={onClose}
              className="min-h-[38px] inline-flex items-center justify-center rounded-xl bg-white/[0.05] px-3 text-xs font-medium text-slate-300 hover:bg-white/[0.1] hover:text-white transition-colors cursor-pointer"
            >
              Exit Game
            </button>
          </div>
        </div>
      </aside>
    </div>
  );
}
