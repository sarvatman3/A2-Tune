import { Capacitor, registerPlugin } from '@capacitor/core';
import { BoostModeId, TunerSettings } from '../types';

export interface ShizukuStatus {
  shizukuAvailable: boolean;
  shizukuGranted: boolean;
  overlayGranted: boolean;
  usageStatsGranted?: boolean;
  writeSecureGranted?: boolean;
  standaloneReady?: boolean;
  setupCompleted?: boolean;
  accessibilityEnabled?: boolean;
  versionName?: string;
  watcherEnabled: boolean;
  watcherRunning: boolean;
  activeGamePackage: string | null;
  mode?: BoostModeId;
  downscaleFactor?: number;
  forceGpuRendering?: boolean;
  disableHwOverlays?: boolean;
  disableRamExtension?: boolean;
  blockNotificationsDnd?: boolean;
  clearRamOnBoost?: boolean;
  ramGuardEnabled?: boolean;
  showFps?: boolean;
  showRam?: boolean;
  showCpuTemp?: boolean;
  showBatteryTemp?: boolean;
  showBatteryStatus?: boolean;
  showClock?: boolean;
}

export interface LiveDeviceMetrics {
  availRamMb: number;
  totalRamMb: number;
  usedRamMb: number;
  lowMemory: boolean;
  cpuUsagePercent: number;
  gpuUsagePercent: number;
  cpuCurMhz: number;
  cpuSource: 'proc' | 'cpufreq' | 'profile';
  gpuSource: 'sysfs' | 'profile';
}

export interface DetectedThirdPartyApp {
  packageName: string;
  name?: string;
  running: boolean;
}

export interface ClearRamAndCacheResult {
  usedShizuku: boolean;
  stoppedCount: number;
  trimmedAppsCount?: number;
  freedRamMb: number;
  freedCacheMb: number;
  availableRamMb: number;
  remainingHeavyCount?: number;
  remainingHeavyCacheMb?: number;
  accessibilityEnabled?: boolean;
}

export interface HeavyCacheApp {
  packageName: string;
  name: string;
  cacheMb: number;
  cacheBytes: number;
  cacheLabel?: string;
  isSystem?: boolean;
  isActiveGame?: boolean;
  isProtected?: boolean;
  iconBase64?: string;
}

export interface HeavyCacheScanResult {
  apps: HeavyCacheApp[];
  totalCacheBytes?: number;
  totalCacheMb: number;
  totalCacheLabel?: string;
  usageStatsGranted: boolean;
  accessibilityEnabled: boolean;
  shizukuGranted?: boolean;
}

export interface FastTrimCacheResult extends HeavyCacheScanResult {
  shizukuUsed: boolean;
  beforeCacheBytes: number;
  afterCacheBytes: number;
  freedCacheBytes: number;
  freedCacheMb: number;
  freedLabel: string;
}

export interface RuntimeBugReport {
  id: string;
  timestampMs: number;
  timeLabel: string;
  category: string;
  title: string;
  detail: string;
  mode: string;
  activeGamePkg: string;
  freeRamMb: number;
  shizukuAvailable: boolean;
  shizukuGranted: boolean;
  alwaysFinishActivities: number;
}

export interface BugReportsResponse {
  reports: RuntimeBugReport[];
  pastePrompt: string;
}

export interface ExportBugReportResult {
  saved: boolean;
  path: string;
  pastePrompt: string;
}

