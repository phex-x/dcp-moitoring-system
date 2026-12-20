import { useState } from "react";
import { api } from "../../shared/api";
import { useAuth } from "../../shared/auth";
import { Button, Card, Notice, PageHeader } from "../../shared/ui";
import {
  ActionNotice,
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

const policyFields: InputSpec[] = [
  { name: "name", label: "Название политики", required: true, maxLength: 120 },
  { name: "category", label: "Категория объектов", maxLength: 100 },
  {
    name: "retentionDays",
    label: "Хранить, дней",
    kind: "number",
    integer: true,
    min: 1,
    max: 36500,
    required: true,
    initial: "30",
  },
  {
    name: "archiveAfterDays",
    label: "Архивировать через, дней",
    kind: "number",
    integer: true,
    min: 0,
    max: 36500,
  },
  {
    name: "deleteAfterDays",
    label: "Удалить через, дней",
    kind: "number",
    integer: true,
    min: 1,
    max: 36500,
  },
  {
    name: "approvalRequired",
    label: "Требуется согласование",
    kind: "bool",
    initial: "true",
  },
  { name: "active", label: "Политика активна", kind: "bool", initial: "true" },
];
export function RetentionPage() {
  const { hasRole } = useAuth();
  const writer = hasRole("ADMIN", "DATA_STEWARD");
  const executor = hasRole("ADMIN", "STORAGE_ADMIN");
  const [policyQuery, setPolicyQuery] = useState<Query>({});
  const [actionQuery, setActionQuery] = useState<Query>({});
  const [edit, setEdit] = useState<Row | "new" | null>(null);
  const [detail, setDetail] = useState<Row | null>(null);
  const [evaluation, setEvaluation] = useState<Row | null>(null);
  const [execution, setExecution] = useState<Row | null>(null);
  const policies = usePage<Row>(
    writer ? "/retention-policies" : null,
    policyQuery,
  );
  const actions = usePage<Row>("/retention/actions", actionQuery);
  const sources = useEcQuery<{ items: Row[] }>(writer ? "/sources" : null, {
    size: 100,
  });
  const permittedSources = (sources.data?.items ?? []).filter(
    (row) =>
      row.status === "ACTIVE" &&
      row.type === "OTHER" &&
      row.externalRef === "demo://default",
  );
  const action = useAction();
  const save = async (body: Row) => {
    const merged = edit === "new" ? body : { ...edit, ...body };
    const archive = merged.archiveAfterDays,
      deletion = merged.deleteAfterDays;
    if (archive == null && deletion == null)
      throw new Error("Укажите срок архивации или удаления");
    if (deletion != null && Number(deletion) < Number(merged.retentionDays))
      throw new Error("Срок удаления не может быть меньше срока хранения");
    if (
      archive != null &&
      deletion != null &&
      Number(archive) > Number(deletion)
    )
      throw new Error("Срок архивации должен быть не позже удаления");
    await api(
      `${prefix}/retention-policies${edit === "new" ? "" : `/${identifier(edit ?? {})}`}`,
      { method: edit === "new" ? "POST" : "PATCH", body },
    );
    policies.reload();
    actions.reload();
  };
  const evaluate = (row: Row) => {
    setEvaluation(null);
    void action.perform(
      () =>
        api<Row>(`${prefix}/retention/evaluate`, {
          method: "POST",
          body: { policyId: identifier(row) },
        }),
      (result) => {
        setEvaluation(result);
        actions.reload();
      },
      "Оценка политики завершена",
    );
  };
  const transition = (row: Row, command: "approve" | "execute") => {
    const label = row.action === "DELETE" ? "удаление" : "архивирование";
    const message =
      command === "approve"
        ? `Согласовать ${label} объекта ${text(row.objectId)}?`
        : `Выполнить ${label} объекта ${text(row.objectId)}?`;
    if (!window.confirm(message)) return;
    setExecution(null);
    void action.perform(
      () =>
        api<Row>(`${prefix}/retention/actions/${identifier(row)}/${command}`, {
          method: "POST",
        }),
      (result) => {
        setExecution(result);
        actions.reload();
      },
      "Статус действия обновлён",
    );
  };
  return (
    <section className="ec-section">
      <PageHeader
        title="Политики хранения"
        description="Сроки хранения, оценка кандидатов, согласование и выполнение действий"
        actions={
          writer && (
            <Button
              disabled={action.busy || !permittedSources.length}
              onClick={() => setEdit("new")}
            >
              Создать политику
            </Button>
          )
        }
      />
      <ActionNotice action={action} />
      <Notice kind="info">
        Исполнение архивирования и удаления поддерживается для управляемых
        демонстрационных объектов. Оценка политики создаёт кандидатов,
        согласование и исполнение доступны согласно роли.
      </Notice>
      {writer && (
        <Card title="Политики">
          <ErrorNotice error={sources.error} retry={sources.reload} />
          {!sources.loading && !permittedSources.length && (
            <Notice>
              Для политики нужен активный управляемый источник OTHER с адресом
              demo://default.
            </Notice>
          )}
          <Filters
            fields={[
              {
                name: "sourceId",
                label: "Источник",
                kind: "select",
                options: sourceOptions(sources.data?.items ?? []),
              },
            ]}
            onApply={setPolicyQuery}
          />
          <PageTable
            result={policies}
            columns={[
              {
                label: "Название",
                render: (row) => (
                  <Button variant="ghost" onClick={() => setDetail(row)}>
                    {text(row.name)}
                  </Button>
                ),
              },
              idColumn("Источник", "sourceId"),
              { label: "Категория", key: "category" },
              { label: "Хранение, дней", key: "retentionDays" },
              { label: "Архив, дней", key: "archiveAfterDays" },
              { label: "Удаление, дней", key: "deleteAfterDays" },
              {
                label: "Согласование",
                render: (row) => (row.approvalRequired ? "Требуется" : "Нет"),
              },
              {
                label: "Активна",
                render: (row) => (row.active ? "Да" : "Нет"),
              },
              { label: "Версия", key: "version" },
              {
                label: "Действия",
                render: (row) => (
                  <div className="actions">
                    <Button
                      variant="secondary"
                      disabled={action.busy}
                      onClick={() => setEdit(row)}
                    >
                      Изменить
                    </Button>
                    {row.active === true && (
                      <Button
                        disabled={action.busy}
                        onClick={() => evaluate(row)}
                      >
                        Оценить
                      </Button>
                    )}
                  </div>
                ),
              },
            ]}
          />
          {evaluation && (
            <Notice kind="success">
              Проверено: {text(evaluation.scannedCount)} · создано:{" "}
              {text(evaluation.createdCount)} · повторно использовано:{" "}
              {text(evaluation.reusedCount)} · отменено:{" "}
              {text(evaluation.cancelledCount)}
            </Notice>
          )}
        </Card>
      )}
      <Card title="Действия хранения">
        <Filters
          fields={[
            { name: "sourceId", label: "UUID источника", kind: "uuid" },
            { name: "policyId", label: "UUID политики", kind: "uuid" },
            {
              name: "status",
              label: "Статус",
              kind: "select",
              options: options([
                "PENDING_APPROVAL",
                "APPROVED",
                "EXECUTED",
                "CANCELLED",
              ]),
            },
          ]}
          onApply={setActionQuery}
        />
        <PageTable
          result={actions}
          columns={[
            idColumn("Объект", "objectId"),
            {
              label: "Действие",
              render: (row) =>
                row.action === "DELETE" ? "Удаление" : "Архивирование",
            },
            statusColumn,
            idColumn("Политика", "policyId"),
            dateColumn("Создан", "createdAt"),
            dateColumn("Согласован", "approvedAt"),
            dateColumn("Выполнен", "executedAt"),
            { label: "Результат", key: "result" },
            {
              label: "Управление",
              render: (row) => (
                <div className="actions">
                  <Button variant="ghost" onClick={() => setDetail(row)}>
                    Детали
                  </Button>
                  {executor && row.status === "PENDING_APPROVAL" && (
                    <Button
                      disabled={action.busy}
                      onClick={() => transition(row, "approve")}
                    >
                      Согласовать
                    </Button>
                  )}
                  {executor && row.status === "APPROVED" && (
                    <Button
                      variant={row.action === "DELETE" ? "danger" : "primary"}
                      disabled={action.busy}
                      onClick={() => transition(row, "execute")}
                    >
                      Выполнить
                    </Button>
                  )}
                </div>
              ),
            },
          ]}
        />
        {execution && (
          <Notice kind="success">
            Действие {text(execution.id)}: {text(execution.status)} ·{" "}
            {text(execution.result)}
          </Notice>
        )}
      </Card>
      {edit && (
        <EditDialog
          title={edit === "new" ? "Новая политика" : "Изменить политику"}
          fields={
            edit === "new"
              ? [
                  {
                    name: "sourceId",
                    label: "Источник",
                    kind: "select",
                    required: true,
                    options: sourceOptions(permittedSources),
                  },
                  ...policyFields,
                ]
              : policyFields
          }
          record={edit === "new" ? undefined : edit}
          onClose={() => setEdit(null)}
          onSave={save}
        />
      )}
      {detail && (
        <Details
          title="Сведения о политике или действии"
          row={detail}
          close={() => setDetail(null)}
        />
      )}
    </section>
  );
}
