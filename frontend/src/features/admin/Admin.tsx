import { useEffect, useState, type FormEvent } from "react";
import { Dialog, DialogContent, DialogTitle } from "@mui/material";
import {
  api,
  normalizePage,
  type Page,
  type Role,
  type User,
} from "../../shared/api";
import {
  Button,
  Card,
  Empty,
  ErrorNotice,
  Field,
  Loading,
  Notice,
  PageHeader,
  Pagination,
  Status,
} from "../../shared/ui";
import { date } from "../../shared/format";
type RoleInfo = { code: Role; name: string; description: string };
type Edit = { mode: "create" | "edit" | "roles"; user?: User };
export function Admin() {
  const [page, setPage] = useState(0),
    [search, setSearch] = useState(""),
    [status, setStatus] = useState(""),
    [sort, setSort] = useState("username,asc"),
    [revision, setRevision] = useState(0);
  const [users, setUsers] = useState<Page<User> | null>(null),
    [roleList, setRoleList] = useState<RoleInfo[]>([]),
    [loading, setLoading] = useState(true),
    [error, setError] = useState<unknown>(null),
    [roleError, setRoleError] = useState<unknown>(null),
    [message, setMessage] = useState(""),
    [edit, setEdit] = useState<Edit | null>(null),
    [pending, setPending] = useState(false),
    [actionError, setActionError] = useState<unknown>(null);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError(null);
    api("/api/v1/users", {
      query: { page, size: 20, search, status, sort },
      signal: controller.signal,
    })
      .then((response) => {
        if (!controller.signal.aborted) setUsers(normalizePage<User>(response));
      })
      .catch((e) => {
        if (!controller.signal.aborted) setError(e);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [page, search, status, sort, revision]);
  useEffect(() => {
    const controller = new AbortController();
    setRoleError(null);
    api<RoleInfo[]>("/api/v1/roles", { signal: controller.signal })
      .then(setRoleList)
      .catch((e) => {
        if (!controller.signal.aborted) setRoleError(e);
      });
    return () => controller.abort();
  }, [revision]);
  const reload = () => setRevision((v) => v + 1);
  function open(mode: Edit["mode"], user?: User) {
    setActionError(null);
    setEdit({ mode, user });
  }
  async function block(user: User) {
    const blocking = user.status === "ACTIVE";
    if (
      !window.confirm(
        `${blocking ? "Заблокировать" : "Разблокировать"} пользователя ${user.username}?`,
      )
    )
      return;
    setPending(true);
    setActionError(null);
    try {
      const reason = blocking
        ? window.prompt("Причина блокировки (необязательно)", "")
        : null;
      if (blocking && reason === null) return;
      if (reason && reason.length > 500) {
        throw new Error("Причина не должна превышать 500 символов");
      }
      await api(`/api/v1/users/${user.id}/${blocking ? "block" : "unblock"}`, {
        method: "POST",
        body: blocking && reason ? { reason } : undefined,
      });
      setMessage("Статус пользователя обновлён.");
      reload();
    } catch (e) {
      setActionError(e);
    } finally {
      setPending(false);
    }
  }
  return (
    <>
      <PageHeader
        title="Пользователи"
        description="Учётные записи, роли и доступ к системе."
        actions={
          <Button
            onClick={() => open("create")}
            disabled={pending || !roleList.length}
          >
            Добавить пользователя
          </Button>
        }
      />
      <Card>
        <div className="filter-row">
          <Field label="Поиск">
            <input
              placeholder="Логин, email или имя"
              value={search}
              onChange={(e) => {
                setSearch(e.target.value);
                setPage(0);
              }}
            />
          </Field>
          <Field label="Статус">
            <select
              value={status}
              onChange={(e) => {
                setStatus(e.target.value);
                setPage(0);
              }}
            >
              <option value="">Все</option>
              <option value="ACTIVE">Активные</option>
              <option value="BLOCKED">Заблокированные</option>
            </select>
          </Field>
          <Field label="Сортировка">
            <select
              value={sort}
              onChange={(e) => {
                setSort(e.target.value);
                setPage(0);
              }}
            >
              <option value="username,asc">Логин А–Я</option>
              <option value="username,desc">Логин Я–А</option>
              <option value="createdAt,desc">Новые сначала</option>
              <option value="createdAt,asc">Старые сначала</option>
            </select>
          </Field>
        </div>
        {message && <Notice kind="success">{message}</Notice>}
        {roleError !== null && (
          <ErrorNotice error={roleError} onRetry={reload} />
        )}{" "}
        {!edit && actionError !== null && <ErrorNotice error={actionError} />}{" "}
        {loading ? (
          <Loading />
        ) : error !== null ? (
          <ErrorNotice error={error} onRetry={reload} />
        ) : users?.items.length ? (
          <>
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Пользователь</th>
                    <th>Email</th>
                    <th>Роли</th>
                    <th>Статус</th>
                    <th>Последний вход</th>
                    <th>Действия</th>
                  </tr>
                </thead>
                <tbody>
                  {users.items.map((user) => (
                    <tr key={user.id}>
                      <td>
                        <strong>{user.username}</strong>
                        <small className="muted block">
                          {[user.firstName, user.lastName]
                            .filter(Boolean)
                            .join(" ")}
                        </small>
                      </td>
                      <td>{user.email ?? "—"}</td>
                      <td>
                        <div className="role-chips">
                          {user.roles.map((role) => (
                            <span key={role}>{role}</span>
                          ))}
                        </div>
                      </td>
                      <td>
                        <Status value={user.status ?? "—"} />
                      </td>
                      <td>{date(user.lastLoginAt)}</td>
                      <td>
                        <div className="actions">
                          <Button
                            variant="ghost"
                            disabled={pending}
                            onClick={() => open("edit", user)}
                          >
                            Изменить
                          </Button>
                          <Button
                            variant="ghost"
                            disabled={pending || !roleList.length}
                            onClick={() => open("roles", user)}
                          >
                            Роли
                          </Button>
                          <Button
                            variant={
                              user.status === "ACTIVE" ? "danger" : "secondary"
                            }
                            disabled={pending}
                            onClick={() => block(user)}
                          >
                            {user.status === "ACTIVE"
                              ? "Блокировать"
                              : "Разблокировать"}
                          </Button>
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={page}
              totalPages={users.totalPages}
              onChange={setPage}
            />
          </>
        ) : (
          <Empty message="Пользователи не найдены" />
        )}
      </Card>
      {edit && (
        <UserDialog
          key={`${edit.mode}-${edit.user?.id ?? "new"}`}
          edit={edit}
          roles={roleList}
          onClose={() => setEdit(null)}
          onSaved={() => {
            setEdit(null);
            setMessage("Изменения сохранены.");
            reload();
          }}
        />
      )}
    </>
  );
}
function UserDialog({
  edit,
  roles,
  onClose,
  onSaved,
}: {
  edit: Edit;
  roles: RoleInfo[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const user = edit.user;
  const [username, setUsername] = useState(user?.username ?? ""),
    [email, setEmail] = useState(user?.email ?? ""),
    [firstName, setFirstName] = useState(user?.firstName ?? ""),
    [lastName, setLastName] = useState(user?.lastName ?? ""),
    [password, setPassword] = useState(""),
    [chosen, setChosen] = useState<Role[]>(user?.roles ?? ["USER"]),
    [pending, setPending] = useState(false),
    [error, setError] = useState<unknown>(null);
  async function submit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    setPending(true);
    try {
      if (edit.mode === "create") {
        if (!chosen.length) throw Error("Выберите минимум одну роль.");
        await api("/api/v1/users", {
          method: "POST",
          body: {
            username,
            email,
            firstName,
            lastName,
            password,
            roles: chosen,
          },
        });
      } else if (edit.mode === "roles") {
        if (!chosen.length) throw Error("Выберите минимум одну роль.");
        await api(`/api/v1/users/${user!.id}/roles`, {
          method: "PUT",
          body: { roles: chosen },
        });
      } else {
        const body: Record<string, string> = {};
        if (email !== user?.email) body.email = email;
        if (firstName !== user?.firstName) body.firstName = firstName;
        if (lastName !== user?.lastName) body.lastName = lastName;
        if (Object.keys(body).length)
          await api(`/api/v1/users/${user!.id}`, { method: "PATCH", body });
      }
      onSaved();
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  }
  return (
    <Dialog
      open
      onClose={pending ? undefined : onClose}
      fullWidth
      maxWidth="sm"
    >
      <DialogTitle>
        {edit.mode === "create"
          ? "Новый пользователь"
          : edit.mode === "roles"
            ? `Роли · ${user?.username}`
            : `Редактирование · ${user?.username}`}
      </DialogTitle>
      <DialogContent>
        <form onSubmit={submit} className="form-grid">
          {error !== null && <ErrorNotice error={error} />}{" "}
          {edit.mode !== "roles" && (
            <>
              {edit.mode === "create" && (
                <Field label="Логин">
                  <input
                    required
                    maxLength={64}
                    pattern="[A-Za-z0-9._\-]+"
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                  />
                </Field>
              )}
              <Field label="Email">
                <input
                  required
                  type="email"
                  maxLength={254}
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                />
              </Field>
              <Field label="Имя">
                <input
                  required
                  maxLength={100}
                  value={firstName}
                  onChange={(e) => setFirstName(e.target.value)}
                />
              </Field>
              <Field label="Фамилия">
                <input
                  required
                  maxLength={100}
                  value={lastName}
                  onChange={(e) => setLastName(e.target.value)}
                />
              </Field>
              {edit.mode === "create" && (
                <Field label="Пароль (12–128 символов)">
                  <input
                    required
                    type="password"
                    autoComplete="new-password"
                    minLength={12}
                    maxLength={128}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                  />
                </Field>
              )}
            </>
          )}
          {edit.mode !== "edit" && (
            <fieldset className="role-checks">
              <legend>Роли</legend>
              {roles.map((role) => (
                <label key={role.code}>
                  <input
                    type="checkbox"
                    checked={chosen.includes(role.code)}
                    onChange={(e) =>
                      setChosen((values) =>
                        e.target.checked
                          ? [...values, role.code]
                          : values.filter((v) => v !== role.code),
                      )
                    }
                  />
                  <span>
                    <strong>{role.code}</strong>
                    <small>{role.description ?? role.name}</small>
                  </span>
                </label>
              ))}
            </fieldset>
          )}
          <div className="actions">
            <Button variant="secondary" disabled={pending} onClick={onClose}>
              Отмена
            </Button>
            <Button type="submit" disabled={pending}>
              {pending ? "Сохранение…" : "Сохранить"}
            </Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
  );
}
