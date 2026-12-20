import { useState } from "react";
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { api, ApiError } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import {
  Button,
  Card,
  Empty,
  Field,
  Notice,
  PageHeader,
  Status,
} from "../../shared/ui";
import {
  allEntities,
  bytes,
  date,
  initialPeriod,
  isoDate,
  listPage,
  LoadState,
  Metric,
  num,
  percent,
  periodError,
  prefix,
  SelectEntity,
  textOf,
  useLoad,
  type Entity,
} from "./common";

interface Point {
  timestamp: string;
  powerW: number | null;
  energyKwh: number | null;
}
interface Summary {
  dataCenterName: string;
  averagePowerW: number | null;
  energyKwh: number | null;
  pue: number | null;
  pueTarget: number | null;
  pueAvailable: boolean;
  serverCount: number;
}
interface ServerTop {
  serverId: string;
  serverName: string;
  energyKwh: number | null;
  avgPowerW: number | null;
  measurementCount: number;
}
interface StatusSummary {
  statuses: { status: string; count: number }[];
}
interface Metrics {
  id: string;
  periodStart: string;
  periodEnd: string;
  totalBytes: number | null;
  reclaimableBytes: number | null;
  estimatedStorageEnergyKwh: number | null;
  estimatedStorageCost: number | null;
  currency: string | null;
  duplicateRate: number | null;
  staleRate: number | null;
  qualityScore: number | null;
  ecologyIndex: number | null;
  categoryDuplicateBytes: Record<string, number | null> | null;
}
interface Index {
  integralIndex: number | null;
  volumeScore: number | null;
  redundancyScore: number | null;
  freshnessScore: number | null;
  qualityScore: number | null;
}
interface Recommendation {
  id: string;
  title: string;
  description: string;
  estimatedFreeBytes: number | null;
  estimatedCostReduction: number | null;
  estimatedEnergyKwhReduction: number | null;
  priority: string;
  status: string;
}
const tick = (value: string) =>
  new Date(value).toLocaleString("ru-RU", {
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });

