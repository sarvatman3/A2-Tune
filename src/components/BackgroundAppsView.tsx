import { useMemo, useState, type FormEvent } from 'react';
import { Check, Copy, Lock, Plus, RefreshCw, RotateCcw, Shield, ShieldCheck, Square } from 'lucide-react';
import { BackgroundAppEntry } from '../types';
import {
  buildClearNonSystemCacheCommand,
  buildCloseRunningBgExceptProtectedCommand,
  buildDetectRunningNonSystemCommand,
  buildRestoreSpecificAppsCommand,
  buildRestrictDuringGameCommand,
  buildStopSingleAppCommand,
} from '../utils/scriptBuilder';
import {
  DetectedThirdPartyApp,
  isNativeAndroid,
  listThirdPartyAppsViaShizuku,
} from '../utils/shizukuBridge';

interface BackgroundAppsViewProps {
  apps: BackgroundAppEntry[];
  activeGameName: string | null;
  activeGamePackage: string;
  onToggleRestrictDuringGame: (id: string) => void;
  onToggleProtected: (id: string) => void;
  onStopApp: (id: string) => void;
  onStopMultiple: (ids: string[]) => void;
  onRestoreApp: (id: string) => void;
  onRestoreAll: () => void;
  onAddApp: (app: Omit<BackgroundAppEntry, 'id'>) => void;
  onMergeDetectedApps: (detected: DetectedThirdPartyApp[]) => void;
}

type FilterKind = 'running' | 'protected' | 'restricted' | 'social' | 'stopped';

