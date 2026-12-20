import { useEffect, useState } from "react";
import { Dialog, DialogTitle, DialogContent } from "@mui/material";
import { api, normalizePage, type Page } from "../../shared/api";
import {
  Button,
  Card,
  Empty,
  ErrorNotice,
  Field,
  Loading,
  PageHeader,
  Pagination,
  Status,
} from "../../shared/ui";
import { date } from "../../shared/format";
type Event = {
  id: string;
  actorUserId?: string;
  username?: string;
  eventType?: string;
  outcome?: string;
  action?: string;
  resourceType?: string;
  resourceId?: string;
  beforeState?: unknown;
  afterState?: unknown;
  details?: unknown;
  ip?: string;
  traceId?: string;
  occurredAt: string;
};
const tabs = [
  { label: "Авторизация", path: "/api/v1/audit/auth" },
  { label: "Мониторинг", path: "/api/v1/monitoring/audit/events" },
  { label: "Экология", path: "/api/v1/ecology/audit/events" },
];
const iso = (value: string) =>
  value ? new Date(value).toISOString() : undefined;
export function Audit() {
  const [tab, setTab] = useState(0),
    [page, setPage] = useState(0),
    [data, setData] = useState<Page<Event> | null>(null),
    [loading, setLoading] = useState(true),
    [error, setError] = useState<unknown>(null),
    [revision, setRevision] = useState(0),
    [actor, setActor] = useState(""),
    [action, setAction] = useState(""),
    [resourceType, setResourceType] = useState(""),
    [resourceId, setResourceId] = useState(""),
    [from, setFrom] = useState(""),
    [to, setTo] = useState(""),
    [selected, setSelected] = useState<Event | null>(null);
  const [query, setQuery] = useState<
    Record<string, string | number | undefined>
  >({});
  function filter() {
    try {
      const start = iso(from),
        end = iso(to);
      if (start && end && start > end)
        throw Error("Начало периода не может быть позже окончания");
      setQuery(
        tab === 0
          ? { eventType: action, userId: actor, from: start, to: end }
          : {
              actorUserId: actor,
              action,
              resourceType,
              resourceId,
              from: start,
              to: end,
            },
      );
      setPage(0);
    } catch (e) {
      setError(e);
    }
  }
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError(null);
    api(tabs[tab].path, {
      query: { ...query, page, size: 20 },
      signal: controller.signal,
    })
      .then((res) => {
        if (!controller.signal.aborted) setData(normalizePage<Event>(res));
      })
      .catch((e) => {
        if (!controller.signal.aborted) setError(e);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [tab, page, query, revision]);
  return (
    <>
      <PageHeader
        title="Журнал аудита"
        description="История действий пользователей и изменений объектов."
      />
      <div className="tabs" role="tablist" aria-label="Виды аудита">
        {tabs.map((item, index) => (
          <button
            type="button"
            role="tab"
            aria-selected={tab === index}
            key={item.path}
            onClick={() => {
              setTab(index);
              setPage(0);
              setActor("");
              setAction("");
              setResourceType("");
              setResourceId("");
              setQuery({});
              setFrom("");
              setTo("");
            }}
          >
            {item.label}
          </button>
        ))}
      </div>
      <Card>
        <form
          className="filter-row"
          onSubmit={(e) => {
            e.preventDefault();
            filter();
          }}
        >
          <Field
            label={tab === 0 ? "UUID пользователя" : "UUID автора действия"}
          >
            <input
              value={actor}
              onChange={(e) => setActor(e.target.value)}
              placeholder="UUID"
              pattern="[0-9a-fA-F-]{36}"
            />
          </Field>
          <Field label={tab === 0 ? "Тип события" : "Действие"}>
            <input
              value={action}
              onChange={(e) => setAction(e.target.value)}
              placeholder={tab === 0 ? "LOGIN_SUCCESS" : "CREATE"}
            />
          </Field>
          {tab !== 0 && (
            <>
              <Field label="Тип ресурса">
                <input
                  value={resourceType}
                  onChange={(e) => setResourceType(e.target.value)}
                />
              </Field>
              <Field label="UUID ресурса">
                <input
                  value={resourceId}
                  onChange={(e) => setResourceId(e.target.value)}
                  pattern="[0-9a-fA-F-]{36}"
                />
              </Field>
            </>
          )}
          <Field label="С">
            <input
              type="datetime-local"
              value={from}
              onChange={(e) => setFrom(e.target.value)}
            />
          </Field>
          <Field label="По">
            <input
              type="datetime-local"
              value={to}
              onChange={(e) => setTo(e.target.value)}
            />
          </Field>
          <Button type="submit">Найти</Button>
          <Button
            variant="secondary"
            onClick={() => {
              setQuery({});
              setPage(0);
              setActor("");
              setAction("");
              setResourceType("");
              setResourceId("");
              setFrom("");
              setTo("");
            }}
          >
            Сбросить
          </Button>
        </form>
        {loading ? (
          <Loading />
        ) : error !== null ? (
          <ErrorNotice
            error={error}
            onRetry={() => setRevision((v) => v + 1)}
          />
        ) : data?.items.length ? (
          <>
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Время</th>
                    <th>Действие</th>
                    <th>Пользователь</th>
                    {tab !== 0 ? <th>Ресурс</th> : <th>Результат</th>}
                    <th>IP</th>
                    <th></th>
                  </tr>
                </thead>
                <tbody>
                  {data.items.map((event) => (
                    <tr key={event.id}>
                      <td>{date(event.occurredAt)}</td>
                      <td>
                        <strong>
                          {event.eventType ?? event.action ?? "—"}
                        </strong>
                      </td>
                      <td>{event.username ?? event.actorUserId ?? "—"}</td>
                      {tab !== 0 ? (
                        <td>
                          {event.resourceType ?? "—"}
                          <small className="block muted">
                            {event.resourceId}
                          </small>
                        </td>
                      ) : (
                        <td>
                          <Status value={event.outcome ?? "—"} />
                        </td>
                      )}
                      <td>{event.ip ?? "—"}</td>
                      <td>
                        <Button
                          variant="ghost"
                          onClick={() => setSelected(event)}
                        >
                          Подробнее
                        </Button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={page}
              totalPages={data.totalPages}
              onChange={setPage}
            />
          </>
        ) : (
          <Empty message="События не найдены" />
        )}
      </Card>
      {selected && (
        <Dialog open onClose={() => setSelected(null)} maxWidth="md" fullWidth>
          <DialogTitle>Событие аудита</DialogTitle>
          <DialogContent>
            <dl className="detail-list">
              <dt>Идентификатор</dt>
              <dd>{selected.id}</dd>
              <dt>Время</dt>
              <dd>{date(selected.occurredAt)}</dd>
              <dt>Действие</dt>
              <dd>{selected.action ?? selected.eventType}</dd>
              <dt>Автор</dt>
              <dd>{selected.actorUserId ?? selected.username ?? "—"}</dd>
              <dt>Trace ID</dt>
              <dd>{selected.traceId ?? "—"}</dd>
            </dl>
            {tab === 0 ? (
              <>
                <h3>Детали</h3>
                <pre className="json-detail">
                  {JSON.stringify(selected.details ?? null, null, 2)}
                </pre>
              </>
            ) : (
              <div className="grid">
                <div>
                  <h3>До изменения</h3>
                  <pre className="json-detail">
                    {JSON.stringify(selected.beforeState ?? null, null, 2)}
                  </pre>
                </div>
                <div>
                  <h3>После изменения</h3>
                  <pre className="json-detail">
                    {JSON.stringify(selected.afterState ?? null, null, 2)}
                  </pre>
                </div>
              </div>
            )}
            <Button onClick={() => setSelected(null)}>Закрыть</Button>
          </DialogContent>
        </Dialog>
      )}
    </>
  );
}
