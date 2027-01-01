import { Capacitor, registerPlugin } from '@capacitor/core';
import { BoostModeId, TunerSettings } from '../types';

export interface ShizukuStatus {
  shizukuAvailable: boolean;
  shizukuGranted: boolean;
  overlayGranted: boolean;
  watcherEnabled: boolean;
  watcherRunning: boolean;
  activeGamePackage: string | null;
}

export interface DetectedThirdPartyApp {
  packageName: string;
  running: boolean;
}

interface ShizukuBridgeNativePlugin {
  getStatus(): Promise<ShizukuStatus>;
  requestPermission(): Promise<{ granted: boolean }>;
  grantOverlayViaShizuku(): Promise<{ overlayGranted: boolean; output: string }>;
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
    showFps: boolean;
    showRam: boolean;
    showCpuTemp: boolean;
    showBatteryTemp: boolean;
    showBatteryStatus: boolean;
    showClock: boolean;
  }): Promise<{ synced: boolean }>;
  setWatcherEnabled(options: { enabled: boolean }): Promise<{ watcherEnabled: boolean }>;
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

export async function grantOverlayViaShizuku(): Promise<{ overlayGranted: boolean; output: string }> {
  if (!isNativeAndroid()) {
    return { overlayGranted: false, output: 'Available inside the Android APK.' };
  }
  return ShizukuBridgeNative.grantOverlayViaShizuku();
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
  const cmd = `SKIP="${skipList}"; for app in $(pm list packages -3 | sed 's/package://g'); do case " $SKIP " in *" $app "*) continue ;; esac; rm -rf "/sdcard/Android/data/$app/cache/"* 2>/dev/null; done`;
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

export async function listThirdPartyAppsViaShizuku(): Promise<DetectedThirdPartyApp[]> {
  if (!isNativeAndroid()) return [];
  const res = await ShizukuBridgeNative.listThirdPartyApps();
  return Array.isArray(res.apps) ? res.apps : [];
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
