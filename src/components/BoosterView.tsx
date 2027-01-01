import { useState } from 'react';
import { ArrowRight, Battery, BatteryCharging, Check, Clock, Copy, ExternalLink, Play, Shield, Trash2 } from 'lucide-react';
import { BoostModeId, GameEntry, RefreshTarget, TunerSettings } from '../types';
import { MODE_ORDER, MODE_PROFILES, REDMI_A2_SPECS } from '../data/profiles';
import { useDeviceTelemetry } from '../utils/useDeviceTelemetry';
import {
  clearRamAndCacheNative,
  getHeavyCacheAppsNative,
  HeavyCacheApp,
  isNativeAndroid,
  openAccessibilitySettingsNative,
  openAppInfoNative,
  openFocusModeSettingsNative,
  startAppInfoCacheCleanNative,
} from '../utils/shizukuBridge';
import { AllocationRing } from './AllocationRing';
import { FramePacingCanvas } from './FramePacingCanvas';

interface BoosterViewProps {
  mode: BoostModeId;
  boosterActive: boolean;
  exitNotice: string | null;
  onDismissExitNotice: () => void;
  activeGame: GameEntry | null;
  games: GameEntry[];
  onSelectMode: (mode: BoostModeId) => void;
  onSelectGame: (id: string) => void;
  settings: TunerSettings;
  onUpdateSettings: (patch: Partial<TunerSettings>) => void;
  onCopyQuickScript: () => void;
  copiedQuick: boolean;
  onOpenCommands: () => void;
  onOpenApps: () => void;
  runningBgCount: number;
  restrictedBgCount: number;
  protectedBgCount: number;
  protectedPackages: string[];
  onLaunchGame: () => void;
  onOpenAppPicker?: () => void;
}

const REFRESH_OPTIONS: { value: RefreshTarget; label: string; note: string }[] = [
  { value: 30, label: '30 Hz', note: 'Coolest' },
  { value: 45, label: '45 Hz', note: 'Steady' },
  { value: 60, label: '60 Hz', note: 'Panel max' },
];