export function BackgroundAppsView({
  apps,
  activeGameName,
  activeGamePackage,
  onToggleRestrictDuringGame,
  onToggleProtected,
  onStopApp,
  onStopMultiple,
  onRestoreApp,
  onRestoreAll,
  onAddApp,
  onMergeDetectedApps,
}: BackgroundAppsViewProps) {
  const [filter, setFilter] = useState<FilterKind>('running');
  const prefixAdb = false;
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [showAdd, setShowAdd] = useState(false);
  const [appName, setAppName] = useState('');
  const [pkgName, setPkgName] = useState('');
  const [category, setCategory] = useState<'social' | 'utility'>('social');
  const [addMode, setAddMode] = useState<'protect' | 'restrict'>('protect');
  const [formError, setFormError] = useState('');
  const [scanning, setScanning] = useState(false);
  const [scanMessage, setScanMessage] = useState('');
  const nativeAndroid = isNativeAndroid();

  const handleScanPhoneApps = async () => {
    setScanning(true);
    setScanMessage('');
    try {
      const detected = await listThirdPartyAppsViaShizuku();
      onMergeDetectedApps(detected);
      setScanMessage(`Detected ${detected.length} non-system apps via Shizuku.`);
    } catch (err) {
      setScanMessage(err instanceof Error ? err.message : 'Connect Shizuku in Commands tab first.');
    } finally {
      setScanning(false);
    }
  };

  const runningApps = useMemo(() => apps.filter((a) => a.running), [apps]);
  const protectedApps = useMemo(
    () => apps.filter((a) => a.protectedFromCleanup),
    [apps],
  );
  const restrictedRuleApps = useMemo(
    () => apps.filter((a) => a.restrictDuringGame && !a.protectedFromCleanup),
    [apps],
  );
  const runningSocialApps = useMemo(
    () => runningApps.filter((a) => a.category === 'social'),
    [runningApps],
  );
  const stoppedApps = useMemo(() => apps.filter((a) => !a.running), [apps]);

  const runningRamMb = useMemo(
    () => runningApps.reduce((acc, a) => acc + a.ramMb, 0),
    [runningApps],
  );
  const restrictedRamMb = useMemo(
    () => restrictedRuleApps.reduce((acc, a) => acc + a.ramMb, 0),
    [restrictedRuleApps],
  );

  const visibleApps = useMemo(() => {
    if (filter === 'protected') return protectedApps;
    if (filter === 'restricted') return restrictedRuleApps;
    if (filter === 'social') return runningSocialApps;
    if (filter === 'stopped') return stoppedApps;
    return runningApps;
  }, [filter, runningApps, protectedApps, restrictedRuleApps, runningSocialApps, stoppedApps]);

  const protectedPackages = useMemo(
    () => protectedApps.map((a) => a.packageName),
    [protectedApps],
  );

  const restrictedPackages = useMemo(
    () => restrictedRuleApps.map((a) => a.packageName),
    [restrictedRuleApps],
  );

  const restrictOnOpenCommand = useMemo(
    () => buildRestrictDuringGameCommand(restrictedPackages, prefixAdb),
    [restrictedPackages, prefixAdb],
  );

  const restoreOnCloseCommand = useMemo(
    () => buildRestoreSpecificAppsCommand(restrictedPackages, prefixAdb),
    [restrictedPackages, prefixAdb],
  );

  const clearCacheCommand = useMemo(
    () => buildClearNonSystemCacheCommand(activeGamePackage, protectedPackages, prefixAdb),
    [activeGamePackage, protectedPackages, prefixAdb],
  );

  const closeBgCommand = useMemo(
    () => buildCloseRunningBgExceptProtectedCommand(activeGamePackage, protectedPackages, prefixAdb),
    [activeGamePackage, protectedPackages, prefixAdb],
  );

  const detectCommand = useMemo(
    () => buildDetectRunningNonSystemCommand(prefixAdb),
    [prefixAdb],
  );

  const copyText = async (text: string, key: string) => {
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      const ta = document.createElement('textarea');
      ta.value = text;
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    setCopiedId(key);
    window.setTimeout(() => setCopiedId(null), 1600);
  };

  const handleAddSubmit = (e: FormEvent) => {
    e.preventDefault();
    const cleanName = appName.trim();
    const cleanPkg = pkgName.trim();
    if (!cleanName || !cleanPkg) {
      setFormError('Enter both an app name and its Android package name.');
      return;
    }
    if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(cleanPkg)) {
      setFormError('Use a valid package format, e.g. com.instagram.android');
      return;
    }
    onAddApp({
      name: cleanName,
      packageName: cleanPkg,
      category,
      ramMb: category === 'social' ? 120 : 85,
      running: true,
      restrictDuringGame: addMode === 'restrict',
      protectedFromCleanup: addMode === 'protect',
    });
    setAppName('');
    setPkgName('');
    setFormError('');
    setShowAdd(false);
    setFilter(addMode === 'protect' ? 'protected' : 'restricted');
  };

  return (
    <div className="space-y-8">
      {/* Header */}
      <section className="flex flex-col gap-4 lg:flex-row lg:items-end lg:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            Non-system apps only
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            {activeGameName
              ? `Booster active (${activeGameName})`
              : 'Booster inactive (apps running normally)'}
          </p>
          <h1 className="mt-2 text-3xl font-bold tracking-tight text-white">
            Background apps & protection
          </h1>
          <p className="mt-2 max-w-2xl text-sm text-slate-400 leading-relaxed">
            When a library game opens, A2 Tune clears non-system app caches and closes running background apps (like Instagram). Add important apps to <strong className="text-emerald-300 font-medium">Protected</strong> so they are never cleared or closed. System apps are always protected.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5 shrink-0">
          {nativeAndroid && (
            <button
              type="button"
              onClick={handleScanPhoneApps}
              disabled={scanning}
              className="min-h-[42px] inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-4 py-2 text-xs font-semibold text-[#0B0D10] hover:bg-emerald-400 disabled:opacity-50 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${scanning ? 'animate-spin' : ''}`} />
              {scanning ? 'Scanning...' : 'Scan Phone Apps'}
            </button>
          )}
          <button
            type="button"
            onClick={() =>
              onStopMultiple(
                runningSocialApps.filter((a) => !a.protectedFromCleanup).map((a) => a.id),
              )
            }
            disabled={runningSocialApps.filter((a) => !a.protectedFromCleanup).length === 0}
            className="min-h-[42px] rounded-xl bg-sky-500 px-4 py-2 text-xs font-semibold text-[#0B0D10] hover:bg-sky-400 disabled:opacity-40 disabled:cursor-not-allowed transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            Stop unprotected social ({runningSocialApps.filter((a) => !a.protectedFromCleanup).length})
          </button>
          <button
            type="button"
            onClick={() => {
              setAddMode('protect');
              setShowAdd(true);
            }}
            className="min-h-[42px] inline-flex items-center gap-1.5 rounded-xl bg-emerald-500/15 border border-emerald-500/40 px-4 py-2 text-xs font-semibold text-emerald-300 hover:bg-emerald-500/25 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <Shield className="w-3.5 h-3.5" />
            Protect app
          </button>
          <button
            type="button"
            onClick={() => setShowAdd((prev) => !prev)}
            className="min-h-[42px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.08] px-4 py-2 text-xs font-medium text-white hover:bg-white/[0.14] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <Plus className="w-3.5 h-3.5" />
            Add app
          </button>
        </div>
      </section>

      {scanMessage && (
        <div className="rounded-2xl bg-[#13171D] border border-emerald-500/35 px-4 py-3 text-xs text-slate-200">
          {scanMessage}
        </div>
      )}

      {/* Lifecycle Summary Strip */}
      <section className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <div className="rounded-2xl bg-[#13171D] border border-emerald-500/25 p-5">
          <div className="flex items-center gap-2 text-xs text-emerald-400">
            <ShieldCheck className="w-4 h-4 shrink-0" />
            <span className="font-medium">Protected (Never cleared or closed)</span>
          </div>
          <p className="mt-1 font-mono text-2xl font-bold text-white tabular-nums">
            {protectedApps.length} apps
          </p>
          <p className="mt-1 text-xs text-slate-400">
            Skipped during cache clear & background close
          </p>
        </div>
        <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-5">
          <p className="text-xs text-slate-400">Restricted during game</p>
          <p className="mt-1 font-mono text-2xl font-bold text-sky-400 tabular-nums">
            {restrictedRuleApps.length} apps
          </p>
          <p className="mt-1 font-mono text-xs text-slate-400 tabular-nums">
            ~{restrictedRamMb} MB saved · Returns normal on exit
          </p>
        </div>
        <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-5">
          <p className="text-xs text-slate-400">Currently running (non-system)</p>
          <p className="mt-1 font-mono text-2xl font-bold text-white tabular-nums">
            {runningApps.length} apps
          </p>
          <p className="mt-1 font-mono text-xs text-slate-400 tabular-nums">
            {runningRamMb} MB active load
          </p>
        </div>
      </section>

      {showAdd && (
        <form
          onSubmit={handleAddSubmit}
          className="rounded-2xl bg-[#13171D] border border-white/[0.1] p-6 space-y-4"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <h2 className="text-base font-semibold text-white">
              {addMode === 'protect'
                ? 'Add protected app (never clear cache or close)'
                : 'Add installed non-system app'}
            </h2>
            <div className="inline-flex rounded-xl bg-[#0B0D10] border border-white/[0.08] p-1">
              <button
                type="button"
                onClick={() => setAddMode('protect')}
                className={`min-h-[32px] rounded-lg px-3 text-xs font-medium cursor-pointer ${
                  addMode === 'protect' ? 'bg-emerald-500/20 text-emerald-300' : 'text-slate-400'
                }`}
              >
                Protect app
              </button>
              <button
                type="button"
                onClick={() => setAddMode('restrict')}
                className={`min-h-[32px] rounded-lg px-3 text-xs font-medium cursor-pointer ${
                  addMode === 'restrict' ? 'bg-sky-500/20 text-sky-300' : 'text-slate-400'
                }`}
              >
                Restrict in game
              </button>
            </div>
          </div>
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
            <div>
              <label htmlFor="bg-app-name" className="block text-xs font-medium text-slate-400">
                App name
              </label>
              <input
                id="bg-app-name"
                type="text"
                value={appName}
                onChange={(e) => setAppName(e.target.value)}
                placeholder="YouTube Music"
                className="mt-1.5 min-h-[42px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="bg-app-pkg" className="block text-xs font-medium text-slate-400">
                Package name
              </label>
              <input
                id="bg-app-pkg"
                type="text"
                value={pkgName}
                onChange={(e) => setPkgName(e.target.value)}
                placeholder="com.google.android.apps.youtube.music"
                className="mt-1.5 min-h-[42px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 font-mono text-xs text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="bg-app-cat" className="block text-xs font-medium text-slate-400">
                Category
              </label>
              <select
                id="bg-app-cat"
                value={category}
                onChange={(e) => setCategory(e.target.value as 'social' | 'utility')}
                className="mt-1.5 min-h-[42px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white focus:border-emerald-500 focus:outline-none"
              >
                <option value="social" className="bg-[#0B0D10]">Social media</option>
                <option value="utility" className="bg-[#0B0D10]">Other non-system app</option>
              </select>
            </div>
          </div>

          {formError && (
            <p className="text-xs text-red-400" role="alert">
              {formError}
            </p>
          )}

          <div className="flex items-center justify-end gap-3">
            <button
              type="button"
              onClick={() => {
                setShowAdd(false);
                setFormError('');
              }}
              className="min-h-[38px] px-4 text-xs text-slate-400 hover:text-white cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              className="min-h-[38px] rounded-xl bg-white px-4 text-xs font-semibold text-[#0B0D10] hover:bg-slate-200 cursor-pointer"
            >
              Add to list
            </button>
          </div>
        </form>
      )}

      {/* Filter Bar */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="inline-flex flex-wrap rounded-xl bg-[#13171D] border border-white/[0.08] p-1">
          {[
            { id: 'running' as const, label: `Running (${runningApps.length})` },
            { id: 'protected' as const, label: `Protected (${protectedApps.length})` },
            { id: 'restricted' as const, label: `Restricted (${restrictedRuleApps.length})` },
            { id: 'social' as const, label: `Social (${runningSocialApps.length})` },
            { id: 'stopped' as const, label: `Stopped (${stoppedApps.length})` },
          ].map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => setFilter(tab.id)}
              className={`min-h-[36px] rounded-lg px-3.5 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                filter === tab.id ? 'bg-white/[0.12] text-white' : 'text-slate-400 hover:text-slate-200'
              }`}
            >
              {tab.label}
            </button>
          ))}
        </div>

        {stoppedApps.length > 0 && (
          <button
            type="button"
            onClick={onRestoreAll}
            className="min-h-[36px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.06] px-3.5 text-xs font-medium text-slate-200 hover:bg-white/[0.12] transition-colors cursor-pointer"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Return all to normal
          </button>
        )}
      </div>

      {/* App Rows */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] divide-y divide-white/[0.06]">
        {visibleApps.length === 0 ? (
          <div className="p-8 text-center text-sm text-slate-400">
            {filter === 'stopped'
              ? 'No non-system apps are stopped right now.'
              : filter === 'protected'
                ? 'No protected apps yet. Tap "Protect" on any app so cache clearing and background closing skip it.'
                : filter === 'restricted'
                  ? 'No apps are marked to restrict during games yet. Toggle "Restrict" on any app.'
                  : 'No running non-system apps in this filter.'}
          </div>
        ) : (
          visibleApps.map((app) => {
            const singleCmd = buildStopSingleAppCommand(app.packageName, prefixAdb);
            return (
              <div
                key={app.id}
                className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between"
              >
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <p className="text-sm font-semibold text-white">{app.name}</p>
                    <span className="text-xs text-slate-400">
                      · {app.category === 'social' ? 'Social media' : 'Third-party'} ·{' '}
                      <span className="font-mono tabular-nums">{app.ramMb} MB</span>
                    </span>
                    {app.protectedFromCleanup && (
                      <span className="text-xs font-medium text-emerald-400">
                        · Protected (skipped on boost)
                      </span>
                    )}
                    {!app.running && !app.protectedFromCleanup && (
                      <span className="text-xs font-medium text-sky-400">
                        · Closed / restricted
                      </span>
                    )}
                  </div>
                  <p className="mt-0.5 font-mono text-xs text-slate-400 truncate">
                    {app.packageName}
                  </p>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={() => onToggleProtected(app.id)}
                    aria-pressed={app.protectedFromCleanup}
                    className={`min-h-[36px] inline-flex items-center gap-1.5 rounded-lg px-3 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer border ${
                      app.protectedFromCleanup
                        ? 'bg-emerald-500/15 border-emerald-500/45 text-emerald-300'
                        : 'bg-white/[0.04] border-white/[0.08] text-slate-400 hover:text-slate-200'
                    }`}
                  >
                    <Shield className="w-3 h-3" />
                    {app.protectedFromCleanup ? 'Protected: ON' : 'Protect'}
                  </button>

                  <button
                    type="button"
                    onClick={() => onToggleRestrictDuringGame(app.id)}
                    aria-pressed={app.restrictDuringGame}
                    className={`min-h-[36px] inline-flex items-center gap-1.5 rounded-lg px-3 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer border ${
                      app.restrictDuringGame && !app.protectedFromCleanup
                        ? 'bg-sky-500/15 border-sky-500/45 text-sky-300'
                        : 'bg-white/[0.04] border-white/[0.08] text-slate-400 hover:text-slate-200'
                    }`}
                  >
                    <Lock className="w-3 h-3" />
                    {app.restrictDuringGame && !app.protectedFromCleanup ? 'Restrict: ON' : 'Restrict'}
                  </button>

                  <button
                    type="button"
                    onClick={() => copyText(singleCmd, app.id)}
                    className="min-h-[36px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.06] px-3 text-xs font-medium text-slate-200 hover:bg-white/[0.12] transition-colors whitespace-nowrap cursor-pointer"
                  >
                    {copiedId === app.id ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-emerald-400" />
                        Copied
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5" />
                        ADB Cmd
                      </>
                    )}
                  </button>

                  {app.running ? (
                    <button
                      type="button"
                      onClick={() => onStopApp(app.id)}
                      className="min-h-[36px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.08] px-3.5 text-xs font-semibold text-white hover:bg-emerald-500 hover:text-[#0B0D10] transition-colors whitespace-nowrap cursor-pointer"
                    >
                      <Square className="w-3 h-3 fill-current" />
                      Stop now
                    </button>
                  ) : (
                    <button
                      type="button"
                      onClick={() => onRestoreApp(app.id)}
                      className="min-h-[36px] inline-flex items-center gap-1.5 rounded-lg bg-emerald-500/15 px-3.5 text-xs font-medium text-emerald-400 hover:bg-emerald-500/25 transition-colors whitespace-nowrap cursor-pointer"
                    >
                      Normal
                    </button>
                  )}
                </div>
              </div>
            );
          })
        )}
      </section>

      {/* Real Device ADB / Shizuku Commands */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6 space-y-5">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h2 className="text-base font-semibold text-white">
              Redmi A2 open/close background rules
            </h2>
            <p className="mt-1 text-xs text-slate-400">
              Restricts only your selected non-system apps when a game opens, and returns them to normal when the game closes (on-device Shizuku / Termux).
            </p>
          </div>
        </div>

        <div className="space-y-4">
          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4">
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs font-medium text-slate-200">
                1. Detect currently running non-system apps
              </p>
              <button
                type="button"
                onClick={() => copyText(detectCommand, 'detect')}
                className="min-h-[32px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.07] px-2.5 text-xs text-slate-200 hover:bg-white/[0.12] cursor-pointer shrink-0"
              >
                {copiedId === 'detect' ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                {copiedId === 'detect' ? 'Copied' : 'Copy'}
              </button>
            </div>
            <pre className="mt-2.5 overflow-x-auto font-mono text-xs text-slate-300 leading-relaxed">
              <code>{detectCommand}</code>
            </pre>
          </div>

          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4">
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs font-medium text-slate-200">
                2. Clear non-system apps cache (skips {protectedApps.length} protected & system apps)
              </p>
              <button
                type="button"
                onClick={() => copyText(clearCacheCommand, 'clear-cache')}
                className="min-h-[32px] inline-flex items-center gap-1.5 rounded-lg bg-emerald-500 px-3 text-xs font-semibold text-[#0B0D10] hover:bg-emerald-400 cursor-pointer shrink-0"
              >
                {copiedId === 'clear-cache' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                {copiedId === 'clear-cache' ? 'Copied' : 'Copy'}
              </button>
            </div>
            <pre className="mt-2.5 overflow-x-auto font-mono text-xs text-slate-300 leading-relaxed">
              <code>{clearCacheCommand}</code>
            </pre>
          </div>

          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4">
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs font-medium text-slate-200">
                3. Close running background apps (skips {protectedApps.length} protected, active game & system apps)
              </p>
              <button
                type="button"
                onClick={() => copyText(closeBgCommand, 'close-bg')}
                className="min-h-[32px] inline-flex items-center gap-1.5 rounded-lg bg-sky-500 px-3 text-xs font-semibold text-[#0B0D10] hover:bg-sky-400 cursor-pointer shrink-0"
              >
                {copiedId === 'close-bg' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                {copiedId === 'close-bg' ? 'Copied' : 'Copy'}
              </button>
            </div>
            <pre className="mt-2.5 overflow-x-auto font-mono text-xs text-slate-300 leading-relaxed">
              <code>{closeBgCommand}</code>
            </pre>
          </div>

          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4">
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs font-medium text-slate-200">
                4. When game opens — restrict {restrictedRuleApps.length} selected non-system app(s)
              </p>
              {restrictOnOpenCommand && (
                <button
                  type="button"
                  onClick={() => copyText(restrictOnOpenCommand, 'restrict-open')}
                  className="min-h-[32px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.07] px-2.5 text-xs text-slate-200 hover:bg-white/[0.12] cursor-pointer shrink-0"
                >
                  {copiedId === 'restrict-open' ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                  {copiedId === 'restrict-open' ? 'Copied' : 'Copy'}
                </button>
              )}
            </div>
            <pre className="mt-2.5 overflow-x-auto font-mono text-xs text-slate-300 leading-relaxed">
              <code>
                {restrictOnOpenCommand ||
                  '# Turn on "Restrict" for any app above to generate this command.'}
              </code>
            </pre>
          </div>

          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4">
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs font-medium text-slate-200">
                5. When game closes — return those {restrictedRuleApps.length} app(s) to normal working
              </p>
              {restoreOnCloseCommand && (
                <button
                  type="button"
                  onClick={() => copyText(restoreOnCloseCommand, 'restore-close')}
                  className="min-h-[32px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.07] px-2.5 text-xs text-slate-200 hover:bg-white/[0.12] cursor-pointer shrink-0"
                >
                  {copiedId === 'restore-close' ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                  {copiedId === 'restore-close' ? 'Copied' : 'Copy'}
                </button>
              )}
            </div>
            <pre className="mt-2.5 overflow-x-auto font-mono text-xs text-slate-300 leading-relaxed">
              <code>
                {restoreOnCloseCommand ||
                  '# Turn on "Restrict" for any app above to generate its restore command.'}
              </code>
            </pre>
          </div>
        </div>
      </section>
    </div>
  );
}
