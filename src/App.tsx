import { useEffect, useMemo, useRef, useState } from 'react';
import { BookOpen, Check, Copy, Gamepad2, Gauge, Layers, Terminal } from 'lucide-react';
import { ActiveTab, BackgroundAppEntry, BoostModeId, GameEntry, TunerSettings } from './types';
import {
  INITIAL_BACKGROUND_APPS,
  INITIAL_GAMES,
  LEGACY_PRESET_GAME_IDS,
  MODE_PROFILES,
} from './data/profiles';
import { buildApplyCommands, formatShellScript } from './utils/scriptBuilder';
import { BoosterView } from './components/BoosterView';
import { GamesView } from './components/GamesView';
import { BackgroundAppsView } from './components/BackgroundAppsView';
import { CommandsView } from './components/CommandsView';
import { ResearchView } from './components/ResearchView';
import { VivoGameOverlay } from './components/VivoGameOverlay';
import { InstalledAppsModal } from './components/InstalledAppsModal';
import {
  clearNonSystemCacheViaShizuku,
  clearRamAndCacheNative,
  closeBackgroundAppsViaShizuku,
  DetectedThirdPartyApp,
  getShizukuStatus,
  isNativeAndroid,
  launchNativeApp,
  listThirdPartyAppsViaShizuku,
  runShizukuCommand,
  setDoNotDisturbViaShizuku,
  syncNativeBoosterConfig,
} from './utils/shizukuBridge';
import { buildStopSingleAppCommand } from './utils/scriptBuilder';

const STORAGE_KEY = 'a2-tune-state-v1';

interface PersistedState {
  mode: BoostModeId;
  activeGameId: string;
  games: GameEntry[];
  bgApps: BackgroundAppEntry[];
  settings: TunerSettings;
  presetsCleanedV2?: boolean;
}

function getDefaultSettings(mode: BoostModeId): TunerSettings {
  const p = MODE_PROFILES[mode];
  return {
    autoBoostOnLaunch: true,
    clearRamOnBoost: true,
    ramGuardEnabled: true,
    blockNotificationsDnd: false,
    forceGpuRendering: p.forceGpuRendering,
    disableHwOverlays: p.disableHwOverlays,
    disableRamExtension: p.disableRamExtension,
    downscaleFactor: p.defaultScale,
    refreshTarget: p.refreshTarget,
    showFps: true,
    showRam: true,
    showCpuTemp: true,
    showBatteryTemp: true,
    showBatteryStatus: true,
    showClock: true,
  };
}

function preserveUserPrefs(prev: TunerSettings): Partial<TunerSettings> {
  return {
    autoBoostOnLaunch: prev.autoBoostOnLaunch,
    clearRamOnBoost: prev.clearRamOnBoost,
    ramGuardEnabled: prev.ramGuardEnabled,
    blockNotificationsDnd: prev.blockNotificationsDnd,
    forceGpuRendering: prev.forceGpuRendering,
    disableHwOverlays: prev.disableHwOverlays,
    disableRamExtension: prev.disableRamExtension,
    showFps: prev.showFps,
    showRam: prev.showRam,
    showCpuTemp: prev.showCpuTemp,
    showBatteryTemp: prev.showBatteryTemp,
    showBatteryStatus: prev.showBatteryStatus,
    showClock: prev.showClock,
  };
}

function loadPersistedState(): PersistedState {
  const legacyPresetSet = new Set(LEGACY_PRESET_GAME_IDS);
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<PersistedState>;
      const mode: BoostModeId =
        parsed.mode === 'normal' || parsed.mode === 'balanced' || parsed.mode === 'monster'
          ? parsed.mode
          : 'balanced';
      const rawGames = Array.isArray(parsed.games) ? parsed.games : INITIAL_GAMES;
      const games = parsed.presetsCleanedV2
        ? rawGames
        : rawGames.filter((g) => !legacyPresetSet.has(g.id));
      const bgApps: BackgroundAppEntry[] =
        Array.isArray(parsed.bgApps) && parsed.bgApps.length > 0
          ? parsed.bgApps.map((a) => ({
              ...a,
              restrictDuringGame: Boolean(a.restrictDuringGame),
              protectedFromCleanup: Boolean(a.protectedFromCleanup),
            }))
          : INITIAL_BACKGROUND_APPS;
      const activeGameId =
        typeof parsed.activeGameId === 'string' && games.some((g) => g.id === parsed.activeGameId)
          ? parsed.activeGameId
          : (games[0]?.id ?? '');
      const settings: TunerSettings = {
        ...getDefaultSettings(mode),
        ...(parsed.settings ?? {}),
        refreshTarget: 60,
      };
      return { mode, activeGameId, games, bgApps, settings, presetsCleanedV2: true };
    }
  } catch {
    // Fall back to defaults if localStorage is unavailable or corrupt
  }

  return {
    mode: 'balanced',
    activeGameId: INITIAL_GAMES[0]?.id ?? '',
    games: INITIAL_GAMES,
    bgApps: INITIAL_BACKGROUND_APPS,
    settings: getDefaultSettings('balanced'),
    presetsCleanedV2: true,
  };
}

