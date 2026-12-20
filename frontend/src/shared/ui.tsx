import type { ButtonHTMLAttributes, ReactNode } from "react";
import {
  Alert,
  Box,
  Button as MuiButton,
  Chip,
  CircularProgress,
  Paper,
  Typography,
} from "@mui/material";
import { ApiError } from "./api";
export function Button({
  variant = "primary",
  children,
  ...props
}: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: "primary" | "secondary" | "danger" | "ghost";
}) {
  return (
    <MuiButton
      {...props}
      type={props.type ?? "button"}
      variant={
        variant === "primary" || variant === "danger"
          ? "contained"
          : variant === "ghost"
            ? "text"
            : "outlined"
      }
      color={variant === "danger" ? "error" : "primary"}
      disableElevation
    >
      {children}
    </MuiButton>
  );
}
export function Card({
  title,
  children,
  className,
}: {
  title?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <Paper variant="outlined" className={`card ${className ?? ""}`}>
      <div>
        {title && (
          <Typography component="h2" variant="h6" className="card-title">
            {title}
          </Typography>
        )}
        {children}
      </div>
    </Paper>
  );
}
export function Field({
  label,
  children,
  error,
}: {
  label: ReactNode;
  children: ReactNode;
  error?: ReactNode;
}) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
      {error && <small className="field-error">{error}</small>}
    </label>
  );
}
const statusLabels: Record<string, string> = {
  ACTIVE: "Активен",
  INACTIVE: "Неактивен",
  BLOCKED: "Заблокирован",
  MAINTENANCE: "Обслуживание",
  DECOMMISSIONED: "Выведен",
  UNAVAILABLE: "Недоступен",
  SUCCESS: "Успешно",
  SUCCEEDED: "Успешно",
  FAILURE: "Ошибка",
  FAILED: "Ошибка",
  PARTIAL_SUCCESS: "Частично",
  PENDING_APPROVAL: "Ожидает согласования",
  APPROVED: "Согласован",
  EXECUTED: "Выполнен",
  CANCELLED: "Отменён",
  OPEN: "Открыта",
  APPLIED: "Применена",
  ARCHIVED: "Архив",
  VALID: "Валидно",
  INVALID: "Невалидно",
  RUNNING: "Выполняется",
};
export function Status({ value }: { value: string }) {
  const type = [
    "ACTIVE",
    "SUCCESS",
    "SUCCEEDED",
    "APPROVED",
    "EXECUTED",
    "APPLIED",
    "VALID",
  ].includes(value)
    ? "success"
    : ["FAILED", "FAILURE", "BLOCKED", "UNAVAILABLE", "INVALID"].includes(value)
      ? "error"
      : ["PENDING_APPROVAL", "MAINTENANCE", "PARTIAL_SUCCESS", "OPEN"].includes(
            value,
          )
        ? "warning"
        : "default";
  return (
    <Chip
      size="small"
      color={type}
      variant="outlined"
      label={statusLabels[value] ?? value ?? "—"}
    />
  );
}
export function Notice({
  kind = "info",
  children,
}: {
  kind?: "error" | "success" | "info";
  children: ReactNode;
}) {
  return (
    <Alert severity={kind} sx={{ my: 1.5 }}>
      {children}
    </Alert>
  );
}
export function ErrorNotice({
  error,
  onRetry,
}: {
  error: unknown;
  onRetry?: () => void;
}) {
  return (
    <Notice kind="error">
      <div>
        {error instanceof Error ? error.message : "Не удалось загрузить данные"}
      </div>
      {error instanceof ApiError && error.traceId && (
        <small>Идентификатор запроса: {error.traceId}</small>
      )}
      {error instanceof ApiError && error.details != null && (
        <pre className="error-details">
          {JSON.stringify(error.details, null, 2)}
        </pre>
      )}
      {onRetry && (
        <Button variant="ghost" onClick={onRetry}>
          Повторить
        </Button>
      )}
    </Notice>
  );
}
export function PageHeader({
  title,
  description,
  actions,
}: {
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <header className="page-header">
      <div>
        <Typography component="h1" variant="h4">
          {title}
        </Typography>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className="actions">{actions}</div>}
    </header>
  );
}
export function Pagination({
  page,
  totalPages,
  onChange,
}: {
  page: number;
  totalPages: number;
  onChange: (page: number) => void;
}) {
  return (
    <div className="pagination">
      <Button
        variant="secondary"
        disabled={page <= 0}
        onClick={() => onChange(page - 1)}
      >
        Назад
      </Button>
      <span>
        Страница {totalPages ? page + 1 : 0} из {totalPages}
      </span>
      <Button
        variant="secondary"
        disabled={page + 1 >= totalPages}
        onClick={() => onChange(page + 1)}
      >
        Далее
      </Button>
    </div>
  );
}
export function Empty({ message = "Нет данных" }: { message?: ReactNode }) {
  return (
    <Box className="empty">
      <Typography color="text.secondary">{message}</Typography>
    </Box>
  );
}
export function Loading() {
  return (
    <div className="loading" role="status">
      <CircularProgress size={24} />
      <span>Загрузка…</span>
    </div>
  );
}
