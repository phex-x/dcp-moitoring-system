import { useEffect, useRef, useState, type ReactNode } from "react";
import {
  api,
  ApiError,
  normalizePage,
  type Page,
  type RequestOptions,
} from "../../shared/api";
import { Button, Empty, Loading, Notice, Card } from "../../shared/ui";

export type Entity = { id: string; [key: string]: unknown };
export type Query = NonNullable<RequestOptions["query"]>;
export const prefix = "/api/v1";
export const infraStatuses = [
  "ACTIVE",
  "INACTIVE",
  "MAINTENANCE",
  "DECOMMISSIONED",
];
export const sourceStatuses = ["ACTIVE", "INACTIVE", "UNAVAILABLE"];
export const sourceTypes = ["SIMULATOR", "HTTP_API", "CSV", "POSTGRESQL"];
export const qualityStatuses = ["VALID", "WARNING", "INVALID"];
const labels: Record<string, string> = {
  ACTIVE: "Активен",
  INACTIVE: "Неактивен",
  MAINTENANCE: "Обслуживание",
  DECOMMISSIONED: "Списан",
  UNAVAILABLE: "Недоступен",
  SIMULATOR: "Симулятор",
  HTTP_API: "HTTP API",
  CSV: "CSV",
  POSTGRESQL: "PostgreSQL",
  VALID: "Надёжные",
  WARNING: "Предупреждение",
  INVALID: "Некорректные",
  PENDING: "В ожидании",
  RUNNING: "Выполняется",
  SUCCEEDED: "Успешно",
  PARTIAL_SUCCESS: "Частично успешно",
  FAILED: "Ошибка",
};
export const labelOf = (value: string) => labels[value] ?? value;
export const textOf = (value: unknown) =>
  value === null || value === undefined || value === ""
    ? "Нет данных"
    : String(value);
const formatter = new Intl.NumberFormat("ru-RU", { maximumFractionDigits: 2 });
export function num(value: unknown, unit = ""): string {
  if (value === null || value === undefined || value === "")
    return "Нет данных";
  const parsed = Number(value);
  return Number.isFinite(parsed)
    ? `${formatter.format(parsed)}${unit ? ` ${unit}` : ""}`
    : "Нет данных";
}
export function bytes(value: unknown): string {
  if (value === null || value === undefined) return "Нет данных";
  const n = Number(value);
  if (!Number.isFinite(n)) return "Нет данных";
  const units = ["Б", "КБ", "МБ", "ГБ", "ТБ", "ПБ"];
  const index =
    n <= 0
      ? 0
      : Math.min(
          units.length - 1,
          Math.max(0, Math.floor(Math.log(n) / Math.log(1000))),
        );
  return num(n / 1000 ** index, units[index]);
}
export const percent = (value: unknown) =>
  value === null || value === undefined
    ? "Нет данных"
    : num(Number(value) * 100, "%");
