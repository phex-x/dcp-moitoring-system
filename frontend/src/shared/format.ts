export const date = (value: string | null | undefined) =>
  value ? new Date(value).toLocaleString("ru-RU") : "—";
export const number = (value: number | null | undefined, digits = 2) =>
  value == null
    ? "—"
    : new Intl.NumberFormat("ru-RU", { maximumFractionDigits: digits }).format(
        value,
      );
export function bytes(value: number | null | undefined) {
  if (value == null) return "—";
  const units = ["Б", "КБ", "МБ", "ГБ", "ТБ", "ПБ"];
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  return `${number(value)} ${units[unit]}`;
}
