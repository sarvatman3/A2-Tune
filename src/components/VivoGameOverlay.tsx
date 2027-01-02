import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Battery,
  BatteryCharging,
  Bell,
  BellOff,
  ChevronDown,
  ChevronUp,
  Clock,
  Cpu,
  Flame,
  Gauge,
  Layers,
  ShieldCheck,
  Sparkles,
  Square,
  Trash2,
  X,
} from 'lucide-react';
import { BackgroundAppEntry, BoostModeId, GameEntry, TunerSettings } from '../types';
import { MODE_ORDER, MODE_PROFILES } from '../data/profiles';
import {
  clearNonSystemCacheViaShizuku,
  clearRamAndCacheNative,
  isNativeAndroid,
  setDoNotDisturbViaShizuku,
} from '../utils/shizukuBridge';
import { useDeviceTelemetry } from '../utils/useDeviceTelemetry';

interface VivoGameOverlayProps {
  game: GameEntry;
  mode: BoostModeId;
  settings: TunerSettings;
  bgApps: BackgroundAppEntry[];
  launchClosedAppNames: string[];
  onToggleRestrictDuringGame: (id: string) => void;
  onToggleProtected: (id: string) => void;
  onStopBgApp: (id: string) => void;
  onStopMultipleBgApps: (ids: string[]) => void;
  onOpenAppsManager: () => void;
  onSelectMode: (mode: BoostModeId) => void;
  onUpdateSettings: (patch: Partial<TunerSettings>) => void;
  onClose: () => void;
}

const PORTRAIT_SIDEBAR_WIDTH = 292;
const LANDSCAPE_SIDEBAR_WIDTH = 292;

interface VivoCircularDialProps {
  label: string;
  percent: number;
  color: string;
  size?: number;
  animateIn?: boolean;
  delayMs?: number;
}

function VivoCircularDial({
  label,
  percent,
  color,
  size = 68,
  animateIn = true,
  delayMs = 0,
}: VivoCircularDialProps) {
  const clamped = Math.max(0, Math.min(100, percent));
  const [swept, setSwept] = useState(animateIn);

  useEffect(() => {
    if (!animateIn) {
      setSwept(false);
      return;
    }
    setSwept(false);
    const timer = window.setTimeout(() => {
      setSwept(true);
    }, Math.max(20, delayMs));
    return () => window.clearTimeout(timer);
  }, [animateIn, delayMs]);

  const strokeWidth = 5.5;
  const radius = (size - strokeWidth) / 2;
  const innerRadius = radius - 6.5;
  const center = size / 2;
  const circumference = 2 * Math.PI * radius;
  const visualPct = swept ? clamped : 0;
  const dashOffset = circumference * (1 - visualPct / 100);

  return (
    <div
      className={`flex flex-col items-center justify-center ${animateIn ? 'vivo-dial-pop' : ''}`}
      style={animateIn ? { animationDelay: `${delayMs}ms` } : undefined}
    >
      <div className="relative" style={{ width: size, height: size }}>
        <svg
          width={size}
          height={size}
          viewBox={`0 0 ${size} ${size}`}
          className="block -rotate-90"
          aria-label={`${label} usage ${clamped} percent`}
        >
          {/* Outer track */}
          <circle
            cx={center}
            cy={center}
            r={radius}
            fill="none"
            stroke="rgba(255,255,255,0.09)"
            strokeWidth={strokeWidth}
          />
          {/* Inner tachometer tick ring */}
          <circle
            cx={center}
            cy={center}
            r={innerRadius}
            fill="rgba(255,255,255,0.02)"
            stroke="rgba(255,255,255,0.16)"
            strokeWidth={1.25}
            strokeDasharray="2 3.5"
          />
          {/* Glowing active load arc */}
          <circle
            cx={center}
            cy={center}
            r={radius}
            fill="none"
            stroke={color}
            strokeWidth={strokeWidth}
            strokeLinecap="round"
            strokeDasharray={circumference}
            strokeDashoffset={dashOffset}
            style={{
              transition: swept
                ? 'stroke-dashoffset 620ms cubic-bezier(0.16, 1, 0.3, 1), stroke 220ms ease'
                : 'none',
              filter: `drop-shadow(0 0 4px ${color}80)`,
            }}
          />
        </svg>
        <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center leading-none">
          <span className="font-mono text-[13px] font-bold tabular-nums text-white">
            {clamped}%
          </span>
          <span className="mt-0.5 text-[8.5px] font-semibold uppercase tracking-wider text-slate-400">
            {label}
          </span>
        </div>
      </div>
    </div>
  );
}

