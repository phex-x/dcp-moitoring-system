import {
  useEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import {
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
} from "@mui/material";
import {
  api,
  ApiError,
  normalizePage,
  type RequestOptions,
  type Page,
} from "../../shared/api";
import {
  Button,
  Card,
  Field,
  Loading,
  Empty,
  Notice,
  Pagination,
  Status,
} from "../../shared/ui";

export const prefix = "/api/v1/ecology";
export type Row = Record<string, unknown>;
export type Query = NonNullable<RequestOptions["query"]>;
export type FormValues = Record<string, string>;
export const text = (value: unknown) =>
  value === null || value === undefined || value === ""
    ? "Нет данных"
    : String(value);
export const number = (value: unknown, digits = 2) =>
  typeof value === "number" && Number.isFinite(value)
    ? value.toLocaleString("ru-RU", { maximumFractionDigits: digits })
    : "Нет данных";
export const bytes = (value: unknown) =>
  typeof value === "number" && Number.isFinite(value)
    ? `${number(value / 1e9, 3)} ГБ`
    : "Нет данных";
export const percentage = (value: unknown) =>
  typeof value === "number" ? `${number(value * 100)} %` : "Нет данных";
export const energy = (value: unknown) =>
  typeof value === "number" ? `${number(value)} кВт·ч` : "Нет данных";
export const money = (value: unknown, currency: unknown) =>
  typeof value === "number"
    ? `${number(value)} ${typeof currency === "string" ? currency : ""}`.trim()
    : "Нет данных";
export const date = (value: unknown) =>
  typeof value === "string" && !Number.isNaN(Date.parse(value))
    ? new Date(value).toLocaleString("ru-RU")
    : "Нет данных";
export const identifier = (row: Row, key = "id") => String(row[key] ?? "");
export const localDateTime = (value: Date | string) => {
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime())
    ? ""
    : new Date(parsed.getTime() - parsed.getTimezoneOffset() * 60000)
        .toISOString()
        .slice(0, 16);
};
export const iso = (value: string) => new Date(value).toISOString();
const uuidPattern =
  "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";

export function ErrorNotice({
  error,
  retry,
}: {
  error: unknown;
  retry?: () => void;
}) {
  if (!error) return null;
  const info = error instanceof ApiError ? error : null;
  return (
    <Notice kind="error">
      <div>
        {error instanceof Error
          ? error.message
          : "Не удалось выполнить запрос."}
      </div>
      {info?.details != null && (
        <pre className="ec-json">
          {typeof info.details === "string"
            ? info.details
            : JSON.stringify(info.details, null, 2)}
        </pre>
      )}
      {info?.traceId && <small>Идентификатор запроса: {info.traceId}</small>}
      {retry && (
        <div>
          <Button variant="secondary" onClick={retry}>
            Повторить
          </Button>
        </div>
      )}
    </Notice>
  );
}

export function useEcQuery<T>(
  path: string | null,
  query: Query = {},
  allowMissing = false,
) {
  const queryKey = JSON.stringify(
    Object.fromEntries(
      Object.entries(query).filter(
        ([, value]) => value !== "" && value !== null && value !== undefined,
      ),
    ),
  );
  const [revision, setRevision] = useState(0);
  const key = `${path ?? ""}:${queryKey}`;
  const [state, setState] = useState<{
    key: string;
    data?: T;
    loading: boolean;
    error?: unknown;
  }>({ key, loading: Boolean(path) });
  useEffect(() => {
    if (!path) {
      setState({ key, loading: false });
      return;
    }
    const controller = new AbortController();
    let active = true;
    setState({ key, loading: true });
    api<T>(prefix + path, {
      query: JSON.parse(queryKey) as Query,
      signal: controller.signal,
    })
      .then((data) => {
        if (active) setState({ key, data, loading: false });
      })
      .catch((error) => {
        if (!active) return;
        if (allowMissing && error instanceof ApiError && error.status === 404)
          setState({ key, loading: false });
        else setState({ key, error, loading: false });
      });
    return () => {
      active = false;
      controller.abort();
    };
  }, [path, queryKey, revision, allowMissing, key]);
  return {
    data: state.key === key ? state.data : undefined,
    error: state.key === key ? state.error : undefined,
    loading: state.key === key ? state.loading : Boolean(path),
    reload: () => setRevision((value) => value + 1),
  };
}