function PowerChart({ points }: { points: Point[] }) {
  if (!points.length)
    return <Empty message="За указанный период измерений нет" />;
  return (
    <div className="mon-chart">
      <ResponsiveContainer width="100%" height="100%">
        <AreaChart
          data={points}
          margin={{ left: 0, right: 12, top: 8, bottom: 8 }}
        >
          <defs>
            <linearGradient id="monitoring-power" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="#247c59" stopOpacity={0.28} />
              <stop offset="100%" stopColor="#247c59" stopOpacity={0.03} />
            </linearGradient>
          </defs>
          <CartesianGrid stroke="#e9eeeb" vertical={false} />
          <XAxis
            dataKey="timestamp"
            tickFormatter={tick}
            minTickGap={45}
            tick={{ fontSize: 11 }}
          />
          <YAxis tick={{ fontSize: 11 }} unit=" Вт" />
          <Tooltip labelFormatter={(value) => date(value)} />
          <Area
            type="monotone"
            dataKey="powerW"
            name="Мощность, Вт"
            stroke="#247c59"
            strokeWidth={2}
            fill="url(#monitoring-power)"
            connectNulls={false}
          />
        </AreaChart>
      </ResponsiveContainer>
    </div>
  );
}
function EnergyChart({
  points,
  monthly,
}: {
  points: Point[];
  monthly: boolean;
}) {
  const groups = new Map<string, number | null>();
  for (const point of points) {
    const bucket = point.timestamp.slice(0, monthly ? 7 : 10);
    const previous = groups.get(bucket);
    groups.set(
      bucket,
      point.energyKwh === null || point.energyKwh === undefined
        ? (previous ?? null)
        : (previous ?? 0) + Number(point.energyKwh),
    );
  }
  const data = [...groups].map(([period, energyKwh]) => ({
    period,
    energyKwh,
  }));
  return !data.length ? (
    <Empty message="За указанный период измерений нет" />
  ) : (
    <div className="mon-chart">
      <ResponsiveContainer width="100%" height="100%">
        <BarChart data={data} margin={{ right: 12, top: 8 }}>
          <CartesianGrid stroke="#e9eeeb" vertical={false} />
          <XAxis dataKey="period" tick={{ fontSize: 11 }} minTickGap={32} />
          <YAxis unit=" кВт·ч" tick={{ fontSize: 11 }} />
          <Tooltip />
          <Bar
            dataKey="energyKwh"
            name="Энергия, кВт·ч"
            fill="#60a181"
            radius={[4, 4, 0, 0]}
          />
        </BarChart>
      </ResponsiveContainer>
    </div>
  );
}
async function snapshot<T>(
  path: string,
  signal: AbortSignal,
): Promise<T | null> {
  try {
    return await api<T>(prefix + path, { signal });
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}
function MissingSnapshot() {
  return (
    <Empty message="Снимок ещё не рассчитан. Выполните пересчёт в разделе «Экология»." />
  );
}
function EcologyOverview() {
  const metrics = useLoad(
    (signal) => snapshot<Metrics>("/ecology/metrics/current", signal),
    "metrics",
  );
  const index = useLoad(
    (signal) => snapshot<Index>("/ecology/index/current", signal),
    "index",
  );
  const snapshotId = metrics.data?.id;
  const recs = useLoad(
    (signal) =>
      listPage<Recommendation>(
        "/ecology/recommendations",
        { snapshotId, page: 0, size: 5 },
        signal,
      ),
    snapshotId ?? "",
    Boolean(snapshotId),
  );
  const categoryEntries = Object.entries(
    metrics.data?.categoryDuplicateBytes ?? {},
  );
  const categories = categoryEntries
    .filter((entry): entry is [string, number] => entry[1] !== null)
    .sort((a, b) => b[1] - a[1])
    .slice(0, 8)
    .map(([category, size]) => ({ category, size: size / 1e9 }));
  return (
    <section className="mon-section">
      <div className="mon-section-title">
        <h2>Экология хранения</h2>
        <a className="mon-link" href="/ecology">
          Метрики и пересчёт →
        </a>
      </div>
      <LoadState
        state={metrics}
        empty="Снимок ещё не рассчитан. Выполните пересчёт."
      >
        {(data) => (
          <>
            <p className="mon-small">
              Период снимка: {date(data.periodStart)} — {date(data.periodEnd)}
            </p>
            <div className="mon-metrics">
              <Metric label="Объём данных" value={bytes(data.totalBytes)} />
              <Metric
                label="Можно высвободить"
                value={bytes(data.reclaimableBytes)}
              />
              <Metric
                label="Энергия хранения"
                value={num(data.estimatedStorageEnergyKwh, "кВт·ч")}
                note="Модельная оценка"
              />
              <Metric
                label="Стоимость хранения"
                value={num(data.estimatedStorageCost, data.currency ?? "")}
                note="Модельная оценка"
              />
              <Metric
                label="Доля дубликатов"
                value={percent(data.duplicateRate)}
              />
              <Metric
                label="Устаревшие данные"
                value={percent(data.staleRate)}
              />
              <Metric
                label="Качество данных"
                value={num(data.qualityScore, "/ 100")}
              />
            </div>
          </>
        )}
      </LoadState>
      {!metrics.loading && !metrics.error && metrics.data === null && (
        <a className="mon-link" href="/ecology">
          Открыть пересчёт →
        </a>
      )}
      <div className="mon-two">
        <Card title="Ecology Index">
          <LoadState state={index} empty="Индекс ещё не рассчитан">
            {(value) => (
              <>
                <div className="mon-metric-value">
                  {num(value.integralIndex, "/ 100")}
                </div>
                {value.integralIndex !== null && (
                  <div
                    className="mon-index-track"
                    role="meter"
                    aria-label="Ecology Index"
                    aria-valuemin={0}
                    aria-valuemax={100}
                    aria-valuenow={Number(value.integralIndex)}
                  >
                    <div
                      style={{
                        width: `${Math.min(100, Math.max(0, Number(value.integralIndex)))}%`,
                      }}
                    />
                  </div>
                )}
                <div className="mon-status-list">
                  {(
                    [
                      ["Объём", value.volumeScore],
                      ["Избыточность", value.redundancyScore],
                      ["Актуальность", value.freshnessScore],
                      ["Качество", value.qualityScore],
                    ] as const
                  ).map(([label, score]) => (
                    <div className="mon-status-item" key={label}>
                      <span className="mon-small">{label}</span>
                      <strong>{num(score)}</strong>
                    </div>
                  ))}
                </div>
              </>
            )}
          </LoadState>
        </Card>
        <Card title="Избыточность по категориям">
          {categoryEntries.some(([, size]) => size === null) && (
            <p className="mon-small">
              Для части категорий нет данных о размере.
            </p>
          )}
          {metrics.loading || metrics.error ? (
            <LoadState state={metrics}>{() => <MissingSnapshot />}</LoadState>
          ) : !categories.length ? (
            <Empty message="Нет данных о дубликатах по категориям" />
          ) : (
            <div className="mon-chart">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart
                  data={categories}
                  layout="vertical"
                  margin={{ right: 12 }}
                >
                  <CartesianGrid stroke="#e9eeeb" horizontal={false} />
                  <XAxis type="number" unit=" ГБ" tick={{ fontSize: 11 }} />
                  <YAxis
                    type="category"
                    dataKey="category"
                    width={108}
                    tick={{ fontSize: 11 }}
                  />
                  <Tooltip />
                  <Bar
                    dataKey="size"
                    name="Избыточный объём, ГБ"
                    fill="#518f75"
                    radius={[0, 4, 4, 0]}
                  />
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </Card>
      </div>
      <Card title="Рекомендации и ожидаемый эффект">
        {snapshotId ? (
          <LoadState state={recs}>
            {(page) =>
              page.items.length ? (
                <div className="mon-recommendations">
                  {page.items.map((item) => (
                    <article key={item.id} className="mon-recommendation">
                      <div>
                        <strong>{item.title}</strong>
                        <p>{item.description}</p>
                        <small>
                          {bytes(item.estimatedFreeBytes)} ·{" "}
                          {num(item.estimatedEnergyKwhReduction, "кВт·ч")} ·{" "}
                          {num(
                            item.estimatedCostReduction,
                            metrics.data?.currency ?? "",
                          )}
                        </small>
                      </div>
                      <Status value={item.status} />
                    </article>
                  ))}
                </div>
              ) : (
                <Empty message="Рекомендаций нет" />
              )
            }
          </LoadState>
        ) : (
          <MissingSnapshot />
        )}
        <a className="mon-link" href="/ecology/recommendations">
          Все рекомендации →
        </a>
      </Card>
    </section>
  );
}
function MonitoringOverview() {
  const centers = useLoad(
    (signal) => allEntities("/data-centers", signal),
    "centers",
  );
  const [selectedId, setSelectedId] = useState("");
  const centerId = selectedId || centers.data?.[0]?.id || "";
  const [form, setForm] = useState({
    ...initialPeriod(),
    interval: "HOUR",
    facilityEnergyKwh: "",
  });
  const [period, setPeriod] = useState(form);
  const [monthly, setMonthly] = useState(false);
  const [validation, setValidation] = useState("");
  const [revision, setRevision] = useState(0);
  const key = `${centerId}/${JSON.stringify(period)}/${revision}`;
  const route = `/dashboard/data-centers/${centerId}`;
  const query = { from: isoDate(period.from), to: isoDate(period.to) };
  const summary = useLoad(
    (signal) =>
      api<Summary>(prefix + route + "/summary", {
        query: {
          ...query,
          facilityEnergyKwh:
            period.facilityEnergyKwh === ""
              ? undefined
              : Number(period.facilityEnergyKwh),
        },
        signal,
      }),
    key,
    Boolean(centerId),
  );
  const power = useLoad(
    (signal) =>
      api<Point[]>(prefix + route + "/power-energy-series", {
        query: { ...query, interval: period.interval },
        signal,
      }),
    key,
    Boolean(centerId),
  );
  const energy = useLoad(
    (signal) =>
      api<Point[]>(prefix + route + "/power-energy-series", {
        query: { ...query, interval: "DAY" },
        signal,
      }),
    key,
    Boolean(centerId),
  );
  const status = useLoad(
    (signal) =>
      api<StatusSummary>(prefix + route + "/server-status", { signal }),
    `${centerId}/${revision}`,
    Boolean(centerId),
  );
  const top = useLoad(
    (signal) =>
      api<ServerTop[]>(prefix + route + "/top-servers", {
        query: { ...query, limit: 10 },
        signal,
      }),
    key,
    Boolean(centerId),
  );
  const apply = () => {
    const error = periodError(form.from, form.to, 366);
    if (error) {
      setValidation(error);
      return;
    }
    if (
      form.facilityEnergyKwh !== "" &&
      (!Number.isFinite(Number(form.facilityEnergyKwh)) ||
        Number(form.facilityEnergyKwh) < 0)
    ) {
      setValidation("Энергия ЦОД должна быть неотрицательной");
      return;
    }
    if (
      form.interval === "HOUR" &&
      Date.parse(form.to) - Date.parse(form.from) > 999 * 3600000
    ) {
      setValidation("Для периода более 41 суток выберите дневной интервал");
      return;
    }
    setValidation("");
    setPeriod({ ...form });
    setRevision((value) => value + 1);
  };
  return (
    <section className="mon-section">
      <div className="mon-section-title">
        <h2>Энергопотребление ЦОД</h2>
        <a className="mon-link" href="/measurements">
          Измерения →
        </a>
      </div>
      <LoadState state={centers}>
        {(items) =>
          items.length ? (
            <Card>
              <form
                className="mon-toolbar"
                onSubmit={(event) => {
                  event.preventDefault();
                  apply();
                }}
              >
                <Field label="ЦОД">
                  <SelectEntity
                    ariaLabel="ЦОД"
                    entities={items}
                    value={centerId}
                    onChange={setSelectedId}
                    required
                  />
                </Field>
                <Field label="С">
                  <input
                    type="datetime-local"
                    required
                    value={form.from}
                    onChange={(e) => setForm({ ...form, from: e.target.value })}
                  />
                </Field>
                <Field label="По">
                  <input
                    type="datetime-local"
                    required
                    value={form.to}
                    onChange={(e) => setForm({ ...form, to: e.target.value })}
                  />
                </Field>
                <Field label="Интервал мощности">
                  <select
                    value={form.interval}
                    onChange={(e) =>
                      setForm({ ...form, interval: e.target.value })
                    }
                  >
                    <option value="HOUR">Час</option>
                    <option value="DAY">День</option>
                  </select>
                </Field>
                <Field label="Энергия всего ЦОД, кВт·ч">
                  <input
                    type="number"
                    step="any"
                    min="0"
                    value={form.facilityEnergyKwh}
                    onChange={(e) =>
                      setForm({ ...form, facilityEnergyKwh: e.target.value })
                    }
                    placeholder="Необязательно"
                  />
                </Field>
                <Button type="submit">Обновить</Button>
              </form>
              {validation && <Notice kind="error">{validation}</Notice>}
              <small className="mon-small">
                Период: {date(query.from)} — {date(query.to)}
              </small>
            </Card>
          ) : (
            <Empty message="Создайте ЦОД в разделе инфраструктуры" />
          )
        }
      </LoadState>
      {centerId && (
        <>
          <LoadState state={summary}>
            {(data) => (
              <div className="mon-metrics">
                <Metric
                  label="Средняя IT-мощность"
                  value={num(data.averagePowerW, "Вт")}
                />
                <Metric
                  label="IT-энергия за период"
                  value={num(data.energyKwh, "кВт·ч")}
                />
                <Metric
                  label="PUE фактическое"
                  value={data.pueAvailable ? num(data.pue) : "Нет данных"}
                  note={`Целевое PUE: ${num(data.pueTarget)}`}
                />
                <Metric
                  label="Мощность ЦОД (оценка)"
                  value={
                    data.pueAvailable &&
                    data.averagePowerW != null &&
                    data.pue != null
                      ? num(Number(data.averagePowerW) * Number(data.pue), "Вт")
                      : "Нет данных"
                  }
                  note="IT-мощность × PUE"
                />
                <Metric label="Серверов всего" value={num(data.serverCount)} />
              </div>
            )}
          </LoadState>
          <div className="mon-two">
            <Card title="Мощность во времени">
              <LoadState state={power}>
                {(points) => <PowerChart points={points} />}
              </LoadState>
            </Card>
            <Card title="Энергия по периодам">
              <div className="mon-view-switch">
                <Button
                  variant={!monthly ? "primary" : "secondary"}
                  onClick={() => setMonthly(false)}
                >
                  По дням (UTC)
                </Button>
                <Button
                  variant={monthly ? "primary" : "secondary"}
                  onClick={() => setMonthly(true)}
                >
                  По месяцам (UTC)
                </Button>
              </div>
              <LoadState state={energy}>
                {(points) => <EnergyChart points={points} monthly={monthly} />}
              </LoadState>
            </Card>
          </div>
          <div className="mon-two">
            <Card title="Состояние серверов">
              <LoadState state={status}>
                {(value) => (
                  <div className="mon-status-list">
                    {value.statuses.map((item) => (
                      <div className="mon-status-item" key={item.status}>
                        <Status value={item.status} />
                        <strong>{num(item.count)}</strong>
                      </div>
                    ))}
                  </div>
                )}
              </LoadState>
            </Card>
            <Card title="Топ серверов по энергии">
              <LoadState state={top}>
                {(items) =>
                  !items.length ? (
                    <Empty message="Измерений за этот период нет" />
                  ) : (
                    <div className="table-wrap">
                      <table>
                        <thead>
                          <tr>
                            <th>Сервер</th>
                            <th>Энергия, кВт·ч</th>
                            <th>Ср. мощность, Вт</th>
                          </tr>
                        </thead>
                        <tbody>
                          {items.map((item) => (
                            <tr key={item.serverId}>
                              <td>{textOf(item.serverName)}</td>
                              <td>{num(item.energyKwh)}</td>
                              <td>{num(item.avgPowerW)}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )
                }
              </LoadState>
            </Card>
          </div>
        </>
      )}
    </section>
  );
}
export function Dashboard() {
  const { hasRole } = useAuth();
  return (
    <>
      <PageHeader
        title="Обзор системы"
        description="Энергопотребление инфраструктуры и показатели эффективности хранения данных"
      />
      {hasRole("ADMIN", "STORAGE_ADMIN", "AUDITOR") && <MonitoringOverview />}
      <EcologyOverview />
    </>
  );
}
