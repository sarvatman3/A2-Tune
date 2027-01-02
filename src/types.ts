export type BoostModeId = 'normal' | 'balanced' | 'monster';

export type RefreshTarget = 30 | 45 | 60;

export type ActiveTab = 'booster' | 'games' | 'apps' | 'commands' | 'research';

export type BackgroundPolicy = 'none' | 'social' | 'all-user';

export interface ModeProfile {
  id: BoostModeId;
  label: string;
  tagline: string;
  summary: string;
  cpuPercent: number;
  gpuPercent: number;
  cpuClockEst: string;
  gpuClockEst: string;
  refreshTarget: RefreshTarget;
  refreshLabel: string;
  defaultScale: number;
  androidGameMode: 'standard' | 'performance' | 'battery';
  androidOverlayMode: 1 | 2;
  fixedPerfMode: boolean;
  forceGpuRendering: boolean;
  disableHwOverlays: boolean;
  backgroundPolicy: BackgroundPolicy;
  backgroundLabel: string;
  disableRamExtension: boolean;
  thermalLevel: 'Cool' | 'Moderate' | 'Warm';
  batteryImpact: 'Low' | 'Medium' | 'High';
  // Approximate 2048 MB LPDDR4X budget split for visualization
  ramOsMb: number;
  ramBgMb: number;
  ramGameMb: number;
  cacheClearedMb: number;
  accentHex: string;
  accentTextClass: string;
  accentBgClass: string;
  accentSoftBgClass: string;
  accentBorderClass: string;
}

export interface GameEntry {
  id: string;
  name: string;
  packageName: string;
  genre: string;
  recommendedMode: BoostModeId;
  selectedMode: BoostModeId;
  downscaleFactor: number;
  targetFps: RefreshTarget;
  orientation?: 'portrait' | 'landscape';
  notes: string;
}

export interface BackgroundAppEntry {
  id: string;
  name: string;
  packageName: string;
  category: 'social' | 'utility';
  ramMb: number;
  running: boolean;
  restrictDuringGame: boolean;
  protectedFromCleanup: boolean;
}

export interface TunerSettings {
  autoBoostOnLaunch: boolean;
  clearRamOnBoost: boolean;
  ramGuardEnabled: boolean;
  blockNotificationsDnd: boolean;
  forceGpuRendering: boolean;
  disableHwOverlays: boolean;
  disableRamExtension: boolean;
  downscaleFactor: number;
  refreshTarget: RefreshTarget;
  showFps: boolean;
  showRam: boolean;
  showCpuTemp: boolean;
  showBatteryTemp: boolean;
  showBatteryStatus: boolean;
  showClock: boolean;
}

export interface CommandItem {
  id: string;
  title: string;
  purpose: string;
  command: string;
  requiresReboot?: boolean;
  safeToRevert: boolean;
}
