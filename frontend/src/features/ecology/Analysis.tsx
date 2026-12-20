import { useState } from "react";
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
  ErrorNotice,
  idColumn,
  identifier,
  Inputs,
  number,
  options,
  PageTable,
  prefix,
  ScopeField,
  serialize,
  Stat,
  text,
  useAction,
  useEcQuery,
  usePage,
  type Column,
  type FormValues,
  type InputSpec,
  type Row,
} from "./common";

const qualityFields = [
  "name",
  "dataType",
  "category",
  "ownerRef",
  "sizeBytes",
  "recordCount",
  "createdAtSource",
  "modifiedAtSource",
  "lastAccessedAt",
  "retentionUntil",
  "checksumSha256",
];
const qualityProfileFields: InputSpec[] = [
  { name: "name", label: "Название профиля", required: true, maxLength: 120 },
  {
    name: "requiredFields",
    label: "Обязательные поля (через запятую)",
    kind: "list",
    hint: qualityFields.join(", "),
  },
  {
    name: "requiredMetadataKeys",
    label: "Обязательные ключи метаданных (через запятую)",
    kind: "list",
  },
  {
    name: "allowedDataTypes",
    label: "Разрешённые типы данных (через запятую)",
    kind: "list",
  },
  {
    name: "maxSizeBytes",
    label: "Максимальный размер (байт)",
    kind: "number",
    min: 0,
    integer: true,
  },
];
export function QualityProfiles({ onCreated }: { onCreated: () => void }) {
  const profiles = usePage<Row>("/quality-profiles");
  const [create, setCreate] = useState(false);
  return (
    <Card title="Профили качества">
      <p className="ec-inline-msg">
        Профили проверяют метаданные. Проверка содержимого выполняется для
        поддерживаемых демонстрационных TEXT-объектов.
      </p>
      <Button variant="secondary" onClick={() => setCreate(true)}>
        Создать профиль
      </Button>
      <PageTable
        result={profiles}
        columns={[
          { label: "Название", key: "name" },
          {
            label: "Обязательные поля",
            render: (row) =>
              Array.isArray(row.requiredFields)
                ? row.requiredFields.join(", ") || "—"
                : "—",
          },
          { label: "Ключи metadata", key: "requiredMetadataKeys" },
          { label: "Типы данных", key: "allowedDataTypes" },
          bytesColumn("Лимит объёма", "maxSizeBytes"),
          dateColumn("Создан", "createdAt"),
        ]}
      />
      {create && (
        <EditDialog
          title="Новый профиль качества"
          fields={qualityProfileFields}
          onClose={() => setCreate(false)}
          onSave={async (body) => {
            if (
              !body.requiredFields &&
              !body.requiredMetadataKeys &&
              !body.allowedDataTypes &&
              body.maxSizeBytes === undefined
            )
              throw new Error("Укажите хотя бы одно правило");
            if (
              Array.isArray(body.requiredFields) &&
              body.requiredFields.some(
                (value) => !qualityFields.includes(String(value)),
              )
            )
              throw new Error("Указано неподдерживаемое обязательное поле");
            await api(`${prefix}/quality-profiles`, { method: "POST", body });
            profiles.reload();
            onCreated();
          }}
        />
      )}
    </Card>
  );
}

type Mode = "all" | "duplicates" | "dark" | "quality";
const modes: Record<
  Mode,
  { title: string; endpoint: string; description: string }
