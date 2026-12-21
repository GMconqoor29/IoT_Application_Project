import Badge from '../../shared/components/Badge.jsx';
import { number, time } from '../../shared/format.js';
import { formatThreshold, parameterLabel, parameterUnit } from './model.js';

/** Overview summary of open alert episodes; renders nothing when none are open. */
export default function AlertBanner({ active, zone, onOpen }) {
  if (!active.length) {
    return null;
  }
  const severe = active.some((a) => a.level === 'ALERT');
  return (
    <section
      className={severe ? 'notice alert-banner severe' : 'notice alert-banner'}
      aria-label="Active alerts"
      role="status"
    >
      <span aria-hidden="true">{severe ? '▲' : '△'}</span>
      <div>
        <strong>{active.length === 1 ? '1 active alert' : `${active.length} active alerts`}</strong>
        <ul>
          {active.map((a) => (
            <li key={a.id}>
              <Badge value={a.level} /> {parameterLabel(a.parameter)} since {time(a.openedAt, zone)}{' '}
              · now {number(a.lastValue)} {parameterUnit(a)}
              {a.thresholdValue != null && ` (limit ${formatThreshold(a)})`}, peak{' '}
              {number(a.peakValue)} {parameterUnit(a)}
              <small>{a.recommendation}</small>
            </li>
          ))}
        </ul>
      </div>
      <button className="text-button" onClick={onOpen}>
        View alerts <span>→</span>
      </button>
    </section>
  );
}
