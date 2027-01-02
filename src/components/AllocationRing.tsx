import { useEffect, useState } from 'react';

interface AllocationRingProps {
  label: string;
  sublabel: string;
  percent: number;
  clockRange: string;
  accentHex: string;
  accentTextClass: string;
}

export function AllocationRing({
  label,
  sublabel,
  percent,
  clockRange,
  accentHex,
  accentTextClass,
}: AllocationRingProps) {
  const [revealed, setRevealed] = useState(false);

  useEffect(() => {
    const raf = window.requestAnimationFrame(() => setRevealed(true));
    return () => window.cancelAnimationFrame(raf);
  }, []);

  const size = 128;
  const strokeWidth = 9;
  const radius = (size - strokeWidth) / 2;
  const circumference = 2 * Math.PI * radius;
  const displayPercent = revealed ? percent : 0;
  const dashOffset = circumference * (1 - displayPercent / 100);

  return (
    <div className="flex flex-col items-center gap-3">
      <div
        className={`relative flex items-center justify-center transition-transform duration-300 ease-out ${
          revealed ? 'scale-100 opacity-100' : 'scale-90 opacity-0'
        }`}
        style={{ width: size, height: size }}
      >
        <svg
          width={size}
          height={size}
          viewBox={`0 0 ${size} ${size}`}
          className="-rotate-90"
          aria-hidden="true"
        >
          <circle
            cx={size / 2}
            cy={size / 2}
            r={radius}
            fill="none"
            stroke="rgba(255,255,255,0.09)"
            strokeWidth={strokeWidth}
          />
          <circle
            cx={size / 2}
            cy={size / 2}
            r={radius}
            fill="none"
            stroke={accentHex}
            strokeWidth={strokeWidth}
            strokeLinecap="round"
            strokeDasharray={circumference}
            strokeDashoffset={dashOffset}
            style={{
              transition: 'stroke-dashoffset 620ms cubic-bezier(0.16, 1, 0.3, 1), stroke 220ms ease',
            }}
          />
        </svg>
        <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
          <span className={`font-mono text-2xl font-semibold tabular-nums leading-none ${accentTextClass}`}>
            {percent}%
          </span>
          <span className="mt-1 text-[11px] font-medium text-slate-400">
            {label}
          </span>
        </div>
      </div>

      <div className="text-center">
        <p className="text-xs font-medium text-slate-200">{sublabel}</p>
        <p className="mt-0.5 font-mono text-[11px] text-slate-400 tabular-nums">{clockRange}</p>
      </div>
    </div>
  );
}
