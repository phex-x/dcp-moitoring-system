import { useState } from "react";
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
  Loading,
  Notice,
  PageHeader,
} from "../../shared/ui";
import {
  ActionNotice,
  bytes,
  bytesColumn,
  date,
  dateColumn,
  Details,
  EditDialog,
  energy,
  ErrorNotice,
  idColumn,
  identifier,
  Inputs,
  localDateTime,
  money,
  number,
  PageTable,
  percentage,
  prefix,
  ScopeField,
  serialize,
  Stat,
  statusColumn,
  text,
  useAction,
  useEcQuery,
  usePage,
  type FormValues,
  type InputSpec,
  type Row,
} from "./common";

const profileFields: InputSpec[] = [
  { name: "name", label: "Название", required: true, maxLength: 120 },
  {
    name: "sourceReference",
    label: "Источник коэффициента",
    required: true,
    maxLength: 1000,
  },
  {
    name: "validFrom",
    label: "Действует с",
    kind: "date",
    required: true,
    initial: new Date().toISOString().slice(0, 10),
  },
  { name: "validTo", label: "Действует до", kind: "date" },
];
const costFields: InputSpec[] = [
  ...profileFields,
  {
    name: "storageType",
    label: "Тип хранилища",
    required: true,
    maxLength: 32,
  },
  {
    name: "costPerGbMonth",
    label: "Стоимость за ГБ в месяц",
    kind: "number",
    required: true,
    min: 0,
    max: 1e9,
  },
  {
    name: "currency",
    label: "Код валюты",
    required: true,
    initial: "RUB",
    maxLength: 3,
    minLength: 3,
    pattern: "[A-Z]{3}",
  },
];
const energyFields: InputSpec[] = [
  ...profileFields,
  {
    name: "energyKwhPerGbMonth",
    label: "кВт·ч за ГБ в месяц",
    kind: "number",
    required: true,
    min: 0,
    max: 1e9,
  },
];
function Profiles({
  kind,
  refresh,
}: {
  kind: "cost" | "energy";
  refresh: () => void;
}) {
  const [create, setCreate] = useState(false);
  const endpoint =
    kind === "cost" ? "/storage-cost-profiles" : "/energy-factors";
  const list = usePage<Row>(endpoint);
  return (
    <Card
      title={
        kind === "cost"
          ? "Профили стоимости хранения"
          : "Коэффициенты энергопотребления"
      }
    >
      <Button variant="secondary" onClick={() => setCreate(true)}>
        Создать профиль
      </Button>
      <PageTable
        result={list}
        columns={[
          { label: "Название", key: "name" },
          { label: "Источник оценки", key: "sourceReference" },
          { label: "Действует с", key: "validFrom" },
          { label: "Действует до", key: "validTo" },
          ...(kind === "cost"
            ? [
                { label: "Тип", key: "storageType" },
                {
                  label: "За ГБ в месяц",
                  render: (row: Row) => money(row.costPerGbMonth, row.currency),
                },
              ]
            : [
                {
                  label: "кВт·ч/ГБ в месяц",
                  render: (row: Row) => number(row.energyKwhPerGbMonth),
                },
              ]),
          { label: "Активен", render: (row) => (row.active ? "Да" : "Нет") },
        ]}
      />
      {create && (
        <EditDialog
          title={
            kind === "cost"
              ? "Новый профиль стоимости"
              : "Новый коэффициент энергопотребления"
          }
          fields={kind === "cost" ? costFields : energyFields}
          onClose={() => setCreate(false)}
          onSave={async (body) => {
            if (body.validTo && String(body.validTo) < String(body.validFrom))
              throw new Error("Дата окончания не может быть раньше начала");
            await api(`${prefix}${endpoint}`, { method: "POST", body });
            list.reload();
            refresh();
          }}
        />
      )}
    </Card>
  );
}
function Definitions({ rows }: { rows: [string, string][] }) {
  return (
    <dl className="ec-definition">
      {rows.map(([label, value]) => (
        <div key={label} style={{ display: "contents" }}>
          <dt>{label}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}
function Score({ label, value }: { label: string; value: unknown }) {
  return (
    <div>
      <div className="ec-definition">
        <span>{label}</span>
        <strong>{number(value)}</strong>
      </div>
      {typeof value === "number" && (
        <div className="ec-progress" aria-label={`${label}: ${value} из 100`}>
          <span style={{ width: `${Math.max(0, Math.min(100, value))}%` }} />
        </div>
      )}
    </div>
  );
}
export function MetricsPage() {
  const { hasRole } = useAuth();
  const writer = hasRole("ADMIN", "DATA_STEWARD");
  const reportRole = hasRole("ADMIN", "AUDITOR");
  const [sourceId, setSourceId] = useState("");
  const [values, setValues] = useState<FormValues>({
    periodStart: localDateTime(new Date(Date.now() - 86400000 * 30)),
    periodEnd: localDateTime(new Date()),
    staleDays: "90",
    volume: "0.2",
    redundancy: "0.3",
    freshness: "0.25",
    quality: "0.25",
  });
  const [report, setReport] = useState<Row | null>(null);
  const query = { sourceId };
  const current = useEcQuery<Row>("/metrics/current", query, true);
  const index = useEcQuery<Row>("/index/current", query, true);
  const history = usePage<Row>("/metrics/history", query);
  const indexHistory = usePage<Row>("/index/history", query);
  const costs = useEcQuery<{ items: Row[] }>(
    writer ? "/storage-cost-profiles" : null,
    { size: 100 },
  );
  const factors = useEcQuery<{ items: Row[] }>(
    writer ? "/energy-factors" : null,
    { size: 100 },
  );
  const quality = useEcQuery<{ items: Row[] }>(
    writer ? "/quality-profiles" : null,
    { size: 100 },
  );
  const action = useAction();
  const activeOptions = (items: Row[] | undefined) =>
    (items ?? [])
      .filter((row) => row.active !== false)
      .map((row) => ({ value: identifier(row), label: text(row.name) }));
  const fields: InputSpec[] = [
    {
      name: "periodStart",
      label: "Начало периода",
      kind: "datetime-local",
      required: true,
    },
    {
      name: "periodEnd",
      label: "Конец периода",
      kind: "datetime-local",
      required: true,
    },
    {
      name: "staleDays",
      label: "Порог устаревания, дней",
      kind: "number",
      integer: true,
      min: 1,
      max: 3650,
    },
    {
      name: "volumeBudgetBytes",
      label: "Бюджет объёма (байт)",
      kind: "number",
      integer: true,
      min: 1,
    },
    {
      name: "qualityProfileId",
      label: "Профиль качества",
      kind: "select",
      options: activeOptions(quality.data?.items),
    },
    {
      name: "costProfileId",
      label: "Профиль стоимости",
      kind: "select",
      options: activeOptions(costs.data?.items),
    },
    {
      name: "energyFactorId",
      label: "Коэффициент энергии",
      kind: "select",
      options: activeOptions(factors.data?.items),
    },
  ];
  const weightFields: InputSpec[] = [
    ["volume", "Объём"],
    ["redundancy", "Избыточность"],
    ["freshness", "Актуальность"],
    ["quality", "Качество"],
  ].map(([name, label]) => ({
    name,
    label: `Вес: ${label}`,
    kind: "number",
    required: true,
    min: 0,
    max: 1,
    step: "any",
  }));
  const reload = () => {
    current.reload();
    index.reload();
    history.reload();
    indexHistory.reload();
  };
  const loadReport = (id: string) =>
    void action.perform(
      () =>
        api<Row>(`${prefix}/reports/ecology`, { query: { snapshotId: id } }),
      setReport,
      "",
    );
  const download = () => {
    const url = URL.createObjectURL(
      new Blob([JSON.stringify(report, null, 2)], { type: "application/json" }),
    );
    const link = document.createElement("a");
    link.href = url;
    link.download = "ecology-report.json";
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };
  const metric = current.data;
  const score = index.data;
  const chart = (indexHistory.data?.items ?? [])
    .slice()
    .reverse()
    .map((row) => ({ ...row, label: date(row.calculatedAt) }));
  return (
    <section className="ec-section">
      <PageHeader
        title="Экология хранения"
        description="Расчёт объёма, избыточности, актуальности и качества данных"
        actions={
          reportRole &&
          metric && (
            <Button
              variant="secondary"
              disabled={action.busy}
              onClick={() => loadReport(identifier(metric))}
            >
              Открыть отчёт
            </Button>
          )
        }
      />
      <ActionNotice action={action} />
      <Card title="Область расчёта">
        <ScopeField
          selected={sourceId}
          disabled={action.busy}
          canBrowse={hasRole("ADMIN", "DATA_STEWARD", "AUDITOR")}
          onChange={setSourceId}
        />
        {writer && (
          <form
            onSubmit={(event) => {
              event.preventDefault();
              void action.perform(
                () => {
                  const body = serialize(fields, values);
                  const weights = serialize(weightFields, values);
                  if (String(body.periodStart) >= String(body.periodEnd))
                    throw new Error("Конец периода должен быть позже начала");
                  if (
                    Math.abs(
                      Object.values(weights).reduce<number>(
                        (sum, value) => sum + Number(value),
                        0,
                      ) - 1,
                    ) > 1e-10
                  )
                    throw new Error("Сумма весов должна быть равна 1");
                  return api<Row>(`${prefix}/recalculate`, {
                    method: "POST",
                    body: {
                      ...body,
                      weights,
                      ...(sourceId ? { sourceId } : {}),
                    },
                  });
                },
                reload,
                "Метрики и индекс пересчитаны",
              );
            }}
          >
            <ErrorNotice error={costs.error} retry={costs.reload} />
            <ErrorNotice error={factors.error} retry={factors.reload} />
            <ErrorNotice error={quality.error} retry={quality.reload} />
            <Inputs fields={fields} values={values} onChange={setValues} />
            <Inputs
              fields={weightFields}
              values={values}
              onChange={setValues}
            />
            <Button disabled={action.busy} type="submit">
              {action.busy ? "Выполняется…" : "Пересчитать"}
            </Button>
          </form>
        )}
      </Card>
      <Card title="Текущий экологический индекс">
        <ErrorNotice error={index.error} retry={index.reload} />
        {index.loading ? (
          <Loading />
        ) : score ? (
          <>
            <div className="ec-stats">
              <Stat
                label="Экологический индекс /100"
                value={number(score.integralIndex)}
                note={date(score.calculatedAt)}
              />
              <Stat label="Метод" value={text(score.methodVersion)} />
            </div>
            <div className="ec-group-grid" style={{ marginTop: 16 }}>
              <Score label="Объём" value={score.volumeScore} />
              <Score label="Избыточность" value={score.redundancyScore} />
              <Score label="Актуальность" value={score.freshnessScore} />
              <Score label="Качество" value={score.qualityScore} />
            </div>
          </>
        ) : (
          <Empty message="Индекс ещё не рассчитан для выбранной области" />
        )}
      </Card>
      <ErrorNotice error={current.error} retry={current.reload} />
      {current.loading ? (
        <Loading />
      ) : metric ? (
        <>
          <div className="ec-stats">
            <Stat label="Объём данных" value={bytes(metric.totalBytes)} />
            <Stat
              label="Потенциально освобождаемо"
              value={bytes(metric.reclaimableBytes)}
            />
            <Stat
              label="Энергия хранения (оценка)"
              value={energy(metric.estimatedStorageEnergyKwh)}
            />
            <Stat
              label="Стоимость хранения (оценка)"
              value={money(metric.estimatedStorageCost, metric.currency)}
            />
          </div>
          <p className="ec-inline-msg">
            Расчёт за {date(metric.periodStart)} — {date(metric.periodEnd)}.
            Каталог на {date(metric.catalogAsOf)}. Энергия и стоимость — оценки
            по заданным коэффициентам.
          </p>
          <div className="ec-group-grid">
            <Card title="Объём">
              <Definitions
                rows={[
                  ["Общий объём", bytes(metric.totalBytes)],
                  ["Изменение объёма", bytes(metric.growthBytes)],
                  [
                    "Потенциальное освобождение",
                    bytes(metric.reclaimableBytes),
                  ],
                  [
                    "Стоимость хранения",
                    money(metric.estimatedStorageCost, metric.currency),
                  ],
                ]}
              />
            </Card>
            <Card title="Избыточность">
              <Definitions
                rows={[
                  ["Доля дубликатов", percentage(metric.duplicateRate)],
                  ["Объём дубликатов", bytes(metric.duplicateBytes)],
                  ["Избыточные копии", number(metric.redundantCopyCount, 0)],
                  [
                    "Коэффициент дедупликации",
                    number(metric.deduplicationFactor),
                  ],
                  ["Энергия дубликатов", energy(metric.duplicateEnergyKwh)],
                ]}
              />
            </Card>
            <Card title="Актуальность">
              <Definitions
                rows={[
                  ["Доля устаревших", percentage(metric.staleRate)],
                  ["Устаревший объём", bytes(metric.staleBytes)],
                  ["Просроченная доля", percentage(metric.expiredRate)],
                  ["Просроченный объём", bytes(metric.expiredBytes)],
                  ["Средний возраст, дней", number(metric.avgAgeDays)],
                  ["Максимальный возраст, дней", number(metric.maxAgeDays)],
                ]}
              />
            </Card>
            <Card title="Качество">
              <Definitions
                rows={[
                  ["Оценка /100", number(metric.qualityScore)],
                  ["Покрытие проверками", percentage(metric.qualityCoverage)],
                  ["Записей", number(metric.totalRecords, 0)],
                  ["Невалидных", number(metric.invalidRecordCount, 0)],
                  ["Пустых", number(metric.emptyRecordCount, 0)],
                  ["Аномальных", number(metric.anomalousRecordCount, 0)],
                ]}
              />
            </Card>
          </div>
          <Card title="Эффект сокращения хранения">
            <Definitions
              rows={[
                [
                  "Экономия энергии (оценка)",
                  energy(metric.potentialSavingsEnergyKwh),
                ],
                [
                  "Экономия стоимости (оценка)",
                  money(metric.potentialSavingsCost, metric.currency),
                ],
              ]}
            />
          </Card>
        </>
      ) : (
        <Empty message="Нет снимка метрик. Выполните пересчёт." />
      )}
      <Card title="История индекса">
        <ErrorNotice error={indexHistory.error} retry={indexHistory.reload} />
        {indexHistory.loading ? (
          <Loading />
        ) : chart.length ? (
          <div className="ec-chart">
            <ResponsiveContainer width="100%" height="100%">
              <LineChart data={chart}>
                <CartesianGrid strokeDasharray="3 3" />
                <XAxis dataKey="label" minTickGap={45} />
                <YAxis domain={[0, 100]} unit="" />
                <Tooltip />
                <Line
                  type="monotone"
                  dataKey="integralIndex"
                  name="Ecology Index"
                  stroke="#21855c"
                  strokeWidth={2}
                  connectNulls={false}
                />
              </LineChart>
            </ResponsiveContainer>
          </div>
        ) : (
          <Empty message="Нет истории расчётов индекса" />
        )}
        <PageTable
          result={indexHistory}
          columns={[
            dateColumn("Расчёт", "calculatedAt"),
            { label: "Индекс", render: (row) => number(row.integralIndex) },
            { label: "Объём", key: "volumeScore" },
            { label: "Избыточность", key: "redundancyScore" },
            { label: "Актуальность", key: "freshnessScore" },
            { label: "Качество", key: "qualityScore" },
          ]}
        />
      </Card>
      <Card title="История метрик">
        <PageTable
          result={history}
          columns={[
            dateColumn("Создан", "createdAt"),
            bytesColumn("Объём", "totalBytes"),
            bytesColumn("Избыточность", "duplicateBytes"),
            { label: "Индекс", render: (row) => number(row.ecologyIndex) },
            { label: "Качество", render: (row) => number(row.qualityScore) },
            ...(reportRole
              ? [
                  {
                    label: "Отчёт",
                    render: (row: Row) => (
                      <Button
                        disabled={action.busy}
                        variant="ghost"
                        onClick={() => loadReport(identifier(row))}
                      >
                        Открыть
                      </Button>
                    ),
                  },
                ]
              : []),
          ]}
        />
      </Card>
      {writer && (
        <>
          <Profiles kind="cost" refresh={costs.reload} />
          <Profiles kind="energy" refresh={factors.reload} />
        </>
      )}
      {report && (
        <Card title="Отчёт по снимку">
          <Button variant="secondary" onClick={download}>
            Скачать JSON
          </Button>
          <Button variant="ghost" onClick={() => setReport(null)}>
            Закрыть отчёт
          </Button>
          <pre className="ec-json">{JSON.stringify(report, null, 2)}</pre>
        </Card>
      )}
    </section>
  );
}

export function RecommendationsPage() {
  const { hasRole } = useAuth();
  const writer = hasRole("ADMIN", "STORAGE_ADMIN", "DATA_STEWARD");
  const [sourceId, setSourceId] = useState("");
  const [selected, setSelected] = useState("");
  const [detail, setDetail] = useState<Row | null>(null);
  const current = useEcQuery<Row>("/metrics/current", { sourceId }, true);
  const snapshots = usePage<Row>("/metrics/history", { sourceId });
  const snapshotId = selected || identifier(current.data ?? {});
  const rows = usePage<Row>(snapshotId ? "/recommendations" : null, {
    snapshotId,
  });
  const action = useAction();
  const currency =
    (snapshots.data?.items ?? []).find((row) => row.id === snapshotId)
      ?.currency ??
    (current.data?.id === snapshotId ? current.data.currency : undefined);
  return (
    <section className="ec-section">
      <PageHeader
        title="Рекомендации"
        description="Потенциальный эффект оптимизации данных по снимкам метрик"
      />
      <ActionNotice action={action} />
      <Card title="Выбор снимка">
        <ScopeField
          selected={sourceId}
          disabled={action.busy}
          canBrowse={hasRole("ADMIN", "DATA_STEWARD", "AUDITOR")}
          onChange={(value) => {
            setSourceId(value);
            setSelected("");
          }}
        />
        <ErrorNotice error={current.error} retry={current.reload} />
        <Field label="Снимок метрик">
          <select
            aria-label="Снимок метрик"
            value={selected}
            onChange={(event) => setSelected(event.target.value)}
          >
            <option value="">Последний расчёт</option>
            {snapshots.data?.items.map((row) => (
              <option key={identifier(row)} value={identifier(row)}>
                {date(row.createdAt)} · {bytes(row.totalBytes)}
              </option>
            ))}
          </select>
        </Field>
        <PageTable
          result={snapshots}
          columns={[
            dateColumn("Создан", "createdAt"),
            bytesColumn("Объём", "totalBytes"),
            { label: "Индекс", key: "ecologyIndex" },
            {
              label: "Выбор",
              render: (row) => (
                <Button
                  variant={
                    snapshotId === identifier(row) ? "primary" : "secondary"
                  }
                  onClick={() => setSelected(identifier(row))}
                >
                  Выбрать
                </Button>
              ),
            },
          ]}
        />
      </Card>
      <Card title="Рекомендации по выбранному снимку">
        <Notice kind="info">
          Статус APPLIED фиксирует применение рекомендации. Фактические
          архивирование и удаление выполняются отдельно через политики хранения.
        </Notice>
        {!snapshotId ? (
          current.loading ? (
            <Loading />
          ) : (
            <Empty message="Нет снимка метрик для рекомендаций" />
          )
        ) : (
          <PageTable
            result={rows}
            columns={[
              {
                label: "Рекомендация",
                render: (row) => (
                  <Button variant="ghost" onClick={() => setDetail(row)}>
                    {text(row.title)}
                  </Button>
                ),
              },
              { label: "Приоритет", key: "priority" },
              bytesColumn("Объём", "estimatedFreeBytes"),
              {
                label: "Экономия (оценка)",
                render: (row) => money(row.estimatedCostReduction, currency),
              },
              {
                label: "Энергия (оценка)",
                render: (row) => energy(row.estimatedEnergyKwhReduction),
              },
              statusColumn,
              dateColumn("Применено", "resolvedAt"),
              ...(writer
                ? [
                    {
                      label: "Действия",
                      render: (row: Row) =>
                        row.status === "OPEN" ? (
                          <Button
                            disabled={action.busy}
                            onClick={() => {
                              if (
                                window.confirm(
                                  `Отметить рекомендацию «${text(row.title)}» как применённую?`,
                                )
                              )
                                void action.perform(
                                  () =>
                                    api(
                                      `${prefix}/recommendations/${identifier(row)}/apply`,
                                      { method: "POST" },
                                    ),
                                  rows.reload,
                                  "Рекомендация отмечена как применённая",
                                );
                            }}
                          >
                            Применить
                          </Button>
                        ) : null,
                    },
                  ]
                : []),
            ]}
          />
        )}
      </Card>
      {detail && (
        <Details
          title="Рекомендация"
          row={detail}
          close={() => setDetail(null)}
        />
      )}
    </section>
  );
}
