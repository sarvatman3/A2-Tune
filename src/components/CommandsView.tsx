import { useEffect, useMemo, useState } from 'react';
import { AlertTriangle, Check, Copy, Download, FileText, Play, RefreshCw, RotateCcw, Shield, Smartphone, Trash2 } from 'lucide-react';
import { BoostModeId, GameEntry, TunerSettings } from '../types';
import { MODE_PROFILES } from '../data/profiles';
import {
  buildApplyCommands,
  buildAutoLifecycleCommands,
  buildRevertCommands,
  formatShellScript,
} from '../utils/scriptBuilder';
import { buildClaudeApkPrompt, downloadApkPromptPdf } from '../utils/pdfExport';
import {
  clearBugReportsNative,
  exportBugReportFileNative,
  getBugReportsNative,
  getShizukuStatus,
  grantOverlayViaShizuku,
  isNativeAndroid,
  openAccessibilitySettingsNative,
  requestBatteryWhitelistNative,
  requestShizukuPermission,
  runShizukuCommand,
  RuntimeBugReport,
  setNativeWatcherEnabled,
  ShizukuStatus,
  syncNativeBoosterConfig,
} from '../utils/shizukuBridge';

interface CommandsViewProps {
  mode: BoostModeId;
  activeGame: GameEntry | null;
  games: GameEntry[];
  restrictedPackages: string[];
  protectedPackages: string[];
  settings: TunerSettings;
}