export function usePage<T extends Row>(path: string | null, query: Query = {}) {
  const filterKey = `${path ?? ""}:${JSON.stringify(query)}`;
  const [position, setPosition] = useState({ key: "", page: 0 });
  const page = position.key === filterKey ? position.page : 0;
  const result = useEcQuery<unknown>(path, { ...query, page, size: 20 });
  return {
    ...result,
    data: result.data === undefined ? undefined : normalizePage<T>(result.data),
    page,
    setPage: (value: number) => setPosition({ key: filterKey, page: value }),
  };
}

export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();
  const [success, setSuccess] = useState("");
  const inFlight = useRef(false);
  const perform = async <T,>(
    task: () => Promise<T>,
    onDone?: (result: T) => void,
    message = "Изменения сохранены",
  ) => {
    if (inFlight.current) return false;
    inFlight.current = true;
    setBusy(true);
    setError(undefined);
    setSuccess("");
    try {
      const result = await task();
      onDone?.(result);
      if (message) setSuccess(message);
      return true;
    } catch (reason) {
      setError(reason);
      return false;
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  };
  return {
    busy,
    error,
    success,
    perform,
    clear: () => {
      setError(undefined);
      setSuccess("");
    },
  };
}
export function ActionNotice({
  action,
}: {
  action: ReturnType<typeof useAction>;
}) {
  return (
    <>
      <ErrorNotice error={action.error} />
      {action.success && <Notice kind="success">{action.success}</Notice>}
    </>
  );
}

