import { useEffect, useRef, useState } from 'react';
import { Play, Square } from 'lucide-react';

interface FramePacingCanvasProps {
  accentHex: string;
  onFpsChange?: (fps: number) => void;
}

export function FramePacingCanvas({ accentHex, onFpsChange }: FramePacingCanvasProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const [running, setRunning] = useState(true);
  const [measuredFps, setMeasuredFps] = useState<number>(0);
  const [frameTimeMs, setFrameTimeMs] = useState<number>(0);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    let lastTime = performance.now();
    let sampleStart = lastTime;
    let frameCount = 0;
    let xPos = 24;
    let direction = 1;
    const history: number[] = [];

    const render = (now: number) => {
      if (!running) return;

      const rawDt = now - lastTime;
      lastTime = now;

      const dtSec = Math.min(rawDt / 1000, 0.08);
      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      const width = canvas.clientWidth;
      const height = canvas.clientHeight;
      if (canvas.width !== Math.round(width * dpr) || canvas.height !== Math.round(height * dpr)) {
        canvas.width = Math.round(width * dpr);
        canvas.height = Math.round(height * dpr);
      }

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, width, height);

      // Subtle horizontal pacing grid
      ctx.strokeStyle = 'rgba(255,255,255,0.06)';
      ctx.lineWidth = 1;
      for (let i = 1; i <= 3; i++) {
        const y = (height / 4) * i;
        ctx.beginPath();
        ctx.moveTo(0, y);
        ctx.lineTo(width, y);
        ctx.stroke();
      }

      // Smooth motion track bar at maximum display refresh rate
      const pad = 20;
      const speed = 220; // px per second
      xPos += direction * speed * dtSec;
      if (xPos > width - pad) {
        xPos = width - pad;
        direction = -1;
      } else if (xPos < pad) {
        xPos = pad;
        direction = 1;
      }

      // Frame-time waveform across bottom half
      history.push(Math.min(rawDt, 50));
      if (history.length > 64) history.shift();

      ctx.strokeStyle = accentHex;
      ctx.globalAlpha = 0.55;
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      history.forEach((ms, idx) => {
        const hx = (idx / 63) * width;
        const hy = height - 8 - (ms / 50) * (height * 0.42);
        if (idx === 0) ctx.moveTo(hx, hy);
        else ctx.lineTo(hx, hy);
      });
      ctx.stroke();
      ctx.globalAlpha = 1;

      // Track rail
      const trackY = 26;
      ctx.strokeStyle = 'rgba(255,255,255,0.12)';
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.moveTo(pad, trackY);
      ctx.lineTo(width - pad, trackY);
      ctx.stroke();

      // Moving pacing marker
      ctx.fillStyle = accentHex;
      ctx.beginPath();
      ctx.arc(xPos, trackY, 7, 0, Math.PI * 2);
      ctx.fill();

      frameCount += 1;

      if (now - sampleStart >= 500) {
        const elapsed = (now - sampleStart) / 1000;
        const fps = Math.round(frameCount / elapsed);
        setMeasuredFps(fps);
        setFrameTimeMs(Number(rawDt.toFixed(1)));
        onFpsChange?.(fps);
        frameCount = 0;
        sampleStart = now;
      }

      rafId = requestAnimationFrame(render);
    };

    rafId = requestAnimationFrame(render);
    return () => cancelAnimationFrame(rafId);
  }, [running, accentHex, onFpsChange]);

  return (
    <div className="rounded-2xl bg-[#13171D] border border-white/[0.08] p-5">
      <div className="flex items-start justify-between gap-4">
        <div>
          <h3 className="text-sm font-semibold text-white">Live frame-pacing test</h3>
          <p className="mt-1 text-xs text-slate-400">
            Real browser loop running at maximum display refresh rate.
          </p>
        </div>
        <button
          type="button"
          onClick={() => setRunning((prev) => !prev)}
          className="min-h-[36px] inline-flex items-center gap-1.5 rounded-lg bg-white/[0.07] px-3 py-1.5 text-xs font-medium text-slate-100 hover:bg-white/[0.12] transition-colors whitespace-nowrap shrink-0 cursor-pointer"
        >
          {running ? (
            <>
              <Square className="w-3 h-3 fill-current" />
              Pause
            </>
          ) : (
            <>
              <Play className="w-3 h-3 fill-current" />
              Run
            </>
          )}
        </button>
      </div>

      <div className="mt-4 overflow-hidden rounded-xl bg-[#0B0D10] border border-white/[0.06]">
        <canvas
          ref={canvasRef}
          className="block h-[108px] w-full"
          aria-label="Frame pacing preview running at maximum display refresh rate"
        />
      </div>

      <div className="mt-3 flex flex-wrap items-center justify-between gap-3 text-xs text-slate-400">
        <div className="flex items-center gap-2 font-mono tabular-nums">
          <span className="text-slate-200">{running ? `${measuredFps} FPS` : 'Paused'}</span>
          <span aria-hidden="true">·</span>
          <span>{running ? `${frameTimeMs} ms frame` : '—'}</span>
        </div>
        <span className="font-mono tabular-nums text-slate-400">
          Always max Hz
        </span>
      </div>
    </div>
  );
}