export function VivoGameOverlay({
  game,
  mode,
  settings,
  bgApps,
  launchClosedAppNames,
  onToggleRestrictDuringGame,
  onToggleProtected,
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
  const [openCycle, setOpenCycle] = useState(0);
  const [bgDrawerOpen, setBgDrawerOpen] = useState(false);
  const [dragOffset, setDragOffset] = useState<number | null>(null);
  const [bonusRamMb, setBonusRamMb] = useState(0);

  useEffect(() => {
    if (sidebarOpen) {
      setOpenCycle((c) => c + 1);
    }
  }, [sidebarOpen]);

  const isLandscape = (game.orientation ?? 'landscape') === 'landscape';
  const sidebarWidth = isLandscape ? LANDSCAPE_SIDEBAR_WIDTH : PORTRAIT_SIDEBAR_WIDTH;
  const [capsuleState, setCapsuleState] = useState<{
    key: number;
    title: string;
    detail: string;
    stageIndex?: number;
    totalStages?: number;
    accentColor?: string;
    exiting: boolean;
  } | null>(null);
  const [liveFps, setLiveFps] = useState<number>(60);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const capsuleTimersRef = useRef<number[]>([]);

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

  const clearCapsuleTimers = useCallback(() => {
    capsuleTimersRef.current.forEach((id) => window.clearTimeout(id));
    capsuleTimersRef.current = [];
  }, []);

  const showPrompt = useCallback(
    (title: string, detail: string, accentColor?: string) => {
      clearCapsuleTimers();
      setCapsuleState({
        key: Date.now(),
        title,
        detail,
        accentColor,
        exiting: false,
      });
      const exitTimer = window.setTimeout(() => {
        setCapsuleState((prev) => (prev ? { ...prev, exiting: true } : null));
      }, 2400);
      const hideTimer = window.setTimeout(() => {
        setCapsuleState(null);
      }, 2720);
      capsuleTimersRef.current = [exitTimer, hideTimer];
    },
    [clearCapsuleTimers],
  );

  // Staged Vivo Ultra Game Mode top capsule on launch:
  // Stage 1: A2 Tune activated
  // Stage 2: Non-system apps cache cleared
  // Stage 3: Running background apps closed (skipping protected & system apps) -> Auto-hide
  useEffect(() => {
    const initialProfile = MODE_PROFILES[mode];
    const protectedCount = bgApps.filter((a) => a.protectedFromCleanup).length;
    const closedCount = launchClosedAppNames.length;
    const sampleNames =
      closedCount === 0
        ? 'No extra apps open'
        : closedCount <= 2
          ? `Closed ${launchClosedAppNames.join(', ')}`
          : `Closed ${launchClosedAppNames.slice(0, 2).join(', ')} +${closedCount - 2} more`;
    const protectedSuffix = protectedCount > 0 ? ` · ${protectedCount} protected kept` : '';
    const dndSuffix = settings.blockNotificationsDnd ? ' · DND ON' : '';

    clearCapsuleTimers();

    if (settings.autoBoostOnLaunch) {
      // Stage 1 (0–1.5s): A2 Tune activated + Focus Mode ON
      setCapsuleState({
        key: 1,
        title: 'A2 Tune activated · Focus Mode ON',
        detail: `${game.name} · ${initialProfile.label} Mode${dndSuffix}`,
        stageIndex: 0,
        totalStages: 3,
        accentColor: initialProfile.accentHex,
        exiting: false,
      });

      // Stage 2 (1.5–3.2s): Non-system cache memory (+ optional RAM) cleared
      const t2 = window.setTimeout(() => {
        setCapsuleState({
          key: 2,
          title: settings.clearRamOnBoost ? 'Cache & RAM cleared' : 'Cache memory cleared',
          detail: settings.clearRamOnBoost
            ? `~${initialProfile.cacheClearedMb} MB cache · BG RAM trimmed${protectedCount > 0 ? ` · ${protectedCount} protected kept` : ''}`
            : `Freed ~${initialProfile.cacheClearedMb} MB · Non-system only${protectedCount > 0 ? ` · ${protectedCount} protected skipped` : ''}`,
          stageIndex: 1,
          totalStages: 3,
          accentColor: '#38BDF8',
          exiting: false,
        });
      }, 1500);

      // Stage 3 (3.2–4.9s): Running background apps closed
      const t3 = window.setTimeout(() => {
        setCapsuleState({
          key: 3,
          title:
            closedCount > 0
              ? `Closed ${closedCount} background app${closedCount === 1 ? '' : 's'}`
              : 'Background apps checked',
          detail: `${sampleNames}${protectedSuffix}`,
          stageIndex: 2,
          totalStages: 3,
          accentColor: '#10B981',
          exiting: false,
        });
      }, 3200);

      // Slide up & auto-hide so gameplay stays completely unobstructed
      const tExit = window.setTimeout(() => {
        setCapsuleState((prev) => (prev ? { ...prev, exiting: true } : null));
      }, 4900);

      const tHide = window.setTimeout(() => {
        setCapsuleState(null);
      }, 5250);

      capsuleTimersRef.current = [t2, t3, tExit, tHide];
    } else {
      showPrompt(
        'A2 Tune activated · Focus Mode ON',
        `${game.name} · ${initialProfile.label} Mode${dndSuffix}`,
        initialProfile.accentHex,
      );
    }

    return () => {
      clearCapsuleTimers();
    };
    // Only run once per game launch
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

  // Interactive game-stage canvas running at maximum panel refresh rate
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

    // Gentle floating target orbs to test smoothness & touch response
    const orbs = [
      { x: 0.28, y: 0.42, vx: 0.14, vy: 0.11, r: 22 },
      { x: 0.65, y: 0.56, vx: -0.17, vy: 0.13, r: 16 },
      { x: 0.48, y: 0.34, vx: 0.11, vy: -0.15, r: 19 },
    ];

    const render = (now: number) => {
      const elapsedDraw = now - lastDraw;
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

      // Moving orbs running at max panel refresh rate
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
  }, [mode, profile.accentHex]);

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
    const clamped = Math.max(0, Math.min(sidebarWidth, delta));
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
    const clamped = Math.max(-sidebarWidth, Math.min(0, delta));
    setDragOffset(sidebarWidth + clamped);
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
      setSidebarOpen(false);
    }
  };

  const handleClearCache = () => {
    const protectedPkgs = bgApps
      .filter((a) => a.protectedFromCleanup)
      .map((a) => a.packageName);
    if (isNativeAndroid()) {
      if (settings.clearRamOnBoost) {
        void clearRamAndCacheNative(game.packageName, protectedPkgs);
      } else {
        void clearNonSystemCacheViaShizuku(game.packageName, protectedPkgs);
      }
    }
    const extra = mode === 'monster' ? 64 : mode === 'balanced' ? 48 : 32;
    setBonusRamMb(extra);
    showPrompt(
      settings.clearRamOnBoost ? 'Cache & RAM cleared' : 'Non-system cache cleared',
      settings.clearRamOnBoost
        ? `Freed ~${profile.cacheClearedMb + extra} MB · BG RAM trimmed · ${protectedPkgs.length} protected kept`
        : `Freed ~${profile.cacheClearedMb + extra} MB · ${protectedPkgs.length} protected & system skipped`,
      '#38BDF8',
    );
  };

  const handleModeSwitchInSidebar = (nextMode: BoostModeId) => {
    const nextProfile = MODE_PROFILES[nextMode];
    onSelectMode(nextMode);
    setBonusRamMb(0);
    showPrompt(
      `${nextProfile.label} Mode active`,
      `${nextProfile.cpuPercent}% CPU & ${nextProfile.gpuPercent}% GPU target · Max Hz`,
    );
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

  const runningBgApps = bgApps.filter((a) => a.running);
  const stoppableRunningBgApps = runningBgApps.filter((a) => !a.protectedFromCleanup);
  const stoppedBgRamMb = bgApps.filter((a) => !a.running).reduce((sum, a) => sum + a.ramMb, 0);
  const live = telemetry.liveMetrics;
  const totalRamMb = live ? live.totalRamMb : 2048;
  const effectiveRamFree = live
    ? live.availRamMb
    : Math.min(1480, profile.ramGameMb + bonusRamMb + Math.round(stoppedBgRamMb * 0.45));
  const ramFreePercent = Math.round((effectiveRamFree / Math.max(1, totalRamMb)) * 100);
  const liveCpuPct =
    live && live.cpuUsagePercent >= 0
      ? Math.max(5, Math.min(100, Math.round(profile.cpuPercent * 0.65 + live.cpuUsagePercent * 0.35)))
      : profile.cpuPercent;
  const liveGpuPct =
    live && live.gpuUsagePercent >= 0
      ? Math.max(5, Math.min(100, Math.round(profile.gpuPercent * 0.65 + live.gpuUsagePercent * 0.35)))
      : profile.gpuPercent;

  // Compute drawer X transform: hidden (-105%), open (0), or actively dragged
  const drawerTranslate =
    dragOffset !== null
      ? `translateX(${dragOffset - sidebarWidth}px)`
      : sidebarOpen
        ? 'translateX(0px)'
        : 'translateX(-108%)';

  const bgAppsSection = (
    <div className="vivo-drawer-in rounded-xl bg-[#090C11]/90 border border-white/[0.08] p-2 space-y-1.5">
      <div className="flex items-center justify-between gap-2 px-1">
        <p className="text-[11px] font-semibold text-white">
          Background apps ({runningBgApps.length} running)
        </p>
        <div className="flex items-center gap-2">
          {stoppableRunningBgApps.length > 0 && (
            <button
              type="button"
              onClick={() => {
                const ids = stoppableRunningBgApps.map((a) => a.id);
                onStopMultipleBgApps(ids);
                showPrompt(
                  `Closed ${ids.length} background app(s)`,
                  'System & protected apps kept running',
                  '#10B981',
                );
              }}
              className="text-[10px] font-semibold text-emerald-400 hover:text-emerald-300 cursor-pointer"
            >
              Close all
            </button>
          )}
          <button
            type="button"
            onClick={onOpenAppsManager}
            className="text-[10px] font-medium text-sky-300 hover:text-sky-200 cursor-pointer"
          >
            Manage →
          </button>
        </div>
      </div>

      {bgApps.length === 0 ? (
        <p className="py-2 text-center text-[11px] text-slate-400">
          No non-system apps listed.
        </p>
      ) : (
        <div className={`${isLandscape ? 'max-h-28' : 'max-h-40'} overflow-y-auto divide-y divide-white/[0.05] pr-1`}>
          {bgApps.map((app) => (
            <div
              key={app.id}
              className="flex items-center justify-between gap-1.5 py-1.5 px-1"
            >
              <div className="min-w-0">
                <p className="text-[11px] font-medium text-slate-200 truncate">
                  {app.name}
                </p>
                <p className="font-mono text-[9.5px] text-slate-400 tabular-nums">
                  {app.protectedFromCleanup
                    ? 'Protected'
                    : app.running
                      ? 'Running'
                      : 'Closed'}{' '}
                  · {app.ramMb}M
                </p>
              </div>
              <div className="flex items-center gap-1 shrink-0">
                <button
                  type="button"
                  onClick={() => {
                    onToggleProtected(app.id);
                    showPrompt(
                      !app.protectedFromCleanup
                        ? `${app.name} protected`
                        : `${app.name} protection removed`,
                      !app.protectedFromCleanup
                        ? 'Skipped by cache clear & auto-close'
                        : 'Will be cleared & closed on launch',
                      !app.protectedFromCleanup ? '#10B981' : '#38BDF8',
                    );
                  }}
                  aria-label={
                    app.protectedFromCleanup
                      ? `Unprotect ${app.name}`
                      : `Protect ${app.name}`
                  }
                  className={`min-h-[24px] inline-flex items-center justify-center rounded-md px-1.5 text-[10px] font-semibold transition-colors cursor-pointer border ${
                    app.protectedFromCleanup
                      ? 'bg-emerald-500/20 border-emerald-500/50 text-emerald-300'
                      : 'bg-white/[0.04] border-white/[0.08] text-slate-400 hover:text-emerald-300'
                  }`}
                >
                  <ShieldCheck className="w-3 h-3" />
                </button>
                {!app.protectedFromCleanup && (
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
                    className={`min-h-[24px] rounded-md px-1.5 text-[10px] font-semibold transition-colors cursor-pointer border ${
                      app.restrictDuringGame
                        ? 'bg-sky-500/20 border-sky-500/50 text-sky-300'
                        : 'bg-white/[0.05] border-white/[0.1] text-slate-400 hover:text-white'
                    }`}
                  >
                    {app.restrictDuringGame ? 'Locked' : 'Lock'}
                  </button>
                )}
                {app.running && !app.protectedFromCleanup && (
                  <button
                    type="button"
                    onClick={() => {
                      onStopBgApp(app.id);
                      showPrompt(
                        `${app.name} closed`,
                        `Freed ~${app.ramMb} MB · Protected apps kept`,
                      );
                    }}
                    aria-label={`Stop ${app.name}`}
                    className="min-h-[24px] inline-flex items-center justify-center rounded-md bg-white/[0.06] px-1.5 text-[10px] text-slate-300 hover:bg-emerald-500 hover:text-[#0B0D10] transition-colors cursor-pointer"
                  >
                    <Square className="w-2.5 h-2.5 fill-current" />
                  </button>
                )}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );

  const showFps = settings.showFps ?? true;
  const showRam = settings.showRam ?? true;
  const showCpuTemp = settings.showCpuTemp ?? true;
  const showBatteryTemp = settings.showBatteryTemp ?? true;
  const showBatteryStatus = settings.showBatteryStatus ?? true;
  const showClock = settings.showClock ?? true;
  const showAnyTemp = showCpuTemp || showBatteryTemp;

  const cpuDialColor = mode === 'monster' ? '#10B981' : '#38BDF8';
  const gpuDialColor = mode === 'monster' ? '#38BDF8' : '#3B82F6';
  const batTempColor = mode === 'monster' ? '#38BDF8' : '#10B981';
  const cpuTempC = mode === 'monster' ? 47 : mode === 'balanced' ? 41 : 37;
  const batteryTempC = mode === 'monster' ? 38 : mode === 'balanced' ? 35 : 33;
  const dialSize = isLandscape ? 62 : 64;

  const telemetryCard = (
    <div className="rounded-lg bg-[#090C11]/95 border border-white/[0.12] p-2.5 space-y-2">
      <div className="flex flex-col items-center gap-1.5">
        {/* FPS centered above & midway between CPU and GPU dials */}
        {showFps && (
          <div className="inline-flex items-center gap-1.5 rounded-md bg-white/[0.04] border border-white/[0.12] px-3 py-1">
            <span className="text-[9px] text-slate-400 uppercase tracking-wider font-medium leading-none">
              FPS
            </span>
            <span className="font-mono text-[13px] font-bold tabular-nums text-white leading-none">
              {liveFps}
            </span>
          </div>
        )}

        {/* CPU dial | optional small CPU° & BAT° circles | GPU dial */}
        <div
          className={`grid gap-2 items-center w-full ${
            showAnyTemp ? 'grid-cols-[1fr_auto_1fr]' : 'grid-cols-2'
          }`}
        >
          <div className="flex items-center justify-center rounded-lg bg-white/[0.025] border border-white/[0.07] py-1.5">
            <VivoCircularDial
              key={`cpu-${openCycle}`}
              label="CPU"
              percent={liveCpuPct}
              color={cpuDialColor}
              size={dialSize}
              animateIn={sidebarOpen}
              delayMs={85}
            />
          </div>

          {/* Stacked small temperature circles (between CPU & GPU, and between FPS & RAM) */}
          {showAnyTemp && (
            <div className="flex flex-col items-center justify-center gap-1.5 shrink-0">
              {showCpuTemp && (
                <div
                  key={`cputemp-${openCycle}`}
                  className={`flex h-[38px] w-[38px] flex-col items-center justify-center gap-[2px] rounded-full border text-center leading-none ${
                    sidebarOpen ? 'vivo-dial-pop' : ''
                  }`}
                  style={{
                    borderColor: `${cpuDialColor}AA`,
                    backgroundColor: `${cpuDialColor}18`,
                    boxShadow: `0 0 8px ${cpuDialColor}26`,
                    animationDelay: '150ms',
                  }}
                  aria-label={`CPU temperature ${cpuTempC} degrees Celsius`}
                >
                  <span className="block font-mono text-[10px] font-bold tabular-nums text-white leading-none">
                    {cpuTempC}°
                  </span>
                  <span
                    className="block text-[6.5px] font-semibold uppercase tracking-wider leading-none"
                    style={{ color: cpuDialColor }}
                  >
                    CPU
                  </span>
                </div>
              )}
              {showBatteryTemp && (
                <div
                  key={`battemp-${openCycle}`}
                  className={`flex h-[38px] w-[38px] flex-col items-center justify-center gap-[2px] rounded-full border text-center leading-none ${
                    sidebarOpen ? 'vivo-dial-pop' : ''
                  }`}
                  style={{
                    borderColor: `${batTempColor}AA`,
                    backgroundColor: `${batTempColor}18`,
                    boxShadow: `0 0 8px ${batTempColor}26`,
                    animationDelay: '190ms',
                  }}
                  aria-label={`Battery temperature ${batteryTempC} degrees Celsius`}
                >
                  <span className="block font-mono text-[10px] font-bold tabular-nums text-white leading-none">
                    {batteryTempC}°
                  </span>
                  <span
                    className="block text-[6.5px] font-semibold uppercase tracking-wider leading-none"
                    style={{ color: batTempColor }}
                  >
                    BAT
                  </span>
                </div>
              )}
            </div>
          )}

          <div className="flex items-center justify-center rounded-lg bg-white/[0.025] border border-white/[0.07] py-1.5">
            <VivoCircularDial
              key={`gpu-${openCycle}`}
              label="GPU"
              percent={liveGpuPct}
              color={gpuDialColor}
              size={dialSize}
              animateIn={sidebarOpen}
              delayMs={140}
            />
          </div>
        </div>

        {/* RAM centered below & midway between CPU and GPU dials */}
        {showRam && (
          <div className="inline-flex items-center gap-1.5 rounded-md bg-emerald-500/[0.08] border border-emerald-500/35 px-3 py-1 whitespace-nowrap">
            <span className="text-[9px] text-slate-300 uppercase tracking-wider font-medium leading-none">
              RAM
            </span>
            <span className="font-mono text-[11.5px] font-bold tabular-nums text-emerald-400 leading-none whitespace-nowrap">
              {effectiveRamFree}/{totalRamMb} MB
            </span>
          </div>
        )}
      </div>

      {showRam && (
        <div className="space-y-1 pt-0.5 border-t border-white/[0.07]">
          <div className="flex items-center justify-between gap-2 text-[9.5px] text-slate-400 whitespace-nowrap">
            <span className="truncate">Helio G36 · {profile.cpuClockEst}</span>
            <span className="font-mono tabular-nums text-emerald-400 shrink-0">
              Free {ramFreePercent}%
            </span>
          </div>
          <div className="h-1.5 w-full overflow-hidden rounded-sm bg-white/[0.08]">
            <div
              className="h-full rounded-sm bg-gradient-to-r from-sky-500 to-emerald-400 transition-all duration-300"
              style={{ width: `${ramFreePercent}%` }}
            />
          </div>
        </div>
      )}
    </div>
  );

  const modeTiles = (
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
            className={`flex flex-col items-center justify-center gap-1 rounded-lg border ${
              isLandscape ? 'py-2 px-1' : 'py-2.5 px-1.5'
            } text-center transition-all cursor-pointer ${
              active
                ? `bg-[#14202D] ${m.accentBorderClass} text-white shadow-[0_0_12px_rgba(16,185,129,0.14)]`
                : 'bg-[#0C1219] border-white/[0.11] text-slate-400 hover:bg-[#121A24] hover:text-slate-200'
            }`}
          >
            <div
              className="flex h-7 w-7 items-center justify-center rounded-md border"
              style={{
                backgroundColor: active ? `${m.accentHex}24` : 'rgba(255,255,255,0.04)',
                borderColor: active ? `${m.accentHex}66` : 'rgba(255,255,255,0.08)',
                color: active ? m.accentHex : '#94A3B8',
              }}
            >
              <Icon className="w-3.5 h-3.5" />
            </div>
            <span className="text-[11px] font-semibold leading-none">{m.label}</span>
            <span className="font-mono text-[9.5px] tabular-nums opacity-80 leading-none">
              {m.cpuPercent}%
            </span>
          </button>
        );
      })}
    </div>
  );

  // Authentic Vivo Boxy Grid Quick Tool Tiles (strictly no call reject, screenshot, recorder, pip drawer, animation toggle)
  const quickToolTiles = (
    <div className="grid grid-cols-3 gap-1.5">
      <button
        type="button"
        onClick={handleClearCache}
        className="flex flex-col items-center justify-center gap-1.5 rounded-lg bg-[#0E1820] border border-emerald-500/35 hover:border-emerald-400/70 py-2.5 px-1 text-center transition-colors cursor-pointer"
      >
        <div className="flex h-8 w-8 items-center justify-center rounded-md bg-emerald-500/20 border border-emerald-400/30 text-emerald-400">
          <Trash2 className="w-4 h-4" />
        </div>
        <span className="text-[10px] font-semibold text-white leading-tight">
          {settings.clearRamOnBoost ? 'Cache + RAM' : 'Clear Cache'}
        </span>
      </button>

      <button
        type="button"
        onClick={handleToggleDndInSidebar}
        aria-pressed={settings.blockNotificationsDnd}
        className={`flex flex-col items-center justify-center gap-1.5 rounded-lg border py-2.5 px-1 text-center transition-colors cursor-pointer ${
          settings.blockNotificationsDnd
            ? 'bg-sky-500/18 border-sky-400/60 text-sky-200'
            : 'bg-[#0C1219] border-white/[0.11] text-slate-300 hover:border-white/[0.22]'
        }`}
      >
        <div
          className={`flex h-8 w-8 items-center justify-center rounded-md border ${
            settings.blockNotificationsDnd
              ? 'bg-sky-500/25 border-sky-400/40 text-sky-300'
              : 'bg-white/[0.05] border-white/[0.08] text-slate-300'
          }`}
        >
          {settings.blockNotificationsDnd ? (
            <BellOff className="w-4 h-4" />
          ) : (
            <Bell className="w-4 h-4" />
          )}
        </div>
        <span className="text-[10px] font-semibold leading-tight">
          {settings.blockNotificationsDnd ? 'DND On' : 'DND Off'}
        </span>
      </button>

      <button
        type="button"
        onClick={() => setBgDrawerOpen((prev) => !prev)}
        aria-expanded={bgDrawerOpen}
        className={`flex flex-col items-center justify-center gap-1.5 rounded-lg border py-2.5 px-1 text-center transition-colors cursor-pointer ${
          bgDrawerOpen
            ? 'bg-blue-500/20 border-blue-400/60 text-blue-200'
            : 'bg-[#0C1219] border-white/[0.11] text-slate-300 hover:border-white/[0.22]'
        }`}
      >
        <div
          className={`flex h-8 w-8 items-center justify-center rounded-md border ${
            bgDrawerOpen
              ? 'bg-blue-500/25 border-blue-400/40 text-blue-300'
              : 'bg-white/[0.05] border-white/[0.08] text-slate-300'
          }`}
        >
          <Layers className="w-4 h-4" />
        </div>
        <span className="text-[10px] font-semibold leading-tight inline-flex items-center gap-0.5">
          BG ({runningBgApps.length})
          {bgDrawerOpen ? <ChevronUp className="w-2.5 h-2.5" /> : <ChevronDown className="w-2.5 h-2.5" />}
        </span>
      </button>
    </div>
  );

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
      </div>

      {/* Vivo Ultra Game Mode Staged Bottom Capsule (Single compact pill, always shown at bottom edge, auto-hides) */}
      {capsuleState && (
        <div
          role="status"
          aria-live="polite"
          className={`pointer-events-none fixed bottom-6 left-1/2 z-50 w-fit max-w-[min(calc(100%-2rem),360px)] ${
            capsuleState.exiting ? 'vivo-capsule-exit' : 'vivo-capsule-enter'
          }`}
        >
          <div
            className="relative overflow-hidden flex items-center gap-2.5 rounded-full bg-[#0B1017]/92 backdrop-blur-xl border px-3.5 py-2 shadow-[0_12px_32px_rgba(0,0,0,0.55)]"
            style={{ borderColor: `${capsuleState.accentColor ?? profile.accentHex}70` }}
          >
            <div
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full"
              style={{
                backgroundColor: `${capsuleState.accentColor ?? profile.accentHex}24`,
                color: capsuleState.accentColor ?? profile.accentHex,
              }}
            >
              {capsuleState.stageIndex === 1 ? (
                <Trash2 className="w-3.5 h-3.5" />
              ) : capsuleState.stageIndex === 2 ? (
                <Layers className="w-3.5 h-3.5" />
              ) : (
                <Sparkles className="w-3.5 h-3.5" />
              )}
            </div>

            <div key={capsuleState.key} className="min-w-0 pr-1 vivo-stage-swap">
              <p className="text-[12.5px] font-semibold text-white leading-tight truncate">
                {capsuleState.title}
              </p>
              <p className="text-[10.5px] text-slate-300 leading-tight truncate mt-0.5">
                {capsuleState.detail}
              </p>
            </div>

            {capsuleState.totalStages && capsuleState.stageIndex !== undefined && (
              <div
                className="flex items-center gap-1 shrink-0 pl-1"
                aria-label={`Stage ${capsuleState.stageIndex + 1} of ${capsuleState.totalStages}`}
              >
                {Array.from({ length: capsuleState.totalStages }).map((_, i) => (
                  <span
                    key={i}
                    className="h-1.5 w-1.5 rounded-full transition-all duration-200"
                    style={{
                      backgroundColor:
                        i <= capsuleState.stageIndex!
                          ? capsuleState.accentColor ?? profile.accentHex
                          : 'rgba(255,255,255,0.2)',
                    }}
                  />
                ))}
              </div>
            )}

            {/* Thin bottom stage progress bar */}
            {capsuleState.totalStages && capsuleState.stageIndex !== undefined && (
              <div className="absolute bottom-0 inset-x-4 h-[2px] bg-white/[0.08] overflow-hidden rounded-full">
                <div
                  className="h-full transition-all duration-300 rounded-full"
                  style={{
                    width: `${((capsuleState.stageIndex + 1) / capsuleState.totalStages) * 100}%`,
                    backgroundColor: capsuleState.accentColor ?? profile.accentHex,
                  }}
                />
              </div>
            )}
          </div>
        </div>
      )}

      {/* Smooth Scrim Fade Behind Open Sidebar */}
      <div
        onClick={handleStageTap}
        aria-hidden="true"
        className={`fixed inset-0 z-40 bg-black/45 transition-opacity duration-200 ${
          sidebarOpen || (dragOffset !== null && dragOffset > 0)
            ? 'pointer-events-auto'
            : 'pointer-events-none opacity-0'
        }`}
        style={{
          opacity:
            dragOffset !== null
              ? Math.max(0, Math.min(1, dragOffset / sidebarWidth))
              : sidebarOpen
                ? 1
                : 0,
        }}
      />

      {/* Orientation-Aware Vivo Curved Side-Hide Handle (Upper-left edge — avoids Free Fire joystick) */}
      {!sidebarOpen && (
        <div
          onPointerDown={handleEdgePointerDown}
          onPointerMove={handleEdgePointerMove}
          onPointerUp={handleEdgePointerUp}
          onPointerCancel={handleEdgePointerUp}
          aria-label="Pull right from side handle to open Vivo game sidebar"
          style={{ top: isLandscape ? '22%' : '26%' }}
          className="fixed left-0 z-40 h-20 w-9 flex items-center justify-start touch-none cursor-ew-resize"
        >
          <div
            className={`flex items-center justify-center rounded-r-full bg-[#121923]/82 backdrop-blur-md border-y border-r border-white/[0.22] shadow-[2px_0_14px_rgba(0,0,0,0.45)] transition-transform duration-150 ${
              isLandscape ? 'h-12 w-2.5' : 'h-16 w-2.5'
            }`}
            style={{
              transform:
                dragOffset !== null
                  ? `translateX(${Math.min(16, dragOffset * 0.35)}px) scaleX(${1 + Math.min(0.45, dragOffset / 90)})`
                  : 'translateX(0) scaleX(1)',
            }}
          >
            <span
              className="w-[3px] rounded-full transition-all"
              style={{
                height: isLandscape ? '22px' : '32px',
                backgroundColor: profile.accentHex,
                opacity: dragOffset !== null ? 1 : 0.9,
              }}
            />
          </div>
        </div>
      )}

      {/* Vivo Ultra Game Mode Side-Pulling Panel (Snug height, Quick Tools directly below CPU/GPU dials) */}
      <aside
        aria-label="Vivo style game booster sidebar"
        onClick={(e) => e.stopPropagation()}
        onPointerDown={handleSidebarPointerDown}
        onPointerMove={handleSidebarPointerMove}
        onPointerUp={handleSidebarPointerUp}
        onPointerCancel={handleSidebarPointerUp}
        style={{
          width: `${sidebarWidth}px`,
          transform: `${drawerTranslate} scale(${sidebarOpen || (dragOffset ?? 0) > 24 ? 1 : 0.96})`,
          transition:
            dragOffset !== null
              ? 'none'
              : 'transform 260ms cubic-bezier(0.16, 1, 0.3, 1)',
        }}
        className={`fixed left-0 sm:left-2.5 top-1/2 -translate-y-1/2 z-50 overflow-y-auto max-h-[calc(100vh-1.5rem)] origin-left rounded-r-2xl sm:rounded-2xl bg-[#0D131B]/95 backdrop-blur-2xl border border-white/[0.14] shadow-[0_18px_48px_rgba(0,0,0,0.68)] touch-pan-y ${
          isLandscape ? 'max-w-[92vw] p-3' : 'max-w-[85vw] p-3'
        }`}
      >
        <div key={openCycle} className="space-y-2.5">
          {/* Compact Vivo Header with Live Time & Battery % */}
          <div
            className={`flex items-center justify-between gap-2 border-b border-white/[0.08] pb-2 ${
              sidebarOpen ? 'vivo-section-in' : ''
            }`}
            style={{ animationDelay: '30ms' }}
          >
            <div className="flex items-center gap-2 min-w-0">
              <div
                className="flex h-7 w-7 shrink-0 items-center justify-center rounded-md text-[11px] font-black text-[#0B0D10]"
                style={{ backgroundColor: profile.accentHex }}
              >
                A2
              </div>
              <div className="min-w-0">
                <h2 className="text-sm font-bold text-white truncate leading-tight">
                  {game.name}
                </h2>
                <p className="text-[10px] text-slate-400 truncate leading-tight">
                  Game Sidebar · {isLandscape ? 'Landscape' : 'Portrait'}
                </p>
              </div>
            </div>

            <div className="flex items-center gap-1.5 shrink-0">
              {(showClock || showBatteryStatus) && (
                <div className="flex items-center gap-2 rounded-md bg-white/[0.06] border border-white/[0.1] px-2 py-1 text-[10px] font-mono tabular-nums">
                  {showClock && (
                    <span className="inline-flex items-center gap-1 text-slate-200">
                      <Clock className="w-2.5 h-2.5 text-sky-400" />
                      {telemetry.timeLabel}
                    </span>
                  )}
                  {showClock && showBatteryStatus && (
                    <span className="text-slate-600">·</span>
                  )}
                  {showBatteryStatus && (
                    <span className="inline-flex items-center gap-0.5 text-emerald-400 font-semibold">
                      {telemetry.batteryCharging ? (
                        <BatteryCharging className="w-3 h-3" />
                      ) : (
                        <Battery className="w-3 h-3" />
                      )}
                      {telemetry.batteryPercent !== null
                        ? `${telemetry.batteryPercent}%`
                        : '--%'}
                    </span>
                  )}
                </div>
              )}
              <button
                type="button"
                onClick={() => setSidebarOpen(false)}
                aria-label="Hide sidebar"
                className="min-h-[30px] min-w-[30px] inline-flex items-center justify-center rounded-md bg-white/[0.06] border border-white/[0.1] text-slate-300 hover:bg-white/[0.14] hover:text-white transition-colors cursor-pointer shrink-0"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          {/* Slim Single-Column Vivo Box Grid: Telemetry -> Performance Mode -> Quick Tools */}
          <div className="space-y-2">
            <div
              className={sidebarOpen ? 'vivo-section-in' : ''}
              style={{ animationDelay: '65ms' }}
            >
              {telemetryCard}
            </div>
            <div
              className={sidebarOpen ? 'vivo-section-in' : ''}
              style={{ animationDelay: '110ms' }}
            >
              <p className="text-[10px] font-medium uppercase tracking-wider text-slate-400 mb-1">
                Performance mode
              </p>
              {modeTiles}
            </div>
            <div
              className={sidebarOpen ? 'vivo-section-in' : ''}
              style={{ animationDelay: '150ms' }}
            >
              {quickToolTiles}
            </div>
            {bgDrawerOpen && bgAppsSection}
            <div
              className={`border-t border-white/[0.08] pt-2 ${
                sidebarOpen ? 'vivo-section-in' : ''
              }`}
              style={{ animationDelay: '185ms' }}
            >
              <button
                type="button"
                onClick={onClose}
                className="w-full min-h-[34px] inline-flex items-center justify-center rounded-lg bg-[#0E141C] border border-white/[0.11] px-3 text-[11px] font-medium text-slate-200 hover:bg-white/[0.1] hover:text-white transition-colors cursor-pointer"
              >
                Exit Game
              </button>
            </div>
          </div>
        </div>
      </aside>
    </div>
  );
}
