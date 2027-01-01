import { EXCLUDED_FEATURES, REDMI_A2_SPECS, VIVO_ANALYSIS_ITEMS } from '../data/profiles';

export function ResearchView() {
  return (
    <div className="space-y-8">
      <section>
        <p className="text-xs font-medium text-slate-400">
          Vivo Ultra Game Mode & Multi-Turbo analysis
          <span aria-hidden="true" className="mx-2 text-slate-600">·</span>
          Mapped to Redmi A2
        </p>
        <h1 className="mt-2 text-3xl font-bold tracking-tight text-white">
          How Vivo’s booster works — and what fits Redmi A2
        </h1>
        <p className="mt-2 max-w-3xl text-sm text-slate-400 leading-relaxed">
          Vivo’s gaming stack combines three layers: Monster Mode (raises CPU/GPU thermal limits), Multi-Turbo (prioritizes foreground RAM and rendering), and Ultra Game Mode (display tweaks plus distraction blockers). Below is what actually translates to a 2 GB RAM Helio G36 device running Android Go.
        </p>
      </section>

      {/* Vivo vs Redmi A2 Comparison Table */}
      <section className="overflow-hidden rounded-2xl bg-[#13171D] border border-white/[0.08]">
        <div className="px-6 py-4 border-b border-white/[0.06]">
          <h2 className="text-base font-semibold text-white">
            Subsystem breakdown
          </h2>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full min-w-[680px] text-left text-sm">
            <thead>
              <tr className="border-b border-white/[0.06] text-xs font-medium text-slate-400">
                <th className="px-6 py-3.5 w-[20%]">Vivo subsystem</th>
                <th className="px-6 py-3.5 w-[31%]">How Vivo does it</th>
                <th className="px-6 py-3.5 w-[33%]">Redmi A2 adaptation</th>
                <th className="px-6 py-3.5 w-[16%]">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.06] align-top">
              {VIVO_ANALYSIS_ITEMS.map((item) => (
                <tr key={item.component} className="hover:bg-white/[0.02] transition-colors">
                  <td className="px-6 py-4 font-medium text-white">{item.component}</td>
                  <td className="px-6 py-4 text-xs text-slate-400 leading-relaxed">
                    {item.vivoBehavior}
                  </td>
                  <td className="px-6 py-4 text-xs text-slate-300 leading-relaxed">
                    {item.redmiMapping}
                  </td>
                  <td className="px-6 py-4 text-xs whitespace-nowrap">
                    <span
                      className={
                        item.status.includes('Supported') || item.status.includes('Adapted')
                          ? 'text-sky-400'
                          : item.status.includes('Hardware')
                            ? 'text-emerald-400'
                            : 'text-slate-400'
                      }
                    >
                      {item.status}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      {/* Split: Redmi A2 Spec Sheet & Intentionally Excluded Features */}
      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2 items-stretch">
        <section className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
          <h2 className="text-base font-semibold text-white">
            Redmi A2 hardware baseline
          </h2>
          <p className="mt-1 text-xs text-slate-400">
            Every mode and script in A2 Tune stays within these physical limits.
          </p>

          <dl className="mt-5 divide-y divide-white/[0.06] text-xs">
            {[
              ['Chipset', `${REDMI_A2_SPECS.soc} (${REDMI_A2_SPECS.process})`],
              ['CPU cores', REDMI_A2_SPECS.cpu],
              ['GPU', REDMI_A2_SPECS.gpu],
              ['Memory', REDMI_A2_SPECS.ram],
              ['Storage', REDMI_A2_SPECS.storage],
              ['Display', `${REDMI_A2_SPECS.display} · ${REDMI_A2_SPECS.refreshRate}`],
              ['Touch rate', REDMI_A2_SPECS.touchSampling],
              ['Operating system', REDMI_A2_SPECS.os],
            ].map(([label, value]) => (
              <div key={label} className="flex items-baseline justify-between gap-4 py-2.5">
                <dt className="text-slate-400 shrink-0">{label}</dt>
                <dd className="text-right font-mono text-slate-200">{value}</dd>
              </div>
            ))}
          </dl>
        </section>

        <section className="flex flex-col justify-between rounded-2xl bg-[#13171D] border border-white/[0.08] p-6">
          <div>
            <h2 className="text-base font-semibold text-white">
              Intentionally left out
            </h2>
            <p className="mt-1 text-xs text-slate-400">
              On a 2 GB RAM device, overlay services compete directly with your game for memory. None of these are included:
            </p>
            <ul className="mt-5 divide-y divide-white/[0.06] text-sm text-slate-300">
              {EXCLUDED_FEATURES.map((feat) => (
                <li key={feat} className="py-2.5">
                  {feat}
                </li>
              ))}
            </ul>
          </div>

          <p className="mt-6 border-t border-white/[0.06] pt-4 text-xs text-slate-400 leading-relaxed">
            Why 90% Monster Mode isn’t magic: A2 Tune avoids fake “RAM booster” animations and gives you real Android commands. Lowering render scale to 0.70× plus disabling eMMC Memory Extension typically produces the biggest real-world FPS gain on Redmi A2.
          </p>
        </section>
      </div>
    </div>
  );
}
