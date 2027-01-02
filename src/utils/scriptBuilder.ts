import { BoostModeId, CommandItem, GameEntry, TunerSettings } from '../types';
import { MODE_PROFILES } from '../data/profiles';

export function buildDetectRunningNonSystemCommand(prefixAdb: boolean): string {
  const inner = `for app in $(pm list packages -3 | sed 's/package://g'); do pidof "$app" >/dev/null && echo "$app"; done`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildStopSingleAppCommand(packageName: string, prefixAdb: boolean): string {
  const inner = `if pm list packages -3 | grep -qx "package:${packageName}"; then cmd appops set "${packageName}" RUN_ANY_IN_BACKGROUND ignore; am set-standby-bucket "${packageName}" restricted; am force-stop "${packageName}"; fi`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildRestrictDuringGameCommand(packages: string[], prefixAdb: boolean): string {
  if (packages.length === 0) return '';
  const pkgList = packages.join(' ');
  const inner = `THIRD_PARTY=$(pm list packages -3 | sed 's/package://g'); for app in ${pkgList}; do if echo "$THIRD_PARTY" | grep -qx "$app"; then cmd appops set "$app" RUN_ANY_IN_BACKGROUND ignore; am set-standby-bucket "$app" restricted; am force-stop "$app"; fi; done`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildRestoreSpecificAppsCommand(packages: string[], prefixAdb: boolean): string {
  if (packages.length === 0) return '';
  const pkgList = packages.join(' ');
  const inner = `THIRD_PARTY=$(pm list packages -3 | sed 's/package://g'); for app in ${pkgList}; do if echo "$THIRD_PARTY" | grep -qx "$app"; then cmd appops set "$app" RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket "$app" active; fi; done`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildRestoreNonSystemCommand(prefixAdb: boolean): string {
  const inner = `for app in $(pm list packages -3 | sed 's/package://g'); do cmd appops set "$app" RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket "$app" active; done`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildClearNonSystemCacheCommand(
  activeGamePkg: string,
  protectedPackages: string[],
  prefixAdb: boolean,
): string {
  const skipList = [
    activeGamePkg,
    'com.a2tune.booster',
    'moe.shizuku.privileged.api',
    'com.google.android.apps.wellbeing',
    ...protectedPackages,
  ].join(' ');
  const inner = `SKIP="${skipList}"; PM_HELP=$(pm help 2>&1); HAS_CACHE_ONLY=0; case "$PM_HELP" in *--cache-only*) HAS_CACHE_ONLY=1 ;; esac; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; am force-stop "$app" 2>/dev/null; rm -rf "/sdcard/Android/data/$app/cache/"* "/sdcard/Android/data/$app/code_cache/"* 2>/dev/null; if [ "$HAS_CACHE_ONLY" = "1" ]; then (pm clear --cache-only --user 0 "$app" 2>/dev/null || pm clear --cache-only "$app" 2>/dev/null); fi; done; pm trim-caches 9223372036854775807 2>/dev/null; cmd package trim-caches 9223372036854775807 2>/dev/null`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildCloseRunningBgExceptProtectedCommand(
  activeGamePkg: string,
  protectedPackages: string[],
  prefixAdb: boolean,
): string {
  const skipList = [
    activeGamePkg,
    'com.a2tune.booster',
    'moe.shizuku.privileged.api',
    'com.google.android.apps.wellbeing',
    ...protectedPackages,
  ].join(' ');
  const inner = `SKIP="${skipList}"; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; am force-stop "$app" 2>/dev/null; done`;
  return prefixAdb ? `adb shell '${inner}'` : inner;
}

export function buildAutoLifecycleCommands(
  mode: BoostModeId,
  games: GameEntry[],
  settings: TunerSettings,
  restrictedPackages: string[],
  prefixAdb: boolean,
  protectedPackages: string[] = [],
): CommandItem[] {
  const profile = MODE_PROFILES[mode];
  const libraryPackages = games.map((g) => g.packageName).join(' ');
  const restrictedList = restrictedPackages.filter((p) => !protectedPackages.includes(p)).join(' ');
  const protectedList = [
    'com.a2tune.booster',
    'moe.shizuku.privileged.api',
    'com.google.android.apps.wellbeing',
    ...protectedPackages,
  ].join(' ');
  const scale = settings.downscaleFactor.toFixed(2);
  const fps = 60;

  const activateSnippet = [
    `cmd game mode ${profile.androidGameMode} "$ACTIVE_PKG"`,
    `device_config put game_overlay "$ACTIVE_PKG" mode=${profile.androidOverlayMode},downscaleFactor=${scale},fps=${fps}`,
    `settings put system peak_refresh_rate 120.0; settings put system min_refresh_rate 60.0; settings put system user_refresh_rate 60.0`,
    `cmd power set-fixed-performance-mode-enabled ${profile.fixedPerfMode ? 'true' : 'false'}`,
    mode === 'monster'
      ? `settings put global always_finish_activities 1`
      : `settings put global always_finish_activities 0`,
    `# Focus Mode ON automatically: Digital Wellbeing Focus tile + silence alerts + pause restricted apps`,
    `cmd notification set_dnd priority 2>/dev/null || cmd notification set_dnd on 2>/dev/null; settings put global zen_mode 1 2>/dev/null`,
    restrictedList
      ? `for app in ${restrictedList}; do if pm list packages -3 | grep -qx "package:$app"; then pm suspend --user 0 "$app" 2>/dev/null; fi; done`
      : '# No additional restricted apps to pause during Focus Mode',
    `# Stage 2 & 3: Force-stop unprotected non-system apps FIRST, then clear external + App Info cache (never bare pm clear)`,
    `SKIP="$ACTIVE_PKG ${protectedList}"`,
    `PM_HELP=$(pm help 2>&1); HAS_CACHE_ONLY=0; case "$PM_HELP" in *--cache-only*) HAS_CACHE_ONLY=1 ;; esac`,
    `for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; am force-stop "$app" 2>/dev/null; rm -rf "/sdcard/Android/data/$app/cache/"* "/sdcard/Android/data/$app/code_cache/"* 2>/dev/null; if [ "$HAS_CACHE_ONLY" = "1" ]; then (pm clear --cache-only --user 0 "$app" 2>/dev/null || pm clear --cache-only "$app" 2>/dev/null); fi; done`,
    `pm trim-caches 9223372036854775807 2>/dev/null; cmd package trim-caches 9223372036854775807 2>/dev/null`,
    restrictedList
      ? `for app in ${restrictedList}; do if pm list packages -3 | grep -qx "package:$app"; then cmd appops set "$app" RUN_ANY_IN_BACKGROUND ignore; am set-standby-bucket "$app" restricted; fi; done`
      : '# No additional non-system apps marked for game-time background lock',
  ].join('\n    ');

  const deactivateSnippet = [
    `cmd game mode standard "$ACTIVE_PKG"`,
    `cmd power set-fixed-performance-mode-enabled false`,
    `settings put global always_finish_activities 0`,
    `# Focus Mode OFF automatically: restore notifications & unsuspend paused apps`,
    `cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0`,
    restrictedList
      ? `for app in ${restrictedList}; do if pm list packages -3 | grep -qx "package:$app"; then pm unsuspend --user 0 "$app" 2>/dev/null; cmd appops set "$app" RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket "$app" active; fi; done`
      : '# No restricted apps to restore',
  ].join('\n    ');

  const watcherBody = `LIBRARY_GAMES="${libraryPackages}"
ACTIVE_PKG=""

while true; do
  TOP_PKG=$(dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | sed -n 's/.* \\([a-zA-Z0-9._]*\\)\\/.*/\\1/p')
  IS_GAME=0
  for g in $LIBRARY_GAMES; do
    if [ "$TOP_PKG" = "$g" ]; then IS_GAME=1; break; fi
  done

  if [ "$IS_GAME" = "1" ] && [ "$ACTIVE_PKG" != "$TOP_PKG" ]; then
    ACTIVE_PKG="$TOP_PKG"
    echo "[A2 Tune] Activated for $ACTIVE_PKG -> Clearing cache -> Closing background apps"
    ${activateSnippet}
  elif [ "$IS_GAME" = "0" ] && [ -n "$ACTIVE_PKG" ]; then
    echo "[A2 Tune] $ACTIVE_PKG closed — booster inactive, restoring apps"
    ${deactivateSnippet}
    ACTIVE_PKG=""
  fi
  sleep 2
done`;

  return [
    {
      id: 'auto-watcher',
      title: 'Auto-activate, clear cache, close BG apps & restore on close',
      purpose: `Watches for your ${games.length} library games. On open: activates ${profile.label} mode, clears cache of non-system apps, and closes running background apps (skipping system apps & ${protectedPackages.length} protected app(s)). On close: deactivates and restores restricted apps.`,
      command: prefixAdb ? `adb shell '${watcherBody}'` : watcherBody,
      safeToRevert: true,
    },
  ];
}

export function buildApplyCommands(
  mode: BoostModeId,
  game: GameEntry | null,
  settings: TunerSettings,
  prefixAdb: boolean,
  restrictedPackages: string[] = [],
  protectedPackages: string[] = [],
): CommandItem[] {
  const profile = MODE_PROFILES[mode];
  const pkg = game?.packageName.trim() || 'com.dts.freefireth';
  const prefix = prefixAdb ? 'adb shell ' : '';
  const scale = settings.downscaleFactor.toFixed(2);
  const fps = 60;
  const effectiveRestricted = restrictedPackages.filter((p) => !protectedPackages.includes(p));

  const items: CommandItem[] = [
    {
      id: 'game-mode',
      title: 'Android Game Mode profile',
      purpose: `Sets ${pkg} to Android's "${profile.androidGameMode}" scheduling priority.`,
      command: `${prefix}cmd game mode ${profile.androidGameMode} ${pkg}`,
      safeToRevert: true,
    },
    {
      id: 'game-overlay',
      title: 'Resolution scale & max refresh rate',
      purpose: `Renders ${pkg} at ${scale}× scale (${Math.round(720 * settings.downscaleFactor)}×${Math.round(1600 * settings.downscaleFactor)}) at maximum panel refresh rate (${fps} Hz).`,
      command: `${prefix}device_config put game_overlay ${pkg} mode=${profile.androidOverlayMode},downscaleFactor=${scale},fps=${fps}`,
      safeToRevert: true,
    },
    {
      id: 'fixed-perf',
      title: 'Thermal & clock ceiling',
      purpose: profile.fixedPerfMode
        ? 'Prevents aggressive CPU/GPU down-clocking to hold near-90% sustained headroom (Monster mode).'
        : 'Restores adaptive power scaling so the Helio G36 stays cool and saves battery.',
      command: `${prefix}cmd power set-fixed-performance-mode-enabled ${profile.fixedPerfMode ? 'true' : 'false'}`,
      safeToRevert: true,
    },
  ];

  items.push(
    {
      id: 'clear-non-system-cache',
      title: 'Clear non-system apps cache memory',
      purpose: `Clears cache folders of non-system apps only (keeps logins intact, skips system apps and ${protectedPackages.length} protected app(s)).`,
      command: buildClearNonSystemCacheCommand(pkg, protectedPackages, prefixAdb),
      safeToRevert: true,
    },
    {
      id: 'close-bg-apps',
      title: 'Close running background non-system apps',
      purpose: `Force-stops running background apps left open (such as Instagram) while skipping system apps, ${pkg}, and ${protectedPackages.length} protected app(s).`,
      command: buildCloseRunningBgExceptProtectedCommand(pkg, protectedPackages, prefixAdb),
      safeToRevert: true,
    },
  );

  if (effectiveRestricted.length > 0) {
    items.push({
      id: 'restrict-selected',
      title: `Restrict ${effectiveRestricted.length} selected non-system app(s) while gaming`,
      purpose:
        'Forcibly blocks ONLY the specific third-party apps you marked in BG Apps from running in the background while the game is open (system apps and protected apps untouched).',
      command: buildRestrictDuringGameCommand(effectiveRestricted, prefixAdb),
      safeToRevert: true,
    });
  }

  if (settings.forceGpuRendering) {
    items.push({
      id: 'force-gpu',
      title: 'Force GPU 2D rendering',
      purpose: 'Offloads UI drawing from the Cortex-A53 cores to the PowerVR GE8320.',
      command: `${prefix}settings put global force_gpu_rendering 1`,
      safeToRevert: true,
    });
  }

  if (settings.disableHwOverlays) {
    items.push({
      id: 'hw-overlays',
      title: 'Disable hardware overlays',
      purpose: 'Uses GPU compositing for consistent frame timing (resets on reboot).',
      command: `${prefix}settings put global disable_hw_overlays 1`,
      safeToRevert: true,
    });
  }

  if (settings.disableRamExtension) {
    items.push({
      id: 'ram-expand',
      title: 'Disable Memory Extension (virtual RAM)',
      purpose: 'Stops swap thrashing on slow 32 GB eMMC 5.1 storage so real LPDDR4X stays responsive.',
      command: `${prefix}settings put global ram_expand_size 0`,
      requiresReboot: true,
      safeToRevert: true,
    });
  }

  if (mode === 'monster') {
    items.push({
      id: 'dont-keep-activities',
      title: "Turn ON Don't keep activities (Monster)",
      purpose:
        'Sets always_finish_activities=1 while playing to reclaim background activity RAM immediately (restored to 0 on exit).',
      command: `${prefix}settings put global always_finish_activities 1`,
      safeToRevert: true,
    });
  }

  if (settings.blockNotificationsDnd) {
    items.push({
      id: 'dnd-on',
      title: 'Block notifications (Do Not Disturb ON)',
      purpose: 'Turns Do Not Disturb ON while the game is open to block pop-ups and alerts.',
      command: `${prefix}cmd notification set_dnd on`,
      safeToRevert: true,
    });
  }

  return items;
}

export function buildRevertCommands(
  game: GameEntry | null,
  prefixAdb: boolean,
  restrictedPackages: string[] = [],
): CommandItem[] {
  const pkg = game?.packageName.trim() || 'com.dts.freefireth';
  const prefix = prefixAdb ? 'adb shell ' : '';

  const items: CommandItem[] = [
    {
      id: 'rev-mode',
      title: 'Deactivate Game Mode (return to normal)',
      purpose: `Returns ${pkg} to standard Android scheduling when closed.`,
      command: `${prefix}cmd game mode standard ${pkg}`,
      safeToRevert: true,
    },
    {
      id: 'rev-overlay',
      title: 'Remove custom resolution overlay',
      purpose: `Clears downscale and FPS overrides for ${pkg}.`,
      command: `${prefix}device_config delete game_overlay ${pkg}`,
      safeToRevert: true,
    },
    {
      id: 'rev-perf',
      title: 'Disable fixed performance mode',
      purpose: 'Returns CPU/GPU thermal throttling to normal Android Go behavior.',
      command: `${prefix}cmd power set-fixed-performance-mode-enabled false`,
      safeToRevert: true,
    },
    {
      id: 'rev-bg',
      title:
        restrictedPackages.length > 0
          ? `Return ${restrictedPackages.length} restricted app(s) to normal`
          : 'Restore background access for non-system apps',
      purpose:
        'Re-allows background execution and active standby state as soon as the game closes.',
      command:
        restrictedPackages.length > 0
          ? buildRestoreSpecificAppsCommand(restrictedPackages, prefixAdb)
          : buildRestoreNonSystemCommand(prefixAdb),
      safeToRevert: true,
    },
    {
      id: 'rev-dnd',
      title: 'Unblock notifications (Do Not Disturb OFF)',
      purpose: 'Turns Do Not Disturb OFF automatically when the game closes so notifications resume.',
      command: `${prefix}cmd notification set_dnd off`,
      safeToRevert: true,
    },
    {
      id: 'rev-gpu',
      title: 'Restore default GPU rendering, overlays & activities',
      purpose: 'Re-enables standard SurfaceFlinger compositing and multitasking (always_finish_activities=0).',
      command: `${prefix}settings put global force_gpu_rendering 0\n${prefix}settings put global disable_hw_overlays 0\n${prefix}settings put global always_finish_activities 0`,
      safeToRevert: true,
    },
  ];

  return items;
}

export function formatShellScript(
  title: string,
  commands: CommandItem[],
  prefixAdb: boolean,
): string {
  const header = [
    '#!/usr/bin/env sh',
    `# A2 Tune — ${title}`,
    '# Target: Redmi A2 (2GB RAM · Helio G36 · PowerVR GE8320 · 60Hz LCD)',
    '# Safety: System apps are never touched.',
    prefixAdb
      ? '# Run via adb shell (on-device wireless debugging / aShell / Shizuku).'
      : '# Run directly on-device using Shizuku / Termux.',
    '',
  ];

  const body = commands.flatMap((item) => [
    `# ${item.title}${item.requiresReboot ? ' (takes effect after reboot)' : ''}`,
    item.command,
    '',
  ]);

  return [...header, ...body].join('\n').trimEnd() + '\n';
}

export function getResolutionString(scale: number): string {
  return `${Math.round(720 * scale)} × ${Math.round(1600 * scale)}`;
}

export function getPixelReductionPercent(scale: number): number {
  return Math.round((1 - scale * scale) * 100);
}
