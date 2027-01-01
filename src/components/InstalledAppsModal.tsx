import { useEffect, useMemo, useState } from 'react';
import {
  Check,
  Gamepad2,
  Lock,
  Plus,
  RefreshCw,
  Search,
  Shield,
  X,
} from 'lucide-react';
import { BackgroundAppEntry, GameEntry } from '../types';
import { DetectedThirdPartyApp } from '../utils/shizukuBridge';

interface InstalledAppsModalProps {
  isOpen: boolean;
  onClose: () => void;
  installedApps: DetectedThirdPartyApp[];
  games: GameEntry[];
  bgApps: BackgroundAppEntry[];
  onAddGameFromApp: (app: { name: string; packageName: string }) => void;
  onToggleProtectedApp: (pkgOrId: string, appInfo?: { name: string; packageName: string }) => void;
  onToggleRestrictApp: (pkgOrId: string, appInfo?: { name: string; packageName: string }) => void;
  onRescan: () => Promise<void>;
  isScanning?: boolean;
  initialFilter?: 'all' | 'games' | 'protected' | 'restricted' | 'unadded';
  title?: string;
  subtitle?: string;
}

type TabFilter = 'all' | 'games' | 'protected' | 'restricted' | 'unadded';

export function InstalledAppsModal({
  isOpen,
  onClose,
  installedApps,
  games,
  bgApps,
  onAddGameFromApp,
  onToggleProtectedApp,
  onToggleRestrictApp,
  onRescan,
  isScanning = false,
  initialFilter = 'all',
  title = 'Installed Apps Manager',
  subtitle = 'Select any non-system app to add to your game library, protect from memory clearing, or restrict in background.',
}: InstalledAppsModalProps) {
  const [filter, setFilter] = useState<TabFilter>(initialFilter);
  const [search, setSearch] = useState('');

  useEffect(() => {
    if (isOpen) {
      setFilter(initialFilter);
      setSearch('');
    }
  }, [isOpen, initialFilter]);

  const gamesPkgSet = useMemo(
    () => new Set(games.map((g) => g.packageName.toLowerCase())),
    [games],
  );

  const bgAppsByPkg = useMemo(() => {
    const map = new Map<string, BackgroundAppEntry>();
    for (const a of bgApps) {
      map.set(a.packageName.toLowerCase(), a);
    }
    return map;
  }, [bgApps]);

  const appsWithMeta = useMemo(() => {
    return installedApps.map((app) => {
      const pkgLower = app.packageName.toLowerCase();
      const inGames = gamesPkgSet.has(pkgLower);
      const bgEntry = bgAppsByPkg.get(pkgLower);
      const isProtected = Boolean(bgEntry?.protectedFromCleanup);
      const isRestricted = Boolean(bgEntry?.restrictDuringGame && !bgEntry?.protectedFromCleanup);
      const label = app.name && app.name.trim().length > 0
        ? app.name.trim()
        : app.packageName.split('.').pop() || app.packageName;

      return {
        ...app,
        displayName: label,
        inGames,
        isProtected,
        isRestricted,
        bgEntry,
      };
    });
  }, [installedApps, gamesPkgSet, bgAppsByPkg]);

  const filteredApps = useMemo(() => {
    const q = search.trim().toLowerCase();
    return appsWithMeta.filter((app) => {
      // Tab filter
      if (filter === 'games' && !app.inGames) return false;
      if (filter === 'protected' && !app.isProtected) return false;
      if (filter === 'restricted' && !app.isRestricted) return false;
      if (filter === 'unadded' && (app.inGames || app.isProtected || app.isRestricted)) return false;

      // Search query
      if (q) {
        const matchName = app.displayName.toLowerCase().includes(q);
        const matchPkg = app.packageName.toLowerCase().includes(q);
        return matchName || matchPkg;
      }
      return true;
    });
  }, [appsWithMeta, filter, search]);

  const counts = useMemo(() => {
    let gamesCount = 0;
    let protectedCount = 0;
    let restrictedCount = 0;
    let unaddedCount = 0;

    for (const a of appsWithMeta) {
      if (a.inGames) gamesCount++;
      if (a.isProtected) protectedCount++;
      if (a.isRestricted) restrictedCount++;
      if (!a.inGames && !a.isProtected && !a.isRestricted) unaddedCount++;
    }

    return {
      all: appsWithMeta.length,
      games: gamesCount,
      protected: protectedCount,
      restricted: restrictedCount,
      unadded: unaddedCount,
    };
  }, [appsWithMeta]);

  if (!isOpen) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/75 backdrop-blur-sm p-0 sm:p-4 overflow-y-auto animate-in fade-in duration-150"
      role="dialog"
      aria-modal="true"
      aria-labelledby="installed-apps-title"
    >
      <div className="w-full max-w-3xl rounded-t-3xl sm:rounded-2xl bg-[#0F1318] border border-white/[0.12] shadow-2xl flex flex-col max-h-[92vh] sm:max-h-[85vh] overflow-hidden">
        {/* Header */}
        <div className="p-5 sm:p-6 border-b border-white/[0.08] bg-[#13171D] shrink-0">
          <div className="flex items-start justify-between gap-4">
            <div className="min-w-0">
              <div className="flex items-center gap-2 text-xs font-medium text-emerald-400">
                <span>Non-system apps</span>
                <span aria-hidden="true">·</span>
                <span className="font-mono tabular-nums">{counts.all} detected on phone</span>
              </div>
              <h2 id="installed-apps-title" className="mt-1 text-xl sm:text-2xl font-bold tracking-tight text-white">
                {title}
              </h2>
              <p className="mt-1 text-xs sm:text-sm text-slate-400 leading-relaxed">
                {subtitle}
              </p>
            </div>

            <div className="flex items-center gap-2 shrink-0">
              <button
                type="button"
                onClick={onRescan}
                disabled={isScanning}
                aria-label="Rescan phone apps"
                className="min-h-[40px] min-w-[40px] inline-flex items-center justify-center rounded-xl bg-white/[0.08] text-slate-300 hover:text-white hover:bg-white/[0.14] disabled:opacity-50 transition-colors cursor-pointer"
                title="Rescan installed apps on phone"
              >
                <RefreshCw className={`w-4 h-4 ${isScanning ? 'animate-spin text-emerald-400' : ''}`} />
              </button>
              <button
                type="button"
                onClick={onClose}
                aria-label="Close dialog"
                className="min-h-[40px] min-w-[40px] inline-flex items-center justify-center rounded-xl bg-white/[0.08] text-slate-300 hover:text-white hover:bg-white/[0.14] transition-colors cursor-pointer"
              >
                <X className="w-5 h-5" />
              </button>
            </div>
          </div>

          {/* Search bar */}
          <div className="mt-4 relative">
            <Search className="w-4 h-4 text-slate-500 absolute left-3.5 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search by app name or package (e.g. Free Fire, WhatsApp)..."
              className="min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] pl-10 pr-9 text-sm text-white placeholder:text-slate-500 focus:border-emerald-500 focus:outline-none transition-colors"
            />
            {search && (
              <button
                type="button"
                onClick={() => setSearch('')}
                aria-label="Clear search"
                className="absolute right-3 top-1/2 -translate-y-1/2 text-slate-500 hover:text-white cursor-pointer"
              >
                <X className="w-4 h-4" />
              </button>
            )}
          </div>

          {/* Filter Segmented Controls */}
          <div className="mt-4 flex flex-wrap gap-1.5">
            {[
              { id: 'all' as const, label: `All (${counts.all})` },
              { id: 'games' as const, label: `In Games (${counts.games})` },
              { id: 'protected' as const, label: `Protected (${counts.protected})` },
              { id: 'restricted' as const, label: `Restricted (${counts.restricted})` },
              { id: 'unadded' as const, label: `Unassigned (${counts.unadded})` },
            ].map((tab) => (
              <button
                key={tab.id}
                type="button"
                onClick={() => setFilter(tab.id)}
                className={`min-h-[36px] rounded-lg px-3 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                  filter === tab.id
                    ? 'bg-emerald-500/20 text-emerald-300 border border-emerald-500/40 shadow-xs'
                    : 'bg-white/[0.04] text-slate-400 hover:text-slate-200 border border-transparent'
                }`}
              >
                {tab.label}
              </button>
            ))}
          </div>
        </div>

        {/* Scrollable App List */}
        <div className="flex-1 overflow-y-auto divide-y divide-white/[0.06] p-2 sm:p-4">
          {filteredApps.length === 0 ? (
            <div className="py-12 px-4 text-center">
              <p className="text-sm font-medium text-slate-300">
                {search ? `No apps matching "${search}"` : 'No apps in this filter'}
              </p>
              <p className="mt-1 text-xs text-slate-500">
                {search ? 'Try clearing the search box or selecting "All".' : 'Change the filter tab above to view other apps.'}
              </p>
            </div>
          ) : (
            filteredApps.map((app) => {
              const initialLetters = (app.displayName || app.packageName)
                .slice(0, 2)
                .toUpperCase();

              return (
                <div
                  key={app.packageName}
                  className="p-3 sm:p-4 rounded-xl hover:bg-white/[0.03] transition-colors flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3"
                >
                  {/* Left info */}
                  <div className="flex items-center gap-3 min-w-0">
                    <div
                      className={`w-10 h-10 rounded-xl flex items-center justify-center font-bold text-xs shrink-0 border ${
                        app.isProtected
                          ? 'bg-emerald-500/15 border-emerald-500/40 text-emerald-300'
                          : app.inGames
                            ? 'bg-sky-500/15 border-sky-500/40 text-sky-300'
                            : 'bg-white/[0.06] border-white/[0.1] text-slate-300'
                      }`}
                    >
                      {initialLetters}
                    </div>

                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold text-white truncate max-w-[220px] sm:max-w-[280px]">
                          {app.displayName}
                        </span>
                        {app.running && (
                          <span className="text-[11px] font-medium text-slate-400">
                            · Running
                          </span>
                        )}
                        {app.isProtected && (
                          <span className="text-[11px] font-medium text-emerald-400">
                            · Protected
                          </span>
                        )}
                        {app.isRestricted && (
                          <span className="text-[11px] font-medium text-sky-400">
                            · Restricted
                          </span>
                        )}
                      </div>
                      <p className="font-mono text-xs text-slate-400 truncate mt-0.5">
                        {app.packageName}
                      </p>
                    </div>
                  </div>

                  {/* Right actions */}
                  <div className="flex flex-wrap items-center gap-2 shrink-0 self-end sm:self-center">
                    {/* Game Library Action */}
                    {app.inGames ? (
                      <span className="min-h-[38px] inline-flex items-center gap-1.5 rounded-lg bg-sky-500/15 border border-sky-500/35 px-3 text-xs font-medium text-sky-300">
                        <Check className="w-3.5 h-3.5" />
                        In Library
                      </span>
                    ) : (
                      <button
                        type="button"
                        onClick={() =>
                          onAddGameFromApp({
                            name: app.displayName,
                            packageName: app.packageName,
                          })
                        }
                        className="min-h-[38px] inline-flex items-center gap-1.5 rounded-lg bg-white px-3 text-xs font-semibold text-[#0B0D10] hover:bg-slate-200 active:scale-[0.98] transition-all cursor-pointer whitespace-nowrap shadow-xs"
                      >
                        <Plus className="w-3.5 h-3.5" />
                        <Gamepad2 className="w-3.5 h-3.5 text-sky-600" />
                        Add to Games
                      </button>
                    )}

                    {/* Protect Toggle */}
                    <button
                      type="button"
                      onClick={() =>
                        onToggleProtectedApp(
                          app.bgEntry?.id || app.packageName,
                          { name: app.displayName, packageName: app.packageName },
                        )
                      }
                      aria-pressed={app.isProtected}
                      className={`min-h-[38px] inline-flex items-center gap-1.5 rounded-lg px-3 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer border ${
                        app.isProtected
                          ? 'bg-emerald-500/20 border-emerald-500/50 text-emerald-300'
                          : 'bg-white/[0.04] border-white/[0.08] text-slate-300 hover:text-white hover:bg-white/[0.08]'
                      }`}
                    >
                      <Shield className="w-3.5 h-3.5" />
                      {app.isProtected ? 'Protected' : 'Protect'}
                    </button>

                    {/* Restrict Toggle */}
                    <button
                      type="button"
                      onClick={() =>
                        onToggleRestrictApp(
                          app.bgEntry?.id || app.packageName,
                          { name: app.displayName, packageName: app.packageName },
                        )
                      }
                      aria-pressed={app.isRestricted}
                      className={`min-h-[38px] inline-flex items-center gap-1.5 rounded-lg px-3 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer border ${
                        app.isRestricted
                          ? 'bg-sky-500/20 border-sky-500/50 text-sky-300'
                          : 'bg-white/[0.04] border-white/[0.08] text-slate-300 hover:text-white hover:bg-white/[0.08]'
                      }`}
                    >
                      <Lock className="w-3.5 h-3.5" />
                      {app.isRestricted ? 'Restricted' : 'Restrict'}
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>

        {/* Footer */}
        <div className="p-4 border-t border-white/[0.08] bg-[#13171D] flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 shrink-0">
          <div className="flex flex-wrap items-center gap-2 text-xs text-slate-400">
            <span>{filteredApps.length} app(s) shown</span>
            <span aria-hidden="true">·</span>
            <span>{counts.games} in Games</span>
            <span aria-hidden="true">·</span>
            <span className="text-emerald-400">{counts.protected} Protected</span>
            <span aria-hidden="true">·</span>
            <span className="text-sky-400">{counts.restricted} Restricted</span>
          </div>

          <button
            type="button"
            onClick={onClose}
            className="min-h-[40px] rounded-xl bg-white px-5 text-xs font-semibold text-[#0B0D10] hover:bg-slate-200 transition-colors cursor-pointer self-end sm:self-auto"
          >
            Done
          </button>
        </div>
      </div>
    </div>
  );
}
