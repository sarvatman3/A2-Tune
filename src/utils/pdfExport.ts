import { jsPDF } from 'jspdf';
import { BoostModeId, GameEntry } from '../types';
import { MODE_PROFILES } from '../data/profiles';

export const SHAREABLE_APP_LINK = 'https://ai.studio/apps/a85738c8-783e-4f3e-934e-fb4865f7ae0e';
export const LIVE_PREVIEW_LINK =
  'https://ais-pre-j6ydo4ysn4nizcfnwks5in-763107512643.asia-northeast1.run.app';

export function buildClaudeApkPrompt(
  mode: BoostModeId,
  games: GameEntry[],
  restrictedPackages: string[],
  protectedPackages: string[] = [],
): string {
  const profile = MODE_PROFILES[mode];
  const gameList = games.map((g) => `${g.name} (${g.packageName})`).join(', ');
  const restrictedList =
    restrictedPackages.length > 0 ? restrictedPackages.join(', ') : 'None selected yet';
  const protectedList =
    protectedPackages.length > 0 ? protectedPackages.join(', ') : 'None protected yet';

  return `Help me customize or verify the Android APK + Shizuku setup for my "A2 Tune" game booster (Green & Blue UI), tailored specifically for my Redmi A2 (2GB RAM, MediaTek Helio G36, PowerVR GE8320, 60Hz LCD, Android 12/13 Go Edition).

App Links:
- AI Studio Shareable App Link: ${SHAREABLE_APP_LINK}
- Direct Live Web Preview URL: ${LIVE_PREVIEW_LINK}

Note: The project already includes Capacitor Android (android/), Shizuku AIDL/Java bridge (IShellService.aidl, ShellUserService.java, ShizukuBridgePlugin.java, GameWatcherService.java), and .github/workflows/build-apk.yml for cloud APK builds without a PC.

Current Configured Library & Profile:
- Active default mode: ${profile.label} (${profile.cpuPercent}% CPU / ${profile.gpuPercent}% GPU target)
- Library games: ${gameList}
- Specific non-system apps marked "Restrict in game": ${restrictedList}
- Protected apps (skipped by cache clear & background close): ${protectedList}

Key Requirements (Keep Strictly Preserved):
1. Project & Shizuku Bridge:
   - Package ID \`com.a2tune.booster\`, \`minSdk 24\`, \`dev.rikka.shizuku:api:13.1.5\` + \`provider:13.1.5\`.
   - Keep \`ShizukuBridgePlugin\` + \`GameWatcherService\` synced with \`npm run build && npx cap sync android\`.

2. Automatic Game Lifecycle & 3-Stage Vivo Bottom Capsule:
   - Keep booster INACTIVE in normal standby.
   - Detect foreground library game launch/close every 2s via Shizuku.
   - When a library game opens, show a compact bottom-center Vivo-style horizontal pill/capsule (with 3 progress dots + bottom progress bar) that transitions through 3 stages in the SAME capsule and then slides down to auto-hide:
     1) "A2 Tune activated · Focus Mode ON" (<Game> · <Mode> Mode)
     2) "All apps cache memory cleared" (uses \`rm -rf "/sdcard/Android/data/$app/cache/"*\` on \`pm list packages -3\` + \`pm trim-caches 9223372036854775807\` + Accessibility App Info Storage -> Clear cache for >=20 MB caches, skipping system apps, active game, booster, and protected apps)
     3) "Background apps closed" (force-stops running non-system background apps like Instagram via \`am force-stop\`, skipping system apps, active game, booster, and protected apps)
   - Automatically turns Focus Mode ON when booster activates (and turns Focus Mode OFF automatically with a prompt when the game closes), plus optionally turns Do Not Disturb ON and restricts selected non-system apps.
   - When the game closes: deactivate booster, turn Focus Mode OFF & Do Not Disturb OFF, and return restricted non-system apps back to normal working.

3. Vivo-Style In-Game Sideway Sidebar Overlay:
   - Grant overlay permission on Android Go via Shizuku (\`cmd appops set com.a2tune.booster SYSTEM_ALERT_WINDOW allow\`).
   - Sidebar stays hidden until dragged right from the upper-left handle (clear of landscape joysticks), and hides immediately when tapping anywhere outside.
   - Uses circular CPU & GPU radial dials alongside FPS, Free RAM, Current Time, and Battery %, with boxy grid tiles for Normal/Balanced/Monster modes, Clear Cache, DND notification block/unblock toggle, and non-system Background Apps controls with Protect toggles.
   - Always keep refresh rate at maximum supported panel Hz (no refresh cap or scale sliders shown inside the booster or sidebar).
   - Strictly exclude: call rejection, floating apps drawer, screenshot button, screen recorder, and screen animation scale modifiers.

Since I do not have a PC, give me phone-only fixes or GitHub Actions workflow edits if anything needs tweaking.`;
}

