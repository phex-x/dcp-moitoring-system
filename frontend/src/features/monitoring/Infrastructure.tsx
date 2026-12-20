import { useState } from "react";
import { Dialog, DialogContent, DialogTitle } from "@mui/material";
import { api, ApiError } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import {
  Button,
  Card,
  Empty,
  Field,
  Loading,
  Notice,
  PageHeader,
  Pagination,
  Status,
} from "../../shared/ui";
import {
  ActionNotice,
  allEntities,
  date,
  infraStatuses,
  isoDate,
  labelOf,
  listPage,
  LoadState,
  localDate,
  num,
  prefix,
  SelectEntity,
  sourceStatuses,
  sourceTypes,
  textOf,
  useLoad,
  useMutation,
  type Entity,
} from "./common";

type Kind = "data-centers" | "racks" | "servers" | "sources";
type FieldConfig = {
  key: string;
  label: string;
  required?: boolean;
  type?: "text" | "number" | "datetime-local";
  options?: string[];
  relation?: Kind;
  maxLength?: number;
  min?: number;
  max?: number;
  integer?: boolean;
  default?: string;
  unit?: string;
};
type Config = {
  title: string;
  singular: string;
  primary: string;
  fields: FieldConfig[];
  columns: string[];
};
const statusField = (
  options = infraStatuses,
  required = false,
): FieldConfig => ({
  key: "status",
  label: "Статус",
  options,
  default: "ACTIVE",
  required,
});
const schema: Record<Kind, Config> = {
  "data-centers": {
    title: "Центры обработки данных",
    singular: "ЦОД",
    primary: "name",
    columns: ["code", "name", "location", "pueTarget", "status"],
    fields: [
      { key: "code", label: "Код", required: true, maxLength: 32 },
      { key: "name", label: "Название", required: true, maxLength: 150 },
      { key: "location", label: "Местоположение", maxLength: 255 },
      { key: "timezone", label: "Часовой пояс", maxLength: 64 },
      {
        key: "pueTarget",
        label: "Целевое PUE",
        type: "number",
        min: 1,
        max: 10,
      },
      statusField(infraStatuses, true),
    ],
  },
  racks: {
    title: "Стойки",
    singular: "стойку",
    primary: "name",
    columns: ["code", "name", "dataCenterId", "powerCapacityW", "status"],
    fields: [
      {
        key: "dataCenterId",
        label: "ЦОД",
        relation: "data-centers",
        required: true,
      },
      { key: "code", label: "Код стойки", maxLength: 32, required: true },
      { key: "name", label: "Название", maxLength: 150, required: true },
      {
        key: "powerCapacityW",
        label: "Допустимая мощность, Вт",
        type: "number",
        min: 0,
        unit: "Вт",
      },
      statusField(),
    ],
  },
  servers: {
    title: "Серверы",
    singular: "сервер",
    primary: "hostname",
    columns: ["hostname", "assetTag", "rackId", "ratedPowerW", "status"],
    fields: [
      { key: "rackId", label: "Стойка", relation: "racks", required: true },
      { key: "hostname", label: "Имя хоста", maxLength: 120, required: true },
      {
        key: "assetTag",
        label: "Инвентарный номер",
        maxLength: 64,
        required: true,
      },
      { key: "vendor", label: "Производитель", maxLength: 100 },
      { key: "model", label: "Модель", maxLength: 100 },
      {
        key: "cpuCores",
        label: "Ядра CPU",
        type: "number",
        min: 1,
        integer: true,
      },
      { key: "ramGb", label: "RAM, ГБ", type: "number", min: 0, unit: "ГБ" },
      {
        key: "ratedPowerW",
        label: "Номинальная мощность, Вт",
        type: "number",
        min: 0,
        unit: "Вт",
      },
      { key: "installedAt", label: "Время установки", type: "datetime-local" },
      statusField(),
    ],
  },
  sources: {
    title: "Источники измерений",
    singular: "источник",
    primary: "name",
    columns: [
      "name",
      "dataCenterId",
      "type",
      "pollIntervalSec",
      "status",
      "lastSuccessAt",
      "lastError",
    ],
    fields: [
      {
        key: "dataCenterId",
        label: "ЦОД",
        relation: "data-centers",
        required: true,
      },
      { key: "name", label: "Название", maxLength: 150, required: true },
      {
        key: "type",
        label: "Тип",
        options: sourceTypes,
        default: "SIMULATOR",
        required: true,
      },
      { key: "endpoint", label: "Адрес источника", maxLength: 500 },
      {
        key: "pollIntervalSec",
        label: "Интервал опроса, с",
        type: "number",
        min: 1,
        max: 86400,
        integer: true,
        unit: "с",
      },
      statusField(sourceStatuses, true),
    ],
  },
};
const extraLabels: Record<string, string> = {
  lastSuccessAt: "Последний успешный сбор",
  lastErrorAt: "Время ошибки",
  lastError: "Последняя ошибка",
  id: "UUID",
  createdAt: "Создано",
  updatedAt: "Обновлено",
};
function titleFor(config: Config, key: string) {
  return (
    config.fields.find((field) => field.key === key)?.label ??
    extraLabels[key] ??
    key
  );
}
const referenceName = (entity: Entity) =>
  String(entity.name ?? entity.hostname ?? entity.code ?? entity.id);