export function CommandsView({
  mode,
  activeGame,
  games,
  restrictedPackages,
  protectedPackages,
  settings,
}: CommandsViewProps) {
  const [scriptKind, setScriptKind] = useState<'auto' | 'apply' | 'revert'>('auto');
  const prefixAdb = false;
  const [copiedAll, setCopiedAll] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [shizukuStatus, setShizukuStatus] = useState<ShizukuStatus | null>(null);
  const [shizukuFeedback, setShizukuFeedback] = useState<string>('');
  const [runningNative, setRunningNative] = useState(false);
  const [bugReports, setBugReports] = useState<RuntimeBugReport[]>([]);
  const [bugPromptText, setBugPromptText] = useState<string>('');
  const [bugFileFeedback, setBugFileFeedback] = useState<string>('');

  const nativeAndroid = isNativeAndroid();
  const profile = MODE_PROFILES[mode];

  const refreshBugReports = async () => {
    const res = await getBugReportsNative();
    setBugReports(res.reports);
    setBugPromptText(res.pastePrompt);
  };

  const refreshShizuku = async () => {
    if (!nativeAndroid) return;
    try {
      const status = await getShizukuStatus();
      setShizukuStatus(status);
    } catch (err) {
      setShizukuFeedback(err instanceof Error ? err.message : 'Could not read Shizuku state.');
    }
  };

  useEffect(() => {
    void refreshShizuku();
    void refreshBugReports();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleSaveBugReportFile = async () => {
    setBugFileFeedback('');
    if (!nativeAndroid) {
      const blob = new Blob([bugPromptText + '\n'], { type: 'text/plain;charset=utf-8' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = 'A2Tune_BugReport_v2.6.txt';
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      URL.revokeObjectURL(url);
      setBugFileFeedback('Saved A2Tune_BugReport_v2.6.txt');
      return;
    }
    const res = await exportBugReportFileNative();
    setBugPromptText(res.pastePrompt);
    setBugFileFeedback(
      res.saved
        ? `Saved bug report file to ${res.path}`
        : 'Could not write Downloads file — use Copy Fix Prompt instead.',
    );
  };

  const handleClearBugReports = async () => {
    await clearBugReportsNative();
    await refreshBugReports();
    setBugFileFeedback('Cleared stored runtime bug reports.');
  };

  const handleConnectShizuku = async () => {
    setShizukuFeedback('');
    try {
      const granted = await requestShizukuPermission();
      await refreshShizuku();
      setShizukuFeedback(
        granted
          ? 'Shizuku connected and permission granted.'
          : 'Shizuku permission denied. Open Shizuku and allow A2 Tune.',
      );
    } catch (err) {
      setShizukuFeedback(err instanceof Error ? err.message : 'Start Shizuku first.');
    }
  };

  const handleGrantOverlay = async () => {
    setShizukuFeedback('');
    try {
      const res = await grantOverlayViaShizuku();
      await refreshShizuku();
      setShizukuFeedback(
        res.standaloneReady
          ? res.writeSecureGranted
            ? 'All one-time permissions granted! Auto-watcher, overlay, RAM clear, DND, and display toggles now run even with Shizuku turned OFF.'
            : 'Overlay & Usage Stats granted! Auto-watcher, overlay, and RAM clear now run even with Shizuku turned OFF.'
          : `Result: ${res.output || 'Open Android Settings -> Display over other apps for A2 Tune.'}`,
      );
    } catch (err) {
      setShizukuFeedback(err instanceof Error ? err.message : 'Grant Shizuku first.');
    }
  };

  const handleToggleWatcher = async () => {
    if (!shizukuStatus) return;
    const next = !shizukuStatus.watcherEnabled;
    try {
      await syncNativeBoosterConfig({
        libraryPackages: games.map((g) => g.packageName),
        restrictedPackages,
        protectedPackages,
        mode,
        settings,
      });
      await setNativeWatcherEnabled(next);
      await refreshShizuku();
      setShizukuFeedback(
        next
          ? 'Auto-Watcher ON: booster activates automatically when any library game opens.'
          : 'Auto-Watcher turned OFF.',
      );
    } catch (err) {
      setShizukuFeedback(err instanceof Error ? err.message : 'Failed to toggle Auto-Watcher.');
    }
  };

  const handleRunCurrentScriptOnDevice = async () => {
    if (scriptKind === 'auto') {
      await handleToggleWatcher();
      return;
    }
    setRunningNative(true);
    setShizukuFeedback('');
    try {
      const joined = commands.map((c) => c.command).join(' && ');
      const res = await runShizukuCommand(joined);
      setShizukuFeedback(
        res.ok
          ? `Executed ${commands.length} command(s) via Shizuku.`
          : res.output || 'Shizuku command failed.',
      );
    } catch (err) {
      setShizukuFeedback(err instanceof Error ? err.message : 'Failed running via Shizuku.');
    } finally {
      setRunningNative(false);
    }
  };

  const commands = useMemo(() => {
    if (scriptKind === 'auto') {
      return buildAutoLifecycleCommands(
        mode,
        games,
        settings,
        restrictedPackages,
        prefixAdb,
        protectedPackages,
      );
    }
    if (scriptKind === 'apply') {
      return buildApplyCommands(
        mode,
        activeGame,
        settings,
        prefixAdb,
        restrictedPackages,
        protectedPackages,
      );
    }
    return buildRevertCommands(activeGame, prefixAdb, restrictedPackages);
  }, [scriptKind, mode, activeGame, games, restrictedPackages, protectedPackages, settings, prefixAdb]);

  const fullScript = useMemo(() => {
    const title =
      scriptKind === 'auto'
        ? `Auto Open/Close Watcher (${games.length} library games)`
        : scriptKind === 'apply'
          ? `${profile.label} Mode (${activeGame?.name ?? 'Custom Game'})`
          : `Deactivate Booster & Return Apps to Normal (${activeGame?.name ?? 'Custom Game'})`;
    return formatShellScript(title, commands, prefixAdb);
  }, [scriptKind, profile.label, activeGame?.name, games.length, commands, prefixAdb]);

  const copyText = async (text: string, id?: string) => {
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
    if (id) {
      setCopiedId(id);
      window.setTimeout(() => setCopiedId(null), 1600);
    } else {
      setCopiedAll(true);
      window.setTimeout(() => setCopiedAll(false), 1800);
    }
  };

  const handleDownload = () => {
    const slug = (activeGame?.name ?? 'redmi-a2')
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, '-');
    const filename =
      scriptKind === 'auto'
        ? 'a2-tune-auto-watcher.sh'
        : scriptKind === 'apply'
          ? `a2-tune-${mode}-${slug}.sh`
          : `a2-tune-reset-${slug}.sh`;
    const blob = new Blob([fullScript], { type: 'text/x-shellscript;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-8">
      <section className="flex flex-col gap-4 lg:flex-row lg:items-end lg:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            {profile.label} mode
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            {games.length} library games
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            {restrictedPackages.length} restricted
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            {protectedPackages.length} protected
          </p>
          <h1 className="mt-2 text-3xl font-bold tracking-tight text-white">
            ADB & Shizuku commands
          </h1>
          <p className="mt-2 max-w-2xl text-sm text-slate-400 leading-relaxed">
            Run the Auto Open/Close watcher via Shizuku/Termux so your Redmi A2 automatically boosts when a library game opens, restricts your chosen non-system apps, and returns everything to normal when closed.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3 shrink-0">
          <button
            type="button"
            onClick={() => copyText(fullScript)}
            className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl px-5 py-2.5 text-sm font-semibold text-[#0B0D10] transition-transform active:scale-[0.98] whitespace-nowrap shrink-0 cursor-pointer"
            style={{ backgroundColor: scriptKind === 'revert' ? '#E2E8F0' : profile.accentHex }}
          >
            {copiedAll ? <Check className="w-4 h-4" /> : <Copy className="w-4 h-4" />}
            {copiedAll ? 'Script copied' : 'Copy full script'}
          </button>
          <button
            type="button"
            onClick={handleDownload}
            className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl bg-white/[0.07] px-4 py-2.5 text-sm font-medium text-slate-100 hover:bg-white/[0.12] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <Download className="w-4 h-4" />
            Download .sh
          </button>
          <button
            type="button"
            onClick={() => downloadApkPromptPdf(mode, games, restrictedPackages, protectedPackages)}
            className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl bg-white/[0.07] px-4 py-2.5 text-sm font-medium text-slate-100 hover:bg-white/[0.12] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <FileText className="w-4 h-4" />
            Prompt PDF
          </button>
        </div>
      </section>

      {/* Toolbar: Auto Watcher vs Apply vs Revert (Mobile on-device Shizuku / Termux only) */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="inline-flex flex-wrap rounded-xl bg-[#13171D] border border-white/[0.08] p-1">
          <button
            type="button"
            onClick={() => setScriptKind('auto')}
            className={`min-h-[38px] rounded-lg px-4 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
              scriptKind === 'auto' ? 'bg-white/[0.12] text-white' : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            Auto Open/Close
          </button>
          <button
            type="button"
            onClick={() => setScriptKind('apply')}
            className={`min-h-[38px] rounded-lg px-4 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
              scriptKind === 'apply' ? 'bg-white/[0.12] text-white' : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            Apply {profile.label}
          </button>
          <button
            type="button"
            onClick={() => setScriptKind('revert')}
            className={`min-h-[38px] inline-flex items-center gap-1.5 rounded-lg px-4 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
              scriptKind === 'revert' ? 'bg-white/[0.12] text-white' : 'text-slate-400 hover:text-slate-200'
            }`}
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Deactivate & Restore
          </button>
        </div>
      </div>

      {/* Individual Commands List */}
      <div className="space-y-3">
        {commands.map((item) => (
          <div
            key={item.id}
            className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-5"
          >
            <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
              <div className="min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <h2 className="text-sm font-semibold text-white">{item.title}</h2>
                  {item.requiresReboot && (
                    <span className="text-[11px] font-medium text-sky-400">
                      · Reboot once after running
                    </span>
                  )}
                </div>
                <p className="mt-1 text-xs text-slate-400">{item.purpose}</p>
              </div>
              <button
                type="button"
                onClick={() => copyText(item.command, item.id)}
                className="min-h-[36px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.06] px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-white/[0.12] transition-colors whitespace-nowrap shrink-0 self-start cursor-pointer"
              >
                {copiedId === item.id ? (
                  <>
                    <Check className="w-3.5 h-3.5 text-emerald-400" />
                    Copied
                  </>
                ) : (
                  <>
                    <Copy className="w-3.5 h-3.5" />
                    Copy
                  </>
                )}
              </button>
            </div>
            <pre className="mt-3 overflow-x-auto rounded-xl bg-[#0B0D10] border border-white/[0.06] px-4 py-3 font-mono text-xs text-slate-200 leading-relaxed">
              <code>{item.command}</code>
            </pre>
          </div>
        ))}
      </div>

      {/* Native Shizuku Connection & No-PC Cloud APK Section */}
      <section className="rounded-2xl bg-[#13171D] border border-emerald-500/30 p-6 space-y-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div>
            <div className="flex items-center gap-2 text-xs font-semibold text-emerald-400">
              <Shield className="w-4 h-4" />
              <span>Shizuku Connection &amp; Android APK v2.6</span>
            </div>
            <h2 className="mt-1 text-base font-semibold text-white">
              {nativeAndroid
                ? 'On-Device Shizuku Bridge (v2.6)'
                : 'Get the v2.6 APK on Your Phone (No PC Needed)'}
            </h2>
            <p className="mt-1 text-xs text-slate-400 leading-relaxed">
              {nativeAndroid
                ? 'Connect Shizuku once to grant overlay, Usage Stats, WRITE_SECURE_SETTINGS (for Monster Mode Don’t keep activities), and battery whitelist permanently. After setup, the lightweight watcher shares the Shizuku binder across processes, toggles Digital Wellbeing Focus Mode automatically, lets you view & force-close running non-system BG services in the sidebar, and records automatic bug reports if any issue happens.'
                : 'The Capacitor Android project, Java Shizuku plugin, and GitHub Actions APK v2.6 workflow are already built into this project so you can compile the APK in the cloud directly from your phone.'}
            </p>
          </div>
          {nativeAndroid && (
            <button
              type="button"
              onClick={handleRunCurrentScriptOnDevice}
              disabled={runningNative || !shizukuStatus?.shizukuGranted}
              className="min-h-[40px] inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-4 text-xs font-semibold text-[#0B0D10] hover:bg-emerald-400 disabled:opacity-45 disabled:cursor-not-allowed cursor-pointer shrink-0"
            >
              <Play className="w-3.5 h-3.5 fill-current" />
              {scriptKind === 'auto'
                ? shizukuStatus?.watcherEnabled
                  ? 'Disable Auto-Watcher'
                  : 'Enable Auto-Watcher'
                : runningNative
                  ? 'Running...'
                  : 'Run via Shizuku'}
            </button>
          )}
        </div>

        {nativeAndroid ? (
          <div className="space-y-3">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3 text-xs">
              <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-3.5">
                <p className="text-slate-400">Shizuku Service</p>
                <p className="mt-1 font-semibold text-white">
                  {shizukuStatus?.shizukuGranted
                    ? 'Connected & Permitted'
                    : shizukuStatus?.shizukuAvailable
                      ? 'Running · Tap Connect'
                      : 'Not running (Start Shizuku app)'}
                </p>
              </div>
              <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-3.5">
                <p className="text-slate-400">One-Time Setup (No-Shizuku)</p>
                <p className="mt-1 font-semibold text-white">
                  {shizukuStatus?.setupCompleted || shizukuStatus?.standaloneReady
                    ? shizukuStatus?.writeSecureGranted
                      ? 'Single-time setup done · Ready'
                      : 'Overlay + Usage ready'
                    : shizukuStatus?.overlayGranted
                      ? 'Overlay only · Connect Shizuku once'
                      : 'Connect Shizuku once'}
                </p>
              </div>
              <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-3.5">
                <p className="text-slate-400">Watcher &amp; Cache Cleaner</p>
                <p className="mt-1 font-semibold text-white">
                  {shizukuStatus?.watcherRunning
                    ? shizukuStatus.activeGamePackage
                      ? `Active (${shizukuStatus.activeGamePackage})`
                      : 'Standby · Watching games'
                    : 'Off'}
                  {shizukuStatus?.accessibilityEnabled ? ' · Auto-Cache ON' : ''}
                </p>
              </div>
            </div>

            <div className="flex flex-wrap gap-2.5">
              <button
                type="button"
                onClick={handleConnectShizuku}
                className="min-h-[38px] rounded-xl bg-sky-500 px-4 text-xs font-semibold text-[#0B0D10] hover:bg-sky-400 cursor-pointer"
              >
                Connect Shizuku
              </button>
              <button
                type="button"
                onClick={handleGrantOverlay}
                className="min-h-[38px] rounded-xl bg-emerald-500/20 border border-emerald-500/40 px-4 text-xs font-semibold text-emerald-300 hover:bg-emerald-500/30 cursor-pointer"
              >
                Grant All Once (No-Shizuku)
              </button>
              <button
                type="button"
                onClick={handleToggleWatcher}
                className="min-h-[38px] rounded-xl bg-white/[0.08] px-4 text-xs font-medium text-white hover:bg-white/[0.14] cursor-pointer"
              >
                {shizukuStatus?.watcherEnabled ? 'Stop Auto-Watcher' : 'Start Auto-Watcher'}
              </button>
              <button
                type="button"
                onClick={() => void openAccessibilitySettingsNative()}
                className="min-h-[38px] rounded-xl bg-white/[0.06] border border-white/[0.1] px-3.5 text-xs font-medium text-slate-200 hover:bg-white/[0.12] cursor-pointer"
              >
                {shizukuStatus?.accessibilityEnabled ? 'Auto-Cache Accessibility (ON)' : 'Enable Auto-Cache Cleaner'}
              </button>
              <button
                type="button"
                onClick={() => {
                  void requestBatteryWhitelistNative().then((ignoring) => {
                    setShizukuFeedback(
                      ignoring
                        ? 'Battery optimization is already disabled so Android will keep the booster running.'
                        : 'Allow Unrestricted battery in the dialog so Android 13 Go does not close the booster.',
                    );
                  });
                }}
                className="min-h-[38px] rounded-xl bg-white/[0.06] border border-white/[0.1] px-3.5 text-xs font-medium text-slate-200 hover:bg-white/[0.12] cursor-pointer"
              >
                Battery Guard
              </button>
            </div>

            {shizukuFeedback && (
              <p className="text-xs text-emerald-300" role="status">
                {shizukuFeedback}
              </p>
            )}
          </div>
        ) : (
          <div className="rounded-xl bg-[#0B0D10] border border-white/[0.06] p-4 text-xs text-slate-300 leading-relaxed space-y-2">
            <div className="flex items-center gap-2 font-medium text-white">
              <Smartphone className="w-4 h-4 text-sky-400" />
              <span>Cloud Build Steps (Phone Chrome Only — Zero PC)</span>
            </div>
            <ol className="list-decimal list-inside space-y-1 text-slate-400">
              <li>Sign in to GitHub on your phone and push/sync this AI Studio project to a repository.</li>
              <li>Open the repository on GitHub → tap <span className="text-slate-200">Actions</span> → run <span className="text-slate-200">Build A2 Tune APK</span>.</li>
              <li>Download <span className="text-slate-200">A2-Tune-RedmiA2-debug-apk</span> from Artifacts, unzip it, and install <span className="font-mono text-slate-200">app-debug.apk</span>.</li>
              <li>Start <span className="text-slate-200">Shizuku</span> with Wireless debugging, open A2 Tune → Commands → tap <span className="text-slate-200">Connect Shizuku</span>.</li>
            </ol>
          </div>
        )}
      </section>

      {/* How to run on Redmi A2 (Mobile-only via Shizuku) */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
        <h3 className="text-base font-semibold text-white">
          How to run on Redmi A2 (on-device, no root needed)
        </h3>
        <ol className="mt-3 space-y-1.5 list-decimal list-inside text-xs text-slate-400 leading-relaxed">
          <li>Open Settings → About phone → tap Build number 7 times, then enable Wireless debugging over Wi-Fi.</li>
          <li>Start Shizuku and pair it with the 6-digit Wireless debugging code directly on your phone.</li>
          <li>Inside the A2 Tune APK, tap Connect Shizuku above (or paste commands into aShell / Termux).</li>
          <li>System apps stay untouched because the script only targets third-party packages (<span className="font-mono text-slate-200">pm list packages -3</span>).</li>
        </ol>
      </section>

      {/* Automatic Runtime Bug Report & Pasteable Fix Prompt */}
      <section className="rounded-2xl bg-[#13171D] border border-amber-500/30 p-6 space-y-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div>
            <div className="flex items-center gap-2 text-xs font-semibold text-amber-400">
              <AlertTriangle className="w-4 h-4" />
              <span>Runtime Bug Report &amp; Paste-Ready Fix Prompt (v2.6)</span>
            </div>
            <h3 className="mt-1 text-base font-semibold text-white">
              {bugReports.length > 0
                ? `${bugReports.length} runtime issue(s) captured automatically`
                : 'Automatic Failure & Halfway-Stop Recorder'}
            </h3>
            <p className="mt-1 text-xs text-slate-400 leading-relaxed">
              If Focus Mode fails to turn on, Monster Mode fails to toggle Don&apos;t keep activities, or Android stops the booster halfway, A2 Tune saves a compact diagnostic file and generates a ready-to-paste prompt you can send right here to fix it.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2 shrink-0">
            <button
              type="button"
              onClick={() => void copyText(bugPromptText, 'bug-prompt')}
              className="min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-amber-400 px-3.5 py-2 text-xs font-semibold text-[#0B0D10] hover:bg-amber-300 transition-colors cursor-pointer"
            >
              {copiedId === 'bug-prompt' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
              {copiedId === 'bug-prompt' ? 'Prompt Copied' : 'Copy Fix Prompt'}
            </button>
            <button
              type="button"
              onClick={() => void handleSaveBugReportFile()}
              className="min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.08] px-3.5 py-2 text-xs font-medium text-slate-100 hover:bg-white/[0.14] transition-colors cursor-pointer"
            >
              <Download className="w-3.5 h-3.5" />
              Save .txt File
            </button>
            <button
              type="button"
              onClick={() => void refreshBugReports()}
              className="min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.06] px-3 py-2 text-xs font-medium text-slate-200 hover:bg-white/[0.12] transition-colors cursor-pointer"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              Refresh
            </button>
            {bugReports.length > 0 && (
              <button
                type="button"
                onClick={() => void handleClearBugReports()}
                className="min-h-[38px] inline-flex items-center gap-1.5 rounded-xl bg-red-500/15 border border-red-500/35 px-3 py-2 text-xs font-medium text-red-300 hover:bg-red-500/25 transition-colors cursor-pointer"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Clear
              </button>
            )}
          </div>
        </div>

        {bugFileFeedback && (
          <p className="text-xs text-emerald-300" role="status">
            {bugFileFeedback}
          </p>
        )}

        {bugReports.length > 0 && (
          <div className="space-y-2 max-h-56 overflow-y-auto pr-1">
            {bugReports.map((item) => (
              <div
                key={item.id}
                className="rounded-xl bg-[#0B0D10] border border-white/[0.07] p-3 text-xs space-y-1"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-semibold text-amber-300">
                    [{item.category}] {item.title}
                  </span>
                  <span className="font-mono text-[10.5px] text-slate-500">{item.timeLabel}</span>
                </div>
                <p className="text-slate-300 break-words">{item.detail}</p>
                <p className="font-mono text-[10.5px] text-slate-500">
                  RAM: {item.freeRamMb} MB · Shizuku: {item.shizukuGranted ? 'ON' : 'OFF'} · DontKeep: {item.alwaysFinishActivities} · Mode: {item.mode}
                </p>
              </div>
            ))}
          </div>
        )}

        <pre className="overflow-x-auto rounded-xl bg-[#0B0D10] border border-white/[0.06] px-4 py-3 font-mono text-[11px] text-slate-300 leading-relaxed whitespace-pre-wrap">
          <code>{bugPromptText || 'No runtime issues captured yet.'}</code>
        </pre>
      </section>

      {/* APK + Shizuku PDF Builder Card */}
      <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6 space-y-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h3 className="text-base font-semibold text-white">
              Android APK + Shizuku Prompt PDF
            </h3>
            <p className="mt-1 text-xs text-slate-400">
              Exports a PDF containing your AI Studio shareable link, your current game library & restricted apps, step-by-step APK instructions, and the full prompt for Claude.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2.5 shrink-0">
            <button
              type="button"
              onClick={() =>
                copyText(
                  buildClaudeApkPrompt(mode, games, restrictedPackages, protectedPackages),
                  'claude-prompt',
                )
              }
              className="min-h-[40px] inline-flex items-center gap-1.5 rounded-xl bg-white/[0.07] px-4 py-2 text-xs font-medium text-slate-100 hover:bg-white/[0.13] transition-colors whitespace-nowrap cursor-pointer"
            >
              {copiedId === 'claude-prompt' ? (
                <>
                  <Check className="w-3.5 h-3.5 text-emerald-400" />
                  Prompt copied
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" />
                  Copy prompt
                </>
              )}
            </button>
            <button
              type="button"
              onClick={() => downloadApkPromptPdf(mode, games, restrictedPackages, protectedPackages)}
              className="min-h-[40px] inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-4 py-2 text-xs font-semibold text-[#0B0D10] hover:bg-emerald-400 transition-colors whitespace-nowrap cursor-pointer"
            >
              <FileText className="w-3.5 h-3.5" />
              Download Prompt PDF
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