> = {
  all: {
    title: "Анализ данных",
    endpoint: "/analysis/run",
    description: "Снимки каталога и результаты проверок данных",
  },
  duplicates: {
    title: "Дубликаты и версии",
    endpoint: "/analysis/duplicates/run",
    description: "Точные совпадения контрольных сумм и группы связанных версий",
  },
  dark: {
    title: "Тёмные данные",
    endpoint: "/analysis/dark-data/run",
    description: "Объекты с давним доступом, требующие проверки",
  },
  quality: {
    title: "Качество данных",
    endpoint: "/quality/check",
    description: "Оценка метаданных, содержимого и количества дефектов",
  },
};
const summaryColumns: Column[] = [
  dateColumn("Выполнен", "createdAt"),
  idColumn("Источник", "sourceId"),
  { label: "Объектов", key: "objectCount" },
  bytesColumn("Всего", "totalBytes"),
  bytesColumn("Дубликаты", "duplicateBytes"),
  bytesColumn("Устаревшие", "staleBytes"),
  { label: "Качество", render: (row) => number(row.qualityScore) },
  { label: "Метод", key: "methodVersion" },
];
const duplicatesColumns: Column[] = [
  idColumn("Контрольная сумма", "checksum"),
  idColumn("Канонический объект", "canonicalObjectId"),
  {
    label: "Объектов в группе",
    render: (row) =>
      Array.isArray(row.memberIds) ? row.memberIds.length : "Нет данных",
  },
  {
    label: "Избыточных",
    render: (row) =>
      Array.isArray(row.duplicateObjectIds)
        ? row.duplicateObjectIds.length
        : "Нет данных",
  },
  bytesColumn("Избыточный объём", "duplicateBytes"),
];
const versionColumns: Column[] = [
  idColumn("Корень", "rootObjectId"),
  idColumn("Текущая версия", "currentObjectId"),
  {
    label: "Связанных версий",
    render: (row) =>
      Array.isArray(row.memberIds) ? row.memberIds.length : "Нет данных",
  },
];
const darkColumns: Column[] = [
  idColumn("Объект", "objectId"),
  bytesColumn("Объём", "sizeBytes"),
  { label: "Дней без доступа", key: "daysSinceAccess" },
  { label: "Действие", render: () => "Проверить для архива" },
  { label: "Уверенность", key: "confidence" },
];
const qualityColumns: Column[] = [
  idColumn("Объект", "objectId"),
  { label: "Основа", key: "basis" },
  { label: "Проверок", key: "evaluatedChecks" },
  { label: "Дефектов", key: "defectCount" },
  { label: "Оценка, /100", render: (row) => number(row.qualityScore) },
  { label: "Записей", key: "totalRecords" },
  { label: "Невалидных", key: "invalidRecordCount" },
  { label: "Пустых", key: "emptyRecordCount" },
  { label: "Аномальных", key: "anomalousRecordCount" },
];