function displayValue(
  config: Config,
  key: string,
  value: unknown,
  references: Entity[],
) {
  const field = config.fields.find((item) => item.key === key);
  if (key === "status" && value) return <Status value={String(value)} />;
  if (field?.options && value) return labelOf(String(value));
  if (field?.relation && value) {
    const found = references.find((item) => item.id === value);
    return (
      <a
        className="mon-link"
        href={`/${field.relation}?id=${encodeURIComponent(String(value))}`}
      >
        {found ? referenceName(found) : String(value)}
      </a>
    );
  }
  if (field?.type === "datetime-local" || key.endsWith("At"))
    return date(value);
  if (field?.type === "number") return num(value, field.unit);
  return textOf(value);
}
function initialForm(config: Config, existing?: Entity) {
  return Object.fromEntries(
    config.fields.map((field) => {
      const value = existing?.[field.key];
      return [
        field.key,
        value == null
          ? existing
            ? ""
            : (field.default ?? "")
          : field.type === "datetime-local"
            ? localDate(String(value))
            : String(value),
      ];
    }),
  );
}
function Editor({
  kind,
  row,
  refs,
  close,
  saved,
}: {
  kind: Kind;
  row?: Entity;
  refs: Entity[];
  close: () => void;
  saved: () => void;
}) {
  const config = schema[kind];
  const [values, setValues] = useState(initialForm(config, row));
  const initial = initialForm(config, row);
  const mutation = useMutation();
  const update = (key: string, value: string) =>
    setValues((prev) => ({ ...prev, [key]: value }));
  async function submit() {
    await mutation.run(async () => {
      const body: Record<string, unknown> = {};
      for (const field of config.fields) {
        const raw = values[field.key]?.trim() ?? "";
        if (row && values[field.key] === initial[field.key]) continue;
        if (!raw) {
          if (
            field.required ||
            (kind === "sources" &&
              field.key === "endpoint" &&
              values.type !== "SIMULATOR")
          )
            throw new Error(`Укажите поле «${field.label}»`);
          if (
            row &&
            !field.options &&
            !field.relation &&
            (!field.type || field.type === "text")
          )
            body[field.key] = "";
          continue;
        }
        if (field.type === "number") {
          const parsed = Number(raw);
          if (
            !Number.isFinite(parsed) ||
            (field.integer && !Number.isInteger(parsed)) ||
            (field.min !== undefined && parsed < field.min) ||
            (field.max !== undefined && parsed > field.max)
          )
            throw new Error(`Неверное значение поля «${field.label}»`);
          body[field.key] = parsed;
        } else
          body[field.key] =
            field.type === "datetime-local" ? isoDate(raw) : raw;
      }
      if (
        kind === "sources" &&
        values.type !== "SIMULATOR" &&
        !values.endpoint?.trim()
      )
        throw new Error("Для внешнего источника укажите адрес");
      if (!row || Object.keys(body).length)
        await api(prefix + "/" + kind + (row ? `/${row.id}` : ""), {
          method: row ? "PATCH" : "POST",
          body,
        });
      saved();
      close();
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
        {row
          ? `Изменить: ${referenceName(row)}`
          : `Добавить ${config.singular}`}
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
          <div className="form-grid">
            {config.fields.map((field) => (
              <Field
                label={field.label + (field.required ? " *" : "")}
                key={field.key}
              >
                {field.options ? (
                  <select
                    required={field.required}
                    value={values[field.key]}
                    onChange={(event) => update(field.key, event.target.value)}
                  >
                    <option value="">Выберите…</option>
                    {field.options.map((value) => (
                      <option key={value} value={value}>
                        {labelOf(value)}
                      </option>
                    ))}
                  </select>
                ) : field.relation ? (
                  <SelectEntity
                    entities={refs}
                    value={values[field.key]}
                    onChange={(value) => update(field.key, value)}
                    required={field.required}
                  />
                ) : (
                  <input
                    type={field.type ?? "text"}
                    value={values[field.key]}
                    required={
                      field.required ||
                      (kind === "sources" &&
                        field.key === "endpoint" &&
                        values.type !== "SIMULATOR")
                    }
                    maxLength={field.maxLength}
                    min={field.min}
                    max={field.max}
                    step={
                      field.type === "number"
                        ? field.integer
                          ? "1"
                          : "any"
                        : undefined
                    }
                    onChange={(event) => update(field.key, event.target.value)}
                  />
                )}
              </Field>
            ))}
          </div>
          <div className="mon-form-actions">
            <Button
              variant="secondary"
              type="button"
              disabled={mutation.pending}
              onClick={close}
            >
              Отмена
            </Button>
            <Button type="submit" disabled={mutation.pending}>
              {mutation.pending ? "Сохранение…" : "Сохранить"}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
interface Job extends Entity {
  sourceId: string;
  startedAt: string;
  finishedAt: string | null;
  recordsReceived: number;
  recordsSaved: number;
  recordsRejected: number;
  status: string;
  errorMessage: string | null;
}
function Jobs({ source }: { source: Entity }) {
  const [page, setPage] = useState(0);
  const jobs = useLoad(
    (signal) =>
      listPage<Job>(
        "/collector/jobs",
        { sourceId: source.id, page, size: 20, sort: "startedAt,desc" },
        signal,
      ),
    `${source.id}/${page}`,
  );
  return (
    <LoadState state={jobs}>
      {(data) => (
        <>
          <div className="mon-view-switch">
            <Button variant="secondary" onClick={jobs.reload}>
              Обновить журнал
            </Button>
          </div>
          {data.items.length ? (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Начало</th>
                    <th>Завершение</th>
                    <th>Статус</th>
                    <th>Получено / сохранено / отклонено</th>
                    <th>Ошибка</th>
                  </tr>
                </thead>
                <tbody>
                  {data.items.map((job) => (
                    <tr key={job.id}>
                      <td>{date(job.startedAt)}</td>
                      <td>{date(job.finishedAt)}</td>
                      <td>
                        <Status value={job.status} />
                      </td>
                      <td>
                        {job.recordsReceived} / {job.recordsSaved} /{" "}
                        {job.recordsRejected}
                      </td>
                      <td>{textOf(job.errorMessage)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : (
            <Empty message="Сборы ещё не запускались" />
          )}
          <Pagination
            page={page}
            totalPages={data.totalPages}
            onChange={setPage}
          />
        </>
      )}
    </LoadState>
  );
}
function SourceActions({
  entity,
  saved,
}: {
  entity: Entity;
  saved: () => void;
}) {
  const [samples, setSamples] = useState("1");
  const [currentStatus, setCurrentStatus] = useState(String(entity.status));
  const [outcome, setOutcome] = useState<{
    kind: "success" | "error" | "info";
    text: string;
  } | null>(null);
  const mutation = useMutation();
  async function perform(action: "test" | "sync") {
    setOutcome(null);
    await mutation.run(async () => {
      if (action === "test") {
        const result = await api<{
          available: boolean;
          message: string;
          checkedAt: string;
        }>(prefix + `/sources/${entity.id}/test`, { method: "POST" });
        setCurrentStatus(result.available ? "ACTIVE" : "UNAVAILABLE");
        setOutcome({
          kind: result.available ? "success" : "error",
          text: `${result.available ? "Источник доступен" : "Источник недоступен"} · ${textOf(result.message)} · ${date(result.checkedAt)}`,
        });
      } else {
        const amount = Number(samples);
        if (!Number.isInteger(amount) || amount < 1 || amount > 100)
          throw new Error("Количество измерений должно быть от 1 до 100");
        const job = await api<Job>(prefix + `/sources/${entity.id}/sync`, {
          method: "POST",
          body: { samplesPerServer: amount },
        });
        if (job.status === "FAILED") setCurrentStatus("UNAVAILABLE");
        setOutcome({
          kind:
            job.status === "SUCCEEDED"
              ? "success"
              : job.status === "FAILED"
                ? "error"
                : "info",
          text: `${labelOf(job.status)}. Получено: ${job.recordsReceived}; сохранено: ${job.recordsSaved}; отклонено: ${job.recordsRejected}.${job.errorMessage ? ` ${job.errorMessage}` : ""}`,
        });
      }
      saved();
    });
  }
  return (
    <>
      <ActionNotice mutation={mutation} />
      {outcome && <Notice kind={outcome.kind}>{outcome.text}</Notice>}
      <div className="mon-view-switch">
        <span className="mon-small">Текущий статус источника</span>
        <Status value={currentStatus} />
      </div>
      <div className="mon-toolbar">
        <Button
          variant="secondary"
          disabled={mutation.pending || currentStatus === "INACTIVE"}
          onClick={() => void perform("test")}
        >
          Проверить подключение
        </Button>
        <Field label="Измерений на сервер">
          <input
            type="number"
            min="1"
            max="100"
            step="1"
            value={samples}
            onChange={(e) => setSamples(e.target.value)}
          />
        </Field>
        <Button
          disabled={mutation.pending || currentStatus !== "ACTIVE"}
          onClick={() => void perform("sync")}
        >
          {mutation.pending ? "Выполняется…" : "Синхронизировать"}
        </Button>
      </div>
    </>
  );
}
function Latest({ id }: { id: string }) {
  const latest = useLoad(async (signal) => {
    try {
      return await api<Record<string, unknown>>(
        prefix + `/ecology/monitoring/server-latest/${id}`,
        { signal },
      );
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  }, id);
  return (
    <Card title="Последнее измерение (Kafka)">
      <LoadState state={latest} empty="Данные ещё не поступили через Kafka">
        {(value) => (
          <dl className="mon-detail">
            <dt>Время</dt>
            <dd>{date(value.measuredAt)}</dd>
            <dt>Мощность</dt>
            <dd>{num(value.powerW, "Вт")}</dd>
            <dt>Энергия</dt>
            <dd>{num(value.energyIntervalKwh, "кВт·ч")}</dd>
            <dt>Качество</dt>
            <dd>
              <Status value={String(value.qualityStatus)} />
            </dd>
            <dt>ID измерения</dt>
            <dd>{textOf(value.measurementId)}</dd>
          </dl>
        )}
      </LoadState>
      <Button variant="secondary" onClick={latest.reload}>
        Обновить
      </Button>
    </Card>
  );
}
function Detail({
  kind,
  id,
  refs,
  writable,
  close,
  saved,
}: {
  kind: Kind;
  id: string;
  refs: Entity[];
  writable: boolean;
  close: () => void;
  saved: () => void;
}) {
  const config = schema[kind];
  const detail = useLoad(
    (signal) => api<Entity>(prefix + `/${kind}/${id}`, { signal }),
    id,
  );
  const [jobsRev, setJobsRev] = useState(0);
  return (
    <Dialog open onClose={close} maxWidth="md" fullWidth>
      <DialogTitle>
        Карточка: {detail.data ? referenceName(detail.data) : config.title}
      </DialogTitle>
      <DialogContent>
        <LoadState state={detail}>
          {(row) => (
            <>
              <dl className="mon-detail">
                {[
                  "id",
                  ...config.fields.map((field) => field.key),
                  ...Object.keys(extraLabels).filter(
                    (key) => key !== "id" && key in row,
                  ),
                ].map((key) => (
                  <div key={key} style={{ display: "contents" }}>
                    <dt>{titleFor(config, key)}</dt>
                    <dd>{displayValue(config, key, row[key], refs)}</dd>
                  </div>
                ))}
              </dl>
              <div className="mon-view-switch">
                {kind === "data-centers" && (
                  <>
                    <a className="mon-link" href={`/racks?parentId=${id}`}>
                      Стойки ЦОД →
                    </a>
                    <a className="mon-link" href={`/sources?parentId=${id}`}>
                      Источники ЦОД →
                    </a>
                  </>
                )}
                {kind === "racks" && (
                  <a className="mon-link" href={`/servers?parentId=${id}`}>
                    Серверы стойки →
                  </a>
                )}
                {kind === "servers" && (
                  <a className="mon-link" href={`/measurements?serverId=${id}`}>
                    Измерения сервера →
                  </a>
                )}
              </div>
              {kind === "sources" && (
                <>
                  {writable && (
                    <SourceActions
                      entity={row}
                      saved={() => {
                        saved();
                        setJobsRev((value) => value + 1);
                      }}
                    />
                  )}
                  <Card title="Журнал сборов">
                    <Jobs key={jobsRev} source={row} />
                  </Card>
                </>
              )}
              {kind === "servers" && <Latest id={id} />}
            </>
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

export function Infrastructure({ kind }: { kind: Kind }) {
  const config = schema[kind];
  const { hasRole } = useAuth();
  const writable = hasRole("ADMIN", "STORAGE_ADMIN");
  const url = new URLSearchParams(location.search);
  const scope = url.get("parentId") ?? "";
  const [page, setPage] = useState(0);
  const [sort, setSort] = useState(`${config.primary},asc`);
  const [search, setSearch] = useState("");
  const [editor, setEditor] = useState<{ row?: Entity } | null>(null);
  const [detail, setDetail] = useState(url.get("id") ?? "");
  const [confirm, setConfirm] = useState<Entity | null>(null);
  const mutation = useMutation();
  const relation = config.fields.find((field) => field.relation);
  const references = useLoad(
    (signal) =>
      relation?.relation
        ? allEntities(`/${relation.relation}`, signal)
        : Promise.resolve([]),
    relation?.relation ?? "none",
  );
  const rows = useLoad(async (signal) => {
    if (!scope || !relation)
      return listPage<Entity>(`/${kind}`, { page, size: 20, sort }, signal);
    const items = (await allEntities(`/${kind}`, signal)).filter(
      (row) => row[relation.key] === scope,
    );
    const [field, direction] = sort.split(",");
    items.sort(
      (a, b) =>
        String(a[field] ?? "").localeCompare(String(b[field] ?? ""), "ru") *
        (direction === "desc" ? -1 : 1),
    );
    return {
      items: items.slice(page * 20, (page + 1) * 20),
      page,
      size: 20,
      totalPages: Math.ceil(items.length / 20),
      totalElements: items.length,
    };
  }, `${kind}/${scope}/${page}/${sort}`);
  const saved = () => {
    rows.reload();
    references.reload();
  };
  function deactivate() {
    if (!confirm) return;
    void mutation.run(async () => {
      await api(prefix + `/${kind}/${confirm.id}`, { method: "DELETE" });
      setConfirm(null);
      saved();
      return "Запись деактивирована";
    });
  }
  return (
    <>
      <PageHeader
        title={config.title}
        description={
          kind === "sources"
            ? "Сбор телеметрии и диагностика подключений"
            : "Активы вычислительной инфраструктуры"
        }
        actions={
          writable ? (
            <Button onClick={() => setEditor({})}>
              Добавить {config.singular}
            </Button>
          ) : undefined
        }
      />
      <Card>
        <ActionNotice mutation={mutation} />
        {scope && (
          <Notice kind="info">
            Связанные записи:{" "}
            {references.data?.find((item) => item.id === scope)
              ? referenceName(
                  references.data.find((item) => item.id === scope)!,
                )
              : scope}{" "}
            ·{" "}
            <a href={`/${kind}`} className="mon-link">
              Все записи
            </a>
          </Notice>
        )}
        {references.error != null && (
          <Notice kind="error">
            Не удалось загрузить связанные сущности.{" "}
            <Button variant="secondary" onClick={references.reload}>
              Повторить
            </Button>
          </Notice>
        )}
        <div className="mon-toolbar">
          <Field label="Поиск на странице">
            <input
              value={search}
              onChange={(event) => setSearch(event.target.value)}
              placeholder="Название, код…"
            />
          </Field>
          <Field label="Сортировка">
            <select
              value={sort}
              onChange={(event) => {
                setSort(event.target.value);
                setPage(0);
              }}
            >
              <option value={`${config.primary},asc`}>Название А–Я</option>
              <option value={`${config.primary},desc`}>Название Я–А</option>
              <option value="status,asc">Статус</option>
            </select>
          </Field>
          <Button variant="secondary" onClick={saved}>
            Обновить
          </Button>
        </div>
        <LoadState state={rows}>
          {(data) => {
            const matches = data.items.filter((item) =>
              Object.values(item).some((value) =>
                String(value ?? "")
                  .toLocaleLowerCase("ru")
                  .includes(search.toLocaleLowerCase("ru")),
              ),
            );
            return (
              <>
                <p className="mon-small">Всего записей: {data.totalElements}</p>
                {matches.length ? (
                  <div className="table-wrap">
                    <table>
                      <thead>
                        <tr>
                          {config.columns.map((key) => (
                            <th key={key}>{titleFor(config, key)}</th>
                          ))}
                          <th>Действия</th>
                        </tr>
                      </thead>
                      <tbody>
                        {matches.map((row) => (
                          <tr key={row.id}>
                            {config.columns.map((key) => (
                              <td key={key}>
                                {key === config.primary ? (
                                  <button
                                    className="mon-link"
                                    onClick={() => setDetail(row.id)}
                                  >
                                    {textOf(row[key])}
                                  </button>
                                ) : (
                                  displayValue(
                                    config,
                                    key,
                                    row[key],
                                    references.data ?? [],
                                  )
                                )}
                              </td>
                            ))}
                            <td>
                              <div className="mon-table-actions">
                                <Button
                                  variant="ghost"
                                  onClick={() => setDetail(row.id)}
                                >
                                  {kind === "sources" ? "Сборы" : "Открыть"}
                                </Button>
                                {writable && (
                                  <>
                                    <Button
                                      variant="secondary"
                                      onClick={() => setEditor({ row })}
                                    >
                                      Изменить
                                    </Button>
                                    {row.status !== "INACTIVE" &&
                                      row.status !== "DECOMMISSIONED" && (
                                        <Button
                                          variant="danger"
                                          disabled={mutation.pending}
                                          onClick={() => {
                                            mutation.clear();
                                            setConfirm(row);
                                          }}
                                        >
                                          Деактивировать
                                        </Button>
                                      )}
                                  </>
                                )}
                              </div>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                ) : (
                  <Empty
                    message={
                      search
                        ? "На этой странице совпадений нет"
                        : "Нет записей. Добавьте первую."
                    }
                  />
                )}
                <Pagination
                  page={page}
                  totalPages={data.totalPages}
                  onChange={setPage}
                />
              </>
            );
          }}
        </LoadState>
      </Card>
      {editor &&
        (references.loading ? (
          <Dialog open onClose={() => setEditor(null)}>
            <DialogContent>
              <Loading />
            </DialogContent>
          </Dialog>
        ) : (
          <Editor
            kind={kind}
            row={editor.row}
            refs={references.data ?? []}
            close={() => setEditor(null)}
            saved={saved}
          />
        ))}
      {detail && (
        <Detail
          kind={kind}
          id={detail}
          refs={references.data ?? []}
          writable={writable}
          close={() => setDetail("")}
          saved={saved}
        />
      )}
      {confirm && (
        <Dialog
          open
          onClose={mutation.pending ? undefined : () => setConfirm(null)}
          maxWidth="xs"
          fullWidth
        >
          <DialogTitle>Деактивация записи</DialogTitle>
          <DialogContent>
            <p>Деактивировать «{referenceName(confirm)}»?</p>
            <ActionNotice mutation={mutation} />
            <div className="mon-form-actions">
              <Button
                variant="secondary"
                disabled={mutation.pending}
                onClick={() => setConfirm(null)}
              >
                Отмена
              </Button>
              <Button
                variant="danger"
                disabled={mutation.pending}
                onClick={deactivate}
              >
                Деактивировать
              </Button>
            </div>
          </DialogContent>
        </Dialog>
      )}
    </>
  );
}
