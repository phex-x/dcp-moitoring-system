import { useState } from "react";
import { Link } from "react-router-dom";
import { api } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import { Button, Card, PageHeader, Notice, Status } from "../../shared/ui";
import {
  ActionNotice,
  bytesColumn,
  dateColumn,
  Details,
  EditDialog,
  ErrorNotice,
  Filters,
  idColumn,
  identifier,
  options,
  PageTable,
  prefix,
  sourceOptions,
  statusColumn,
  text,
  useAction,
  useEcQuery,
  usePage,
  type InputSpec,
  type Query,
  type Row,
} from "./common";

const sourceTypes = [
  "DATABASE",
  "OBJECT_STORAGE",
  "FILE_SYSTEM",
  "API",
  "OTHER",
];
const sourceStatuses = ["ACTIVE", "INACTIVE", "UNAVAILABLE"];
const objectStatuses = ["ACTIVE", "INACTIVE", "ARCHIVED"];
const sourceFields: InputSpec[] = [
  { name: "name", label: "Название", required: true, maxLength: 150 },
  {
    name: "type",
    label: "Тип источника",
    kind: "select",
    required: true,
    initial: "OTHER",
    options: options(sourceTypes),
  },
  {
    name: "externalRef",
    label: "Внешняя ссылка",
    maxLength: 255,
    hint: "Управляемый демоисточник: demo://default (тип OTHER)",
  },
  { name: "ownerUserId", label: "UUID владельца", kind: "uuid" },
  { name: "department", label: "Подразделение", maxLength: 150 },
];
const sourceFilters: InputSpec[] = [
  { name: "name", label: "Название" },
  { name: "type", label: "Тип", kind: "select", options: options(sourceTypes) },
  { name: "department", label: "Подразделение" },
  { name: "ownerUserId", label: "UUID владельца", kind: "uuid" },
  {
    name: "status",
    label: "Статус",
    kind: "select",
    options: options(sourceStatuses),
  },
  { name: "includeInactive", label: "Включая отключённые", kind: "bool" },
  {
    name: "sort",
    label: "Сортировка",
    kind: "select",
    options: [
      { value: "name,asc", label: "Название А–Я" },
      { value: "name,desc", label: "Название Я–А" },
      { value: "createdAt,desc", label: "Новые сначала" },
      { value: "updatedAt,desc", label: "По обновлению" },
    ],
  },
];
function isDemo(row: Row) {
  return (
    row.type === "OTHER" &&
    row.externalRef === "demo://default" &&
    row.status === "ACTIVE"
  );
}

