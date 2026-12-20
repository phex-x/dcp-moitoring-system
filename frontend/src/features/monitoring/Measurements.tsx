import { useState } from "react";
import { Dialog, DialogContent, DialogTitle } from "@mui/material";
import {
  CartesianGrid,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from "recharts";
import { api } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import {
  Button,
  Card,
  Empty,
  Field,
  Notice,
  PageHeader,
  Pagination,
  Status,
} from "../../shared/ui";
import {
  ActionNotice,
  allEntities,
  date,
  initialPeriod,
  isoDate,
  labelOf,
  listPage,
  LoadState,
  localDate,
  Metric,
  num,
  periodError,
  prefix,
  qualityStatuses,
  SelectEntity,
  textOf,
  useLoad,
  useMutation,
  type Entity,
  type Query,
} from "./common";

interface Measurement extends Entity {
  serverId: string;
  sourceId: string;
  measuredAt: string;
  powerW: number;
  energyIntervalKwh: number | null;
  cpuLoadPct: number | null;
  memoryUsagePct: number | null;
  temperatureC: number | null;
  qualityStatus: string;
  checksum: string | null;
}
interface Series {
  measurementId: string;
  serverId: string;
  sourceId: string;
  measuredAt: string;
  powerW: number | null;
  energyIntervalKwh: number | null;
}
interface Aggregate {
  count: number;
  minPowerW: number | null;
  maxPowerW: number | null;
  averagePowerW: number | null;
  totalEnergyKwh: number | null;
}
interface MeasurementInput {
  serverId: string;
  sourceId: string;
  measuredAt: string;
  powerW: number;
  qualityStatus: string;
  energyIntervalKwh?: number;
  cpuLoadPct?: number;
  memoryUsagePct?: number;
  temperatureC?: number;
  checksum?: string;
}
const uuidPattern =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const numericFields = [
  { key: "powerW", label: "Мощность, Вт", min: 0, required: true },
  { key: "energyIntervalKwh", label: "Энергия за интервал, кВт·ч", min: 0 },
  { key: "cpuLoadPct", label: "Загрузка CPU, %", min: 0, max: 100 },
  { key: "memoryUsagePct", label: "Использование RAM, %", min: 0, max: 100 },
  { key: "temperatureC", label: "Температура, °C", min: -50, max: 150 },
] as const;
function validateInput(
  raw: Record<string, unknown>,
  fromJSON = false,
): MeasurementInput {
  const allowed = [
    "serverId",
    "sourceId",
    "measuredAt",
    "qualityStatus",
    "checksum",
    ...numericFields.map((field) => field.key),
  ];
  if (Object.keys(raw).some((key) => !allowed.includes(key)))
    throw new Error("В записи присутствуют неподдерживаемые поля");
  const { serverId, sourceId, qualityStatus } = raw;
  if (
    typeof serverId !== "string" ||
    typeof sourceId !== "string" ||
    !uuidPattern.test(serverId) ||
    !uuidPattern.test(sourceId)
  )
    throw new Error("Укажите корректные UUID сервера и источника");
  if (
    typeof raw.measuredAt !== "string" ||
    (fromJSON &&
      !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$/i.test(
        raw.measuredAt,
      )) ||
    !Number.isFinite(Date.parse(raw.measuredAt)) ||
    Date.parse(raw.measuredAt) > Date.now()
  )
    throw new Error("Укажите корректное время измерения, не в будущем");
  if (
    typeof qualityStatus !== "string" ||
    !qualityStatuses.includes(qualityStatus)
  )
    throw new Error("Некорректный статус качества");
  const values: Record<string, number> = {};
  for (const field of numericFields) {
    const value = raw[field.key];
    if (value === "" || value === null || value === undefined) {
      if ("required" in field && field.required)
        throw new Error(`Укажите «${field.label}»`);
      continue;
    }
    if (
      (fromJSON && typeof value !== "number") ||
      (!fromJSON && typeof value !== "string" && typeof value !== "number")
    )
      throw new Error(`Некорректное поле «${field.label}»`);
    const parsed = Number(value);
    if (
      !Number.isFinite(parsed) ||
      parsed < field.min ||
      ("max" in field && parsed > field.max)
    )
      throw new Error(`Некорректное поле «${field.label}»`);
    values[field.key] = parsed;
  }
  if (
    raw.checksum &&
    (typeof raw.checksum !== "string" || !/^[a-f0-9]{64}$/i.test(raw.checksum))
  )
    throw new Error(
      "Контрольная сумма должна содержать 64 шестнадцатеричных символа",
    );
  return {
    serverId,
    sourceId,
    measuredAt: fromJSON ? raw.measuredAt : isoDate(raw.measuredAt),
    qualityStatus,
    ...values,
    powerW: values.powerW,
    ...(raw.checksum ? { checksum: String(raw.checksum) } : {}),
  };
}
function ImportDialog({
  bulk,
  refs,
  close,
  saved,
}: {
  bulk: boolean;
  refs: { servers: Entity[]; sources: Entity[] };
  close: () => void;
  saved: () => void;
}) {
  const [values, setValues] = useState<Record<string, string>>({
    serverId: "",
    sourceId: "",
    measuredAt: localDate(new Date()),
    qualityStatus: "VALID",
    powerW: "",
    energyIntervalKwh: "",
    cpuLoadPct: "",
    memoryUsagePct: "",
    temperatureC: "",
    checksum: "",
  });
  const [jsonText, setJsonText] = useState("[]");
  const [result, setResult] = useState("");
  const [pendingKey, setPendingKey] = useState<{
    body: string;
    key: string;
  } | null>(null);
  const mutation = useMutation();
  const set = (key: string, value: string) =>
    setValues((prev) => ({ ...prev, [key]: value }));
  async function submit() {
    setResult("");
    await mutation.run(async () => {
      let body: MeasurementInput | { measurements: MeasurementInput[] };
      if (bulk) {
        let parsed: unknown;
        try {
          parsed = JSON.parse(jsonText);
        } catch {
          throw new Error("Некорректный JSON");
        }
        if (!Array.isArray(parsed) || !parsed.length || parsed.length > 1000)
          throw new Error("Укажите массив из 1–1000 измерений");
        body = {
          measurements: parsed.map((item, index) => {
            try {
              if (!item || typeof item !== "object" || Array.isArray(item))
                throw new Error("Ожидается объект");
              return validateInput(item as Record<string, unknown>, true);
            } catch (error) {
              throw new Error(
                `Запись ${index + 1}: ${error instanceof Error ? error.message : "Некорректные данные"}`,
              );
            }
          }),
        };
      } else body = validateInput(values);
      const serialized = JSON.stringify(body);
      const key =
        pendingKey?.body === serialized ? pendingKey.key : crypto.randomUUID();
      setPendingKey({ body: serialized, key });
      const response = await api<
        Measurement | { receivedCount: number; savedCount: number }
      >(prefix + "/measurements" + (bulk ? "/bulk" : ""), {
        method: "POST",
        body,
        headers: { "Idempotency-Key": key },
      });
      setResult(
        "savedCount" in response
          ? `Получено: ${response.receivedCount}, сохранено: ${response.savedCount}`
          : "Измерение сохранено",
      );
      setPendingKey(null);
      saved();
    });
  }
  return (
    <Dialog
      open
      onClose={mutation.pending ? undefined : close}
      maxWidth="sm"
      fullWidth
    >
      <DialogTitle>
        {bulk ? "Пакетный импорт" : "Добавить измерение"}
      </DialogTitle>
      <DialogContent>
        <form
          className="mon-modal-body"
          onSubmit={(event) => {
            event.preventDefault();
            void submit();
          }}
        >
          <ActionNotice mutation={mutation} />
          {result && <Notice kind="success">{result}</Notice>}
          {bulk ? (
            <>
              <p className="mon-small">
                JSON-массив до 1000 записей. Каждая запись содержит serverId,
                sourceId, measuredAt, powerW, qualityStatus. Дополнительные
                поля: energyIntervalKwh, cpuLoadPct, memoryUsagePct,
                temperatureC, checksum.
              </p>
              <Field label="JSON измерений">
                <textarea
                  rows={12}
                  value={jsonText}
                  onChange={(event) => setJsonText(event.target.value)}
                  spellCheck={false}
                  required
                  style={{ width: "100%", fontFamily: "monospace" }}
                />
              </Field>
              <Button
                variant="secondary"
                type="button"
                onClick={() =>
                  setJsonText(
                    JSON.stringify(
                      [
                        {
                          serverId: refs.servers[0]?.id ?? "",
                          sourceId: refs.sources[0]?.id ?? "",
                          measuredAt: new Date().toISOString(),
                          powerW: 250,
                          qualityStatus: "VALID",
                          energyIntervalKwh: 0.25,
                        },
                      ],
                      null,
                      2,
                    ),
                  )
                }
              >
                Подставить пример
              </Button>
            </>
          ) : (
            <div className="form-grid">
              <Field label="Сервер *">
                <SelectEntity
                  entities={refs.servers}
                  value={values.serverId}
                  onChange={(value) => set("serverId", value)}
                  required
                />
              </Field>
              <Field label="Источник *">
                <SelectEntity
                  entities={refs.sources}
                  value={values.sourceId}
                  onChange={(value) => set("sourceId", value)}
                  required
                />
              </Field>
              <Field label="Время измерения *">
                <input
                  type="datetime-local"
                  max={localDate(new Date())}
                  required
                  value={values.measuredAt}
                  onChange={(e) => set("measuredAt", e.target.value)}
                />
              </Field>
              <Field label="Качество *">
                <select
                  required
                  value={values.qualityStatus}
                  onChange={(e) => set("qualityStatus", e.target.value)}
                >
                  {qualityStatuses.map((status) => (
                    <option key={status} value={status}>
                      {labelOf(status)}
                    </option>
                  ))}
                </select>
              </Field>
              {numericFields.map((field) => (
                <Field
                  label={field.label + ("required" in field ? " *" : "")}
                  key={field.key}
                >
                  <input
                    type="number"
                    step="any"
                    min={field.min}
                    max={"max" in field ? field.max : undefined}
                    required={"required" in field && field.required}
                    value={values[field.key]}
                    onChange={(e) => set(field.key, e.target.value)}
                  />
                </Field>
              ))}
              <Field label="Контрольная сумма SHA-256">
                <input
                  maxLength={64}
                  pattern="[a-fA-F0-9]{64}"
                  value={values.checksum}
                  onChange={(e) => set("checksum", e.target.value)}
                />
              </Field>
            </div>
          )}
          <div className="mon-form-actions">
            <Button
              variant="secondary"
              type="button"
              disabled={mutation.pending}
              onClick={close}
            >
              Закрыть
            </Button>
            <Button type="submit" disabled={mutation.pending}>
              {mutation.pending ? "Импорт…" : "Импортировать"}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
function MeasurementDetail({ id, close }: { id: string; close: () => void }) {
  const detail = useLoad(
    (signal) => api<Measurement>(prefix + `/measurements/${id}`, { signal }),
    id,
  );
  return (
    <Dialog open onClose={close} maxWidth="sm" fullWidth>
      <DialogTitle>Измерение</DialogTitle>
      <DialogContent>
        <LoadState state={detail}>
          {(item) => (
            <dl className="mon-detail">
              <dt>UUID</dt>
              <dd>{id}</dd>
              <dt>Сервер</dt>
              <dd>{item.serverId}</dd>
              <dt>Источник</dt>
              <dd>{item.sourceId}</dd>
              <dt>Время</dt>
              <dd>{date(item.measuredAt)}</dd>
              <dt>Мощность</dt>
              <dd>{num(item.powerW, "Вт")}</dd>
              <dt>Энергия</dt>
              <dd>{num(item.energyIntervalKwh, "кВт·ч")}</dd>
              <dt>CPU</dt>
              <dd>{num(item.cpuLoadPct, "%")}</dd>
              <dt>RAM</dt>
              <dd>{num(item.memoryUsagePct, "%")}</dd>
              <dt>Температура</dt>
              <dd>{num(item.temperatureC, "°C")}</dd>
              <dt>Качество</dt>
              <dd>
                <Status value={item.qualityStatus} />
              </dd>
              <dt>Checksum</dt>
              <dd>{textOf(item.checksum)}</dd>
            </dl>
          )}
        </LoadState>
        <div className="mon-form-actions">
          <Button variant="secondary" onClick={close}>
            Закрыть
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}
function SeriesChart({
  points,
  keyName,
  label,
  unit,
}: {
  points: Series[];
  keyName: "powerW" | "energyIntervalKwh";
  label: string;
  unit: string;
}) {
  const seriesKey = (point: Series) => `${point.serverId}/${point.sourceId}`;
  const grouped = [...new Set(points.map(seriesKey))];
  const chartData = [...points]
    .sort((a, b) => a.measuredAt.localeCompare(b.measuredAt))
    .map((point) => ({
      time: point.measuredAt,
      [seriesKey(point)]: point[keyName],
    }));
  const colors = [
    "#247c59",
    "#376797",
    "#d28a3a",
    "#7f6aaf",
    "#538f8d",
    "#a45568",
  ];
  return !points.length ? (
    <Empty message="Нет измерений для графика" />
  ) : (
    <>
      <div className="mon-chart">
        <ResponsiveContainer width="100%" height="100%">
          <LineChart data={chartData} margin={{ right: 12, top: 8 }}>
            <CartesianGrid stroke="#e9eeeb" vertical={false} />
            <XAxis
              dataKey="time"
              tickFormatter={(value) =>
                new Date(value).toLocaleTimeString("ru-RU", {
                  hour: "2-digit",
                  minute: "2-digit",
                })
              }
              minTickGap={45}
              tick={{ fontSize: 11 }}
            />
            <YAxis unit={unit} tick={{ fontSize: 11 }} />
            <Tooltip labelFormatter={(value) => date(value)} />
            {grouped.map((id, index) => (
              <Line
                key={id}
                type="linear"
                dataKey={id}
                name={`${label} · ${id
                  .split("/")
                  .map((part) => part.slice(0, 8))
                  .join("/")}`}
                stroke={colors[index % colors.length]}
                dot={{ r: 2 }}
                connectNulls
              />
            ))}
          </LineChart>
        </ResponsiveContainer>
      </div>
      <p className="mon-small">
        До 100 измерений на странице графика; линии разделены по серверам и
        источникам.
      </p>
    </>
  );
}
export function Measurements() {
  const { hasRole } = useAuth();
  const canWrite = hasRole("ADMIN", "STORAGE_ADMIN");
  const canRefs = hasRole("ADMIN", "STORAGE_ADMIN", "AUDITOR");
  const initial = {
    ...initialPeriod(),
    dataCenterId: "",
    rackId: "",
    serverId: new URLSearchParams(location.search).get("serverId") ?? "",
    sourceId: "",
    minPower: "",
    maxPower: "",
    qualityStatus: "",
  };
  const [filters, setFilters] = useState(initial);
  const [applied, setApplied] = useState(initial);
  const [page, setPage] = useState(0);
  const [seriesPage, setSeriesPage] = useState(0);
  const [sort, setSort] = useState("measuredAt,desc");
  const [error, setError] = useState("");
  const [revision, setRevision] = useState(0);
  const [mode, setMode] = useState<"single" | "bulk" | null>(null);
  const [detail, setDetail] = useState("");
  const references = useLoad(
    async (signal) => {
      const [centers, racks, servers, sources] = await Promise.all(
        ["data-centers", "racks", "servers", "sources"].map((name) =>
          allEntities(`/${name}`, signal),
        ),
      );
      return { centers, racks, servers, sources };
    },
    "refs",
    canRefs,
  );
  const refs = references.data ?? {
    centers: [],
    racks: [],
    servers: [],
    sources: [],
  };
  const query: Query = {
    from: isoDate(applied.from),
    to: isoDate(applied.to),
    dataCenterId: applied.dataCenterId || undefined,
    rackId: applied.rackId || undefined,
    serverId: applied.serverId || undefined,
    sourceId: applied.sourceId || undefined,
    minPower: applied.minPower ? Number(applied.minPower) : undefined,
    maxPower: applied.maxPower ? Number(applied.maxPower) : undefined,
    qualityStatus: applied.qualityStatus || undefined,
  };
  const key = `${JSON.stringify(query)}/${revision}`;
  const measurements = useLoad(
    (signal) =>
      listPage<Measurement>(
        "/measurements",
        { ...query, page, size: 20, sort },
        signal,
      ),
    `${key}/${page}/${sort}`,
  );
  const aggregates = useLoad(
    (signal) =>
      api<Aggregate>(prefix + "/measurements/aggregate", { query, signal }),
    key,
  );
  const series = useLoad(
    (signal) =>
      listPage<Series>(
        "/measurements/series",
        { ...query, page: seriesPage, size: 100, sort: "measuredAt,asc" },
        signal,
      ),
    `${key}/${seriesPage}`,
  );
  const set = (field: keyof typeof initial, value: string) =>
    setFilters((prev) => ({
      ...prev,
      [field]: value,
      ...(field === "dataCenterId"
        ? { rackId: "", serverId: "", sourceId: "" }
        : field === "rackId"
          ? { serverId: "" }
          : {}),
    }));
  function apply() {
    const period = periodError(filters.from, filters.to);
    if (period) {
      setError(period);
      return;
    }
    if (
      [
        filters.dataCenterId,
        filters.rackId,
        filters.serverId,
        filters.sourceId,
      ].some((value) => value && !uuidPattern.test(value))
    ) {
      setError("Проверьте UUID фильтров");
      return;
    }
    if (
      [filters.minPower, filters.maxPower].some(
        (value) =>
          value && (!Number.isFinite(Number(value)) || Number(value) < 0),
      ) ||
      (filters.minPower &&
        filters.maxPower &&
        Number(filters.minPower) > Number(filters.maxPower))
    ) {
      setError("Проверьте диапазон мощности");
      return;
    }
    setError("");
    setPage(0);
    setSeriesPage(0);
    setApplied({ ...filters });
    setRevision((value) => value + 1);
  }
  const filterRacks = refs.racks.filter(
    (rack) =>
      !filters.dataCenterId || rack.dataCenterId === filters.dataCenterId,
  );
  const rackIds = new Set(filterRacks.map((rack) => rack.id));
  const filterServers = refs.servers.filter(
    (server) =>
      (!filters.rackId || server.rackId === filters.rackId) &&
      (!filters.dataCenterId || rackIds.has(String(server.rackId))),
  );
  const filterSources = refs.sources.filter(
    (source) =>
      !filters.dataCenterId || source.dataCenterId === filters.dataCenterId,
  );
  const label = (id: string, list: Entity[]) => {
    const entity = list.find((item) => item.id === id);
    return entity ? String(entity.name ?? entity.hostname ?? id) : id;
  };
  function relation(
    field: "dataCenterId" | "rackId" | "serverId" | "sourceId",
    list: Entity[],
    name: string,
  ) {
    return (
      <Field label={name}>
        {canRefs && !references.error ? (
          <SelectEntity
            entities={list}
            value={filters[field]}
            onChange={(value) => set(field, value)}
          />
        ) : (
          <input
            value={filters[field]}
            onChange={(event) => set(field, event.target.value)}
            placeholder="UUID"
          />
        )}
      </Field>
    );
  }
  return (
    <>
      <PageHeader
        title="Измерения"
        description="Телеметрия серверов, временные ряды и агрегаты"
        actions={
          canWrite ? (
            <>
              <Button
                variant="secondary"
                disabled={references.loading || references.error != null}
                onClick={() => setMode("bulk")}
              >
                Импорт JSON
              </Button>
              <Button
                disabled={references.loading || references.error != null}
                onClick={() => setMode("single")}
              >
                Добавить измерение
              </Button>
            </>
          ) : undefined
        }
      />
      <Card>
        {references.error != null && (
          <Notice kind="error">
            Справочники недоступны. Можно указать UUID.{" "}
            <Button variant="secondary" onClick={references.reload}>
              Повторить
            </Button>
          </Notice>
        )}
        <form
          onSubmit={(event) => {
            event.preventDefault();
            apply();
          }}
          className="form-grid"
        >
          <Field label="С">
            <input
              type="datetime-local"
              required
              value={filters.from}
              onChange={(e) => set("from", e.target.value)}
            />
          </Field>
          <Field label="По">
            <input
              type="datetime-local"
              required
              value={filters.to}
              onChange={(e) => set("to", e.target.value)}
            />
          </Field>
          {relation("dataCenterId", refs.centers, "ЦОД")}
          {relation("rackId", filterRacks, "Стойка")}
          {relation("serverId", filterServers, "Сервер")}
          {relation("sourceId", filterSources, "Источник")}
          <Field label="Мощность от, Вт">
            <input
              type="number"
              min="0"
              step="any"
              value={filters.minPower}
              onChange={(e) => set("minPower", e.target.value)}
            />
          </Field>
          <Field label="Мощность до, Вт">
            <input
              type="number"
              min="0"
              step="any"
              value={filters.maxPower}
              onChange={(e) => set("maxPower", e.target.value)}
            />
          </Field>
          <Field label="Качество">
            <select
              value={filters.qualityStatus}
              onChange={(e) => set("qualityStatus", e.target.value)}
            >
              <option value="">Все</option>
              {qualityStatuses.map((status) => (
                <option key={status} value={status}>
                  {labelOf(status)}
                </option>
              ))}
            </select>
          </Field>
          <div className="mon-form-actions">
            <Button type="submit">Применить фильтры</Button>
          </div>
        </form>
        {error && <Notice kind="error">{error}</Notice>}
      </Card>
      <LoadState state={aggregates}>
        {(data) => (
          <div className="mon-metrics">
            <Metric label="Измерения" value={num(data.count)} />
            <Metric
              label="Минимальная мощность"
              value={num(data.minPowerW, "Вт")}
            />
            <Metric
              label="Максимальная мощность"
              value={num(data.maxPowerW, "Вт")}
            />
            <Metric
              label="Средняя мощность"
              value={num(data.averagePowerW, "Вт")}
            />
            <Metric
              label="Суммарная энергия"
              value={num(data.totalEnergyKwh, "кВт·ч")}
            />
          </div>
        )}
      </LoadState>
      <LoadState state={series}>
        {(data) => (
          <>
            <div className="mon-two">
              <Card title="Мощность по времени">
                <SeriesChart
                  points={data.items}
                  keyName="powerW"
                  label="Мощность, Вт"
                  unit=" Вт"
                />
              </Card>
              <Card title="Энергия по интервалам">
                <SeriesChart
                  points={data.items}
                  keyName="energyIntervalKwh"
                  label="Энергия, кВт·ч"
                  unit=" кВт·ч"
                />
              </Card>
            </div>
            <Pagination
              page={seriesPage}
              totalPages={data.totalPages}
              onChange={setSeriesPage}
            />
          </>
        )}
      </LoadState>
      <Card title="Журнал измерений">
        <div className="mon-toolbar">
          <Field label="Порядок">
            <select
              value={sort}
              onChange={(event) => {
                setSort(event.target.value);
                setPage(0);
              }}
            >
              <option value="measuredAt,desc">Новые сначала</option>
              <option value="measuredAt,asc">Старые сначала</option>
            </select>
          </Field>
          <Button
            variant="secondary"
            onClick={() => setRevision((value) => value + 1)}
          >
            Обновить
          </Button>
        </div>
        <LoadState state={measurements}>
          {(data) => (
            <>
              <p className="mon-small">Всего измерений: {data.totalElements}</p>
              {data.items.length ? (
                <div className="table-wrap">
                  <table>
                    <thead>
                      <tr>
                        <th>Время</th>
                        <th>Сервер</th>
                        <th>Источник</th>
                        <th>Мощность, Вт</th>
                        <th>Энергия, кВт·ч</th>
                        <th>Качество</th>
                        <th>Действие</th>
                      </tr>
                    </thead>
                    <tbody>
                      {data.items.map((item) => (
                        <tr key={item.id}>
                          <td>{date(item.measuredAt)}</td>
                          <td className="mon-value-id">
                            {label(item.serverId, refs.servers)}
                          </td>
                          <td className="mon-value-id">
                            {label(item.sourceId, refs.sources)}
                          </td>
                          <td>{num(item.powerW)}</td>
                          <td>{num(item.energyIntervalKwh)}</td>
                          <td>
                            <Status value={item.qualityStatus} />
                          </td>
                          <td>
                            <Button
                              variant="ghost"
                              onClick={() => setDetail(item.id)}
                            >
                              Открыть
                            </Button>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              ) : (
                <Empty message="Измерения не найдены" />
              )}
              <Pagination
                page={page}
                totalPages={data.totalPages}
                onChange={setPage}
              />
            </>
          )}
        </LoadState>
      </Card>
      {mode && (
        <ImportDialog
          bulk={mode === "bulk"}
          refs={refs}
          close={() => setMode(null)}
          saved={() => setRevision((value) => value + 1)}
        />
      )}
      {detail && <MeasurementDetail id={detail} close={() => setDetail("")} />}
    </>
  );
}