export function downloadApkPromptPdf(
  mode: BoostModeId,
  games: GameEntry[],
  restrictedPackages: string[],
  protectedPackages: string[] = [],
): void {
  const doc = new jsPDF({ orientation: 'portrait', unit: 'pt', format: 'a4' });
  const pageWidth = doc.internal.pageSize.getWidth();
  const pageHeight = doc.internal.pageSize.getHeight();
  const margin = 44;
  const contentWidth = pageWidth - margin * 2;
  let y = 52;

  const ensureSpace = (neededHeight: number) => {
    if (y + neededHeight > pageHeight - 48) {
      doc.addPage();
      y = 52;
    }
  };

  const addHeading = (text: string) => {
    ensureSpace(28);
    doc.setFont('helvetica', 'bold');
    doc.setFontSize(13);
    doc.setTextColor(15, 23, 42);
    doc.text(text, margin, y);
    y += 18;
  };

  const addBody = (text: string, mono = false) => {
    doc.setFont(mono ? 'courier' : 'helvetica', 'normal');
    doc.setFontSize(mono ? 9 : 10.5);
    doc.setTextColor(mono ? 30 : 45, mono ? 35 : 52, mono ? 45 : 64);
    const lines = doc.splitTextToSize(text, contentWidth) as string[];
    for (const line of lines) {
      ensureSpace(14);
      doc.text(line, margin, y);
      y += mono ? 12.5 : 14.5;
    }
    y += 6;
  };

  doc.setFont('helvetica', 'bold');
  doc.setFontSize(18);
  doc.setTextColor(15, 23, 42);
  doc.text('A2 Tune — No-PC Cloud APK & Shizuku Guide', margin, y);
  y += 18;

  doc.setFont('helvetica', 'normal');
  doc.setFontSize(10);
  doc.setTextColor(100, 116, 139);
  doc.text(
    'Redmi A2 (2GB RAM · Helio G36 · PowerVR GE8320 · 60Hz LCD · Android Go · Green & Blue Theme)',
    margin,
    y,
  );
  y += 18;

  doc.setDrawColor(226, 232, 240);
  doc.line(margin, y, pageWidth - margin, y);
  y += 20;

  addHeading('1. Your App Links');
  addBody(
    `AI Studio Shareable Link: ${SHAREABLE_APP_LINK}\nDirect Web Preview URL: ${LIVE_PREVIEW_LINK}`,
  );

  addHeading('2. Step-by-Step On Your Phone (No PC Needed)');
  const steps = [
    'Step 1 — Create a free GitHub account on your phone browser (github.com) if you do not have one yet.',
    'Step 2 — Push/Sync this AI Studio project to GitHub using the GitHub button in AI Studio. The android/, Shizuku Java plugin, and .github/workflows/build-apk.yml files are already included.',
    'Step 3 — Open your GitHub repository in Chrome on your Redmi A2, tap the "Actions" tab, open "Build A2 Tune APK", and tap "Run workflow" (or wait for the automatic build on push to finish).',
    'Step 4 — Tap the completed workflow run -> scroll down to "Artifacts" -> download "A2-Tune-RedmiA2-debug-apk". Unzip it with your phone Files app and install app-debug.apk.',
    'Step 5 — Install Shizuku on your Redmi A2 (Play Store or GitHub), turn on Developer Options -> Wireless debugging, pair Shizuku with the 6-digit code, and tap Start.',
    'Step 6 — Open A2 Tune, go to Commands -> Shizuku Connection, tap "Connect Shizuku", tap "Grant Overlay (Android Go)", and turn ON "Auto-Watcher".',
  ];
  for (const step of steps) {
    addBody(step);
  }

  addHeading('3. Optional Claude Prompt (If You Want Future Edits)');
  const promptText = buildClaudeApkPrompt(mode, games, restrictedPackages, protectedPackages);
  addBody(promptText, true);

  const totalPages = doc.getNumberOfPages();
  for (let i = 1; i <= totalPages; i++) {
    doc.setPage(i);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(9);
    doc.setTextColor(148, 163, 184);
    doc.text(
      `A2 Tune · Page ${i} of ${totalPages}`,
      pageWidth - margin,
      pageHeight - 24,
      { align: 'right' },
    );
  }

  doc.save('A2-Tune-APK-Shizuku-Prompt.pdf');
}