interface ShizukuBridgeNativePlugin {
  getStatus(): Promise<ShizukuStatus>;
  getLiveMetrics(): Promise<LiveDeviceMetrics>;
  requestPermission(): Promise<{ granted: boolean }>;
  grantOverlayViaShizuku(): Promise<{
    overlayGranted: boolean;
    usageStatsGranted?: boolean;
    writeSecureGranted?: boolean;
    standaloneReady?: boolean;
    output: string;
  }>;
  clearRamAndCache(options: {
    activeGamePackage: string;
    protectedPackages: string[];
  }): Promise<ClearRamAndCacheResult>;
  getHeavyCacheApps(options: {
    minMb?: number;
    minKb?: number;
    includeSystem?: boolean;
    includeIcons?: boolean;
    activeGamePackage?: string;
    protectedPackages?: string[];
  }): Promise<HeavyCacheScanResult>;
  fastTrimCacheShizuku(options: {
    includeSystem?: boolean;
    excludeActiveGame?: boolean;
    activeGamePackage?: string;
    protectedPackages?: string[];
  }): Promise<FastTrimCacheResult>;
  startAppInfoCacheClean(options: {
    packages?: string[];
    minMb?: number;
    excludeActiveGame?: boolean;
    activeGamePackage?: string;
    protectedPackages?: string[];
  }): Promise<{
    started: boolean;
    count: number;
    firstPackage?: string;
    accessibilityEnabled: boolean;
  }>;
  stopAppInfoCacheClean(): Promise<{ stopped: boolean }>;
  openUsageAccessSettings(): Promise<{ opened: boolean }>;
  openAppInfo(options: { packageName: string }): Promise<{ opened: boolean }>;
  openAccessibilitySettings(): Promise<{ opened: boolean }>;
  openFocusModeSettings(): Promise<{ opened: boolean }>;
  requestBatteryWhitelist(): Promise<{ ignoring: boolean }>;
  runCommand(options: { command: string }): Promise<{ output: string; ok: boolean }>;
  listThirdPartyApps(): Promise<{ apps: DetectedThirdPartyApp[] }>;
  syncConfig(options: {
    libraryPackages: string[];
    restrictedPackages: string[];
    protectedPackages: string[];
    mode: BoostModeId;
    downscaleFactor: number;
    refreshTarget: number;
    forceGpuRendering: boolean;
    disableHwOverlays: boolean;
    disableRamExtension: boolean;
    blockNotificationsDnd: boolean;
    clearRamOnBoost: boolean;
    ramGuardEnabled: boolean;
    showFps: boolean;
    showRam: boolean;
    showCpuTemp: boolean;
    showBatteryTemp: boolean;
    showBatteryStatus: boolean;
    showClock: boolean;
  }): Promise<{ synced: boolean }>;
  setWatcherEnabled(options: { enabled: boolean }): Promise<{ watcherEnabled: boolean }>;
  launchApp(options: { packageName: string }): Promise<{ launched: boolean; packageName?: string }>;
  getBugReports(): Promise<BugReportsResponse>;
  exportBugReportFile(): Promise<ExportBugReportResult>;
  clearBugReports(): Promise<{ cleared: boolean }>;
}

const ShizukuBridgeNative = registerPlugin<ShizukuBridgeNativePlugin>('ShizukuBridge');

export function isNativeAndroid(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}

export async function getShizukuStatus(): Promise<ShizukuStatus | null> {
  if (!isNativeAndroid()) return null;
  return ShizukuBridgeNative.getStatus();
}

export async function getLiveMetricsNative(): Promise<LiveDeviceMetrics | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShizukuBridgeNative.getLiveMetrics();
  } catch {
    return null;
  }
}

export async function requestShizukuPermission(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  const res = await ShizukuBridgeNative.requestPermission();
  return res.granted;
}

export async function grantOverlayViaShizuku(): Promise<{
  overlayGranted: boolean;
  usageStatsGranted?: boolean;
  writeSecureGranted?: boolean;
  standaloneReady?: boolean;
  output: string;
}> {
  if (!isNativeAndroid()) {
    return { overlayGranted: false, output: 'Available inside the Android APK.' };
  }
  return ShizukuBridgeNative.grantOverlayViaShizuku();
}

export async function clearRamAndCacheNative(
  activeGamePackage: string,
  protectedPackages: string[],
): Promise<ClearRamAndCacheResult | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShizukuBridgeNative.clearRamAndCache({
      activeGamePackage,
      protectedPackages,
    });
  } catch {
    return null;
  }
}

export async function runShizukuCommand(command: string): Promise<{ output: string; ok: boolean }> {
  if (!isNativeAndroid()) {
    return { output: 'Web preview mode — install the APK to execute on-device via Shizuku.', ok: false };
  }
  return ShizukuBridgeNative.runCommand({ command });
}

export async function setDoNotDisturbViaShizuku(enabled: boolean): Promise<{ output: string; ok: boolean }> {
  const cmd = enabled
    ? 'cmd notification set_dnd on 2>/dev/null || settings put global zen_mode 1'
    : 'cmd notification set_dnd off 2>/dev/null || settings put global zen_mode 0';
  return runShizukuCommand(cmd);
}

