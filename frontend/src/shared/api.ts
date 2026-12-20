export type Role =
  | "ADMIN"
  | "STORAGE_ADMIN"
  | "DATA_STEWARD"
  | "AUDITOR"
  | "USER";
export type User = {
  id: string;
  username: string;
  roles: Role[];
  email?: string;
  firstName?: string;
  lastName?: string;
  status?: string;
  createdAt?: string;
  updatedAt?: string;
  lastLoginAt?: string | null;
};
export type RequestOptions = {
  method?: string;
  query?: Record<string, string | number | boolean | null | undefined>;
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal;
};
export type Page<T> = {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
};
type TokenResponse = { accessToken: string; refreshToken: string; user: User };
export class ApiError extends Error {
  status: number;
  code?: string;
  traceId?: string;
  details?: unknown;
  constructor(
    message: string,
    status: number,
    code?: string,
    traceId?: string,
    details?: unknown,
  ) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.traceId = traceId;
    this.details = details;
  }
}
const base = (import.meta.env?.VITE_API_BASE_URL ?? "").replace(/\/$/, "");
const storageKey = "dcp.refresh";
let accessToken: string | null = null,
  refreshToken: string | null = null,
  user: User | null = null,
  sessionVersion = 0;
try {
  refreshToken = sessionStorage.getItem(storageKey);
} catch {
  /* browser storage may be disabled */
}
let refreshPromise: Promise<boolean> | null = null;
const listeners = new Set<() => void>();
export function getSession() {
  return user;
}
export function subscribeSession(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
function publish() {
  for (const notify of listeners) notify();
}
function saveToken(value: TokenResponse) {
  accessToken = value.accessToken;
  refreshToken = value.refreshToken;
  user = value.user;
  try {
    sessionStorage.setItem(storageKey, value.refreshToken);
  } catch {
    /* memory-only session */
  }
  publish();
}
function clearSession() {
  sessionVersion++;
  accessToken = null;
  refreshToken = null;
  user = null;
  refreshPromise = null;
  try {
    sessionStorage.removeItem(storageKey);
  } catch {
    /* storage unavailable */
  }
  publish();
}
function requestId() {
  return (
    globalThis.crypto?.randomUUID?.() ??
    `dcp-${Date.now()}-${Math.random().toString(36).slice(2)}`
  );
}
function fallbackMessage(status: number) {
  return (
    (
      {
        400: "Проверьте параметры запроса",
        401: "Войдите в систему",
        403: "Недостаточно прав",
        404: "Ресурс не найден",
        409: "Конфликт данных",
        429: "Слишком много запросов. Повторите позже.",
        503: "Сервис временно недоступен",
      } as Record<number, string>
    )[status] ?? `Ошибка запроса (${status})`
  );
}
async function request<T>(
  path: string,
  options: RequestOptions = {},
  token: string | null = accessToken,
): Promise<T> {
  if (!path.startsWith("/api/v1/")) throw new Error("Недопустимый путь API");
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(options.query ?? {})) {
    if (value !== null && value !== undefined && value !== "")
      params.set(key, String(value));
  }
  const headers: Record<string, string> = {
    Accept: "application/json",
    "X-Request-Id": requestId(),
    ...options.headers,
  };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (options.body !== undefined) headers["Content-Type"] = "application/json";
  let response: Response;
  try {
    response = await fetch(`${base}${path}${params.size ? "?" + params : ""}`, {
      method: options.method ?? "GET",
      headers,
      body:
        options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError")
      throw error;
    throw new ApiError(
      "Не удалось подключиться к серверу. Повторите запрос.",
      0,
    );
  }
  if (response.status === 204) return undefined as T;
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    const detail =
      typeof data?.message === "string"
        ? data.message
        : typeof data?.detail === "string"
          ? data.detail
          : fallbackMessage(response.status);
    throw new ApiError(
      detail,
      response.status,
      data?.code,
      data?.traceId ?? response.headers.get("X-Request-Id") ?? undefined,
      data?.details,
    );
  }
  return data as T;
}
function refreshSession(): Promise<boolean> {
  if (refreshPromise) return refreshPromise;
  if (!refreshToken) return Promise.resolve(false);
  const version = sessionVersion,
    token = refreshToken;
  const pending = request<TokenResponse>(
    "/api/v1/auth/refresh",
    { method: "POST", body: { refreshToken: token } },
    null,
  )
    .then((value) => {
      if (sessionVersion !== version) return false;
      saveToken(value);
      return true;
    })
    .catch(() => {
      if (sessionVersion === version) clearSession();
      return false;
    })
    .finally(() => {
      if (refreshPromise === pending) refreshPromise = null;
    });
  refreshPromise = pending;
  return pending;
}
export async function api<T>(
  path: string,
  options: RequestOptions = {},
): Promise<T> {
  const token = accessToken,
    version = sessionVersion;
  const isPublic = [
    "/api/v1/auth/login",
    "/api/v1/auth/register",
    "/api/v1/auth/refresh",
  ].includes(path);
  try {
    return await request<T>(path, options, isPublic ? null : token);
  } catch (error) {
    if (
      !(error instanceof ApiError) ||
      error.status !== 401 ||
      isPublic ||
      version !== sessionVersion ||
      !refreshToken
    )
      throw error;
    if (options.signal?.aborted)
      throw new DOMException("Aborted", "AbortError");
    if (token === accessToken && !(await refreshSession())) throw error;
    if (version !== sessionVersion || !accessToken) throw error;
    try {
      return await request<T>(path, options);
    } catch (retry) {
      if (
        retry instanceof ApiError &&
        retry.status === 401 &&
        version === sessionVersion
      )
        clearSession();
      throw retry;
    }
  }
}
export async function loginSession(username: string, password: string) {
  clearSession();
  const version = sessionVersion;
  const value = await request<TokenResponse>(
    "/api/v1/auth/login",
    { method: "POST", body: { username, password } },
    null,
  );
  if (version === sessionVersion) saveToken(value);
}
export async function restoreSession() {
  if (refreshToken && !accessToken) await refreshSession();
}
export async function logoutSession() {
  // Wait for an already rotating refresh token before revoking the current one.
  if (refreshPromise) await refreshPromise;
  const token = accessToken,
    refresh = refreshToken;
  clearSession();
  if (token && refresh)
    await request(
      "/api/v1/auth/logout",
      { method: "POST", body: { refreshToken: refresh } },
      token,
    ).catch(() => undefined);
}
export function normalizePage<T>(response: unknown): Page<T> {
  if (Array.isArray(response))
    return {
      items: response as T[],
      page: 0,
      size: response.length,
      totalElements: response.length,
      totalPages: response.length ? 1 : 0,
    };
  const data = (response ?? {}) as Record<string, unknown>;
  const items = (
    Array.isArray(data.items)
      ? data.items
      : Array.isArray(data.content)
        ? data.content
        : []
  ) as T[];
  return {
    items,
    page: Number(data.page ?? data.number ?? 0),
    size: Number(data.size ?? items.length),
    totalElements: Number(data.totalElements ?? items.length),
    totalPages: Number(data.totalPages ?? (items.length ? 1 : 0)),
  };
}