export function date(value: unknown): string {
  if (!value) return "Нет данных";
  const parsed = new Date(String(value));
  return Number.isNaN(parsed.getTime())
    ? "Нет данных"
    : parsed.toLocaleString("ru-RU", {
        dateStyle: "short",
        timeStyle: "short",
      });
}
export function localDate(value: string | Date): string {
  const d = new Date(value);
  return Number.isNaN(d.getTime())
    ? ""
    : new Date(d.getTime() - d.getTimezoneOffset() * 60000)
        .toISOString()
        .slice(0, 16);
}
export const isoDate = (value: string) => new Date(value).toISOString();
export const initialPeriod = () => ({
  from: localDate(new Date(Date.now() - 86400000)),
  to: localDate(new Date(Math.ceil(Date.now() / 60000) * 60000)),
});
export function periodError(
  from: string,
  to: string,
  maxDays?: number,
): string | null {
  const start = Date.parse(from),
    end = Date.parse(to);
  if (!Number.isFinite(start) || !Number.isFinite(end))
    return "Укажите начало и конец периода";
  if (start > end) return "Дата окончания должна быть не раньше начала";
  if (maxDays && end - start > maxDays * 86400000)
    return `Выберите период не более ${maxDays} дней`;
  return null;
}
export function errorText(error: unknown): string {
  if (error instanceof ApiError)
    return `${error.message}${error.traceId ? ` · ID запроса: ${error.traceId}` : ""}`;
  return error instanceof Error ? error.message : "Не удалось получить данные";
}
export function useLoad<T>(
  load: (signal: AbortSignal) => Promise<T>,
  key: string,
  enabled = true,
) {
  const loader = useRef(load);
  loader.current = load;
  const [revision, setRevision] = useState(0);
  const [state, setState] = useState<{
    data: T | null;
    error: unknown;
    loading: boolean;
  }>({ data: null, error: null, loading: enabled });
  useEffect(() => {
    if (!enabled) {
      setState({ data: null, error: null, loading: false });
      return;
    }
    const controller = new AbortController();
    setState({ data: null, error: null, loading: true });
    loader
      .current(controller.signal)
      .then((data) => {
        if (!controller.signal.aborted)
          setState({ data, error: null, loading: false });
      })
      .catch((error) => {
        if (!controller.signal.aborted)
          setState({ data: null, error, loading: false });
      });
    return () => controller.abort();
  }, [key, revision, enabled]);
  return { ...state, reload: () => setRevision((n) => n + 1) };
}
export async function listPage<T>(
  path: string,
  query: Query,
  signal?: AbortSignal,
): Promise<Page<T>> {
  return normalizePage<T>(await api<unknown>(prefix + path, { query, signal }));
}
export async function allEntities(
  path: string,
  signal?: AbortSignal,
): Promise<Entity[]> {
  const first = await listPage<Entity>(path, { page: 0, size: 100 }, signal);
  const result = [...first.items];
  for (let page = 1; page < first.totalPages; page++) {
    const next = await listPage<Entity>(path, { page, size: 100 }, signal);
    result.push(...next.items);
  }
  return result;
}
export function LoadState<T>({
  state,
  children,
  empty,
}: {
  state: {
    data: T | null;
    error: unknown;
    loading: boolean;
    reload: () => void;
  };
  children: (data: T) => ReactNode;
  empty?: string;
}) {
  if (state.loading) return <Loading />;
  if (state.error)
    return (
      <Notice kind="error">
        <div className="mon-error">
          {errorText(state.error)}
          <Button variant="secondary" onClick={state.reload}>
            Повторить
          </Button>
        </div>
      </Notice>
    );
  if (state.data === null) return <Empty message={empty ?? "Нет данных"} />;
  return <>{children(state.data)}</>;
}
export function Metric({
  label,
  value,
  note,
}: {
  label: string;
  value: ReactNode;
  note?: string;
}) {
  return (
    <Card className="mon-metric">
      <div className="mon-metric-label">{label}</div>
      <div className="mon-metric-value">{value}</div>
      {note && <small>{note}</small>}
    </Card>
  );
}
export function SelectEntity({
  value,
  onChange,
  entities,
  required = false,
  any = "Все",
  ariaLabel,
}: {
  value: string;
  onChange: (value: string) => void;
  entities: Entity[];
  required?: boolean;
  any?: string;
  ariaLabel?: string;
}) {
  return (
    <select
      aria-label={ariaLabel}
      value={value}
      onChange={(event) => onChange(event.target.value)}
      required={required}
    >
      <option value="">{required ? "Выберите…" : any}</option>
      {value && !entities.some((item) => item.id === value) && (
        <option value={value}>{value}</option>
      )}
      {entities.map((entity) => (
        <option key={entity.id} value={entity.id}>
          {String(entity.name ?? entity.hostname ?? entity.code ?? entity.id)}
          {entity.code && entity.name
            ? ` · ${entity.code}`
            : entity.assetTag
              ? ` · ${entity.assetTag}`
              : ""}
        </option>
      ))}
    </select>
  );
}
export function useMutation() {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [success, setSuccess] = useState("");
  const busy = useRef(false);
  async function run(work: () => Promise<string | void>) {
    if (busy.current) return false;
    busy.current = true;
    setPending(true);
    setError(null);
    setSuccess("");
    try {
      setSuccess((await work()) ?? "");
      return true;
    } catch (e) {
      setError(e);
      return false;
    } finally {
      busy.current = false;
      setPending(false);
    }
  }
  return {
    pending,
    error,
    success,
    run,
    clear: () => {
      setError(null);
      setSuccess("");
    },
  };
}
export function ActionNotice({
  mutation,
}: {
  mutation: ReturnType<typeof useMutation>;
}) {
  return (
    <>
      {mutation.error != null && (
        <Notice kind="error">{errorText(mutation.error)}</Notice>
      )}
      {mutation.success && <Notice kind="success">{mutation.success}</Notice>}
    </>
  );
}