function RunSummary({ run }: { run: Row }) {
  return (
    <>
      <p className="ec-inline-msg">
        Каталог на {date(run.catalogAsOf)} · {text(run.methodVersion)} ·{" "}
        {text(run.basis)}
      </p>
      <div className="ec-stats">
        <Stat label="Объектов" value={number(run.objectCount, 0)} />
        <Stat label="Объём" value={bytes(run.totalBytes)} />
        <Stat label="Дубликаты" value={bytes(run.duplicateBytes)} />
        <Stat label="Тёмные данные" value={bytes(run.staleBytes)} />
        <Stat label="Качество /100" value={number(run.qualityScore)} />
        <Stat
          label="Невалидных записей"
          value={number(run.invalidRecordCount, 0)}
        />
      </div>
    </>
  );
}
function Results({ runId, mode }: { runId: string; mode: Mode }) {
  const [tab, setTab] = useState<
    "duplicates" | "versions" | "dark" | "quality"
  >(mode === "all" ? "duplicates" : mode);
  const [sort, setSort] = useState("objectId,asc");
  const [detail, setDetail] = useState<Row | null>(null);
  const endpoint = {
    duplicates: "/duplicates",
    versions: "/versions",
    dark: "/dark-data",
    quality: "/quality/results",
  }[tab];
  const result = usePage<Row>(runId ? endpoint : null, {
    runId,
    ...(tab === "quality" ? { sort } : {}),
  });
  const availableTabs: ("duplicates" | "versions" | "dark" | "quality")[] =
    mode === "all"
      ? ["duplicates", "versions", "dark", "quality"]
      : mode === "duplicates"
        ? ["duplicates", "versions"]
        : [mode];
  const tabNames = {
    duplicates: "Дубликаты",
    versions: "Версии",
    dark: "Тёмные данные",
    quality: "Качество",
  };
  const columns = [
    ...{
      duplicates: duplicatesColumns,
      versions: versionColumns,
      dark: darkColumns,
      quality: qualityColumns,
    }[tab],
    {
      label: "Детали",
      render: (row: Row) => (
        <Button variant="ghost" onClick={() => setDetail(row)}>
          Открыть
        </Button>
      ),
    },
  ];
  return (
    <Card title="Результаты анализа">
      <div className="ec-tabbar">
        {availableTabs.map((value) => (
          <Button
            key={value}
            variant={tab === value ? "primary" : "secondary"}
            onClick={() => setTab(value)}
          >
            {tabNames[value]}
          </Button>
        ))}
      </div>
      {tab === "quality" && (
        <Field label="Сортировка оценки">
          <select
            value={sort}
            aria-label="Сортировка оценки"
            onChange={(event) => setSort(event.target.value)}
          >
            <option value="objectId,asc">ID объекта</option>
            <option value="qualityScore,asc">Сначала низкая оценка</option>
            <option value="qualityScore,desc">Сначала высокая оценка</option>
          </select>
        </Field>
      )}
      {tab === "versions" && (
        <Notice kind="info">
          Связанные версии сами по себе не считаются освобождаемым объёмом.
        </Notice>
      )}
      {tab === "dark" && (
        <Notice kind="info">
          Объекты с неизвестным последним доступом не считаются устаревшими.
          Кандидаты требуют проверки перед архивированием.
        </Notice>
      )}
      <PageTable
        key={tab}
        result={result}
        columns={columns}
        rowKey={tab === "dark" || tab === "quality" ? "objectId" : "id"}
      />
      {detail && (
        <Details
          title={tabNames[tab]}
          row={detail}
          close={() => setDetail(null)}
        />
      )}
    </Card>
  );
}
function AnalysisPage({ mode }: { mode: Mode }) {
  const { hasRole } = useAuth();
  const writer = hasRole("ADMIN", "DATA_STEWARD");
  const [sourceId, setSourceId] = useState("");
  const [selectedId, setSelectedId] = useState("");
  const [runOptions, setRunOptions] = useState<FormValues>({ staleDays: "90" });
  const history = usePage<Row>("/analysis/runs", { sourceId });
  const profiles = useEcQuery<{ items: Row[] }>(
    writer ? "/quality-profiles" : null,
    { size: 100 },
  );
  const runId = selectedId || identifier(history.data?.items[0] ?? {});
  const current = useEcQuery<Row>(runId ? `/analysis/runs/${runId}` : null);
  const action = useAction();
  const fields: InputSpec[] = [
    {
      name: "staleDays",
      label: "Порог устаревания, дней",
      kind: "number",
      integer: true,
      min: 1,
      max: 3650,
    },
    {
      name: "qualityProfileId",
      label: "Профиль качества",
      kind: "select",
      options: (profiles.data?.items ?? [])
        .filter((row) => row.active !== false)
        .map((row) => ({ value: identifier(row), label: text(row.name) })),
    },
  ];
  return (
    <section className="ec-section">
      <PageHeader
        title={modes[mode].title}
        description={modes[mode].description}
      />
      <ActionNotice action={action} />
      <Card title="Область анализа">
        <ScopeField
          selected={sourceId}
          disabled={action.busy}
          canBrowse
          onChange={(value) => {
            setSourceId(value);
            setSelectedId("");
          }}
        />
        {writer && (
          <form
            onSubmit={(event) => {
              event.preventDefault();
              void action.perform(
                () =>
                  api<Row>(`${prefix}${modes[mode].endpoint}`, {
                    method: "POST",
                    body: {
                      ...serialize(fields, runOptions),
                      ...(sourceId ? { sourceId } : {}),
                    },
                  }),
                (result) => {
                  setSelectedId(identifier(result));
                  history.reload();
                },
                "Анализ выполнен",
              );
            }}
          >
            <ErrorNotice error={profiles.error} retry={profiles.reload} />
            <Inputs
              fields={fields}
              values={runOptions}
              onChange={setRunOptions}
            />
            <Button disabled={action.busy} type="submit">
              {action.busy ? "Выполняется…" : "Запустить анализ"}
            </Button>
          </form>
        )}
        <p className="ec-inline-msg">
          За один запуск анализируются до 5000 активных объектов выбранной
          области.
        </p>
      </Card>
      <Card title="История запусков">
        <PageTable
          result={history}
          columns={[
            ...summaryColumns,
            {
              label: "Выбор",
              render: (row) => (
                <Button
                  variant={runId === identifier(row) ? "primary" : "secondary"}
                  onClick={() => setSelectedId(identifier(row))}
                >
                  {runId === identifier(row) ? "Выбран" : "Результаты"}
                </Button>
              ),
            },
          ]}
        />
      </Card>
      <Card title="Выбранный запуск">
        <ErrorNotice error={current.error} retry={current.reload} />
        {current.loading ? (
          <Loading />
        ) : current.data ? (
          <RunSummary run={current.data} />
        ) : (
          <Empty message="Выберите завершённый запуск" />
        )}
      </Card>
      {current.data && <Results key={runId} mode={mode} runId={runId} />}
      {writer && mode === "quality" && (
        <QualityProfiles onCreated={profiles.reload} />
      )}
    </section>
  );
}
export const AnalysisOverviewPage = () => <AnalysisPage mode="all" />;
export const DuplicatesPage = () => <AnalysisPage mode="duplicates" />;
export const DarkDataPage = () => <AnalysisPage mode="dark" />;
export const QualityPage = () => <AnalysisPage mode="quality" />;
