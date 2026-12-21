import { useEffect, useRef, useState } from 'react';
import Badge from '../../shared/components/Badge.jsx';
import ErrorBox from '../../shared/components/ErrorBox.jsx';
import { label, number, time } from '../../shared/format.js';
import { request } from '../../shared/api/client.js';
import { fixtureAlerts } from '../../fixtures/monitoring.js';
import {
  alertDuration,
  alertsPath,
  appendPage,
  formatDuration,
  formatThreshold,
  parameterLabel,
  parameterUnit,
  statusFilters,
} from './model.js';

const REFRESH_MS = 10000;

export default function Alerts({ deviceId, demo, scenario, zone }) {
  const [status, setStatus] = useState('ALL');
  const [items, setItems] = useState([]);
  const [cursor, setCursor] = useState(null);
  // Once older pages are shown, refreshing the first page would drop them, so it stops.
  const extraPages = useRef(false);
  const moreRequest = useRef(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState(null);
  const [retry, setRetry] = useState(0);
  const [now, setNow] = useState(Date.now());

  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    let timer;
    extraPages.current = false;
    setLoadingMore(false);
    setItems([]);
    setCursor(null);
    setLoading(true);
    setError(null);
    async function load() {
      try {
        const page = demo
          ? fixtureAlerts(scenario, status)
          : await request(alertsPath(deviceId, { status }), { signal: controller.signal });
        if (controller.signal.aborted || extraPages.current) {
          return;
        }
        setItems(page.items);
        setCursor(page.nextCursor);
        setError(null);
      } catch (e) {
        if (e.name !== 'AbortError') {
          setError(e);
        }
      } finally {
        if (!controller.signal.aborted) {
          setLoading(false);
          if (!demo && !extraPages.current) {
            timer = setTimeout(load, REFRESH_MS);
          }
        }
      }
    }
    load();
    return () => {
      controller.abort();
      moreRequest.current?.abort();
      clearTimeout(timer);
    };
  }, [deviceId, demo, scenario, status, retry]);

  async function loadMore() {
    if (!cursor || demo) {
      return;
    }
    const controller = new AbortController();
    moreRequest.current = controller;
    setLoadingMore(true);
    extraPages.current = true;
    try {
      const page = await request(alertsPath(deviceId, { status, cursor }), {
        signal: controller.signal,
      });
      setItems((current) => appendPage(current, page));
      setCursor(page.nextCursor);
    } catch (e) {
      if (e.name !== 'AbortError') {
        setError(e);
      }
    } finally {
      if (!controller.signal.aborted) {
        setLoadingMore(false);
      }
    }
  }

  const activeCount = items.filter((a) => a.status === 'ACTIVE').length;

  return (
    <section className="panel alerts-panel" aria-labelledby="alerts-title">
      <div className="panel-title">
        <div>
          <h2 id="alerts-title">Alert history</h2>
          <p>Episodes open at a warning or alert bound and close only after recovery · {zone}</p>
        </div>
        <div className="segmented" aria-label="Alert status filter">
          {statusFilters.map((s) => (
            <button
              key={s}
              className={status === s ? 'selected' : ''}
              aria-pressed={status === s}
              onClick={() => setStatus(s)}
            >
              {label(s)}
            </button>
          ))}
        </div>
      </div>
      <ErrorBox error={error} onRetry={() => setRetry((r) => r + 1)} />
      {loading && !items.length && (
        <div className="loading" role="status">
          Loading alerts…
        </div>
      )}
      {!loading && !items.length && !error && (
        <div className="empty">
          <h3>No alerts</h3>
          <p>
            {status === 'ACTIVE'
              ? 'No parameter is currently outside its configured bounds.'
              : 'No alert episodes have been recorded for this device yet.'}
          </p>
        </div>
      )}
      {items.length > 0 && (
        <>
          <p className="range-caption" role="status">
            {items.length} episodes shown · {activeCount} active
          </p>
          <div className="table-scroll alerts-table">
            <table>
              <caption>Alert episodes for {deviceId}, newest first</caption>
              <thead>
                <tr>
                  <th scope="col">Opened</th>
                  <th scope="col">Parameter</th>
                  <th scope="col">Level</th>
                  <th scope="col">Status</th>
                  <th scope="col">Threshold</th>
                  <th scope="col">Opened at value</th>
                  <th scope="col">Peak</th>
                  <th scope="col">Latest</th>
                  <th scope="col">Duration</th>
                  <th scope="col">Closed</th>
                  <th scope="col">Notified</th>
                </tr>
              </thead>
              <tbody>
                {items.map((a) => (
                  <tr key={a.id}>
                    <td>{time(a.openedAt, zone)}</td>
                    <td>{parameterLabel(a.parameter)}</td>
                    <td>
                      <Badge value={a.level} />
                    </td>
                    <td>
                      <Badge value={a.status} />
                      {a.resolution && (
                        <small className="alert-resolution">{label(a.resolution)}</small>
                      )}
                    </td>
                    <td>{formatThreshold(a)}</td>
                    <td>
                      {number(a.openedValue)} {parameterUnit(a)}
                    </td>
                    <td>
                      {number(a.peakValue)} {parameterUnit(a)}
                    </td>
                    <td>
                      {number(a.lastValue)} {parameterUnit(a)}
                    </td>
                    <td>{formatDuration(alertDuration(a, now))}</td>
                    <td>{time(a.resolvedAt, zone)}</td>
                    <td>{time(a.notifiedAt, zone)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {cursor && !demo && (
            <button className="text-button load-more" onClick={loadMore} disabled={loadingMore}>
              {loadingMore ? 'Loading…' : 'Load older alerts'} <span>↓</span>
            </button>
          )}
        </>
      )}
    </section>
  );
}