export type Column = {
  label: string;
  key?: string;
  render?: (row: Row) => ReactNode;
};
export const statusColumn: Column = {
  label: "Статус",
  render: (row) => <Status value={text(row.status)} />,
};
export const dateColumn = (label: string, key: string): Column => ({
  label,
  render: (row) => date(row[key]),
});
export const bytesColumn = (label: string, key: string): Column => ({
  label,
  render: (row) => bytes(row[key]),
});
export const idColumn = (label: string, key = "id"): Column => ({
  label,
  render: (row) => (
    <code className="ec-id" title={text(row[key])}>
      {text(row[key])}
    </code>
  ),
});
export function Table({
  columns,
  rows,
  rowKey = "id",
}: {
  columns: Column[];
  rows: Row[];
  rowKey?: string;
}) {
  if (!rows.length)
    return <Empty message="Нет записей по выбранным условиям" />;
  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            {columns.map((column, i) => (
              <th key={`${column.label}-${i}`} scope="col">
                {column.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row, i) => (
            <tr key={String(row[rowKey] ?? i)}>
              {columns.map((column, j) => (
                <td key={j}>
                  {column.render
                    ? column.render(row)
                    : text(row[column.key ?? ""])}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
export function PageTable({
  result,
  columns,
  rowKey,
}: {
  result: {
    data?: Page<Row>;
    error?: unknown;
    loading: boolean;
    reload: () => void;
    page: number;
    setPage: (p: number) => void;
  };
  columns: Column[];
  rowKey?: string;
}) {
  return (
    <>
      <ErrorNotice error={result.error} retry={result.reload} />
      {result.loading ? (
        <Loading />
      ) : (
        result.data && (
          <>
            <div className="ec-table-summary">
              Всего: {number(result.data.totalElements, 0)}
            </div>
            <Table columns={columns} rows={result.data.items} rowKey={rowKey} />
            <Pagination
              page={result.page}
              totalPages={result.data.totalPages}
              onChange={result.setPage}
            />
          </>
        )
      )}
    </>
  );
}

export type InputSpec = {
  name: string;
  label: string;
  kind?:
    | "text"
    | "number"
    | "date"
    | "datetime-local"
    | "select"
    | "uuid"
    | "json"
    | "list"
    | "bool"
    | "textarea";
  required?: boolean;
  min?: number;
  max?: number;
  minLength?: number;
  maxLength?: number;
  pattern?: string;
  step?: string;
  options?: { value: string; label: string }[];
  initial?: string;
  hint?: string;
  integer?: boolean;
};
export const options = (values: string[]) =>
  values.map((value) => ({ value, label: value }));
export const sourceOptions = (rows: Row[]) =>
  rows.map((row) => ({
    value: identifier(row),
    label: String(row.name ?? row.id),
  }));
export function serialize(
  fields: InputSpec[],
  values: FormValues,
  previous?: FormValues,
): Row {
  const body: Row = {};
  for (const field of fields) {
    const value = (values[field.name] ?? "").trim();
    if (field.required && !value)
      throw new Error(`Заполните поле «${field.label}»`);
    if (!value || (previous && value === (previous[field.name] ?? "").trim()))
      continue;
    if (field.kind === "number") {
      const n = Number(value);
      if (
        !Number.isFinite(n) ||
        (field.integer && !Number.isSafeInteger(n)) ||
        (field.min !== undefined && n < field.min) ||
        (field.max !== undefined && n > field.max)
      )
        throw new Error(`Проверьте значение «${field.label}»`);
      body[field.name] = n;
    } else if (field.kind === "bool") body[field.name] = value === "true";
    else if (field.kind === "datetime-local") body[field.name] = iso(value);
    else if (field.kind === "json") {
      let parsed: unknown;
      try {
        parsed = JSON.parse(value);
      } catch {
        throw new Error(`«${field.label}» должно содержать корректный JSON`);
      }
      if (
        parsed === null ||
        typeof parsed !== "object" ||
        Array.isArray(parsed)
      )
        throw new Error(`«${field.label}» должно быть объектом JSON`);
      body[field.name] = parsed;
    } else if (field.kind === "list") {
      const list = [
        ...new Set(
          value
            .split(",")
            .map((part) => part.trim())
            .filter(Boolean),
        ),
      ];
      if (list.length > 32 || list.some((item) => item.length > 100))
        throw new Error(
          `Проверьте список «${field.label}» (до 32 значений по 100 символов)`,
        );
      body[field.name] = list;
    } else {
      if (
        (field.kind === "uuid" &&
          !new RegExp(`^${uuidPattern}$`).test(value)) ||
        (field.pattern && !new RegExp(`^(?:${field.pattern})$`).test(value))
      )
        throw new Error(`Проверьте формат «${field.label}»`);
      body[field.name] = value;
    }
  }
  return body;
}
function initialValues(fields: InputSpec[], record?: Row): FormValues {
  return Object.fromEntries(
    fields.map((field) => {
      const value = record?.[field.name];
      return [
        field.name,
        value === null || value === undefined
          ? (field.initial ?? "")
          : field.kind === "datetime-local"
            ? localDateTime(String(value))
            : field.kind === "json"
              ? JSON.stringify(value, null, 2)
              : field.kind === "list" && Array.isArray(value)
                ? value.join(", ")
                : String(value),
      ];
    }),
  );
}
export function Inputs({
  fields,
  values,
  onChange,
}: {
  fields: InputSpec[];
  values: FormValues;
  onChange: (value: FormValues) => void;
}) {
  return (
    <div className="form-grid">
      {fields.map((field) => {
        const value = values[field.name] ?? "";
        const change = (next: string) =>
          onChange({ ...values, [field.name]: next });
        return (
          <Field key={field.name} label={field.label}>
            {field.kind === "select" || field.kind === "bool" ? (
              <select
                aria-label={field.label}
                value={value}
                required={field.required}
                onChange={(event) => change(event.target.value)}
              >
                <option value="">
                  {field.required ? "Выберите значение" : "Не указано"}
                </option>
                {(field.kind === "bool"
                  ? [
                      { value: "true", label: "Да" },
                      { value: "false", label: "Нет" },
                    ]
                  : (field.options ?? [])
                ).map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </select>
            ) : field.kind === "json" || field.kind === "textarea" ? (
              <textarea
                aria-label={field.label}
                rows={4}
                value={value}
                required={field.required}
                maxLength={field.maxLength}
                onChange={(event) => change(event.target.value)}
              />
            ) : (
              <input
                aria-label={field.label}
                type={
                  field.kind === "number" ||
                  field.kind === "date" ||
                  field.kind === "datetime-local"
                    ? field.kind
                    : "text"
                }
                value={value}
                required={field.required}
                min={field.min}
                max={field.max}
                step={
                  field.step ??
                  (field.integer
                    ? "1"
                    : field.kind === "number"
                      ? "any"
                      : undefined)
                }
                minLength={field.minLength}
                maxLength={field.maxLength}
                pattern={field.kind === "uuid" ? uuidPattern : field.pattern}
                onChange={(event) => change(event.target.value)}
              />
            )}
            {field.hint && <small>{field.hint}</small>}
          </Field>
        );
      })}
    </div>
  );
}
export function EditDialog({
  title,
  fields,
  record,
  onClose,
  onSave,
}: {
  title: string;
  fields: InputSpec[];
  record?: Row;
  onClose: () => void;
  onSave: (body: Row) => Promise<void>;
}) {
  const [original] = useState(() => initialValues(fields, record));
  const [values, setValues] = useState(original);
  const action = useAction();
  const submit = (event: FormEvent) => {
    event.preventDefault();
    void action.perform(
      async () => {
        const body = serialize(fields, values, record ? original : undefined);
        if (record && Object.keys(body).length === 0)
          throw new Error("Нет изменений для сохранения");
        await onSave(body);
      },
      onClose,
      "",
    );
  };
  return (
    <Dialog
      open
      onClose={() => !action.busy && onClose()}
      fullWidth
      maxWidth="md"
      aria-labelledby="ec-form-title"
    >
      <DialogTitle id="ec-form-title">{title}</DialogTitle>
      <form onSubmit={submit}>
        <DialogContent>
          <ErrorNotice error={action.error} />
          <Inputs fields={fields} values={values} onChange={setValues} />
        </DialogContent>
        <DialogActions>
          <Button
            variant="secondary"
            type="button"
            disabled={action.busy}
            onClick={onClose}
          >
            Отмена
          </Button>
          <Button disabled={action.busy} type="submit">
            {action.busy ? "Сохранение…" : "Сохранить"}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
export function Filters({
  fields,
  onApply,
  initial = {},
}: {
  fields: InputSpec[];
  initial?: FormValues;
  onApply: (query: Query) => void;
}) {
  const [values, setValues] = useState<FormValues>(initial);
  const [error, setError] = useState<unknown>();
  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        try {
          onApply(serialize(fields, values) as Query);
          setError(undefined);
        } catch (reason) {
          setError(reason);
        }
      }}
    >
      <ErrorNotice error={error} />
      <Inputs fields={fields} values={values} onChange={setValues} />
      <div className="actions">
        <Button type="submit" variant="secondary">
          Применить фильтры
        </Button>
        <Button
          type="button"
          variant="ghost"
          onClick={() => {
            setValues({});
            onApply({});
            setError(undefined);
          }}
        >
          Сбросить
        </Button>
      </div>
    </form>
  );
}
export function Details({
  title,
  row,
  close,
}: {
  title: string;
  row: Row;
  close: () => void;
}) {
  return (
    <Dialog open onClose={close} maxWidth="md" fullWidth>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <pre className="ec-json">{JSON.stringify(row, null, 2)}</pre>
      </DialogContent>
      <DialogActions>
        <Button variant="secondary" onClick={close}>
          Закрыть
        </Button>
      </DialogActions>
    </Dialog>
  );
}
export function Stat({
  label,
  value,
  note,
}: {
  label: string;
  value: ReactNode;
  note?: string;
}) {
  return (
    <Card className="ec-stat">
      <span className="ec-stat-label">{label}</span>
      <strong>{value}</strong>
      {note && <small>{note}</small>}
    </Card>
  );
}
export function ScopeField({
  selected,
  onChange,
  canBrowse,
  disabled = false,
}: {
  selected: string;
  onChange: (value: string) => void;
  canBrowse: boolean;
  disabled?: boolean;
}) {
  const sources = useEcQuery<Page<Row>>(canBrowse ? "/sources" : null, {
    size: 100,
  });
  const [draft, setDraft] = useState(selected);
  const [manual, setManual] = useState(
    !canBrowse ||
      Boolean(
        selected && !sources.data?.items.some((row) => row.id === selected),
      ),
  );
  return (
    <form
      className="ec-scope"
      onSubmit={(event) => {
        event.preventDefault();
        if (!disabled) onChange(draft.trim());
      }}
    >
      <Field label="Источник данных">
        {canBrowse && !manual ? (
          <select
            aria-label="Источник данных"
            disabled={disabled}
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
          >
            <option value="">Все источники</option>
            {sources.data?.items.map((source) => (
              <option key={identifier(source)} value={identifier(source)}>
                {text(source.name)}
              </option>
            ))}
          </select>
        ) : (
          <input
            aria-label="UUID источника (необязательно)"
            disabled={disabled}
            placeholder="UUID источника или все"
            pattern={uuidPattern}
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
          />
        )}
      </Field>
      {canBrowse && (
        <Button
          variant="ghost"
          disabled={disabled}
          type="button"
          onClick={() => setManual((value) => !value)}
        >
          {manual ? "Выбрать из списка" : "Ввести UUID"}
        </Button>
      )}
      <Button variant="secondary" type="submit" disabled={disabled}>
        Выбрать
      </Button>
      <ErrorNotice error={sources.error} retry={sources.reload} />
    </form>
  );
}
