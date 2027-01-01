import { Capacitor, registerPlugin } from '@capacitor/core';
import { BoostModeId, TunerSettings } from '../types';

export interface ShizukuStatus {
  shizukuAvailable: boolean;
  shizukuGranted: boolean;
  overlayGranted: boolean;
  usageStatsGranted?: boolean;
  writeSecureGranted?: boolean;
  standaloneReady?: boolean;
  watcherEnabled: boolean;
  watcherRunning: boolean;
  activeGamePackage: string | null;
}

export interface DetectedThirdPartyApp {
  packageName: string;
  name?: string;
  running: boolean;
}

export interface ClearRamAndCacheResult {
  usedShizuku: boolean;
  stoppedCount: number;
  freedRamMb: number;
  freedCacheMb: number;
  availableRamMb: number;
}

interface ShizukuBridgeNativePlugin {
  getStatus(): Promise<ShizukuStatus>;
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
    blockNotificationsDnd: boolean;
    clearRamOnBoost: boolean;
    showFps: boolean;
    showRam: boolean;
    showCpuTemp: boolean;
    showBatteryTemp: boolean;
    showBatteryStatus: boolean;
    showClock: boolean;
  }): Promise<{ synced: boolean }>;
  setWatcherEnabled(options: { enabled: boolean }): Promise<{ watcherEnabled: boolean }>;
  launchApp(options: { packageName: string }): Promise<{ launched: boolean; packageName?: string }>;
}

const ShizukuBridgeNative = registerPlugin<ShizukuBridgeNativePlugin>('ShizukuBridge');

export function isNativeAndroid(): boolean {
  return Capacitor.isNativePlatform() && Capacitor.getPlatform() === 'android';
}

export async function getShizukuStatus(): Promise<ShizukuStatus | null> {
  if (!isNativeAndroid()) return null;
  return ShizukuBridgeNative.getStatus();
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
  const cmd = `(pm trim-caches 999999999999 2>/dev/null || cmd package trim-caches 999999999999 2>/dev/null); SKIP="${skipList}"; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; rm -rf "/sdcard/Android/data/$app/cache/"* 2>/dev/null; done`;
  return runShizukuCommand(cmd);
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
    refreshTarget: params.settings.refreshTarget,
    forceGpuRendering: params.settings.forceGpuRendering,
    disableHwOverlays: params.settings.disableHwOverlays,
    blockNotificationsDnd: params.settings.blockNotificationsDnd,
    clearRamOnBoost: params.settings.clearRamOnBoost ?? true,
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