export async function clearNonSystemCacheViaShizuku(
  activeGamePkg: string,
  protectedPackages: string[],
): Promise<{ output: string; ok: boolean }> {
  const skipList = [activeGamePkg, 'com.a2tune.booster', ...protectedPackages]
    .filter((p) => /^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(p))
    .join(' ');
  const cmd = `SKIP="${skipList}"; PM_HELP=$(pm help 2>&1); HAS_CACHE_ONLY=0; case "$PM_HELP" in *--cache-only*) HAS_CACHE_ONLY=1 ;; esac; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; am force-stop "$app" 2>/dev/null; rm -rf "/sdcard/Android/data/$app/cache/"* "/sdcard/Android/data/$app/code_cache/"* "/storage/emulated/0/Android/data/$app/cache/"* "/storage/emulated/0/Android/data/$app/code_cache/"* 2>/dev/null; if [ "$HAS_CACHE_ONLY" = "1" ]; then (pm clear --cache-only --user 0 "$app" 2>/dev/null || pm clear --cache-only "$app" 2>/dev/null); fi; done; pm trim-caches 9223372036854775807 2>/dev/null; cmd package trim-caches 9223372036854775807 2>/dev/null`;
  return runShizukuCommand(cmd);
}

export async function getHeavyCacheAppsNative(
  options: {
    minMb?: number;
    minKb?: number;
    includeSystem?: boolean;
    includeIcons?: boolean;
    activeGamePackage?: string;
    protectedPackages?: string[];
  } = {},
): Promise<HeavyCacheScanResult | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShizukuBridgeNative.getHeavyCacheApps({
      minMb: options.minMb ?? 0,
      minKb: options.minKb ?? 32,
      includeSystem: options.includeSystem ?? false,
      includeIcons: options.includeIcons ?? true,
      activeGamePackage: options.activeGamePackage ?? '',
      protectedPackages: options.protectedPackages ?? [],
    });
  } catch {
    return null;
  }
}

export async function fastTrimCacheShizukuNative(
  options: {
    includeSystem?: boolean;
    excludeActiveGame?: boolean;
    activeGamePackage?: string;
    protectedPackages?: string[];
  } = {},
): Promise<FastTrimCacheResult | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShizukuBridgeNative.fastTrimCacheShizuku(options);
  } catch {
    return null;
  }
}

export async function startAppInfoCacheCleanNative(options: {
  packages?: string[];
  minMb?: number;
  excludeActiveGame?: boolean;
  activeGamePackage?: string;
  protectedPackages?: string[];
}): Promise<{
  started: boolean;
  count: number;
  firstPackage?: string;
  accessibilityEnabled: boolean;
} | null> {
  if (!isNativeAndroid()) return null;
  try {
    return await ShizukuBridgeNative.startAppInfoCacheClean(options);
  } catch {
    return null;
  }
}

export async function stopAppInfoCacheCleanNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.stopAppInfoCacheClean();
    return Boolean(res.stopped);
  } catch {
    return false;
  }
}

export async function openUsageAccessSettingsNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.openUsageAccessSettings();
    return Boolean(res.opened);
  } catch {
    return false;
  }
}

export async function openAppInfoNative(packageName: string): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.openAppInfo({ packageName });
    return Boolean(res.opened);
  } catch {
    return false;
  }
}

export async function openAccessibilitySettingsNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.openAccessibilitySettings();
    return Boolean(res.opened);
  } catch {
    return false;
  }
}

export async function openFocusModeSettingsNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.openFocusModeSettings();
    return Boolean(res.opened);
  } catch {
    return false;
  }
}

export async function requestBatteryWhitelistNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.requestBatteryWhitelist();
    return Boolean(res.ignoring);
  } catch {
    return false;
  }
}

export async function closeBackgroundAppsViaShizuku(
  activeGamePkg: string,
  protectedPackages: string[],
): Promise<{ output: string; ok: boolean }> {
  const skipList = [activeGamePkg, 'com.a2tune.booster', ...protectedPackages]
    .filter((p) => /^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(p))
    .join(' ');
  const cmd = `SKIP="${skipList}"; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; am force-stop "$app" 2>/dev/null; done`;
  return runShizukuCommand(cmd);
}