export function SourcesPage() {
  const { hasRole } = useAuth();
  const editable = hasRole("ADMIN", "DATA_STEWARD");
  const [query, setQuery] = useState<Query>({});
  const [jobsQuery, setJobsQuery] = useState<Query>({});
  const [edit, setEdit] = useState<Row | "new" | null>(null);
  const [detail, setDetail] = useState<Row | null>(null);
  const [lastJob, setLastJob] = useState<Row | null>(null);
  const [jobError, setJobError] = useState("");
  const sources = usePage<Row>("/sources", query);
  const jobs = usePage<Row>("/inventory/jobs", jobsQuery);
  const action = useAction();
  const sourceRows = sources.data?.items ?? [];
  const detailSource = (row: Row) =>
    void action.perform(
      () =>
        api<Row>(`${prefix}/sources/${identifier(row)}`, {
          query: { includeInactive: true },
        }),
      setDetail,
      "",
    );
  const run = (row: Row) => {
    setLastJob(null);
    setJobError("");
    void action.perform(
      () =>
        api<Row>(`${prefix}/sources/${identifier(row)}/inventory`, {
          method: "POST",
          headers: { "Idempotency-Key": crypto.randomUUID() },
        }),
      (result) => {
        setLastJob(result);
        setJobsQuery({ sourceId: identifier(row) });
        jobs.reload();
        sources.reload();
        if (result.status === "FAILED")
          setJobError(
            String(
              result.errorMessage ?? "Инвентаризация завершилась с ошибкой",
            ),
          );
      },
      "",
    );
  };
  const deactivate = (row: Row) => {
    if (!window.confirm(`Отключить источник «${text(row.name)}»?`)) return;
    void action.perform(
      () => api(`${prefix}/sources/${identifier(row)}`, { method: "DELETE" }),
      sources.reload,
      "Источник отключён",
    );
  };
  return (
    <section className="ec-section">
      <PageHeader
        title="Источники данных"
        description="Подключения к данным, инвентаризация и журнал выполнения"
        actions={
          editable && (
            <Button onClick={() => setEdit("new")}>Добавить источник</Button>
          )
        }
      />
      <ActionNotice action={action} />
      {jobError && <Notice kind="error">{jobError}</Notice>}
      <Card title="Источники">
        <Filters fields={sourceFilters} onApply={setQuery} />
        <PageTable
          result={sources}
          columns={[
            {
              label: "Название",
              render: (row) => (
                <Button
                  variant="ghost"
                  onClick={() => detailSource(row)}
                  disabled={action.busy}
                >
                  {text(row.name)}
                </Button>
              ),
            },
            { label: "Тип", key: "type" },
            { label: "Подразделение", key: "department" },
            { label: "Внешняя ссылка", key: "externalRef" },
            statusColumn,
            dateColumn("Обновлено", "updatedAt"),
            {
              label: "Действия",
              render: (row) => (
                <div className="actions">
                  <Link
                    className="ec-link"
                    to={`/ecology/catalog?sourceId=${encodeURIComponent(identifier(row))}`}
                  >
                    Объекты
                  </Link>
                  {editable && (
                    <>
                      <Button
                        variant="secondary"
                        disabled={action.busy}
                        onClick={() => setEdit(row)}
                      >
                        Изменить
                      </Button>
                      {isDemo(row) && (
                        <Button disabled={action.busy} onClick={() => run(row)}>
                          Инвентаризация
                        </Button>
                      )}
                      {row.status !== "INACTIVE" && (
                        <Button
                          variant="danger"
                          disabled={action.busy}
                          onClick={() => deactivate(row)}
                        >
                          Отключить
                        </Button>
                      )}
                    </>
                  )}
                </div>
              ),
            },
          ]}
        />
      </Card>
      <Card title="Инвентаризация">
        <p className="ec-inline-msg">
          Автоматическое обнаружение и чтение содержимого доступны для активного
          управляемого источника OTHER с адресом demo://default.
        </p>
        {lastJob && (
          <div className="actions">
            <Status value={text(lastJob.status)} />
            <span>
              Найдено: {text(lastJob.foundCount)} · создано:{" "}
              {text(lastJob.createdCount)} · обновлено:{" "}
              {text(lastJob.updatedCount)}
            </span>
            <Link
              className="ec-link"
              to={`/ecology/catalog?sourceId=${encodeURIComponent(identifier(lastJob, "sourceId"))}`}
            >
              Открыть каталог
            </Link>
          </div>
        )}
        <Filters
          key={String(jobsQuery.sourceId ?? "")}
          fields={[
            {
              name: "sourceId",
              label: "Источник",
              kind: "select",
              options: sourceOptions(sourceRows),
            },
            {
              name: "status",
              label: "Статус",
              kind: "select",
              options: options(["SUCCEEDED", "FAILED"]),
            },
          ]}
          initial={
            jobsQuery.sourceId ? { sourceId: String(jobsQuery.sourceId) } : {}
          }
          onApply={setJobsQuery}
        />
        <PageTable
          result={jobs}
          columns={[
            idColumn("Источник", "sourceId"),
            statusColumn,
            { label: "Найдено", key: "foundCount" },
            { label: "Создано", key: "createdCount" },
            { label: "Обновлено", key: "updatedCount" },
            { label: "Удалено", key: "deletedCount" },
            dateColumn("Начало", "startedAt"),
            dateColumn("Окончание", "finishedAt"),
            { label: "Ошибка", key: "errorMessage" },
            {
              label: "Подробности",
              render: (row) => (
                <Button
                  variant="ghost"
                  disabled={action.busy}
                  onClick={() =>
                    void action.perform(
                      () =>
                        api<Row>(`${prefix}/inventory/jobs/${identifier(row)}`),
                      setDetail,
                      "",
                    )
                  }
                >
                  Открыть
                </Button>
              ),
            },
          ]}
        />
      </Card>
      {edit && (
        <EditDialog
          title={edit === "new" ? "Новый источник" : "Редактирование источника"}
          fields={
            edit === "new"
              ? sourceFields
              : [
                  ...sourceFields,
                  {
                    name: "status",
                    label: "Статус",
                    kind: "select",
                    options: options(sourceStatuses),
                    required: true,
                  },
                ]
          }
          record={edit === "new" ? undefined : edit}
          onClose={() => setEdit(null)}
          onSave={async (body) => {
            await api(
              `${prefix}/sources${edit === "new" ? "" : `/${identifier(edit)}`}`,
              { method: edit === "new" ? "POST" : "PATCH", body },
            );
            sources.reload();
          }}
        />
      )}
      {detail && (
        <Details
          title="Сведения об источнике или задании"
          row={detail}
          close={() => setDetail(null)}
        />
      )}
    </section>
  );
}