export function BoosterView({
  mode,
  boosterActive,
  exitNotice,
  onDismissExitNotice,
  onSelectMode,
  activeGame,
  games,
  onSelectGame,
  settings,
  onUpdateSettings,
  onCopyQuickScript,
  copiedQuick,
  onOpenCommands,
  onOpenApps,
  runningBgCount,
  restrictedBgCount,
  protectedBgCount,
  protectedPackages,
  onLaunchGame,
  onOpenAppPicker,
}: BoosterViewProps) {
  const [liveFps, setLiveFps] = useState<number>(settings.refreshTarget);
  const [cleaningNow, setCleaningNow] = useState(false);
  const [scanningHeavy, setScanningHeavy] = useState(false);
  const [cleanMessage, setCleanMessage] = useState<string | null>(null);
  const [heavyApps, setHeavyApps] = useState<HeavyCacheApp[]>([]);
  const [accessibilityEnabled, setAccessibilityEnabled] = useState(false);
  const telemetry = useDeviceTelemetry();

  const scanHeavyCaches = async () => {
    if (!isNativeAndroid()) {
      setCleanMessage('Preview mode — install APK v1.9 to scan real >20 MB app caches on Redmi A2.');
      return;
    }
    setScanningHeavy(true);
    try {
      const scan = await getHeavyCacheAppsNative(20, activeGame?.packageName ?? '', protectedPackages);
      if (scan) {
        setHeavyApps(scan.apps);
        setAccessibilityEnabled(scan.accessibilityEnabled);
        if (!scan.usageStatsGranted) {
          setCleanMessage('Grant Usage Access (or connect Shizuku once) to detect >20 MB app caches.');
        } else if (scan.apps.length === 0) {
          setCleanMessage('All unprotected non-system app caches are already under 20 MB.');
        } else {
          setCleanMessage(
            `Found ${scan.apps.length} app(s) >= 20 MB cache (${scan.totalCacheMb} MB total).`,
          );
        }
      }
    } finally {
      setScanningHeavy(false);
    }
  };

  const handleCleanHeavyViaAppInfo = async (pkgs?: string[]) => {
    if (!isNativeAndroid()) return;
    const res = await startAppInfoCacheCleanNative({
      packages: pkgs,
      minMb: 20,
      activeGamePackage: activeGame?.packageName ?? '',
      protectedPackages,
    });
    if (res && res.started) {
      setAccessibilityEnabled(res.accessibilityEnabled);
      setCleanMessage(
        res.accessibilityEnabled
          ? `Auto-clearing ${res.count} app(s) >= 20 MB via App Info Storage -> Clear cache...`
          : `Opened App Info for ${res.count} app(s) >= 20 MB — tap Storage -> Clear cache (or enable Auto Cache Cleaner below).`,
      );
    }
  };

  const handleQuickCleanRamAndCache = async () => {
    setCleaningNow(true);
    setCleanMessage(null);
    try {
      if (isNativeAndroid()) {
        const res = await clearRamAndCacheNative(
          activeGame?.packageName ?? '',
          protectedPackages,
        );
        const scan = await getHeavyCacheAppsNative(20, activeGame?.packageName ?? '', protectedPackages);
        if (scan) {
          setHeavyApps(scan.apps);
          setAccessibilityEnabled(scan.accessibilityEnabled);
        }
        if (res) {
          const appsCount = res.trimmedAppsCount ?? res.stoppedCount;
          const remainingNote =
            scan && scan.apps.length > 0
              ? ` · ${scan.apps.length} app(s) still >= 20 MB (${scan.totalCacheMb} MB) below`
              : '';
          setCleanMessage(
            res.usedShizuku
              ? `Trimmed ${appsCount} app(s) · ${res.freedCacheMb} MB cache · +${res.freedRamMb} MB RAM (${res.availableRamMb} MB free)${remainingNote}`
              : `Freed ${res.freedRamMb} MB RAM (${res.stoppedCount} apps trimmed)${remainingNote || ' · Tap Clean >20 MB below to clear App Info cache'}`,
          );
        } else {
          setCleanMessage('Cleanup finished.');
        }
      } else {
        setCleanMessage('Preview mode — install APK v1.9 to trim real Android RAM & >20 MB app caches.');
      }
    } finally {
      setCleaningNow(false);
    }
  };
  const profile = MODE_PROFILES[mode];
  const live = telemetry.liveMetrics;
  const currentCpuUsage =
    live && live.cpuUsagePercent >= 0
      ? Math.max(5, Math.min(100, Math.round(profile.cpuPercent * 0.65 + live.cpuUsagePercent * 0.35)))
      : profile.cpuPercent;
  const currentGpuUsage =
    live && live.gpuUsagePercent >= 0
      ? Math.max(5, Math.min(100, Math.round(profile.gpuPercent * 0.65 + live.gpuUsagePercent * 0.35)))
      : profile.gpuPercent;

  const totalRam = live ? live.totalRamMb : 2048;
  const availRam = live ? live.availRamMb : profile.ramGameMb;
  const usedRam = live ? live.usedRamMb : profile.ramOsMb + profile.ramBgMb;
  const osPct = live ? (usedRam / totalRam) * 100 : (profile.ramOsMb / totalRam) * 100;
  const bgPct = live ? 0 : (profile.ramBgMb / totalRam) * 100;
  const gamePct = (availRam / totalRam) * 100;

  return (
    <div className="space-y-8">
      {exitNotice && (
        <div
          role="status"
          className="flex items-center justify-between gap-4 rounded-2xl bg-[#13171D] border border-emerald-500/35 px-4 py-3 text-xs text-slate-200"
        >
          <span>{exitNotice}</span>
          <button
            type="button"
            onClick={onDismissExitNotice}
            className="text-slate-400 hover:text-white cursor-pointer shrink-0"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Compact Hero Header */}
      <section className="flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            {REDMI_A2_SPECS.device}
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            <span className={boosterActive ? profile.accentTextClass : 'text-slate-300'}>
              {boosterActive ? `Booster active (${activeGame?.name})` : 'Booster inactive · Standby'}
            </span>
          </p>
          <h1 className="mt-2 text-3xl sm:text-4xl font-bold tracking-tight text-white">
            Three modes, zero bloat.
          </h1>
          <p className="mt-2 max-w-2xl text-sm sm:text-base text-slate-400 leading-relaxed">
            Booster stays inactive like normal until a library game opens. When a game closes, the booster turns inactive and restricted apps return to normal.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3 shrink-0">
          <button
            type="button"
            onClick={activeGame ? onLaunchGame : (onOpenAppPicker ?? onLaunchGame)}
            className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl px-5 py-2.5 text-sm font-semibold text-[#0B0D10] transition-transform active:scale-[0.98] whitespace-nowrap shrink-0 cursor-pointer"
            style={{ backgroundColor: profile.accentHex }}
          >
            <Play className="w-4 h-4 fill-current" />
            {activeGame ? `Launch ${activeGame.name}` : 'Select Installed Game'}
          </button>
          <button
            type="button"
            onClick={onCopyQuickScript}
            className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl bg-white/[0.07] px-4 py-2.5 text-sm font-medium text-slate-100 hover:bg-white/[0.12] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {copiedQuick ? (
              <>
                <Check className="w-4 h-4 text-emerald-400" />
                Copied
              </>
            ) : (
              <>
                <Copy className="w-4 h-4" />
                Copy script
              </>
            )}
          </button>
          <button
            type="button"
            onClick={onOpenCommands}
            className="min-h-[44px] inline-flex items-center justify-center gap-1.5 rounded-xl bg-white/[0.05] px-4 py-2.5 text-sm font-medium text-slate-300 hover:bg-white/[0.1] hover:text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            Commands
            <ArrowRight className="w-4 h-4" />
          </button>
        </div>
      </section>

      {/* Primary Focal Anchor: 3-Mode Selector */}
      <section aria-label="Performance mode selector">
        <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
          {MODE_ORDER.map((id) => {
            const m = MODE_PROFILES[id];
            const isSelected = id === mode;

            return (
              <button
                key={id}
                type="button"
                onClick={() => onSelectMode(id)}
                aria-pressed={isSelected}
                className={`group relative flex flex-col justify-between rounded-2xl p-5 text-left transition-all duration-150 min-h-[144px] cursor-pointer focus-visible:outline-2 focus-visible:outline-offset-2 ${
                  isSelected
                    ? `bg-[#181D25] border ${m.accentBorderClass}`
                    : 'bg-[#13171D] border border-white/[0.07] hover:border-white/[0.16] hover:bg-[#161B22]'
                }`}
              >
                <div className="flex items-start justify-between gap-3 w-full">
                  <div>
                    <h2 className="text-xl font-semibold text-white tracking-tight">
                      {m.label}
                    </h2>
                    <p className={`mt-0.5 text-xs font-medium ${isSelected ? m.accentTextClass : 'text-slate-400'}`}>
                      {m.tagline}
                    </p>
                  </div>
                  <span
                    className={`font-mono text-xs font-medium tabular-nums ${
                      isSelected ? m.accentTextClass : 'text-slate-500'
                    }`}
                  >
                    {isSelected ? 'Selected' : 'Select'}
                  </span>
                </div>

                <div className="mt-5 flex items-baseline justify-between gap-4 border-t border-white/[0.06] pt-3.5 w-full">
                  <div className="flex items-baseline gap-4 font-mono tabular-nums">
                    <div>
                      <span className="text-[11px] text-slate-400 block">CPU</span>
                      <span className="text-lg font-semibold text-white">{m.cpuPercent}%</span>
                    </div>
                    <div>
                      <span className="text-[11px] text-slate-400 block">GPU</span>
                      <span className="text-lg font-semibold text-white">{m.gpuPercent}%</span>
                    </div>
                  </div>
                  <div className="text-right text-xs text-slate-400">
                    <span className="block font-mono text-slate-200 tabular-nums">{m.refreshTarget} Hz</span>
                    <span>{m.backgroundLabel}</span>
                  </div>
                </div>
              </button>
            );
          })}
        </div>
      </section>

      {/* Main Split Grid: Allocation + Controls */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-12 items-stretch">
        {/* Left: CPU / GPU Allocation & 2GB RAM Budget */}
        <div className="lg:col-span-7 flex flex-col gap-6">
          <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
            <div className="flex flex-col gap-1 sm:flex-row sm:items-baseline sm:justify-between">
              <h3 className="text-base font-semibold text-white">
                {profile.label} mode hardware target
              </h3>
              <span className="text-xs text-slate-400">
                Heat: {profile.thermalLevel} · Battery: {profile.batteryImpact}
              </span>
            </div>
            <p className="mt-2 text-sm text-slate-400 leading-relaxed">
              {profile.summary}
            </p>

            <div className="mt-7 grid grid-cols-1 gap-6 sm:grid-cols-3 py-2 items-center">
              <div className="flex flex-col items-center gap-3">
                <div className="flex h-[128px] w-[128px] flex-col items-center justify-center rounded-full border-[9px] border-white/[0.08] bg-[#0B0D10]/70 text-center">
                  <span className="font-mono text-3xl font-semibold tabular-nums leading-none text-white">
                    {liveFps}
                  </span>
                  <span className="mt-1 text-[11px] font-medium text-slate-400">
                    Current FPS
                  </span>
                </div>
                <div className="text-center">
                  <p className="text-xs font-medium text-slate-200">Display pacing</p>
                  <p className="mt-0.5 font-mono text-[11px] text-slate-400 tabular-nums">
                    Cap {settings.refreshTarget} Hz · 120 Hz touch
                  </p>
                </div>
              </div>
              <AllocationRing
                label="CPU usage"
                sublabel={
                  live && live.cpuCurMhz > 0
                    ? `Helio G36 · ${live.cpuCurMhz} MHz live`
                    : 'Helio G36 · 8× A53'
                }
                percent={currentCpuUsage}
                clockRange={
                  live && live.cpuUsagePercent >= 0
                    ? `Live ${live.cpuUsagePercent}% · ${profile.cpuClockEst}`
                    : profile.cpuClockEst
                }
                accentHex={profile.accentHex}
                accentTextClass={profile.accentTextClass}
              />
              <AllocationRing
                label="GPU usage"
                sublabel="PowerVR GE8320"
                percent={currentGpuUsage}
                clockRange={
                  live && live.gpuUsagePercent >= 0
                    ? `Live ${live.gpuUsagePercent}% · ${profile.gpuClockEst}`
                    : profile.gpuClockEst
                }
                accentHex={profile.accentHex}
                accentTextClass={profile.accentTextClass}
              />
            </div>

            <div className="mt-5 grid grid-cols-2 gap-3 border-t border-white/[0.06] pt-4 text-xs">
              <div className="flex items-center justify-between gap-2 rounded-xl bg-[#0B0D10]/70 border border-white/[0.06] px-3.5 py-2.5">
                <span className="inline-flex items-center gap-1.5 text-slate-400">
                  <Clock className="w-3.5 h-3.5 text-sky-400" />
                  Current time
                </span>
                <span className="font-mono font-semibold text-white tabular-nums">
                  {telemetry.timeLabel}
                </span>
              </div>
              <div className="flex items-center justify-between gap-2 rounded-xl bg-[#0B0D10]/70 border border-white/[0.06] px-3.5 py-2.5">
                <span className="inline-flex items-center gap-1.5 text-slate-400">
                  {telemetry.batteryCharging ? (
                    <BatteryCharging className="w-3.5 h-3.5 text-emerald-400" />
                  ) : (
                    <Battery className="w-3.5 h-3.5 text-emerald-400" />
                  )}
                  Battery
                </span>
                <span className="font-mono font-semibold text-emerald-400 tabular-nums">
                  {telemetry.batteryPercent !== null
                    ? `${telemetry.batteryPercent}%${telemetry.batteryCharging ? ' · Charging' : ''}`
                    : 'Via APK'}
                </span>
              </div>
            </div>

            <div className="mt-4 border-t border-white/[0.06] pt-4 text-xs text-slate-400 leading-relaxed">
              {mode === 'monster'
                ? 'Monster Mode boosts CPU/GPU clocks (fixed performance + 0.70× PowerVR GPU downscale + GPU rendering), lifts throttling, closes unprotected background apps, and automatically turns ON Don’t keep activities & pauses auto-sync—restoring everything on mode change or game close.'
                : mode === 'balanced'
                  ? 'Balanced Mode uses Game Mode standard, keeps Don’t keep activities OFF for normal multitasking, and preserves normal notification rules.'
                  : 'Normal Mode leaves Android Go power scheduling untouched for cool, everyday casual gaming.'}
            </div>
          </div>

          {/* Live RAM Monitor (ActivityManager.MemoryInfo on Android APK) */}
          <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
            <div className="flex flex-col gap-1 sm:flex-row sm:items-baseline sm:justify-between">
              <h3 className="text-base font-semibold text-white">
                {live ? 'Live RAM monitor' : '2 GB RAM budget estimate'}
              </h3>
              <span className="font-mono text-xs text-slate-300 tabular-nums">
                {live
                  ? `${availRam} / ${totalRam} MB free${live.lowMemory ? ' · Low RAM' : ''}`
                  : `${availRam} MB free for game`}
              </span>
            </div>

            <div className="mt-4 flex h-4 w-full overflow-hidden rounded-full bg-[#0B0D10]">
              <div
                className="h-full bg-slate-600 transition-all duration-300"
                style={{ width: `${osPct}%` }}
                title={live ? `Used RAM: ${usedRam} MB` : `Android Go OS: ${profile.ramOsMb} MB`}
              />
              {bgPct > 0 && (
                <div
                  className="h-full bg-slate-400/50 transition-all duration-300"
                  style={{ width: `${bgPct}%` }}
                  title={`Background apps: ${profile.ramBgMb} MB`}
                />
              )}
              <div
                className="h-full transition-all duration-300"
                style={{ width: `${gamePct}%`, backgroundColor: profile.accentHex }}
                title={`Available RAM: ${availRam} MB`}
              />
            </div>

            <div className="mt-4 grid grid-cols-3 gap-4 text-xs">
              <div>
                <p className="text-slate-400">{live ? 'Total RAM' : 'Android Go OS'}</p>
                <p className="mt-0.5 font-mono text-sm font-medium text-slate-200 tabular-nums">
                  {live ? `${totalRam} MB` : `${profile.ramOsMb} MB`}
                </p>
              </div>
              <div>
                <p className="text-slate-400">{live ? 'Used RAM' : 'Background'}</p>
                <p className="mt-0.5 font-mono text-sm font-medium text-slate-200 tabular-nums">
                  {live ? `${usedRam} MB` : `${profile.ramBgMb} MB`}
                </p>
              </div>
              <div>
                <p className="text-slate-400">{live ? 'Available RAM' : 'Game headroom'}</p>
                <p className={`mt-0.5 font-mono text-sm font-medium tabular-nums ${profile.accentTextClass}`}>
                  {availRam} MB
                </p>
              </div>
            </div>

            <div className="mt-4 flex flex-col gap-2.5 sm:flex-row sm:items-center sm:justify-between border-t border-white/[0.06] pt-4">
              <p className="text-xs text-slate-400">
                {cleanMessage ? (
                  <span className="text-emerald-300">{cleanMessage}</span>
                ) : (
                  'Trims cache + frees background RAM (protected & system apps skipped).'
                )}
              </p>
              <div className="flex flex-wrap items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={() => void scanHeavyCaches()}
                  disabled={scanningHeavy}
                  className="min-h-[38px] inline-flex items-center justify-center gap-1.5 rounded-xl bg-white/[0.07] px-3.5 py-2 text-xs font-medium text-slate-200 hover:bg-white/[0.12] disabled:opacity-50 transition-colors whitespace-nowrap cursor-pointer"
                >
                  {scanningHeavy ? 'Scanning...' : 'Scan >20 MB'}
                </button>
                <button
                  type="button"
                  onClick={() => void handleQuickCleanRamAndCache()}
                  disabled={cleaningNow}
                  className="min-h-[38px] inline-flex items-center justify-center gap-1.5 rounded-xl bg-emerald-500/15 border border-emerald-500/35 px-4 py-2 text-xs font-semibold text-emerald-300 hover:bg-emerald-500/25 disabled:opacity-50 transition-colors whitespace-nowrap cursor-pointer"
                >
                  <Trash2 className="w-3.5 h-3.5" />
                  {cleaningNow ? 'Clearing...' : 'Clear Cache + RAM'}
                </button>
              </div>
            </div>

            {heavyApps.length > 0 && (
              <div className="mt-4 rounded-xl bg-[#0B0D10] border border-sky-500/30 p-3.5 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <p className="text-xs font-semibold text-white">
                      Apps holding &ge; 20 MB cache ({heavyApps.length})
                    </p>
                    <p className="text-[11px] text-slate-400">
                      Protected &amp; system apps skipped. Clean directly through Android App Info &rarr; Storage &rarr; Clear cache.
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleCleanHeavyViaAppInfo(heavyApps.map((a) => a.packageName))}
                    className="min-h-[34px] inline-flex items-center gap-1.5 rounded-lg bg-sky-500 px-3 py-1.5 text-xs font-semibold text-[#0B0D10] hover:bg-sky-400 transition-colors whitespace-nowrap cursor-pointer"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                    {accessibilityEnabled ? 'Auto-Clean All (>20 MB)' : 'Clean All via App Info'}
                  </button>
                </div>

                <div className="divide-y divide-white/[0.06] max-h-48 overflow-y-auto">
                  {heavyApps.map((app) => (
                    <div key={app.packageName} className="flex items-center justify-between gap-3 py-2 text-xs">
                      <div className="min-w-0">
                        <p className="font-medium text-slate-100 truncate">{app.name}</p>
                        <p className="font-mono text-[10.5px] text-slate-500 truncate">{app.packageName}</p>
                      </div>
                      <div className="flex items-center gap-2 shrink-0">
                        <span className="font-mono font-semibold text-sky-400 tabular-nums">
                          {app.cacheMb} MB
                        </span>
                        <button
                          type="button"
                          onClick={() => void openAppInfoNative(app.packageName)}
                          className="inline-flex items-center gap-1 rounded-lg bg-white/[0.07] px-2.5 py-1 text-[11px] font-medium text-slate-200 hover:bg-white/[0.14] cursor-pointer"
                        >
                          App Info
                          <ExternalLink className="w-3 h-3" />
                        </button>
                      </div>
                    </div>
                  ))}
                </div>

                {!accessibilityEnabled && (
                  <div className="flex items-center justify-between gap-3 border-t border-white/[0.06] pt-2.5 text-[11px] text-slate-400">
                    <span>Want 1-tap automatic Clear Cache like Hibernator?</span>
                    <button
                      type="button"
                      onClick={() => void openAccessibilitySettingsNative()}
                      className="inline-flex items-center gap-1 font-semibold text-emerald-400 hover:text-emerald-300 whitespace-nowrap cursor-pointer"
                    >
                      <Shield className="w-3 h-3" />
                      Enable Cache Cleaner
                    </button>
                  </div>
                )}
              </div>
            )}
          </div>
        </div>

        {/* Right: Refresh Rate, Render Scale, Target Game & Pacing Canvas */}
        <div className="lg:col-span-5 flex flex-col gap-6">
          <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6 space-y-6">
            {/* Active Game Selector */}
            <div>
              <div className="flex items-center justify-between gap-2">
                <label htmlFor="active-game-select" className="block text-xs font-medium text-slate-400">
                  Target game package
                </label>
                {onOpenAppPicker && (
                  <button
                    type="button"
                    onClick={onOpenAppPicker}
                    className="text-[11px] font-medium text-emerald-400 hover:text-emerald-300 cursor-pointer"
                  >
                    + Add from Installed Apps
                  </button>
                )}
              </div>
              <select
                id="active-game-select"
                value={activeGame?.id ?? ''}
                onChange={(e) => onSelectGame(e.target.value)}
                disabled={games.length === 0}
                className="mt-2 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.1] px-3.5 text-sm text-white focus:border-emerald-500 focus:outline-none cursor-pointer disabled:opacity-60"
              >
                {games.length === 0 ? (
                  <option value="" className="bg-[#0B0D10] text-slate-400">
                    No downloaded games added yet
                  </option>
                ) : (
                  games.map((g) => (
                    <option key={g.id} value={g.id} className="bg-[#0B0D10] text-white">
                      {g.name} ({g.packageName})
                    </option>
                  ))
                )}
              </select>
            </div>

            {/* Refresh Rate Target */}
            <div>
              <div className="flex items-baseline justify-between gap-2">
                <span className="text-xs font-medium text-slate-400">Refresh & FPS cap</span>
                <span className="text-[11px] text-slate-400">60 Hz panel · 120 Hz touch</span>
              </div>
              <div className="mt-2 grid grid-cols-3 gap-1.5 rounded-xl bg-[#0B0D10] p-1">
                {REFRESH_OPTIONS.map((opt) => {
                  const active = settings.refreshTarget === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      onClick={() => onUpdateSettings({ refreshTarget: opt.value })}
                      className={`min-h-[44px] rounded-lg px-2 py-1.5 text-center transition-colors cursor-pointer ${
                        active
                          ? 'bg-[#1F2630] text-white'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      <span className="block font-mono text-sm font-semibold tabular-nums">
                        {opt.label}
                      </span>
                      <span className="block text-[10px] text-slate-400">{opt.note}</span>
                    </button>
                  );
                })}
              </div>
              <p className="mt-2 text-[11px] text-slate-400 leading-relaxed">
                The Redmi A2 LCD physically caps at 60 Hz. Choosing 45 Hz reduces frame drops in heavy games without overheating.
              </p>
            </div>
          </div>

          {/* Live real rAF frame pacing preview */}
          <FramePacingCanvas
            targetFps={settings.refreshTarget}
            accentHex={profile.accentHex}
            onFpsChange={setLiveFps}
          />
        </div>
      </div>

      {/* Focused Performance Toggles (Strictly No Bloat) */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
        <div className="flex flex-col gap-1 sm:flex-row sm:items-baseline sm:justify-between">
          <h3 className="text-base font-semibold text-white">
            ADB performance switches
          </h3>
          <span className="text-xs text-slate-400">
            Included automatically in your {profile.label} script
          </span>
        </div>

        <div className="mt-5 divide-y divide-white/[0.06]">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between py-4 pt-1">
            <div className="min-w-0">
              <p className="text-sm font-medium text-slate-100">
                Protected & background apps ({protectedBgCount} protected · {restrictedBgCount} restricted · {runningBgCount} running)
              </p>
              <p className="mt-0.5 text-xs text-slate-400">
                On game launch, non-system app cache is cleared and running background apps are closed — except system apps and any app you add to the Protected list.
              </p>
            </div>
            <button
              type="button"
              onClick={onOpenApps}
              className="min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-emerald-500/15 border border-emerald-500/35 px-4 py-2 text-xs font-medium text-emerald-300 hover:bg-emerald-500/25 transition-colors whitespace-nowrap shrink-0 self-start sm:self-center cursor-pointer"
            >
              Protected & BG Apps
              <ArrowRight className="w-3.5 h-3.5" />
            </button>
          </div>

          {[
            {
              key: 'autoBoostOnLaunch' as const,
              title: 'Auto-boost when opening added games',
              desc: 'Shows the Vivo bottom capsule: A2 Tune activated -> Cache & RAM cleared -> Background apps checked -> auto-hide.',
            },
            {
              key: 'clearRamOnBoost' as const,
              title: 'Clear RAM along with cache',
              desc: 'Frees background app RAM on boost and inside the sidebar (works even without Shizuku after one-time grant; skips protected & system apps).',
            },
            {
              key: 'blockNotificationsDnd' as const,
              title: 'Block notifications (Do Not Disturb)',
              desc: 'Turns Do Not Disturb ON when a game opens to block pop-ups, and turns it OFF automatically when closed.',
            },
            {
              key: 'disableRamExtension' as const,
              title: 'Disable Memory Extension (virtual RAM)',
              desc: 'Turns off swap on slow 32 GB eMMC 5.1 storage to stop micro-stutters (reboot required once).',
            },
            {
              key: 'forceGpuRendering' as const,
              title: 'Force GPU 2D rendering',
              desc: 'Shifts basic 2D drawing from Cortex-A53 cores onto the PowerVR GE8320.',
            },
            {
              key: 'disableHwOverlays' as const,
              title: 'Disable hardware overlays',
              desc: 'Uses GPU compositing for steadier frame pacing while gaming (resets after reboot).',
            },
          ].map((item) => {
            const enabled = settings[item.key];
            return (
              <div
                key={item.key}
                className="flex items-center justify-between gap-4 py-4 first:pt-1 last:pb-0"
              >
                <div className="min-w-0">
                  <p className="text-sm font-medium text-slate-100">{item.title}</p>
                  <p className="mt-0.5 text-xs text-slate-400">{item.desc}</p>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  aria-label={item.title}
                  onClick={() => onUpdateSettings({ [item.key]: !enabled })}
                  className={`relative inline-flex h-7 w-12 shrink-0 items-center rounded-full transition-colors cursor-pointer ${
                    enabled ? '' : 'bg-white/[0.14]'
                  }`}
                  style={enabled ? { backgroundColor: profile.accentHex } : undefined}
                >
                  <span
                    className={`inline-block h-5 w-5 rounded-full bg-[#0B0D10] transition-transform duration-150 ${
                      enabled ? 'translate-x-6' : 'translate-x-1'
                    }`}
                  />
                </button>
              </div>
            );
          })}
        </div>
      </section>

      {/* In-game sidebar status display toggles */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6 space-y-4">
        <div>
          <h2 className="text-base font-semibold text-white">In-game sidebar display</h2>
          <p className="mt-1 text-xs text-slate-400">
            Choose which live readouts appear inside the side-pulling game booster.
          </p>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
          {[
            { key: 'showFps' as const, label: 'FPS counter', desc: 'Above CPU & GPU dials' },
            { key: 'showRam' as const, label: 'Memory (RAM)', desc: 'Below dials & free bar' },
            { key: 'showCpuTemp' as const, label: 'CPU temperature', desc: 'Small circle matching CPU' },
            { key: 'showBatteryTemp' as const, label: 'Battery temperature', desc: 'Small circle below CPU temp' },
            { key: 'showBatteryStatus' as const, label: 'Battery %', desc: 'Percent & charging status' },
            { key: 'showClock' as const, label: 'Current time', desc: 'Clock inside sidebar header' },
          ].map((item) => {
            const enabled = settings[item.key] ?? true;
            return (
              <div
                key={item.key}
                className="flex items-center justify-between gap-3 rounded-xl bg-[#0B0D10] border border-white/[0.07] px-3.5 py-3"
              >
                <div className="min-w-0">
                  <p className="text-xs font-semibold text-slate-100 truncate">{item.label}</p>
                  <p className="text-[11px] text-slate-400 truncate">{item.desc}</p>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={enabled}
                  aria-label={`Show ${item.label}`}
                  onClick={() => onUpdateSettings({ [item.key]: !enabled })}
                  className={`relative inline-flex h-6 w-10 shrink-0 items-center rounded-full transition-colors cursor-pointer ${
                    enabled ? '' : 'bg-white/[0.14]'
                  }`}
                  style={enabled ? { backgroundColor: profile.accentHex } : undefined}
                >
                  <span
                    className={`inline-block h-4 w-4 rounded-full bg-[#0B0D10] transition-transform duration-150 ${
                      enabled ? 'translate-x-5' : 'translate-x-1'
                    }`}
                  />
                </button>
              </div>
            );
          })}
        </div>
      </section>
    </div>
  );
}