const DEFAULT_PHONE_APPS: DetectedThirdPartyApp[] = [
  { packageName: 'com.dts.freefireth', name: 'Free Fire MAX', running: false },
  { packageName: 'com.whatsapp', name: 'WhatsApp', running: true },
  { packageName: 'com.instagram.android', name: 'Instagram', running: true },
  { packageName: 'com.kiloo.subwaysurf', name: 'Subway Surfers', running: false },
  { packageName: 'com.kitkagames.fallbuddies', name: 'Stumble Guys', running: false },
  { packageName: 'com.supercell.clashroyale', name: 'Clash Royale', running: false },
  { packageName: 'com.pubg.imobile', name: 'BGMI', running: false },
  { packageName: 'com.spotify.music', name: 'Spotify', running: true },
  { packageName: 'com.snapchat.android', name: 'Snapchat', running: true },
  { packageName: 'org.telegram.messenger', name: 'Telegram', running: true },
  { packageName: 'com.facebook.katana', name: 'Facebook', running: false },
  { packageName: 'com.google.android.youtube', name: 'YouTube', running: true },
  { packageName: 'com.google.android.apps.youtube.music', name: 'YouTube Music', running: true },
];

export async function listThirdPartyAppsViaShizuku(): Promise<DetectedThirdPartyApp[]> {
  if (!isNativeAndroid()) {
    return DEFAULT_PHONE_APPS;
  }
  try {
    const res = await ShizukuBridgeNative.listThirdPartyApps();
    return Array.isArray(res.apps) && res.apps.length > 0 ? res.apps : DEFAULT_PHONE_APPS;
  } catch {
    return [];
  }
}

export async function syncNativeBoosterConfig(params: {
  libraryPackages: string[];
  restrictedPackages: string[];
  protectedPackages: string[];
  mode: BoostModeId;
  settings: TunerSettings;
}): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  const res = await ShizukuBridgeNative.syncConfig({
    libraryPackages: params.libraryPackages,
    restrictedPackages: params.restrictedPackages,
    protectedPackages: params.protectedPackages,
    mode: params.mode,
    downscaleFactor: params.settings.downscaleFactor,
    refreshTarget: 60,
    forceGpuRendering: params.settings.forceGpuRendering,
    disableHwOverlays: params.settings.disableHwOverlays,
    disableRamExtension: params.settings.disableRamExtension ?? true,
    blockNotificationsDnd: params.settings.blockNotificationsDnd,
    clearRamOnBoost: params.settings.clearRamOnBoost ?? true,
    ramGuardEnabled: params.settings.ramGuardEnabled ?? true,
    showFps: params.settings.showFps,
    showRam: params.settings.showRam,
    showCpuTemp: params.settings.showCpuTemp,
    showBatteryTemp: params.settings.showBatteryTemp,
    showBatteryStatus: params.settings.showBatteryStatus,
    showClock: params.settings.showClock,
  });
  return res.synced;
}

export async function setNativeWatcherEnabled(enabled: boolean): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  const res = await ShizukuBridgeNative.setWatcherEnabled({ enabled });
  return res.watcherEnabled;
}

export async function launchNativeApp(packageName: string): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.launchApp({ packageName });
    return Boolean(res.launched);
  } catch {
    return false;
  }
}

export async function getBugReportsNative(): Promise<BugReportsResponse> {
  if (!isNativeAndroid()) {
    return {
      reports: [],
      pastePrompt: 'Web preview mode — runtime failure logs are captured on Android in A2 Tune v2.7.',
    };
  }
  try {
    return await ShizukuBridgeNative.getBugReports();
  } catch {
    return { reports: [], pastePrompt: 'Could not read bug reports.' };
  }
}

export async function exportBugReportFileNative(): Promise<ExportBugReportResult> {
  if (!isNativeAndroid()) {
    return {
      saved: false,
      path: '',
      pastePrompt: 'Web preview mode — runtime failure logs are exported to Downloads/A2Tune_BugReport_v2.7.txt on Android.',
    };
  }
  return ShizukuBridgeNative.exportBugReportFile();
}

export async function clearBugReportsNative(): Promise<boolean> {
  if (!isNativeAndroid()) return false;
  try {
    const res = await ShizukuBridgeNative.clearBugReports();
    return Boolean(res.cleared);
  } catch {
    return false;
  }
}