const objectFields: InputSpec[] = [
  { name: "name", label: "Название", required: true, maxLength: 255 },
  {
    name: "dataType",
    label: "Тип данных",
    required: true,
    maxLength: 64,
    hint: "Например, TEXT, JSON, CSV",
  },
  { name: "category", label: "Категория", maxLength: 100 },
  { name: "ownerRef", label: "Владелец", maxLength: 255 },
  {
    name: "sizeBytes",
    label: "Объём (байт)",
    kind: "number",
    integer: true,
    min: 0,
  },
  {
    name: "recordCount",
    label: "Число записей",
    kind: "number",
    integer: true,
    min: 0,
  },
  {
    name: "createdAtSource",
    label: "Создан в источнике",
    kind: "datetime-local",
  },
  {
    name: "modifiedAtSource",
    label: "Изменён в источнике",
    kind: "datetime-local",
  },
  { name: "lastAccessedAt", label: "Последний доступ", kind: "datetime-local" },
  { name: "retentionUntil", label: "Хранить до", kind: "datetime-local" },
  {
    name: "checksumSha256",
    label: "SHA-256",
    maxLength: 64,
    minLength: 64,
    pattern: "[a-fA-F0-9]{64}",
  },
  {
    name: "versionNo",
    label: "Номер версии",
    kind: "number",
    min: 1,
    max: 2147483647,
    integer: true,
  },
  { name: "isDerived", label: "Производный объект", kind: "bool" },
  { name: "metadata", label: "Дополнительные метаданные (JSON)", kind: "json" },
];

