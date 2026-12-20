import { useEffect, useState } from 'react';
import { request } from '../../shared/api/client.js';
import { fixtureAlerts } from '../../fixtures/monitoring.js';
import { alertsPath, bannerAlerts } from './model.js';

const POLL_MS = 5000;

/** Polls the device's open alert episodes for the navigation count and the overview banner. */
export function useActiveAlerts(deviceId, demo, scenario) {
  const [active, setActive] = useState([]);
  const [error, setError] = useState(null);
  useEffect(() => {
    setActive([]);
    setError(null);
    if (!deviceId) {
      return undefined;
    }
    if (demo) {
      setActive(bannerAlerts(fixtureAlerts(scenario, 'ACTIVE').items));
      return undefined;
    }
    const controller = new AbortController();
    let timer;
    async function poll() {
      try {
        const page = await request(alertsPath(deviceId, { status: 'ACTIVE', limit: 20 }), {
          signal: controller.signal,
        });
        if (controller.signal.aborted) {
          return;
        }
        setActive(bannerAlerts(page.items));
        setError(null);
      } catch (e) {
        if (e.name !== 'AbortError') {
          setError(e);
        }
      } finally {
        if (!controller.signal.aborted) {
          timer = setTimeout(poll, POLL_MS);
        }
      }
    }
    poll();
    return () => {
      controller.abort();
      clearTimeout(timer);
    };
  }, [deviceId, demo, scenario]);
  return { active, error };
}
