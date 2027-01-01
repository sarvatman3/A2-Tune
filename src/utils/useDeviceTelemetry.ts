import { useEffect, useState } from 'react';

interface BatteryManagerLike extends EventTarget {
  level: number;
  charging: boolean;
}

interface NavigatorWithBattery extends Navigator {
  getBattery?: () => Promise<BatteryManagerLike>;
}

export interface DeviceTelemetry {
  timeLabel: string;
  batteryPercent: number | null;
  batteryCharging: boolean;
}

function formatCurrentTime(): string {
  return new Date().toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
  });
}

export function useDeviceTelemetry(): DeviceTelemetry {
  const [timeLabel, setTimeLabel] = useState<string>(() => formatCurrentTime());
  const [batteryPercent, setBatteryPercent] = useState<number | null>(null);
  const [batteryCharging, setBatteryCharging] = useState<boolean>(false);

  useEffect(() => {
    const updateClock = () => setTimeLabel(formatCurrentTime());
    updateClock();
    const timer = window.setInterval(updateClock, 10000);

    let batteryObj: BatteryManagerLike | null = null;
    let active = true;

    const handleBatteryChange = () => {
      if (!active || !batteryObj) return;
      setBatteryPercent(Math.round(batteryObj.level * 100));
      setBatteryCharging(Boolean(batteryObj.charging));
    };

    const nav = navigator as NavigatorWithBattery;
    if (typeof nav.getBattery === 'function') {
      nav
        .getBattery()
        .then((bat) => {
          if (!active) return;
          batteryObj = bat;
          handleBatteryChange();
          bat.addEventListener('levelchange', handleBatteryChange);
          bat.addEventListener('chargingchange', handleBatteryChange);
        })
        .catch(() => {
          // Battery API unavailable or blocked by browser privacy policy
        });
    }

    return () => {
      active = false;
      window.clearInterval(timer);
      if (batteryObj) {
        batteryObj.removeEventListener('levelchange', handleBatteryChange);
        batteryObj.removeEventListener('chargingchange', handleBatteryChange);
      }
    };
  }, []);

  return { timeLabel, batteryPercent, batteryCharging };
}