export function CatalogPage() {
  const { hasRole } = useAuth();
  const editable = hasRole("ADMIN", "DATA_STEWARD");
  const initialSource =
    new URLSearchParams(window.location.search).get("sourceId") ?? "";
  const [query, setQuery] = useState<Query>(
    initialSource ? { sourceId: initialSource } : {},
  );
  const [edit, setEdit] = useState<Row | "new" | null>(null);
  const [detail, setDetail] = useState<Row | null>(null);
  const sources = useEcQuery<{ items: Row[] }>("/sources", {
    size: 100,
    includeInactive: true,
  });
  const rows = usePage<Row>("/data-objects", query);
  const action = useAction();
  const availableSources = sources.data?.items ?? [];
  const filterFields: InputSpec[] = [
    { name: "sourceId", label: "UUID источника", kind: "uuid" },
    { name: "name", label: "Название" },
    { name: "category", label: "Категория" },
    { name: "dataType", label: "Тип данных" },
    { name: "owner", label: "Владелец" },
    {
      name: "status",
      label: "Статус",
      kind: "select",
      options: options(objectStatuses),
    },
    { name: "includeInactive", label: "Включая неактивные", kind: "bool" },
    {
      name: "checksum",
      label: "SHA-256",
      maxLength: 64,
      pattern: "[a-fA-F0-9]{64}",
    },
    {
      name: "minSizeBytes",
      label: "Мин. размер (байт)",
      kind: "number",
      integer: true,
      min: 0,
    },
    {
      name: "maxSizeBytes",
      label: "Макс. размер (байт)",
      kind: "number",
      integer: true,
      min: 0,
    },
    { name: "createdFrom", label: "Создан с", kind: "datetime-local" },
    { name: "createdTo", label: "Создан до", kind: "datetime-local" },
    { name: "modifiedFrom", label: "Изменён с", kind: "datetime-local" },
    { name: "modifiedTo", label: "Изменён до", kind: "datetime-local" },
    { name: "lastAccessedFrom", label: "Доступ с", kind: "datetime-local" },
    { name: "lastAccessedTo", label: "Доступ до", kind: "datetime-local" },
    {
      name: "sort",
      label: "Сортировка",
      kind: "select",
      options: [
        { value: "name,asc", label: "Название А–Я" },
        { value: "name,desc", label: "Название Я–А" },
        { value: "sizeBytes,desc", label: "Сначала крупные" },
        { value: "updatedAt,desc", label: "Последние изменения" },
        { value: "lastAccessedAt,asc", label: "Давний доступ" },
      ],
    },
  ];
  const addFields: InputSpec[] = [
    {
      name: "sourceId",
      label: "Источник",
      kind: "select",
      options: sourceOptions(
        availableSources.filter((row) => row.status === "ACTIVE"),
      ),
      required: true,
      initial: String(query.sourceId ?? ""),
    },
    {
      name: "externalObjectId",
      label: "Внешний ID объекта",
      required: true,
      maxLength: 255,
    },
    ...objectFields,
    {
      name: "parentObjectId",
      label: "UUID родительского объекта",
      kind: "uuid",
    },
  ];
  const updateFields: InputSpec[] = [
    ...objectFields,
    {
      name: "status",
      label: "Статус",
      kind: "select",
      options: options(objectStatuses),
      required: true,
    },
  ];
  return (
    <section className="ec-section">
      <PageHeader
        title="Каталог данных"
        description="Поиск, классификация и управление метаданными объектов"
        actions={
          editable && (
            <Button
              disabled={
                sources.loading ||
                !availableSources.some((row) => row.status === "ACTIVE")
              }
              onClick={() => setEdit("new")}
            >
              Добавить объект
            </Button>
          )
        }
      />
      <ActionNotice action={action} />
      <ErrorNotice error={sources.error} retry={sources.reload} />
      {editable &&
        !sources.loading &&
        !availableSources.some((row) => row.status === "ACTIVE") && (
          <Notice kind="info">
            Для создания объекта нужен активный источник.{" "}
            <Link className="ec-link" to="/ecology/sources">
              Перейти к источникам
            </Link>
          </Notice>
        )}
      <Card title="Объекты данных">
        <Filters
          fields={filterFields}
          initial={initialSource ? { sourceId: initialSource } : {}}
          onApply={setQuery}
        />
        <PageTable
          result={rows}
          columns={[
            {
              label: "Название",
              render: (row) => (
                <Button
                  variant="ghost"
                  disabled={action.busy}
                  onClick={() =>
                    void action.perform(
                      () =>
                        api<Row>(`${prefix}/data-objects/${identifier(row)}`, {
                          query: { includeInactive: true },
                        }),
                      setDetail,
                      "",
                    )
                  }
                >
                  {text(row.name)}
                </Button>
              ),
            },
            {
              label: "Источник",
              render: (row) =>
                text(
                  availableSources.find((source) => source.id === row.sourceId)
                    ?.name ?? row.sourceId,
                ),
            },
            { label: "Тип", key: "dataType" },
            { label: "Категория", key: "category" },
            bytesColumn("Объём", "sizeBytes"),
            { label: "Записей", key: "recordCount" },
            dateColumn("Последний доступ", "lastAccessedAt"),
            statusColumn,
            ...(editable
              ? [
                  {
                    label: "Действия",
                    render: (row: Row) => (
                      <div className="actions">
                        <Button
                          variant="secondary"
                          disabled={action.busy}
                          onClick={() => setEdit(row)}
                        >
                          Изменить
                        </Button>
                        {row.status !== "INACTIVE" && (
                          <Button
                            variant="danger"
                            disabled={action.busy}
                            onClick={() => {
                              if (
                                window.confirm(
                                  `Отключить объект «${text(row.name)}»?`,
                                )
                              )
                                void action.perform(
                                  () =>
                                    api(
                                      `${prefix}/data-objects/${identifier(row)}`,
                                      { method: "DELETE" },
                                    ),
                                  rows.reload,
                                  "Объект отключён",
                                );
                            }}
                          >
                            Отключить
                          </Button>
                        )}
                      </div>
                    ),
                  },
                ]
              : []),
          ]}
        />
      </Card>
      {edit && (
        <EditDialog
          title={
            edit === "new" ? "Новый объект данных" : "Редактирование объекта"
          }
          fields={edit === "new" ? addFields : updateFields}
          record={edit === "new" ? undefined : edit}
          onClose={() => setEdit(null)}
          onSave={async (body) => {
            await api(
              `${prefix}/data-objects${edit === "new" ? "" : `/${identifier(edit)}`}`,
              { method: edit === "new" ? "POST" : "PATCH", body },
            );
            rows.reload();
          }}
        />
      )}
      {detail && (
        <Details
          title="Метаданные объекта"
          row={detail}
          close={() => setDetail(null)}
        />
      )}
    </section>
  );
}
