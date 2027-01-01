import { useState, type FormEvent } from 'react';
import { Play, Plus, Trash2, ArrowUpRight } from 'lucide-react';
import { BoostModeId, GameEntry, RefreshTarget } from '../types';
import { MODE_ORDER, MODE_PROFILES } from '../data/profiles';
import { getResolutionString } from '../utils/scriptBuilder';

interface GamesViewProps {
  games: GameEntry[];
  activeGameId: string;
  onSelectGameAndLoad: (game: GameEntry) => void;
  onLaunchGame: (game: GameEntry) => void;
  onUpdateGame: (id: string, patch: Partial<GameEntry>) => void;
  onAddGame: (game: Omit<GameEntry, 'id'>) => void;
  onRemoveGame: (id: string) => void;
  onOpenAppPicker?: () => void;
  installedAppsCount?: number;
}

export function GamesView({
  games,
  activeGameId,
  onSelectGameAndLoad,
  onLaunchGame,
  onUpdateGame,
  onAddGame,
  onRemoveGame,
  onOpenAppPicker,
  installedAppsCount,
}: GamesViewProps) {
  const [showAddForm, setShowAddForm] = useState(false);
  const [name, setName] = useState('');
  const [pkg, setPkg] = useState('');
  const [genre, setGenre] = useState('Action');
  const [selectedMode, setSelectedMode] = useState<BoostModeId>('balanced');
  const [downscaleFactor, setDownscaleFactor] = useState(0.75);
  const [targetFps, setTargetFps] = useState<RefreshTarget>(60);
  const [orientation, setOrientation] = useState<'portrait' | 'landscape'>('landscape');
  const [formError, setFormError] = useState('');

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    const cleanName = name.trim();
    const cleanPkg = pkg.trim();
    if (!cleanName || !cleanPkg) {
      setFormError('Enter both a game name and its Android package name.');
      return;
    }
    if (!/^[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+$/.test(cleanPkg)) {
      setFormError('Use a valid package name format, e.g. com.example.game');
      return;
    }
    onAddGame({
      name: cleanName,
      packageName: cleanPkg,
      genre: genre.trim() || 'Game',
      recommendedMode: selectedMode,
      selectedMode,
      downscaleFactor: MODE_PROFILES[selectedMode].defaultScale,
      targetFps,
      orientation,
      notes: 'Custom profile saved locally for Redmi A2.',
    });
    setName('');
    setPkg('');
    setFormError('');
    setShowAddForm(false);
  };

  return (
    <div className="space-y-8">
      <section className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <p className="text-xs font-medium text-slate-400">
            Per-game profiles
            <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
            Saved on this device
          </p>
          <h1 className="mt-2 text-3xl font-bold tracking-tight text-white">
            Game profiles
          </h1>
          <p className="mt-2 max-w-2xl text-sm text-slate-400 leading-relaxed">
            Pick any installed game from your phone to assign its Normal, Balanced, or Monster profile and FPS cap. Tap any game to tune it or launch with the Vivo-style overlay.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5 shrink-0">
          {onOpenAppPicker && (
            <button
              type="button"
              onClick={onOpenAppPicker}
              className="min-h-[44px] inline-flex items-center justify-center gap-2 rounded-xl bg-white px-4 py-2.5 text-sm font-semibold text-[#0B0D10] hover:bg-slate-200 active:scale-[0.98] transition-all whitespace-nowrap shrink-0 cursor-pointer shadow-md shadow-white/5"
            >
              <Plus className="w-4 h-4 text-emerald-600" />
              Select from Installed Apps
              {installedAppsCount !== undefined && installedAppsCount > 0 && (
                <span className="font-mono text-xs text-slate-500">
                  ({installedAppsCount})
                </span>
              )}
            </button>
          )}

          <button
            type="button"
            onClick={() => setShowAddForm((prev) => !prev)}
            className="min-h-[44px] inline-flex items-center justify-center gap-1.5 rounded-xl bg-white/[0.08] px-3.5 py-2 text-xs font-medium text-slate-300 hover:text-white hover:bg-white/[0.14] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {showAddForm ? 'Close manual form' : 'Manual entry'}
          </button>
        </div>
      </section>

      {showAddForm && (
        <form
          onSubmit={handleSubmit}
          className="rounded-2xl bg-[#13171D] border border-white/[0.1] p-6 space-y-5"
        >
          <h2 className="text-base font-semibold text-white">Add custom Android game</h2>
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
            <div>
              <label htmlFor="game-name-input" className="block text-xs font-medium text-slate-400">
                Game name
              </label>
              <input
                id="game-name-input"
                type="text"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="Stumble Guys"
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="game-pkg-input" className="block text-xs font-medium text-slate-400">
                Package name
              </label>
              <input
                id="game-pkg-input"
                type="text"
                value={pkg}
                onChange={(e) => setPkg(e.target.value)}
                placeholder="com.kitkagames.fallbuddies"
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 font-mono text-xs text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="game-genre-input" className="block text-xs font-medium text-slate-400">
                Genre
              </label>
              <input
                id="game-genre-input"
                type="text"
                value={genre}
                onChange={(e) => setGenre(e.target.value)}
                placeholder="Party / Arcade"
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white placeholder:text-slate-600 focus:border-emerald-500 focus:outline-none"
              />
            </div>
            <div>
              <label htmlFor="game-mode-select" className="block text-xs font-medium text-slate-400">
                Default mode
              </label>
              <select
                id="game-mode-select"
                value={selectedMode}
                onChange={(e) => {
                  const m = e.target.value as BoostModeId;
                  setSelectedMode(m);
                  setDownscaleFactor(MODE_PROFILES[m].defaultScale);
                }}
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white focus:border-emerald-500 focus:outline-none"
              >
                {MODE_ORDER.map((id) => (
                  <option key={id} value={id} className="bg-[#0B0D10]">
                    {MODE_PROFILES[id].label} ({MODE_PROFILES[id].cpuPercent}% target)
                  </option>
                ))}
              </select>
            </div>

            <div>
              <label htmlFor="game-fps-select" className="block text-xs font-medium text-slate-400">
                FPS cap
              </label>
              <select
                id="game-fps-select"
                value={targetFps}
                onChange={(e) => setTargetFps(Number(e.target.value) as RefreshTarget)}
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 font-mono text-xs text-white focus:border-emerald-500 focus:outline-none"
              >
                <option value={30} className="bg-[#0B0D10]">30 Hz</option>
                <option value={45} className="bg-[#0B0D10]">45 Hz</option>
                <option value={60} className="bg-[#0B0D10]">60 Hz (Panel max)</option>
              </select>
            </div>
            <div>
              <label htmlFor="game-orientation-select" className="block text-xs font-medium text-slate-400">
                Screen layout
              </label>
              <select
                id="game-orientation-select"
                value={orientation}
                onChange={(e) => setOrientation(e.target.value as 'portrait' | 'landscape')}
                className="mt-1.5 min-h-[44px] w-full rounded-xl bg-[#0B0D10] border border-white/[0.12] px-3.5 text-sm text-white focus:border-emerald-500 focus:outline-none"
              >
                <option value="landscape" className="bg-[#0B0D10]">Landscape (e.g. Free Fire)</option>
                <option value="portrait" className="bg-[#0B0D10]">Portrait (e.g. Clash Royale)</option>
              </select>
            </div>
          </div>

          {formError && (
            <p className="text-xs text-red-400" role="alert">
              {formError}
            </p>
          )}

          <div className="flex items-center justify-end gap-3 pt-1">
            <button
              type="button"
              onClick={() => {
                setShowAddForm(false);
                setFormError('');
              }}
              className="min-h-[40px] rounded-xl px-4 py-2 text-sm text-slate-400 hover:text-white transition-colors cursor-pointer"
            >
              Cancel
            </button>
            <button
              type="submit"
              className="min-h-[40px] rounded-xl bg-emerald-500 px-5 py-2 text-sm font-semibold text-[#0B0D10] hover:bg-emerald-400 transition-colors cursor-pointer"
            >
              Save game
            </button>
          </div>
        </form>
      )}

      {/* Games List */}
      {games.length === 0 ? (
        <div className="rounded-2xl bg-[#13171D] border border-dashed border-white/[0.14] p-8 text-center space-y-3">
          <p className="text-base font-semibold text-white">
            No downloaded games added yet
          </p>
          <p className="mx-auto max-w-md text-xs sm:text-sm text-slate-400 leading-relaxed">
            Pre-saved sample games have been removed so only games actually installed on your Redmi A2 appear here. Pick any downloaded game from your phone to boost it automatically.
          </p>
          {onOpenAppPicker && (
            <button
              type="button"
              onClick={onOpenAppPicker}
              className="mt-2 min-h-[42px] inline-flex items-center justify-center gap-2 rounded-xl bg-emerald-500 px-5 py-2 text-xs font-semibold text-[#0B0D10] hover:bg-emerald-400 transition-colors cursor-pointer"
            >
              <Plus className="w-4 h-4" />
              Select from Installed Apps
            </button>
          )}
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {games.map((game) => {
          const isCurrent = game.id === activeGameId;
          const m = MODE_PROFILES[game.selectedMode];

          return (
            <article
              key={game.id}
              className={`rounded-2xl p-5 border transition-colors ${
                isCurrent
                  ? `bg-[#171C24] ${m.accentBorderClass}`
                  : 'bg-[#13171D] border-white/[0.08] hover:border-white/[0.15]'
              }`}
            >
              <div className="flex items-start justify-between gap-3">
                <div className="min-w-0">
                  <div className="flex items-center gap-2 text-xs text-slate-400">
                    <span>{game.genre}</span>
                    <span aria-hidden="true">·</span>
                    <span className={m.accentTextClass}>
                      {isCurrent ? 'Active' : `Suggested: ${MODE_PROFILES[game.recommendedMode].label}`}
                    </span>
                  </div>
                  <h2 className="mt-1 text-lg font-semibold text-white truncate">
                    {game.name}
                  </h2>
                  <p className="mt-0.5 font-mono text-[11px] text-slate-400 truncate">
                    {game.packageName}
                  </p>
                </div>

                <button
                  type="button"
                  onClick={() => onRemoveGame(game.id)}
                  aria-label={`Remove ${game.name}`}
                  className="min-h-[36px] min-w-[36px] inline-flex items-center justify-center rounded-lg text-slate-500 hover:bg-white/[0.06] hover:text-red-400 transition-colors cursor-pointer shrink-0"
                >
                  <Trash2 className="w-4 h-4" />
                </button>
              </div>

              <p className="mt-3 text-xs text-slate-400 leading-relaxed">{game.notes}</p>

              {/* Inline per-game mode switcher */}
              <div className="mt-4 grid grid-cols-3 gap-1 rounded-xl bg-[#0B0D10] p-1">
                {MODE_ORDER.map((id) => {
                  const active = game.selectedMode === id;
                  const mp = MODE_PROFILES[id];
                  return (
                    <button
                      key={id}
                      type="button"
                      onClick={() =>
                        onUpdateGame(game.id, {
                          selectedMode: id,
                          downscaleFactor: mp.defaultScale,
                        })
                      }
                      className={`min-h-[36px] rounded-lg px-2 text-xs font-medium transition-colors whitespace-nowrap cursor-pointer ${
                        active
                          ? 'bg-[#1E242E] text-white'
                          : 'text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      {mp.label}
                    </button>
                  );
                })}
              </div>

              <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-white/[0.06] pt-3.5 text-xs">
                <div className="flex flex-wrap items-center gap-2 font-mono text-slate-400 tabular-nums">
                  <span>
                    {game.downscaleFactor.toFixed(2)}× ({getResolutionString(game.downscaleFactor)}) · {game.targetFps} Hz
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      onUpdateGame(game.id, {
                        orientation: (game.orientation ?? 'landscape') === 'landscape' ? 'portrait' : 'landscape',
                      })
                    }
                    className="rounded-md bg-white/[0.06] border border-white/[0.1] px-2 py-0.5 text-[10px] font-sans font-medium text-sky-300 hover:bg-white/[0.12] cursor-pointer"
                    title="Tap to switch sidebar layout between Landscape and Portrait"
                  >
                    {(game.orientation ?? 'landscape') === 'landscape' ? 'Landscape' : 'Portrait'}
                  </button>
                </div>
                <div className="flex items-center gap-3 shrink-0">
                  <button
                    type="button"
                    onClick={() => onSelectGameAndLoad(game)}
                    className="inline-flex items-center gap-1 font-medium text-slate-300 hover:text-white transition-colors whitespace-nowrap cursor-pointer"
                  >
                    Tune
                    <ArrowUpRight className="w-3.5 h-3.5" />
                  </button>
                  <button
                    type="button"
                    onClick={() => onLaunchGame(game)}
                    className="min-h-[34px] inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 font-semibold text-[#0B0D10] transition-transform active:scale-[0.98] whitespace-nowrap cursor-pointer"
                    style={{ backgroundColor: m.accentHex }}
                  >
                    <Play className="w-3 h-3 fill-current" />
                    Launch
                  </button>
                </div>
              </div>
            </article>
          );
        })}
      </div>
      )}
    </div>
  );
}