const NAV_ITEMS: { id: ActiveTab; label: string; icon: typeof Gauge }[] = [
  { id: 'booster', label: 'Booster', icon: Gauge },
  { id: 'games', label: 'Games', icon: Gamepad2 },
  { id: 'apps', label: 'BG Apps', icon: Layers },
  { id: 'commands', label: 'Commands', icon: Terminal },
  { id: 'research', label: 'Analysis', icon: BookOpen },
];

export default function App() {
  const initial = useMemo(() => loadPersistedState(), []);

  const [activeTab, setActiveTab] = useState<ActiveTab>('booster');
  const [mode, setMode] = useState<BoostModeId>(initial.mode);
  const [games, setGames] = useState<GameEntry[]>(initial.games);
  const [bgApps, setBgApps] = useState<BackgroundAppEntry[]>(initial.bgApps);
  const [activeGameId, setActiveGameId] = useState<string>(initial.activeGameId);
  const [settings, setSettings] = useState<TunerSettings>(initial.settings);
  const [copiedQuick, setCopiedQuick] = useState(false);
  const [launchedGameId, setLaunchedGameId] = useState<string | null>(null);
  const [exitNotice, setExitNotice] = useState<string | null>(null);
  const [launchClosedAppNames, setLaunchClosedAppNames] = useState<string[]>([]);
  const [preLaunchRunningIds, setPreLaunchRunningIds] = useState<string[]>([]);

  const [installedApps, setInstalledApps] = useState<DetectedThirdPartyApp[]>([]);
  const [isAppPickerOpen, setIsAppPickerOpen] = useState(false);
  const [pickerInitialFilter, setPickerInitialFilter] = useState<'all' | 'games' | 'protected' | 'restricted' | 'unadded'>('all');
  const [isScanningApps, setIsScanningApps] = useState(false);

  const activeGame = useMemo(
    () => games.find((g) => g.id === activeGameId) ?? games[0] ?? null,
    [games, activeGameId],
  );

  const launchedGame = useMemo(
    () => (launchedGameId ? games.find((g) => g.id === launchedGameId) ?? null : null),
    [games, launchedGameId],
  );

  const boosterActive = launchedGame !== null;

  const runningBgCount = useMemo(
    () => bgApps.filter((a) => a.running).length,
    [bgApps],
  );

  const protectedPackages = useMemo(
    () => bgApps.filter((a) => a.protectedFromCleanup).map((a) => a.packageName),
    [bgApps],
  );

  const restrictedPackages = useMemo(
    () =>
      bgApps
        .filter((a) => a.restrictDuringGame && !a.protectedFromCleanup)
        .map((a) => a.packageName),
    [bgApps],
  );

  const nativeConfigHydratedRef = useRef(!isNativeAndroid());

  useEffect(() => {
    if (!isNativeAndroid()) {
      nativeConfigHydratedRef.current = true;
      return;
    }
    let cancelled = false;
    void getShizukuStatus()
      .then((status) => {
        if (cancelled || !status) return;
        const nativeMode = status.mode;
        if (nativeMode === 'normal' || nativeMode === 'balanced' || nativeMode === 'monster') {
          const nextScale =
            typeof status.downscaleFactor === 'number' && status.downscaleFactor > 0.4
              ? status.downscaleFactor
              : getDefaultSettings(nativeMode).downscaleFactor;
          setMode(nativeMode);
          setSettings((prev) => ({
            ...prev,
            forceGpuRendering:
              typeof status.forceGpuRendering === 'boolean'
                ? status.forceGpuRendering
                : prev.forceGpuRendering,
            disableHwOverlays:
              typeof status.disableHwOverlays === 'boolean'
                ? status.disableHwOverlays
                : prev.disableHwOverlays,
            disableRamExtension:
              typeof status.disableRamExtension === 'boolean'
                ? status.disableRamExtension
                : prev.disableRamExtension,
            blockNotificationsDnd:
              typeof status.blockNotificationsDnd === 'boolean'
                ? status.blockNotificationsDnd
                : prev.blockNotificationsDnd,
            clearRamOnBoost:
              typeof status.clearRamOnBoost === 'boolean'
                ? status.clearRamOnBoost
                : prev.clearRamOnBoost,
            ramGuardEnabled:
              typeof status.ramGuardEnabled === 'boolean'
                ? status.ramGuardEnabled
                : prev.ramGuardEnabled,
            showFps: typeof status.showFps === 'boolean' ? status.showFps : prev.showFps,
            showRam: typeof status.showRam === 'boolean' ? status.showRam : prev.showRam,
            showCpuTemp:
              typeof status.showCpuTemp === 'boolean' ? status.showCpuTemp : prev.showCpuTemp,
            showBatteryTemp:
              typeof status.showBatteryTemp === 'boolean'
                ? status.showBatteryTemp
                : prev.showBatteryTemp,
            showBatteryStatus:
              typeof status.showBatteryStatus === 'boolean'
                ? status.showBatteryStatus
                : prev.showBatteryStatus,
            showClock: typeof status.showClock === 'boolean' ? status.showClock : prev.showClock,
            downscaleFactor: nextScale,
            refreshTarget: 60,
          }));
          setGames((prev) =>
            prev.map((g) =>
              g.id === activeGameId
                ? { ...g, selectedMode: nativeMode, downscaleFactor: nextScale }
                : g,
            ),
          );
        }
      })
      .catch(() => {
        // Proceed with local state if native bridge is temporarily unavailable
      })
      .finally(() => {
        if (!cancelled) {
          nativeConfigHydratedRef.current = true;
        }
      });
    return () => {
      cancelled = true;
    };
    // Only hydrate once when opening the app window
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    try {
      const payload: PersistedState = {
        mode,
        activeGameId,
        games,
        bgApps,
        settings,
        presetsCleanedV2: true,
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore quota errors
    }

    if (isNativeAndroid() && nativeConfigHydratedRef.current) {
      void syncNativeBoosterConfig({
        libraryPackages: games.map((g) => g.packageName),
        restrictedPackages,
        protectedPackages,
        mode,
        settings,
      });
    }
  }, [mode, activeGameId, games, bgApps, settings, restrictedPackages, protectedPackages]);

  const handleToggleProtected = (id: string) => {
    setBgApps((prev) =>
      prev.map((a) => {
        if (a.id !== id) return a;
        const nextProtected = !a.protectedFromCleanup;
        return {
          ...a,
          protectedFromCleanup: nextProtected,
          restrictDuringGame: nextProtected ? false : a.restrictDuringGame,
          running: nextProtected ? true : a.running,
        };
      }),
    );
  };

  const handleToggleRestrictDuringGame = (id: string) => {
    setBgApps((prev) =>
      prev.map((a) => {
        if (a.id !== id) return a;
        const nextRestrict = !a.restrictDuringGame;
        return {
          ...a,
          restrictDuringGame: nextRestrict,
          protectedFromCleanup: nextRestrict ? false : a.protectedFromCleanup,
          // If booster is currently active inside a game, apply restriction live
          running: boosterActive ? !nextRestrict : a.running,
        };
      }),
    );
  };

  const handleStopBgApp = (id: string) => {
    const target = bgApps.find((a) => a.id === id);
    if (target && isNativeAndroid()) {
      void runShizukuCommand(buildStopSingleAppCommand(target.packageName, false));
    }
    setBgApps((prev) => prev.map((a) => (a.id === id ? { ...a, running: false } : a)));
  };

  const handleStopMultipleBgApps = (ids: string[]) => {
    const idSet = new Set(ids);
    if (isNativeAndroid()) {
      const cmds = bgApps
        .filter((a) => idSet.has(a.id))
        .map((a) => buildStopSingleAppCommand(a.packageName, false))
        .join('; ');
      if (cmds) void runShizukuCommand(cmds);
    }
    setBgApps((prev) => prev.map((a) => (idSet.has(a.id) ? { ...a, running: false } : a)));
  };

  const handleRestoreBgApp = (id: string) => {
    const target = bgApps.find((a) => a.id === id);
    if (target && isNativeAndroid()) {
      void runShizukuCommand(
        `cmd appops set "${target.packageName}" RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket "${target.packageName}" active`,
      );
    }
    setBgApps((prev) => prev.map((a) => (a.id === id ? { ...a, running: true } : a)));
  };

  const handleRestoreAllBgApps = () => {
    if (isNativeAndroid()) {
      const cmds = bgApps
        .map(
          (a) =>
            `cmd appops set "${a.packageName}" RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket "${a.packageName}" active`,
        )
        .join('; ');
      if (cmds) void runShizukuCommand(cmds);
    }
    setBgApps((prev) => prev.map((a) => ({ ...a, running: true })));
  };

  const handleAddBgApp = (entry: Omit<BackgroundAppEntry, 'id'>) => {
    setBgApps((prev) => [
      { ...entry, id: `bg-${Date.now()}` },
      ...prev,
    ]);
  };

  const filterGamesToDownloaded = (detected: DetectedThirdPartyApp[]) => {
    if (!isNativeAndroid() || detected.length === 0) return;
    const detectedPkgSet = new Set(detected.map((d) => d.packageName.toLowerCase()));
    setGames((prev) => {
      const installedOnly = prev.filter((g) => detectedPkgSet.has(g.packageName.toLowerCase()));
      if (installedOnly.length === prev.length) return prev;
      return installedOnly;
    });
  };

  useEffect(() => {
    if (games.length === 0 && activeGameId !== '') {
      setActiveGameId('');
    } else if (games.length > 0 && !games.some((g) => g.id === activeGameId)) {
      setActiveGameId(games[0].id);
    }
  }, [games, activeGameId]);

  const handleMergeDetectedApps = (detected: DetectedThirdPartyApp[]) => {
    const detectedPkgSet = new Set(detected.map((d) => d.packageName.toLowerCase()));
    setBgApps((prev) => {
      const baseList =
        isNativeAndroid() && detected.length > 0
          ? prev.filter((item) => detectedPkgSet.has(item.packageName.toLowerCase()))
          : prev;
      const byPkg = new Map(baseList.map((item) => [item.packageName.toLowerCase(), item]));
      const updated = baseList.map((item) => {
        const found = detected.find(
          (d) => d.packageName.toLowerCase() === item.packageName.toLowerCase(),
        );
        return found
          ? {
              ...item,
              running: found.running,
              name: found.name && found.name.trim().length > 0 ? found.name : item.name,
            }
          : item;
      });
      const added: BackgroundAppEntry[] = [];
      for (const d of detected) {
        if (!byPkg.has(d.packageName.toLowerCase())) {
          const tail = d.packageName.split('.').pop() || d.packageName;
          const prettyName =
            d.name && d.name.trim().length > 0
              ? d.name.trim()
              : tail.charAt(0).toUpperCase() + tail.slice(1);
          added.push({
            id: `scan-${d.packageName}`,
            name: prettyName,
            packageName: d.packageName,
            category: 'utility',
            ramMb: 85,
            running: d.running,
            restrictDuringGame: false,
            protectedFromCleanup: false,
          });
        }
      }
      return [...updated, ...added];
    });
  };

  // Warm up installed apps list on initial mount
  useEffect(() => {
    let mounted = true;
    void listThirdPartyAppsViaShizuku().then((detected) => {
      if (mounted && Array.isArray(detected) && detected.length > 0) {
        setInstalledApps(detected);
        handleMergeDetectedApps(detected);
        filterGamesToDownloaded(detected);
      }
    });
    return () => {
      mounted = false;
    };
  }, []);

  const handleOpenAppPicker = (
    filter: 'all' | 'games' | 'protected' | 'restricted' | 'unadded' = 'all',
  ) => {
    setPickerInitialFilter(filter);
    setIsAppPickerOpen(true);
  };

  const handleAddGameFromApp = (app: { name: string; packageName: string }) => {
    if (games.some((g) => g.packageName.toLowerCase() === app.packageName.toLowerCase())) {
      return;
    }
    const newGame: GameEntry = {
      id: `game-${Date.now()}`,
      name: app.name,
      packageName: app.packageName,
      genre: 'Game',
      recommendedMode: 'balanced',
      selectedMode: 'balanced',
      downscaleFactor: MODE_PROFILES.balanced.defaultScale,
      targetFps: 60,
      orientation: 'landscape',
      notes: 'Added from installed apps on Redmi A2.',
    };
    setGames((prev) => [...prev, newGame]);
    setActiveGameId(newGame.id);
  };

  const handleToggleProtectedFromPicker = (
    pkgOrId: string,
    appInfo?: { name: string; packageName: string },
  ) => {
    const existing = bgApps.find(
      (a) =>
        a.id === pkgOrId ||
        a.packageName.toLowerCase() === (appInfo?.packageName || pkgOrId).toLowerCase(),
    );
    if (existing) {
      handleToggleProtected(existing.id);
    } else if (appInfo) {
      const newEntry: BackgroundAppEntry = {
        id: `bg-${Date.now()}`,
        name: appInfo.name,
        packageName: appInfo.packageName,
        category: 'utility',
        ramMb: 85,
        running: false,
        restrictDuringGame: false,
        protectedFromCleanup: true,
      };
      setBgApps((prev) => [newEntry, ...prev]);
    }
  };

  const handleToggleRestrictFromPicker = (
    pkgOrId: string,
    appInfo?: { name: string; packageName: string },
  ) => {
    const existing = bgApps.find(
      (a) =>
        a.id === pkgOrId ||
        a.packageName.toLowerCase() === (appInfo?.packageName || pkgOrId).toLowerCase(),
    );
    if (existing) {
      handleToggleRestrictDuringGame(existing.id);
    } else if (appInfo) {
      const newEntry: BackgroundAppEntry = {
        id: `bg-${Date.now()}`,
        name: appInfo.name,
        packageName: appInfo.packageName,
        category: 'utility',
        ramMb: 85,
        running: false,
        restrictDuringGame: true,
        protectedFromCleanup: false,
      };
      setBgApps((prev) => [newEntry, ...prev]);
    }
  };

  const handleRescanApps = async () => {
    setIsScanningApps(true);
    try {
      const detected = await listThirdPartyAppsViaShizuku();
      setInstalledApps(detected);
      handleMergeDetectedApps(detected);
      filterGamesToDownloaded(detected);
    } finally {
      setIsScanningApps(false);
    }
  };

  const handleSelectMode = (nextMode: BoostModeId) => {
    nativeConfigHydratedRef.current = true;
    setMode(nextMode);
    const nextSettings = getDefaultSettings(nextMode);
    const mergedSettings: TunerSettings = {
      ...nextSettings,
      ...preserveUserPrefs(settings),
      blockNotificationsDnd: nextMode === 'monster' ? settings.blockNotificationsDnd : false,
    };
    setSettings(mergedSettings);
    const updatedGames = activeGame
      ? games.map((g) =>
          g.id === activeGame.id
            ? { ...g, selectedMode: nextMode, downscaleFactor: nextSettings.downscaleFactor }
            : g,
        )
      : games;
    if (activeGame) {
      setGames(updatedGames);
    }
    try {
      const payload: PersistedState = {
        mode: nextMode,
        activeGameId,
        games: updatedGames,
        bgApps,
        settings: mergedSettings,
        presetsCleanedV2: true,
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore quota errors
    }
    if (isNativeAndroid()) {
      void syncNativeBoosterConfig({
        libraryPackages: updatedGames.map((g) => g.packageName),
        restrictedPackages,
        protectedPackages,
        mode: nextMode,
        settings: mergedSettings,
      });
    }
  };

  const handleSelectGame = (id: string) => {
    setActiveGameId(id);
    const chosen = games.find((g) => g.id === id);
    if (chosen) {
      setMode(chosen.selectedMode);
      setSettings((prev) => ({
        ...getDefaultSettings(chosen.selectedMode),
        ...preserveUserPrefs(prev),
        downscaleFactor: chosen.downscaleFactor,
        refreshTarget: 60,
      }));
    }
  };

  const handleSelectGameAndLoad = (game: GameEntry) => {
    setActiveGameId(game.id);
    setMode(game.selectedMode);
    setSettings((prev) => ({
      ...getDefaultSettings(game.selectedMode),
      ...preserveUserPrefs(prev),
      downscaleFactor: game.downscaleFactor,
      refreshTarget: 60,
    }));
    setActiveTab('booster');
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  const handleLaunchGame = (gameToLaunch?: GameEntry) => {
    const target = gameToLaunch ?? activeGame;
    if (!target) {
      handleOpenAppPicker('all');
      return;
    }
    setExitNotice(null);
    setActiveGameId(target.id);
    setMode(target.selectedMode);
    setSettings((prev) => ({
      ...getDefaultSettings(target.selectedMode),
      ...preserveUserPrefs(prev),
      downscaleFactor: target.downscaleFactor,
      refreshTarget: 60,
    }));
    // Snapshot running non-system apps to close (excluding active game and protected apps)
    const appsToClose = bgApps.filter(
      (a) =>
        a.running &&
        !a.protectedFromCleanup &&
        a.packageName !== target.packageName,
    );
    setPreLaunchRunningIds(appsToClose.map((a) => a.id));
    setLaunchClosedAppNames(appsToClose.map((a) => a.name));

    // Close all running unprotected non-system background apps (e.g. Instagram), keeping protected apps running
    setBgApps((prev) =>
      prev.map((a) => {
        if (a.protectedFromCleanup || a.packageName === target.packageName) {
          return a;
        }
        return { ...a, running: false };
      }),
    );
    if (isNativeAndroid()) {
      void launchNativeApp(target.packageName).then((launched) => {
        if (!launched) {
          setExitNotice(
            `Could not open ${target.name}. Please verify ${target.packageName} is installed, or pick your installed game using "Select from Installed Apps".`,
          );
        }
      });
      if (!settings.autoBoostOnLaunch) {
        if (settings.blockNotificationsDnd) {
          void setDoNotDisturbViaShizuku(true);
        }
        if (settings.clearRamOnBoost) {
          void clearRamAndCacheNative(target.packageName, protectedPackages);
        } else {
          void clearNonSystemCacheViaShizuku(target.packageName, protectedPackages);
          void closeBackgroundAppsViaShizuku(target.packageName, protectedPackages);
        }
      }
    } else {
      setLaunchedGameId(target.id);
    }
  };

  const handleCloseGame = () => {
    const closedName = launchedGame?.name ?? 'Game';
    const restoreIds = new Set(preLaunchRunningIds);
    const restoredCount = bgApps.filter(
      (a) => a.restrictDuringGame && !a.protectedFromCleanup,
    ).length;
    // Deactivate booster & return restricted/closed non-system apps back to normal working
    setLaunchedGameId(null);
    setPreLaunchRunningIds([]);
    setLaunchClosedAppNames([]);
    setBgApps((prev) =>
      prev.map((a) =>
        (a.restrictDuringGame && !a.protectedFromCleanup) || restoreIds.has(a.id)
          ? { ...a, running: true }
          : a,
      ),
    );
    if (isNativeAndroid() && settings.blockNotificationsDnd) {
      void setDoNotDisturbViaShizuku(false);
    }
    const dndNote = settings.blockNotificationsDnd ? ' · Notifications unblocked (DND OFF)' : '';
    setExitNotice(
      restoredCount > 0
        ? `${closedName} closed · Booster stopped · Focus Mode OFF · ${restoredCount} restricted app(s) returned to normal${dndNote}`
        : `${closedName} closed · Booster stopped · Focus Mode OFF${dndNote}`,
    );
  };

  const handleUpdateSettings = (patch: Partial<TunerSettings>) => {
    nativeConfigHydratedRef.current = true;
    const nextSettings: TunerSettings = { ...settings, ...patch, refreshTarget: 60 };
    setSettings(nextSettings);
    const updatedGames =
      activeGame && patch.downscaleFactor !== undefined
        ? games.map((g) =>
            g.id === activeGame.id
              ? {
                  ...g,
                  downscaleFactor: patch.downscaleFactor ?? g.downscaleFactor,
                  targetFps: 60 as const,
                }
              : g,
          )
        : games;
    if (activeGame && patch.downscaleFactor !== undefined) {
      setGames(updatedGames);
    }
    try {
      const payload: PersistedState = {
        mode,
        activeGameId,
        games: updatedGames,
        bgApps,
        settings: nextSettings,
        presetsCleanedV2: true,
      };
      localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore quota errors
    }
    if (isNativeAndroid()) {
      void syncNativeBoosterConfig({
        libraryPackages: updatedGames.map((g) => g.packageName),
        restrictedPackages,
        protectedPackages,
        mode,
        settings: nextSettings,
      });
      if (boosterActive && patch.blockNotificationsDnd !== undefined) {
        void setDoNotDisturbViaShizuku(patch.blockNotificationsDnd);
      }
    }
  };

  const handleUpdateGame = (id: string, patch: Partial<GameEntry>) => {
    setGames((prev) => prev.map((g) => (g.id === id ? { ...g, ...patch } : g)));
    if (id === activeGameId && patch.selectedMode) {
      setMode(patch.selectedMode);
      setSettings((prev) => ({
        ...getDefaultSettings(patch.selectedMode!),
        ...preserveUserPrefs(prev),
        downscaleFactor: patch.downscaleFactor ?? prev.downscaleFactor,
        refreshTarget: 60,
      }));
    }
  };

  const handleAddGame = (entry: Omit<GameEntry, 'id'>) => {
    const newGame: GameEntry = {
      ...entry,
      id: `custom-${Date.now()}`,
    };
    setGames((prev) => [newGame, ...prev]);
    setActiveGameId(newGame.id);
  };

  const handleRemoveGame = (id: string) => {
    setGames((prev) => {
      const remaining = prev.filter((g) => g.id !== id);
      if (id === activeGameId) {
        setActiveGameId(remaining[0]?.id ?? '');
      }
      return remaining;
    });
  };

  const handleCopyQuickScript = async () => {
    const profile = MODE_PROFILES[mode];
    const commands = buildApplyCommands(
      mode,
      activeGame,
      settings,
      true,
      restrictedPackages,
      protectedPackages,
    );
    const script = formatShellScript(
      `${profile.label} Mode (${activeGame?.name ?? 'Redmi A2'})`,
      commands,
      true,
    );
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
    setCopiedQuick(true);
    window.setTimeout(() => setCopiedQuick(false), 1800);
  };

  const activeAccent = MODE_PROFILES[mode].accentHex;

  return (
    <div className="min-h-screen bg-[#0B0D10] text-[#F1F5F9] flex flex-col">
      {/* Top Bar Contract: Brand — 4 concise single-line links — 1 primary action */}
      <header className="sticky top-0 z-30 h-13 md:h-16 bg-[#0B0D10]/90 backdrop-blur-md border-b border-white/[0.07]">
        <div className="mx-auto flex h-full max-w-6xl items-center justify-between gap-8 px-4 sm:px-6 lg:px-8">
          <a
            href="#booster"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('booster');
            }}
            className="font-display text-lg font-bold tracking-tight text-white whitespace-nowrap shrink-0"
          >
            A2 Tune
          </a>

          <nav
            aria-label="Primary navigation"
            className="hidden md:flex items-center gap-6 text-sm font-medium"
          >
            {NAV_ITEMS.map((item) => {
              const active = activeTab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setActiveTab(item.id)}
                  className={`relative py-1 transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                    active ? 'text-white' : 'text-slate-400 hover:text-slate-200'
                  }`}
                >
                  {item.label}
                  {active && (
                    <span
                      className="absolute inset-x-0 -bottom-[19px] h-[2px]"
                      style={{ backgroundColor: activeAccent }}
                    />
                  )}
                </button>
              );
            })}
          </nav>

          <button
            type="button"
            onClick={handleCopyQuickScript}
            className="min-h-[38px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.08] px-3.5 py-1.5 text-xs font-medium text-white hover:bg-white/[0.14] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {copiedQuick ? (
              <>
                <Check className="w-3.5 h-3.5 text-emerald-400" />
                Copied
              </>
            ) : (
              <>
                <Copy className="w-3.5 h-3.5" />
                Copy Script
              </>
            )}
          </button>
        </div>
      </header>

      {/* Main Content */}
      <main className="mx-auto w-full max-w-6xl flex-1 px-4 sm:px-6 lg:px-8 pt-6 pb-24 md:pt-10 md:pb-14">
        <div key={activeTab} className="a2-tab-enter">
        {activeTab === 'booster' && (
          <BoosterView
            mode={mode}
            boosterActive={boosterActive}
            exitNotice={exitNotice}
            onDismissExitNotice={() => setExitNotice(null)}
            onSelectMode={handleSelectMode}
            activeGame={activeGame}
            games={games}
            onSelectGame={handleSelectGame}
            settings={settings}
            onUpdateSettings={handleUpdateSettings}
            onCopyQuickScript={handleCopyQuickScript}
            copiedQuick={copiedQuick}
            onOpenCommands={() => {
              setActiveTab('commands');
              window.scrollTo({ top: 0, behavior: 'smooth' });
            }}
            onOpenApps={() => {
              setActiveTab('apps');
              window.scrollTo({ top: 0, behavior: 'smooth' });
            }}
            runningBgCount={runningBgCount}
            restrictedBgCount={restrictedPackages.length}
            protectedBgCount={protectedPackages.length}
            protectedPackages={protectedPackages}
            onLaunchGame={() => handleLaunchGame()}
            onOpenAppPicker={() => handleOpenAppPicker('all')}
          />
        )}

        {activeTab === 'games' && (
          <GamesView
            games={games}
            activeGameId={activeGameId}
            onSelectGameAndLoad={handleSelectGameAndLoad}
            onLaunchGame={(game) => handleLaunchGame(game)}
            onUpdateGame={handleUpdateGame}
            onAddGame={handleAddGame}
            onRemoveGame={handleRemoveGame}
            onOpenAppPicker={() => handleOpenAppPicker('all')}
            installedAppsCount={installedApps.length}
          />
        )}

        {activeTab === 'apps' && (
          <BackgroundAppsView
            apps={bgApps}
            activeGameName={launchedGame?.name ?? null}
            activeGamePackage={launchedGame?.packageName ?? activeGame?.packageName ?? 'com.dts.freefireth'}
            onToggleRestrictDuringGame={handleToggleRestrictDuringGame}
            onToggleProtected={handleToggleProtected}
            onStopApp={handleStopBgApp}
            onStopMultiple={handleStopMultipleBgApps}
            onRestoreApp={handleRestoreBgApp}
            onRestoreAll={handleRestoreAllBgApps}
            onAddApp={handleAddBgApp}
            onMergeDetectedApps={handleMergeDetectedApps}
            onOpenAppPicker={(initialFilter) => handleOpenAppPicker(initialFilter || 'all')}
            installedAppsCount={installedApps.length}
          />
        )}

        {activeTab === 'commands' && (
          <CommandsView
            mode={mode}
            activeGame={activeGame}
            games={games}
            restrictedPackages={restrictedPackages}
            protectedPackages={protectedPackages}
            settings={settings}
          />
        )}

        {activeTab === 'research' && <ResearchView />}
        </div>
      </main>

      {/* Quiet Footer */}
      <footer className="hidden md:block border-t border-white/[0.06] py-6">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-4 px-4 sm:px-6 lg:px-8 text-xs text-slate-500">
          <span>A2 Tune v2.7 · Built for Redmi A2 (2 GB RAM · Helio G36 · Always max refresh)</span>
          <span>Optional DND notification toggle · No call blockers or floating app drawers</span>
        </div>
      </footer>

      {/* Mobile Bottom Tab Bar (56px height, thumb-zone ergonomics, <15% total sticky with header) */}
      <nav
        aria-label="Mobile navigation"
        className="fixed bottom-0 inset-x-0 z-30 h-14 pb-safe md:hidden bg-[#0B0D10]/95 backdrop-blur-md border-t border-white/[0.08]"
      >
        <div className="grid h-full grid-cols-5 items-center">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => {
                  setActiveTab(item.id);
                  window.scrollTo({ top: 0, behavior: 'smooth' });
                }}
                className={`flex min-h-[44px] flex-col items-center justify-center gap-0.5 transition-colors cursor-pointer ${
                  active ? 'text-white' : 'text-slate-400'
                }`}
              >
                <Icon
                  className="w-5 h-5"
                  style={active ? { color: activeAccent } : undefined}
                />
                <span className="text-[10px] font-medium tracking-tight">{item.label}</span>
              </button>
            );
          })}
        </div>
      </nav>

      {/* Active Game View with Auto-Boost Prompt & Vivo Left-Edge Swipe Sidebar */}
      {launchedGame && (
        <VivoGameOverlay
          game={launchedGame}
          mode={mode}
          settings={settings}
          bgApps={bgApps}
          launchClosedAppNames={launchClosedAppNames}
          onToggleRestrictDuringGame={handleToggleRestrictDuringGame}
          onToggleProtected={handleToggleProtected}
          onStopBgApp={handleStopBgApp}
          onStopMultipleBgApps={handleStopMultipleBgApps}
          onOpenAppsManager={() => {
            handleCloseGame();
            setActiveTab('apps');
            window.scrollTo({ top: 0, behavior: 'smooth' });
          }}
          onSelectMode={handleSelectMode}
          onUpdateSettings={handleUpdateSettings}
          onClose={handleCloseGame}
        />
      )}

      {/* Installed Apps Scanner & Library Manager Modal */}
      <InstalledAppsModal
        isOpen={isAppPickerOpen}
        onClose={() => setIsAppPickerOpen(false)}
        installedApps={installedApps}
        games={games}
        bgApps={bgApps}
        onAddGameFromApp={handleAddGameFromApp}
        onToggleProtectedApp={handleToggleProtectedFromPicker}
        onToggleRestrictApp={handleToggleRestrictFromPicker}
        onRescan={handleRescanApps}
        isScanning={isScanningApps}
        initialFilter={pickerInitialFilter}
      />
    </div>
  );
}
